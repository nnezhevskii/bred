package org.nnezh.frontend

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.typedast.*
import org.opentest4j.AssertionFailedError

class ProgramEquivalenceTest {
    /** Has every kind of node and reference. Two variables shadow others, so there are two warnings. */
    private val source = """
        type mut P(x: Int, y: Int)
        type mut Q(x: Int, y: Int)
        type S = Low(n: Int, m: Int) | Top | End | Raw<Int>
        val limit: Int = 7
        val cells: Int[2] = [3, 4]
        fun main() { one(5) id(1) id(2.5) println("hi") }
        fun id<T>(v: T): T { return v }
        fun one(n: Int): Int { return n }
        fun two(n: Int): Int { return n }
        fun write(p: P, q: P): Int { p.x = 6 return q.y }
        fun pick(s: S): S {
            when (s) { Low(a, b) -> { one(a) } Top -> { return End() } else -> { } }
            return Low(21, 22)
        }
        fun loops(a: Int, b: Int): Long {
            var i: Int = a
            val free: Int[3]
            for (k in 0 to b) { i = i + k cells[1] = cells[0] val b: Int = k }
            while (i < 9 && !(a == b)) { val a: Int = -i i = a }
            return 8L
        }
        fun real(): Double { return 0.0 }
        fun make(): P { return P(11, 12) }
    """.trimIndent()

    private fun success(text: String = source): FrontendResult.Success = when (val result = buildProgram(text)) {
        is FrontendResult.Success -> result
        is FrontendResult.Failure -> error(result.errors.joinToString())
        is FrontendResult.InternalError -> error(result.message)
    }

    private val program = success().program

    private fun detected(what: String, case: String = what, compare: () -> Unit) {
        val error = assertThrows(AssertionFailedError::class.java, { compare() }, case)
        assertTrue(error.message!!.startsWith(what), "$case gave ${error.message}")
    }

    /** A copy where the chosen nodes are replaced. */
    private fun replaced(replace: ProgramCopyScope.(TypedExpression) -> TypedExpression?): TypedProgram {
        var changes = 0
        val copy = object : ProgramCopy(program), ProgramCopyScope {
            override fun copy(symbol: FunctionSymbol) = function(symbol)
            override fun copy(symbol: VariableSymbol) = variable(symbol)
            override fun expression(old: TypedExpression) = replace(old)?.also { changes++ } ?: super.expression(old)
        }.build()
        assertEquals(1, changes)
        return copy
    }

    private interface ProgramCopyScope {
        fun copy(symbol: FunctionSymbol): FunctionSymbol
        fun copy(symbol: VariableSymbol): VariableSymbol
    }

    /** A copy where one symbol has another name, at its declaration and at every use. */
    private fun renamed(chosen: Symbol<*>): TypedProgram = object : ProgramCopy(program) {
        override fun name(symbol: Symbol<*>, name: String) = if (symbol == chosen) "renamed" else name
    }.build()

    private fun savedBound() = program.function("loops").body.let { it as BlockExpression }.expressions
        .filterIsInstance<BlockExpression>().single().expressions.map { it as? DeclarationExpression }[1]!!.symbol

    @Test
    fun independentRunsGiveTheSameResult() {
        val first = success()
        val second = success()
        assertNotSame(first.program.types.first().symbol, second.program.types.first().symbol)
        assertEquals(2, first.warnings.size)
        assertSameResult(first, second)
    }

    @Test
    fun renumberingInEveryCategoryIsAccepted() {
        val copy = object : ProgramCopy(program) {
            override fun number(id: Int) = 1000 - id
        }.build()
        assertEquals(TypeId(999), copy.types.first().symbol.id)
        assertNotEquals(program.function("one").symbol, copy.function("one").symbol)
        assertSameProgram(program, copy)
        assertSameProgram(copy, program)
    }

