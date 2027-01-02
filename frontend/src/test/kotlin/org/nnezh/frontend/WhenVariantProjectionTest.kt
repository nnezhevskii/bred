package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.typedast.*
import java.io.File
import java.util.IdentityHashMap

class WhenVariantProjectionTest {
    private val maybe = "type M = Nothing | Just(value: Int) "

    private fun build(session: FrontendSession): FrontendResult.Success {
        val result = TypedASTBuilder(session).buildWithVariables()
        if (result is FrontendResult.InternalError) error(result.message)
        return result as FrontendResult.Success
    }

    private fun program(source: String) = build(session(source)).program

    private fun TypedProgram.body(name: String = "f") =
        (function(name).body as BlockExpression).also { assertEquals(NeverType, it.type) }.expressions

    private fun TypedProgram.sum(name: String) = types.single { it.symbol.name == name } as SumDefinition

    private fun SumDefinition.variant(name: String) = variants.single { it.name == name }

    private fun MatchBranch.variant() = pattern as VariantPattern

    private fun MatchBranch.statements() = (body as BlockExpression).expressions

    private fun place(source: String, text: String): NodeOrigin {
        val start = source.indexOf(text)
        assertEquals(start, source.lastIndexOf(text))
        fun position(offset: Int): Position {
            val before = source.take(offset)
            return Position(before.count { it == '\n' } + 1, offset - before.lastIndexOf('\n'), offset)
        }
        return NodeOrigin.Source(SourceSpan(USER_FILE, position(start), position(start + text.length)))
    }

    @Test
    fun programBWritesOneResultFromTheBoundField() {
        val source = """
            fun extract(m: Maybe<Int>): Int {
                var result: Int = 0
                when (m) {
                    Just(x) -> { result = x }
                    Nothing -> { result = -1 }
                }
                return result
            }
        """.trimIndent()
        val session = prepareSession(source, File("stdlib.bred").readText()).getOrElse { error("$it") }
        val program = build(session).program
        val extract = program.function("extract")
        val (declaration, match, returned) = program.body("extract").also { assertEquals(3, it.size) }
        val result = extract.declaration("result").symbol
        assertSame(result, (declaration as DeclarationExpression).symbol)
        match as MatchExpression
        assertEquals(UnitType, match.type)
        assertSame(extract.parameter("m"), (match.subject as VariableReference).symbol)
        assertSame(result, ((returned as ReturnExpression).value as VariableReference).symbol)

        val sum = program.types.filterIsInstance<SumDefinition>().single { it.symbol == (match.subject.type as SumType).symbol }
        val (some, none) = match.branches.also { assertEquals(2, it.size) }
        assertSame(sum.variant("Just"), some.variant().variant)
        assertSame(sum.variant("Nothing"), none.variant().variant)
        assertTrue(none.variant().bindings.isEmpty())
        val binding = some.variant().bindings.single()
        assertSame(sum.variant("Just").fields.single(), binding.field)
        assertEquals("value", binding.field.name)
        val x = binding.variable
        assertEquals("x", x.name)
        assertEquals(IntType, x.type)
        assertEquals(VariableKind.PATTERN_BINDING, x.kind)
        assertFalse(x.isReassignable)

        val (first, second) = match.branches.map { it.statements().single() as AssignmentExpression }
        assertSame(result, (first.target as VariableTarget).symbol)
        assertSame(result, (second.target as VariableTarget).symbol)
        assertSame(x, (first.value as VariableReference).symbol)

        // A pattern selects a variant without calling it.
        assertTrue(extract.calls().isEmpty())

        assertEquals(place(source, "Just(x) -> { result = x }"), some.origin)
        assertEquals(place(source, "Just(x)"), some.pattern.origin)
        val token = place(source, "(x)").let { (it as NodeOrigin.Source).span }
        fun inside(p: Position, by: Int) = p.copy(column = p.column + by, offset = p.offset + by)
        val name = NodeOrigin.Source(SourceSpan(USER_FILE, inside(token.start, 1), inside(token.end, -1)))
        assertEquals(name, binding.origin)
        assertEquals(name, x.origin)
        assertEquals(place(source, "Nothing"), none.pattern.origin)
    }

