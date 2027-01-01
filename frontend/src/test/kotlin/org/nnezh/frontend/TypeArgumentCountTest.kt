package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.nnezh.bred.common.ExternalFunctionSpecs
import org.nnezh.bred.context.ProgramContextCollector
import org.nnezh.bred.context.ProgramTypeResolver
import org.nnezh.frontend.DiagnosticCode.TYPE_ARGUMENT_COUNT_MISMATCH
import org.nnezh.frontend.DiagnosticCode.TYPE_PARAMETER_HAS_ARGUMENTS
import org.nnezh.frontend.DiagnosticCode.UNKNOWN_TYPE
import org.nnezh.typedast.ArrayType
import org.nnezh.typedast.BlockExpression
import org.nnezh.typedast.DeclarationExpression
import org.nnezh.typedast.DoubleType
import org.nnezh.typedast.IntType
import org.nnezh.typedast.NodeOrigin
import org.nnezh.typedast.ProductDefinition
import org.nnezh.typedast.ProductType
import org.nnezh.typedast.ReturnExpression
import org.nnezh.typedast.VariableReference

/** Every known type takes exactly as many arguments as it declares (D01, S13). */
class TypeArgumentCountTest {
    private val box = "type Box<T>(x: T)"

    @Test
    fun matchingArgumentsProduceADefinition() {
        val (holder, boxInt) = buildTypes("$box\ntype Holder(b: Box<Int>)").getOrElse { error("${it.errors}") }
        assertEquals(ProductType(boxInt.symbol), (holder as ProductDefinition).fields.single().type)
    }

    /** The route that builds bodies shares the check with the route that builds declarations alone. */
    @Test
    fun completeProgramIsChecked() {
        fun call(arguments: String) = "fun id<T>(x: T): T { return x }\nfun f(): Unit { val a: Int = id$arguments(42) }"
        fun field(arguments: String) = "$box\ntype Holder(b: Box$arguments)"
        for (control in listOf(call("<Int>"), field("<Int>"))) {
            assertInstanceOf(FrontendResult.Success::class.java, buildProgram(control), control)
        }
        for ((source, message, place) in listOf(
            Triple(call("<Int, Long>"), "id expects 1 type arguments, got 2", "id<Int, Long>(42)"),
            Triple(field(""), "Box expects 1 type arguments, got 0", "b: Box"),
        )) {
            val failure = assertInstanceOf(FrontendResult.Failure::class.java, buildProgram(source), source)
            assertMismatches(source, failure, listOf(message to place))
        }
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
        assertErrors("$box\nfun f(b: Box<Box>): Unit {}", "Box expects 1 type arguments, got 0" to "b: Box<Box>")
        assertErrors("$box\nfun f(b: Box<Int<Long>>): Unit {}", "Int expects 0 type arguments, got 1" to "b: Box<Int<Long>>")
    }

    @Test
    fun everyOtherPlaceOfATypeIsChecked() {
        // The place with the type left out, and the part of it that the error must cover.
        val places = listOf(
            "fun f(p: #): Unit {}" to "p: #",
            "fun f(p: #[]): Unit {}" to "p: #[]",
            "fun unused<T>(t: T, p: #): Unit {}" to "p: #",
            "fun f(p: #): # { return p }" to "p: #|#",
            "fun f(p: Box<Int>): Unit { val v: # = p }" to "val v: # = p",
            "fun f(p: Box<Int>): Unit { var v: # = p }" to "var v: # = p",
            "fun f(): Unit { if (true) { while (true) { val v: #[2] } } }" to "val v: #[2]",
            "fun unused<T>(t: T, p: Box<Int>): Unit { val v: # = p }" to "val v: # = p",
            "val g: #[2]" to "val g: #[2]",
            "fun id<T>(x: T): T { return x }\nfun f(p: Box<Int>): Unit { val v: Box<Int> = id<#>(p) }" to "id<#>(p)",
            "fun f(p: Box<Int>): Unit { val v: Box<Box<Int>> = Box<#>(p) }" to "Box<#>(p)",
            "fun f(p: Box<Int>): Unit { val v: M<Box<Int>> = Just<#>(p) }" to "Just<#>(p)",
            "typeclass C<T> {}\ninstance C<#> {}" to "C<#>",
            "typeclass C<T> { fun m(x: T, p: #): Int }" to "p: #",
            "typeclass C<T> { fun m(x: T): # }" to "#",
            "typeclass C<T> { fun m(x: T, p: Box<Int>): Box<Int> }\n" +
                "instance C<Int> { fun m(x: Int, p: #): # { val v: # = p return p } }" to "p: #|#|val v: # = p",
        )
        for ((place, covered) in places) {
            val source = "$box\ntype M<T> = Nope | Just<T>(value: T)\n$place"
            val control = source.replace("#", "Box<Int>")
            assertEquals(emptyList<Diagnostic>(), checkTypeArguments(parseProgram(control), emptySet()), place)
            buildTypes(control).getOrElse { error("$place: ${it.errors}") }
            for ((type, message) in listOf(
                "Box" to "Box expects 1 type arguments, got 0",
                "Box<Int, Long>" to "Box expects 1 type arguments, got 2",
                "Int<Long>" to "Int expects 0 type arguments, got 1",
                "Array<Int, Long>" to "Array expects 1 type arguments, got 2",
                "Box<Box>" to "Box expects 1 type arguments, got 0",
            )) {
                val errors = covered.split("|").map { message to it.replace("#", type) }
                assertErrors(source.replace("#", type), *errors.toTypedArray())
            }
        }
    }