    @Test
    fun otherTargetIsDetectedInEveryCategory() {
        // Both programs are valid and all places are equal. Only the selected declaration differs.
        for ((what, old, new) in listOf(
            Triple("function target", "one(5)", "two(5)"),
            Triple("function target", "one(a)", "two(a)"),
            Triple("variable target", "i = i + k", "i = k + k"),
            Triple("variable target", "i = i + k", "k = i + k"),
            Triple("variable target", "Int = k }", "Int = a }"),
            Triple("variable target", "p.x = 6", "q.x = 6"),
            Triple("variable target", "cells[0]", "other[0]"),
            Triple("field target", "return q.y", "return q.x"),
            Triple("field target", "p.x = 6", "p.y = 6"),
            Triple("type target", "q: P)", "q: Q)"),
            Triple("type target", "Box(s: S)", "Box(s: R)"),
            Triple("variant target", "return End()", "return Top()"),
            Triple("variant target", "Top -> {", "End -> {"),
        )) {
            val text = source.replace("val limit", "type R = Only\ntype Box(s: S)\nval other: Int[1] = [0]\nval limit")
            val changed = text.replace(old, new)
            assertEquals(text.length, changed.length)
            assertNotEquals(text, changed)
            detected(what, "$old -> $new") { assertSameProgram(success(text).program, success(changed).program) }
        }
    }

    @Test
    fun otherContentIsDetected() {
        for ((what, old, new) in listOf(
            Triple("type name", "type mut Q", "type mut R"),
            Triple("mutable", "type mut Q", "type     Q"),
            Triple("field name", "Q(x:", "Q(z:"),
            Triple("variant name", "| Raw", "| Row"),
            Triple("type ==>", "two(n: Int): Int", "two(n: Any): Any"),
            Triple("variable name", "two(n: Int): Int { return n }", "two(m: Int): Int { return m }"),
            Triple("function name", "fun two", "fun too"),
            Triple("type ==>", "Q(x: Int, y: Int)", "Q(x: Int, y: Any)"),
            Triple("type ==>", "Int[3]", "Any[3]"),
            Triple("isReassignable", "val b: Int = k", "var b: Int = k"),
            Triple("array size", "Int[3]", "Int[4]"),
            Triple("Int value", "= 7", "= 8"),
            Triple("Int value", "[3, 4]", "[4, 3]"),
            Triple("Int value", "P(11, 12)", "P(12, 11)"),
            Triple("Long value", "8L", "9L"),
            Triple("String value", "\"hi\"", "\"ho\""),
            Triple("operation", "i + k", "i - k"),
            Triple("operation", "i < 9", "i > 9"),
            Triple("node", "&&", "||"),
        )) {
            val type = "type Any(a: Int)\n"
            val changed = source.replace(old, new)
            assertEquals(source.length, changed.length)
            assertNotEquals(source, changed)
            detected(what, "$old -> $new") { assertSameProgram(success(type + source).program, success(type + changed).program) }
        }
    }

    @Test
    fun orderAndNumberOfDeclarationsMatter() {
        fun changed(types: List<TypeDefinition> = program.types, functions: List<FunctionDefinition> = program.functions) =
            TypedProgram(types, program.globals, functions, program.externals)
        detected("type name") { assertSameProgram(program, changed(types = program.types.reversed().sortedBy { it is SumDefinition })) }
        detected("number of functions") { assertSameProgram(program, changed(functions = program.functions.filter { it.symbol.name != "make" })) }
    }

    @Test
    fun externalSignatureIsCompared() {
        // Without a body nothing else depends on the types of the signature.
        fun external(parameter: ValueType, result: ValueType): TypedProgram {
            val origin = NodeOrigin.External("lib")
            val symbol = FunctionSymbol(FunctionId(1), "f", listOf(parameter), result, origin)
            return TypedProgram(emptyList(), emptyList(), emptyList(), listOf(ExternalFunction(symbol, origin)))
        }
        assertSameProgram(external(IntType, IntType), external(IntType, IntType))
        detected("type ==>") { assertSameProgram(external(IntType, IntType), external(IntType, LongType)) }
        detected("type ==>") { assertSameProgram(external(IntType, IntType), external(LongType, IntType)) }
    }