    @Test
    fun bareVariantChecksOnlyTheTag() {
        val source = "$maybe fun f(m: M): Int { when (m) { Just -> { return 1 } Nothing() -> { return 0 } } return 2 }"
        val program = program(source)
        val match = program.body().first() as MatchExpression
        // Every variant is written, so no else is added and both bodies return.
        assertEquals(2, match.branches.size)
        assertEquals(NeverType, match.type)
        val (just, nothing) = match.branches
        assertSame(program.sum("M").variant("Just"), just.variant().variant)
        assertEquals(1, just.variant().variant.fields.size)
        assertTrue(just.variant().bindings.isEmpty())
        assertEquals(place(source, "Just -> { return 1 }"), just.origin)
        assertSame(program.sum("M").variant("Nothing"), nothing.variant().variant)

        val bound = program("$maybe fun f(m: M) { when (m) { Just(a) -> { } else -> { } } }").body().first() as MatchExpression
        assertEquals(listOf("a"), bound.branches.first().variant().bindings.map { it.variable.name })
        assertTrue(bound.branches.last().pattern is ElsePattern)
    }

    @Test
    fun subjectSelectsTheVariantAmongEqualNames() {
        val program = program(
            "type A = Foo(x: Int) | Other type B = First | Foo(y: String, z: Int) " +
                "val Other: Int = 7 fun Foo(x: Int): Int { return x } fun make(): B { return First() } " +
                "fun f(a: A, b: B) { when (a) { Foo(n) -> { Foo(n) } Other -> { } } " +
                "when (b) { make() -> { } Foo(s, n) -> { Foo(n) } make() -> { } First -> { } } }",
        )
        assertEquals(listOf("Foo", "make", "Foo", "make"), program.function("f").calls().map { it.target.name })
        val (first, second) = program.body().filterIsInstance<MatchExpression>()
        assertEquals(listOf("Foo", "Other").map { program.sum("A").variant(it) }, first.branches.map { it.variant().variant })
        val (made, foo, again, last) = second.branches.also { assertEquals(4, it.size) }
        for (branch in listOf(made, again)) {
            assertSame(program.function("make").symbol, ((branch.pattern as ValuePattern).value as CallExpression).target)
        }
        assertSame(program.sum("B").variant("Foo"), foo.variant().variant)
        assertSame(program.sum("B").variant("First"), last.variant().variant)
        // In the body the same name is an ordinary call again.
        for (branch in listOf(first.branches.first(), foo)) {
            val call = (branch.statements().single() as DiscardExpression).value as CallExpression
            assertSame(program.function("Foo").symbol, call.target)
            assertSame(branch.variant().bindings.last().variable, (call.arguments.single() as VariableReference).symbol)
        }
    }

    @Test
    fun templateCallsUseOnlyTheSelectedVariantsBindings() {
        val program = program("""
            type A = Foo(value: Int) | Other
            type B = First | Foo(text: String, number: Int)
            fun Foo<T>(v: T): T { return v }
            fun id<T>(v: T): T { return v }
            fun f(b: B) {
                when (b) {
                    id(b) -> {}
                    Foo(x, y) -> { val s: String = Foo(x) val n: Int = id(y) }
                    First -> {}
                }
            }
        """.trimIndent())
        val (value, variant) = (program.body().first() as MatchExpression).branches
        val call = (value.pattern as ValuePattern).value as CallExpression
        assertSame(program.function("f").parameters.single(), (call.arguments.single() as VariableReference).symbol)
        assertSame(program.sum("B").variant("Foo"), variant.variant().variant)
        assertEquals(2, variant.statements().size)
        variant.statements().zip(variant.variant().bindings).forEach { (statement, binding) ->
            val initializer = (statement as DeclarationExpression).initializer as CallExpression
            assertSame(binding.variable, (initializer.arguments.single() as VariableReference).symbol)
            assertEquals(binding.variable.type, initializer.type)
        }
    }