    @Test
    fun instanceMethodSharesOneConcreteTypeAcrossSignatureAndBody() {
        for (type in listOf("Array<Int>", "Box<Int>")) {
            val source = """
                $box
                typeclass C<T> { fun m(x: T, p: $type): $type }
                instance C<Int> {
                    fun m(x: Int, p: $type): $type {
                        val v: $type = p
                        return p
                    }
                }
            """.trimIndent()
            val result = buildProgram(source)
            val program = assertInstanceOf(FrontendResult.Success::class.java, result, "$type: $result").program
            val method = program.functions.single()
            val parameter = method.parameters[1]
            val (declaration, returned) = (method.body as BlockExpression).expressions
            val local = declaration as DeclarationExpression
            assertSame(parameter, (local.initializer as VariableReference).symbol)
            assertSame(parameter, ((returned as ReturnExpression).value as VariableReference).symbol)
            assertEquals(IntType, method.parameters.first().type)
            val uses = listOf(method.symbol.parameterTypes[1], parameter.type, method.symbol.returnType, local.symbol.type)
            if (type == "Box<Int>") {
                val definition = program.types.single() as ProductDefinition
                assertEquals("Box_Int", definition.symbol.name)
                assertEquals(IntType, definition.fields.single().type)
                uses.forEach { assertSame(definition.symbol, (it as ProductType).symbol) }
            } else {
                assertTrue(program.types.isEmpty())
                uses.forEach { assertEquals(ArrayType(IntType), it) }
            }
        }
    }

    @Test
    fun scalarGlobalIsCheckedLikeALocal() {
        for (type in listOf("Box", "Int<Long>")) {
            val name = type.substringBefore("<")
            val counts = if (name == "Box") "1 type arguments, got 0" else "0 type arguments, got 1"
            assertErrors("$box\nval g: $type = 1", "$name expects $counts" to "val g: $type = 1")
        }
        buildTypes("$box\nval g: Box<Int> = Box<Int>(1)").getOrElse { error("${it.errors}") }
    }