    @Test
    fun changedCopyIsDetected() {
        val one = program.function("one").symbol
        val two = program.function("two").symbol
        detected("function target") {
            assertSameProgram(program, replaced { old ->
                if (old is CallExpression && old.target == one && old.arguments.single() is IntLiteral)
                    CallExpression(copy(two), old.arguments, old.origin) else null
            })
        }
        detected("function name") { assertSameProgram(program, renamed(program.function("id_Int_Int").symbol)) }
        // The only `true` is the pattern of the short-circuit operation.
        detected("Boolean value") {
            assertSameProgram(program, replaced { old ->
                if (old is BooleanLiteral && old.value) BooleanLiteral(false, old.origin) else null
            })
        }
        detected("LongLiteral origin") {
            assertSameProgram(program, replaced { old ->
                (old as? LongLiteral)?.let { LongLiteral(it.value, NodeOrigin.Synthetic((it.origin as NodeOrigin.Source).span)) }
            })
        }
    }

    @Test
    fun everyPlaceIsCompared() {
        fun other(old: NodeOrigin) = when (old) {
            is NodeOrigin.Source -> NodeOrigin.Synthetic(old.span)
            is NodeOrigin.Synthetic -> NodeOrigin.Source(old.span)
            is NodeOrigin.External -> NodeOrigin.External("other")
        }
        // The provider is stored in the declaration and in its symbol, which must agree.
        detected("function symbol origin") {
            assertSameProgram(program, object : ProgramCopy(program) {
                override fun origin(old: NodeOrigin) = if (old is NodeOrigin.External) other(old) else old
            }.build())
        }
        fun changed(number: Int): Pair<TypedProgram, Int> {
            var seen = 0
            val copy = object : ProgramCopy(program) {
                override fun origin(old: NodeOrigin) =
                    if (old !is NodeOrigin.External && seen++ == number) other(old) else old
            }.build()
            return copy to seen
        }
        val (same, count) = changed(-1)
        assertSameProgram(program, same)
        assertTrue(count > 200, "$count")
        for (number in 0 until count) {
            val error = assertThrows(AssertionFailedError::class.java, { assertSameProgram(program, changed(number).first) }, "$number")
            assertTrue("origin" in error.message!!.substringBefore(" ==>"), error.message)
        }
    }

    @Test
    fun formsWithEqualTypesAndPlacesDiffer() {
        // The frontend gives these forms different places, so only a hand-made body isolates the form.
        val place = program.types.first().origin
        fun yes() = BooleanLiteral(true, place)
        fun exit() = ReturnExpression(UnitLiteral(place), place)
        fun body(vararg steps: TypedExpression): TypedProgram {
            val symbol = FunctionSymbol(FunctionId(1), "f", emptyList(), UnitType, place)
            val function = FunctionDefinition(symbol, emptyList(), BlockExpression(steps.toList() + exit(), place), place)
            return TypedProgram(emptyList(), emptyList(), listOf(function), emptyList())
        }
        fun match(last: TypedPattern) = body(MatchExpression(yes(), NonEmpty(listOf(
            MatchBranch(ValuePattern(yes(), place), UnitLiteral(place), place), MatchBranch(last, UnitLiteral(place), place),
        )), place))
        fun array(initializer: ArrayInitializer): TypedProgram {
            val symbol = VariableSymbol(VariableId(1), "a", ArrayType(IntType), false, VariableKind.LOCAL, place)
            return body(StaticArrayDeclaration(symbol, 0, initializer, place))
        }
        fun unary(operation: UnaryOperation) = body(UnaryExpression(operation, exit(), place))

        detected("pattern") {
            assertSameProgram(match(ElsePattern(place)), match(ValuePattern(BooleanLiteral(false, place), place)))
        }
        detected("array initializer") { assertSameProgram(array(Uninitialized(place)), array(Explicit(emptyList(), place))) }
        detected("operation") { assertSameProgram(unary(UnaryOperation.NEGATE), unary(UnaryOperation.NOT)) }
    }