    @Test
    fun bindingsFollowFieldOrderAndStayInTheirBranch() {
        val result = build(session(
            "type T = P(a: Int, b: String) | Q(c: Int) " +
                "fun f(t: T): Int { when (t) { P(b, _) -> { val c: Int = b + 1 val b: Int = c return b } Q(b) -> { return b } } return 0 }",
        ))
        val match = result.program.body().first() as MatchExpression
        val sum = result.program.sum("T")
        val (p, q) = match.branches
        assertEquals(sum.variant("P").fields, p.variant().bindings.map { it.field })
        assertEquals(listOf("b" to IntType, "_" to StringType), p.variant().bindings.map { it.variable.name to it.variable.type })
        val outer = p.variant().bindings.first().variable
        val (sumOfTwo, declaration, returned) = p.statements()
        declaration as DeclarationExpression
        assertSame(outer, (((sumOfTwo as DeclarationExpression).initializer as BinaryExpression).left as VariableReference).symbol)
        assertSame(declaration.symbol, ((returned as ReturnExpression).value as VariableReference).symbol)
        assertEquals(listOf(DiagnosticCode.VARIABLE_OVERSHADOW), result.warnings.map { it.category })
        val other = q.variant().bindings.single().variable
        assertNotEquals(outer.id, other.id)
        assertSame(other, ((q.statements().single() as ReturnExpression).value as VariableReference).symbol)
    }

    @Test
    fun invalidVariantPatternsAreRejected() {
        fun rejected(code: String, branches: String, rest: String = "") {
            val source = "$maybe val g: Int = 1 fun f(m: M, p: Int) { when (m) { $branches } $rest }"
            val errors = prepareSession(source).swap().getOrElse { error("Accepted $source") }
            assertTrue(errors.single().contains(code), "$source produced $errors")
        }
        for (branches in listOf(
            "Just -> { } Just(x) -> { } Nothing -> { }",
            "Just() -> { } Nothing -> { }",
            "Just(x, y) -> { } Nothing -> { }",
            "Nothing(x) -> { } else -> { }",
            "Just(1) -> { } Nothing -> { }",
            "Just(x) -> { }",
            "Just -> { }",
            "Unknown -> { } else -> { }",
        )) rejected("TYPE_CHECKER_INCOMPATIBLE_TYPES", branches)
        for (name in listOf("g", "p", "m")) rejected("VARIABLE_REDECLARATION", "Just($name) -> { } else -> { }")
        rejected("UNKNOWN_VARIABLE", "Just(x) -> { } Nothing -> { println(intToString(x)) }")
        rejected("UNKNOWN_VARIABLE", "Just(x) -> { } Nothing -> { }", "val y: Int = x")
        val pair = "type T = P(a: Int, b: Int) | Q fun f(t: T) { when (t) { P(x, x) -> { } Q -> { } } }"
        assertTrue(prepareSession(pair).swap().getOrElse { error("Accepted $pair") }.single().contains("VARIABLE_REDECLARATION"))
    }

    @Test
    fun missingVariantFactIsNotGuessedByName() {
        for (pattern in listOf("Just", "Just(x)")) {
            val session = session("$maybe fun f(m: M) { when (m) { $pattern -> { } Nothing -> { } } }")
            val broken = FrontendSession(
                session.root, session.context, session.analysis.copy(resolvedVariants = IdentityHashMap()),
                session.externalProviders, session.explicitCalls,
            )
            assertInstanceOf(FrontendResult.InternalError::class.java, TypedASTBuilder(broken).buildWithVariables())
            build(session)
        }
    }
}