    @Test
    fun explicitArgumentsMatchTheCalledDeclaration() {
        val declarations = """
            $box
            type Plain(x: Int)
            type M<T> = Nope | Just<T>(value: T)
            type S = One(x: Int) | Two
            type Pair<A, B>(a: A, b: B)
            typeclass Show<T> { fun show(x: T): String }
            instance Show<Int> { fun show(x: Int): String { return intToString(x) } }
            fun id<T>(x: T): T { return x }
            fun first<A, B>(a: A, b: B): A { return a }
            fun one(x: Int): Int { return x }
        """.trimIndent()
        fun body(call: String) = "$declarations\nfun f(): Unit { val v: #TYPE = $call }"
        for ((type, call) in listOf(
            "Int" to "id<Int>(1)", "Int" to "id(1)",
            "Int" to "first<Int, Long>(1, 2L)", "Int" to "first(1, 2L)",
            "Box<Int>" to "Box<Int>(1)", "M<Int>" to "Just<Int>(1)", "Pair<Int, Long>" to "Pair<Int, Long>(1, 2L)",
            "Int" to "one(1)", "Plain" to "Plain(1)", "S" to "One(1)", "String" to "show(1)", "String" to "intToString(1)",
            "Box<Int>" to "id<Box<Int>>(Box<Int>(1))",
        )) buildTypes(body(call).replace("#TYPE", type)).getOrElse { error("$call: ${it.errors}") }

        for ((call, expected, actual) in listOf(
            Triple("id<Int, Long>(1)", 1, 2),
            Triple("first<Int>(1, 2L)", 2, 1),
            Triple("first<Int, Long, Int>(1, 2L)", 2, 3),
            Triple("Box<Int, Long>(1)", 1, 2),
            Triple("Pair<Int>(1, 2L)", 2, 1),
            Triple("Just<Int, Long>(1)", 1, 2),
            Triple("one<Int>(1)", 0, 1),
            Triple("Plain<Int>(1)", 0, 1),
            Triple("One<Int>(1)", 0, 1),
            Triple("show<Int>(1)", 0, 1),
            Triple("intToString<Int>(1)", 0, 1),
        )) {
            val name = call.substringBefore("<")
            assertErrors(body(call).replace("#TYPE", "Int"), "$name expects $expected type arguments, got $actual" to call)
        }
        assertErrors(
            body("id<Int, Long>(one<Box>(1))").replace("#TYPE", "Int"),
            "id expects 1 type arguments, got 2" to "id<Int, Long>(one<Box>(1))",
            "one expects 0 type arguments, got 1" to "one<Box>(1)",
            "Box expects 1 type arguments, got 0" to "one<Box>(1)",
        )
    }

    @Test
    fun functionChosenInsteadOfAVariantTakesNoArguments() {
        val maybe = "type M<T> = Nope | Just<T>(value: T)"
        val calls = "fun f(): Int { val a: Int = Just<Int>(1) val b: Int = Just<Int>(1) return Just(1) }"
        val message = "Just expects 0 type arguments, got 1"
        val function = "$maybe\nfun Just(x: Int): Int { return x }\n$calls"
        // Both equal calls are reported, each at its own place.
        val starts = Regex("Just<Int>").findAll(function).map { it.range.first }.toList()
        assertErrors(function, message to "Just<Int>(1)", message to "Just<Int>(1)", starts = starts)

        // The function does not accept a String, so the variant is selected.
        buildTypes("$maybe\nfun Just(x: Int): Int { return x }\nfun f(): Unit { val m: M<String> = Just<String>(\"a\") }")
            .getOrElse { error("${it.errors}") }

        // Both specializations of a template contain the call, which is still written once.
        val template = "$maybe\nfun Just(x: Int): Int { return x }\nfun t<T>(x: T): Int { return Just<Int>(1) }\n" +
            "fun f(): Int { return t(1) + t(2L) }"
        assertErrors(template, message to "Just<Int>(1)")
    }

    @Test
    fun explicitArgumentsBelongToTheSelectedConstructor() {
        val types = "type M<T> = Nope | Just<T>(value: T)\ntype S = Empty | Just(value: Int)"
        assertErrors(
            "$types\nfun f(): S { return Just<String>(1) }",
            "Just expects 0 type arguments, got 1" to "Just<String>(1)",
        )
        buildTypes("$types\nfun f(): M<String> { return Just<String>(\"ok\") }")
            .getOrElse { error("${it.errors}") }
    }

    @Test
    fun overloadsOfAnExternalFunctionTakeNoArguments() {
        val call = "doubleToString<Double>(1.0)"
        assertErrors("fun f(): String { return $call }", "doubleToString expects 0 type arguments, got 1" to call)
        buildTypes("fun f(): String { return doubleToString(1.0) }").getOrElse { error("${it.errors}") }
    }

    @Test
    fun unknownFunctionIsLeftToTheAnalyzer() {
        val error = assertThrows<IllegalStateException> { buildTypes("fun f(): Int { return missing<Int>(1) }") }
        assertTrue("FUNCTION_NOT_FOUND" in error.message!!, error.message)
    }

    @Test
    fun errorsOfEveryPlaceAreInSourceOrderWithinAFile() {
        assertErrors(
            "fun f(a: Box): Int<Long> { return 1 }\n$box\nval g: Box[2]\ntype H(b: Box)",
            "Box expects 1 type arguments, got 0" to "a: Box",
            "Int expects 0 type arguments, got 1" to "Int<Long>",
            "Box expects 1 type arguments, got 0" to "val g: Box[2]",
            "Box expects 1 type arguments, got 0" to "b: Box",
        )
    }