    @Test
    fun doubleLiteralsAreComparedAsRepresentations() {
        fun real(value: Double) = replaced { old ->
            if (old is DoubleLiteral && old.value == 0.0) DoubleLiteral(value, old.origin) else null
        }
        assertSameProgram(program, real(0.0))
        detected("Double value") { assertSameProgram(program, real(-0.0)) }
        val nan = Double.fromBits(0x7ff8000000000001)
        assertNotEquals(Double.NaN.toRawBits(), nan.toRawBits())
        assertSameProgram(real(Double.NaN), real(nan))
        detected("Double value") { assertSameProgram(real(Double.NaN), real(0.0)) }
    }

    @Test
    fun onlyASyntheticVariableMayHaveAnotherName() {
        val bound = savedBound()
        assertTrue(bound.origin is NodeOrigin.Synthetic)
        assertSameProgram(program, renamed(bound))

        // The bound is still paired: reading the counter instead of it is another program.
        val loops = program.function("loops")
        val counter = loops.declaration("k").symbol
        detected("variable target") {
            assertSameProgram(program, replaced { old ->
                if (old is VariableReference && old.symbol == bound) VariableReference(copy(counter), old.origin) else null
            })
        }

        for (symbol in listOf(counter, loops.parameter("a"), loops.declaration("i").symbol, program.globals.first().symbol)) {
            assertTrue(symbol.origin is NodeOrigin.Source)
            detected("variable name", symbol.name) { assertSameProgram(program, renamed(symbol)) }
        }
        // A positional payload is synthetic too, but it is a field.
        val payload = program.types.filterIsInstance<SumDefinition>().single().variants.last().fields.single()
        assertTrue(payload.origin is NodeOrigin.Synthetic)
        detected("field name") { assertSameProgram(program, renamed(payload)) }
        val external = program.externals.first().symbol
        detected("function name") { assertSameProgram(program, renamed(external)) }
    }

    @Test
    fun warningsAreComparedInOrder() {
        val first = success()
        val (a, b) = first.warnings.also { assertEquals(2, it.size) }
        assertNotEquals(a, b)
        assertSameWarnings(listOf(a, b), listOf(a.copy(), b.copy()))
        for (other in listOf(
            listOf(b, a), listOf(a), listOf(a, a, b), listOf(a, b.copy(message = "other")), listOf(a, b.copy(origin = a.origin)),
        )) {
            detected("warnings") { assertSameWarnings(first.warnings, other) }
            // The programs are equal, and the whole comparison still notices the warnings.
            detected("warnings") { assertSameResult(first, FrontendResult.Success(first.program, other)) }
        }
    }

    @Test
    fun failuresAreComparedWithTheirWarnings() {
        val place = program.types.first().origin
        val (a, b) = listOf("a", "b").map { Diagnostic(DiagnosticCode.UNKNOWN_VARIABLE, it, place) }
        val warning = Warning(DiagnosticCode.VARIABLE_OVERSHADOW, "a", place)
        fun failure(vararg errors: Diagnostic) = FrontendResult.Failure(NonEmpty(errors.toList()), listOf(warning))
        assertSameResult(failure(a, b), failure(a.copy(), b))
        detected("errors") { assertSameResult(failure(a, b), failure(b, a)) }
        detected("errors") { assertSameResult(failure(a), failure(a, a)) }
        detected("warnings") { assertSameResult(failure(a), FrontendResult.Failure(NonEmpty(listOf(a)), emptyList())) }
        detected("Expected failure") { assertSameResult(failure(a), success()) }
        detected("Expected success") { assertSameResult(success(), failure(a)) }
    }
}
