package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.nnezh.frontend.DiagnosticCode.TYPE_ARGUMENT_COUNT_MISMATCH
import org.nnezh.typedast.NodeOrigin
import org.nnezh.typedast.ProductDefinition
import org.nnezh.typedast.ProductType

/** Every known type takes exactly as many arguments as it declares (D01, S13). */
class TypeArgumentCountTest {
    private val box = "type Box<T>(x: T)"

    @Test
    fun matchingArgumentsProduceADefinition() {
        val (holder, boxInt) = buildTypes("$box\ntype Holder(b: Box<Int>)").getOrElse { error("${it.errors}") }
        assertEquals(ProductType(boxInt.symbol), (holder as ProductDefinition).fields.single().type)
    }

    @Test
    fun everyWrongCountIsReportedAtItsField() {
        for ((field, type, counts) in listOf(
            Triple("b: Box", "Box", 1 to 0),
            Triple("x: Int<Long>", "Int", 0 to 1),
            Triple("b: Box<Int, Long>", "Box", 1 to 2),
            Triple("u: Unit<Int>", "Unit", 0 to 1),
            Triple("p: Plain<Int>", "Plain", 0 to 1),
            Triple("a: Array", "Array", 1 to 0),
            Triple("a: Array<Int, Long>", "Array", 1 to 2),
            Triple("a: Array<Box>", "Box", 1 to 0),
            Triple("b: Box<Int<Long>>", "Int", 0 to 1),
            Triple("b: Box<Array<Box<Int, Long>>>", "Box", 1 to 2),
        )) {
            val message = "$type expects ${counts.first} type arguments, got ${counts.second}"
            for (declaration in listOf("type Holder($field)", "type Holder = No | Yes($field)", "type Unused<U>(own: U, $field)")) {
                assertErrors("$box\ntype Plain()\n$declaration", message to field)
            }
        }
        assertErrors("type S = No | Yes<Int<Long>>", "Int expects 0 type arguments, got 1" to "Yes<Int<Long>>")
    }

    @Test
    fun allErrorsAreReportedInSourceOrder() {
        assertErrors(
            "$box\ntype A(b: Box<Box, Int<Long>>, ok: Box<Int>)\ntype B(x: Int<Long>)",
            "Box expects 1 type arguments, got 2" to "b: Box<Box, Int<Long>>",
            "Box expects 1 type arguments, got 0" to "b: Box<Box, Int<Long>>",
            "Int expects 0 type arguments, got 1" to "b: Box<Box, Int<Long>>",
            "Int expects 0 type arguments, got 1" to "x: Int<Long>",
        )
    }

    @Test
    fun wrongArgumentsInASignatureDoNotPublishTheSpecialization() {
        // Only the specialized field shows the error here: Box<Box> has the right count itself.
        assertErrors("$box\nfun f(b: Box<Box>): Unit {}", "Box expects 1 type arguments, got 0" to "x: T")
        assertErrors("$box\nfun f(b: Box<Int<Long>>): Unit {}", "Int expects 0 type arguments, got 1" to "x: T")
    }

    @Test
    fun typeParameterHidesATypeOfTheSameName() {
        val types = buildTypes("$box\ntype W<Box>(x: Box)\ntype Holder(w: W<Int>)").getOrElse { error("${it.errors}") }
        assertEquals(listOf("Holder", "W_Int"), types.map { it.symbol.name })
    }

    @Test
    fun unresolvedNameIsReportedBeforeAnyCount() {
        for (rest in listOf(
            "type Holder(b: Box, g: Ghost)",
            "type Holder(b: Box)\ntype Other(g: Ghost)",
            "type Holder(a: Array<Ghost, Int>)",
            "type Holder(a: Array<Int, Long>)\ntype Other(g: Ghost)",
            "type Holder(a: Box<Array<Int, Ghost>>)",
            "type S = No | Yes<Array<Int, Ghost>>",
            "type Holder(b: Box)\nfun f(a: Array<Int, Long>, g: Ghost): Unit {}",
            "type Holder(b: Box)\nfun f(): Ghost {}",
            "type Holder(b: Box)\nfun f(a: Ghost): Phantom {}",
            "type Holder(b: Box)\ntypeclass C<T> {}\ninstance C<Array<Ghost, Int>> {}",
            "type Holder(b: Box)\nval g: Ghost = 1",
            "type Holder(b: Box)\ntypeclass C<T> { fun f(x: T, g: Ghost): Int }",
            "type Holder(b: Box)\nfun f(): Unit { if (true) { while (true) { val g: Ghost = 1 } } }",
            "type Holder(b: Box)\nfun f(): Unit { for (i in 0 to 1) { val g: Ghost[2] } }",
        )) {
            val error = assertThrows<IllegalStateException>(rest) { buildTypes("$box\n$rest") }
            assertEquals("Unknown type 'Ghost'", error.message, rest)
        }
    }

    @Test
    fun resolutionMessagesMatchTheLegacyRoute() {
        for (source in listOf("type W<T>(x: T<Int>)", "type W(g: Ghost)", "fun f(a: Ghost): Phantom {}")) {
            val legacy = prepareSession(source).swap().getOrElse { error("Accepted $source") }
            assertEquals(legacy, listOf(checkTypeArguments(parseProgram(source)).swap().getOrElse { error("$it") }.message), source)
        }
    }

    @Test
    fun wrongCountElsewhereDoesNotHideAFieldError() {
        for (rest in listOf(
            "fun f(a: Array<Int, Long>): Unit {}",
            "fun f(): Array {}",
            "val g: Array<Int, Long> = 1",
            "typeclass C<T> {}\ninstance C<Array<Int, Long>> {}",
            "fun f(): Unit { if (true) { val a: Array<Int, Long> = 1 } }",
        )) {
            assertErrors("$box\ntype H(b: Box)\n$rest", "Box expects 1 type arguments, got 0" to "b: Box")
        }
    }

    private fun assertErrors(source: String, vararg expected: Pair<String, String>) {
        val failure = buildTypes(source).swap().getOrElse { error("Accepted $source: $it") }
        val actual = failure.errors.map { error ->
            assertEquals(TYPE_ARGUMENT_COUNT_MISMATCH, error.category)
            assertEquals(DiagnosticStage.MONOMORPHIZATION, error.stage)
            val span = (error.origin as NodeOrigin.Source).span
            assertEquals(USER_FILE, span.file)
            error.message to source.substring(span.start.offset, span.end.offset)
        }
        assertEquals(expected.toList(), actual, source)
    }
}