    @Test
    fun typeParameterOfASignatureHidesAType() {
        buildTypes("$box\nfun id<Box>(x: Box): Box { val y: Box = x return y }\nfun f(): Int { return id(1) }\ntypeclass C<Box> { fun m(x: Box): Box }")
            .getOrElse { error("${it.errors}") }
    }

    @Test
    fun typeParameterHidesATypeOfTheSameName() {
        val types = buildTypes("$box\ntype W<Box>(x: Box)\ntype Holder(w: W<Int>)").getOrElse { error("${it.errors}") }
        assertEquals(listOf("Holder", "W_Int"), types.map { it.symbol.name })
    }

    @Test
    fun unresolvedNameIsReportedBeforeAnyCount() {
        for ((rest, place) in listOf(
            "type Holder(b: Box, g: Ghost)" to "g: Ghost",
            "type Holder(b: Box)\ntype Other(g: Ghost)" to "g: Ghost",
            "type Holder(a: Array<Ghost, Int>)" to "a: Array<Ghost, Int>",
            "type Holder(a: Array<Int, Long>)\ntype Other(g: Ghost)" to "g: Ghost",
            "type Holder(a: Box<Array<Int, Ghost>>)" to "a: Box<Array<Int, Ghost>>",
            "type S = No | Yes<Array<Int, Ghost>>" to "Yes<Array<Int, Ghost>>",
            "type Holder(b: Box)\nfun f(a: Array<Int, Long>, g: Ghost): Unit {}" to "g: Ghost",
            "type Holder(b: Box)\nfun f(): Ghost {}" to "Ghost",
            "type Holder(b: Box)\nfun f(a: Ghost): Phantom {}" to "a: Ghost",
            "type Holder(b: Box)\ntypeclass C<T> {}\ninstance C<Array<Ghost, Int>> {}" to "C<Array<Ghost, Int>>",
            "typeclass C<T> {}\ninstance C<Array<Int, Long>> {}\nfun f(g: Ghost): Unit {}" to "g: Ghost",
            "fun id<T>(x: T): T { return x }\nfun f(): Int { return id<Ghost>(1) }" to "id<Ghost>(1)",
            "fun id<T>(x: T): T { return x }\nfun f(): Int { return id<Int, Ghost>(1) }" to "id<Int, Ghost>(1)",
            "fun f(b: Box): Int { return f<Box<Ghost>>(b) }" to "f<Box<Ghost>>(b)",
            "type Holder(b: Box)\nval g: Ghost = 1" to "val g: Ghost = 1",
            "type Holder(b: Box)\ntypeclass C<T> { fun f(x: T, g: Ghost): Int }" to "g: Ghost",
            "type Holder(b: Box)\nfun f(): Unit { if (true) { while (true) { val g: Ghost = 1 } } }" to "val g: Ghost = 1",
            "type Holder(b: Box)\nfun f(): Unit { for (i in 0 to 1) { val g: Ghost[2] } }" to "val g: Ghost[2]",
        )) {
            val source = "$box\n$rest"
            val failure = buildTypes(source).swap().getOrElse { error("Accepted $source") }
            assertEquals(DiagnosticStage.TYPE_RESOLUTION, failure.errors.first().stage)
            assertDiagnostics(source, failure, UNKNOWN_TYPE, listOf("Unknown type 'Ghost'" to place))
        }
    }

    @Test
    fun unresolvedNameInACompleteProgramHasACodeAndAPlace() {
        for ((source, code, error) in listOf(
            Triple("fun f(x: Ghost) {}", UNKNOWN_TYPE, "Unknown type 'Ghost'" to "x: Ghost"),
            Triple("fun f<T>(x: T<Int>) {}", TYPE_PARAMETER_HAS_ARGUMENTS, "Generic type 'T' cannot have type arguments" to "x: T<Int>"),
        )) {
            val failure = assertInstanceOf(FrontendResult.Failure::class.java, buildProgram(source), source)
            assertEquals(DiagnosticStage.TYPE_RESOLUTION, failure.errors.single().stage)
            assertDiagnostics(source, failure, code, listOf(error))
        }
        for (control in listOf("fun f(x: Int) {}", "fun f<T>(x: T) {}", "type Ghost(x: Int)\nfun f(x: Ghost) {}")) {
            assertInstanceOf(FrontendResult.Success::class.java, buildProgram(control), control)
        }
    }

    @Test
    fun resolutionMessagesMatchTheLegacyRoute() {
        for (source in listOf("type W<T>(x: T<Int>)", "type W(g: Ghost)", "fun f(a: Ghost): Phantom {}")) {
            val root = parseProgram(source)
            // Runs the old phase itself, because the shared preparation now stops at the check.
            val legacy = ProgramTypeResolver(ProgramContextCollector(ExternalFunctionSpecs.specs).collect(root)).resolve(root)
                .swap().getOrElse { error("Accepted $source") }
            assertEquals(legacy.message, checkTypeArguments(root, emptySet()).single().message, source)
        }
    }

    @Test
    fun errorsOfFieldsAndOtherPlacesAreReportedTogether() {
        for ((rest, place) in listOf(
            "fun f(a: Array<Int, Long>): Unit {}" to "a: Array<Int, Long>",
            "fun f(): Array<Int, Long> {}" to "Array<Int, Long>",
            "val g: Array<Int, Long> = 1" to "val g: Array<Int, Long> = 1",
            "typeclass C<T> {}\ninstance C<Array<Int, Long>> {}" to "C<Array<Int, Long>>",
            "fun f(): Unit { if (true) { val a: Array<Int, Long> = 1 } }" to "val a: Array<Int, Long> = 1",
        )) assertErrors(
            "$box\ntype H(b: Box)\n$rest",
            "Box expects 1 type arguments, got 0" to "b: Box",
            "Array expects 1 type arguments, got 2" to place,
        )
    }

    @Test
    fun explicitTypesMustMatchEvenForCachedCalls() {
        val id = "fun id<T>(x: T): T { return x }"
        val call = "id<Double>(42)"
        for (prefix in listOf("", "val first: Int = id<Int>(42) ")) {
            val source = "$id fun f() { ${prefix}val a: Int = $call }"
            val failure = assertInstanceOf(FrontendResult.Failure::class.java, buildProgram(source))
            assertDiagnostics(source, failure, DiagnosticCode.TYPE_INFERENCE_FAILED,
                listOf("id: explicit T is Double, inferred Int" to call))
        }
    }

    @Test
    fun explicitTypesFollowParameterOrderInsideASpecialization() {
        val source = """
            fun pick<A, B>(b: B, a: A): A { return a }
            fun wrap<T>(v: T): T { return pick<T, Double>(1, v) }
            fun main(): Int { return wrap<Int>(42) }
        """.trimIndent()
        val failure = assertInstanceOf(FrontendResult.Failure::class.java, buildProgram(source))
        assertDiagnostics(source, failure, DiagnosticCode.TYPE_INFERENCE_FAILED,
            listOf("pick: explicit B is Double, inferred Int" to "pick<T, Double>(1, v)"))
        val control = source.replace("(1, v)", "(1.0, v)")
        val program = (buildProgram(control) as FrontendResult.Success).program
        val pick = program.functions.single { it.symbol.parameterTypes == listOf(DoubleType, IntType) }
        assertEquals(IntType, pick.symbol.returnType)
    }

    private fun assertErrors(source: String, vararg expected: Pair<String, String>, starts: List<Int>? = null) {
        val failure = buildTypes(source).swap().getOrElse { error("Accepted $source: $it") }
        assertMismatches(source, failure, expected.toList())
        if (starts != null) assertEquals(starts, failure.errors.map { (it.origin as NodeOrigin.Source).span.start.offset })
    }

    private fun assertMismatches(source: String, failure: FrontendResult.Failure, expected: List<Pair<String, String>>) {
        failure.errors.forEach { assertEquals(DiagnosticStage.MONOMORPHIZATION, it.stage) }
        assertDiagnostics(source, failure, TYPE_ARGUMENT_COUNT_MISMATCH, expected)
    }

    private fun assertDiagnostics(
        source: String, failure: FrontendResult.Failure, code: DiagnosticCode, expected: List<Pair<String, String>>,
    ) {
        val actual = failure.errors.map { error ->
            assertEquals(code, error.category)
            val span = (error.origin as NodeOrigin.Source).span
            assertEquals(USER_FILE, span.file)
            error.message to source.substring(span.start.offset, span.end.offset)
        }
        assertEquals(expected, actual, source)
    }
}
