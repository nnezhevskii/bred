package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.typedast.*

class IfProjectionTest {
    private fun success(source: String): FrontendResult.Success {
        val result = TypedASTBuilder(session(source)).buildWithVariables()
        if (result is FrontendResult.InternalError) error(result.message)
        return result as FrontendResult.Success
    }

    private fun TypedProgram.body(name: String = "f"): List<TypedExpression> {
        val block = functions.single { it.symbol.name == name }.body as BlockExpression
        assertEquals(NeverType, block.type)
        return block.expressions
    }

    private fun MatchBranch.statements() = (body as BlockExpression).expressions

    private fun span(source: String, start: Int, end: Int): SourceSpan {
        fun position(offset: Int): Position {
            val before = source.take(offset)
            return Position(before.count { it == '\n' } + 1, offset - before.lastIndexOf('\n'), offset)
        }
        return SourceSpan(USER_FILE, position(start), position(end))
    }

    private fun span(source: String, text: String): SourceSpan {
        val start = source.indexOf(text)
        assertEquals(start, source.lastIndexOf(text))
        return span(source, start, start + text.length)
    }

    @Test
    fun twoReturningArmsNeedNoFunctionEnd() {
        for ((result, first, second) in listOf(
            Triple("Int", "return 1", "return 2"),
            Triple("Unit", "return", "return Unit"),
        )) {
            val text = "if (c) { $first } else { $second }"
            val source = "fun f(c: Boolean): $result { $text }"
            val function = success(source).program.functions.single()
            val match = (function.body as BlockExpression).expressions.single() as MatchExpression
            assertEquals(NeverType, function.body.type)
            assertEquals(NeverType, match.type)
            assertEquals(NodeOrigin.Source(span(source, text)), match.origin)
            assertSame(function.parameters.single(), (match.subject as VariableReference).symbol)

            val (yes, no) = match.branches
            val pattern = (yes.pattern as ValuePattern).value as BooleanLiteral
            assertTrue(pattern.value)
            assertTrue(no.pattern is ElsePattern)
            // The source has neither patterns nor branches, so the whole if is the place of both.
            val generated = NodeOrigin.Synthetic(span(source, text))
            for (origin in listOf(yes.origin, yes.pattern.origin, pattern.origin, no.origin, no.pattern.origin)) {
                assertEquals(generated, origin)
            }
            for ((branch, exit) in listOf(yes to first, no to second)) {
                assertEquals(NodeOrigin.Source(span(source, "{ $exit }")), branch.body.origin)
                assertEquals(NodeOrigin.Source(span(source, "$exit }").let {
                    span(source, it.start.offset, it.end.offset - 2)
                }), (branch.statements().single() as ReturnExpression).origin)
            }
            if (result == "Int") {
                assertEquals(listOf(1, 2), match.branches.map {
                    ((it.statements().single() as ReturnExpression).value as IntLiteral).value
                })
            }
        }
    }

    @Test
    fun missingElseIsAnEmptyPlaceAfterTheIf() {
        val text = "if (c) {\r\n return 1\r\n }"
        val source = "fun f(c: Boolean): Int {\r\n $text  return 2 }"
        val (match, returned) = success(source).program.body()
        match as MatchExpression
        assertEquals(UnitType, match.type)
        assertEquals(NodeOrigin.Source(span(source, text)), match.origin)
        assertEquals(2, match.branches.size)
        assertEquals(NeverType, match.branches.first().body.type)
        assertEquals(NodeOrigin.Synthetic(span(source, text)), match.branches.first().origin)

        val added = match.branches.last()
        assertTrue(added.pattern is ElsePattern)
        assertTrue(added.body is UnitLiteral)
        val end = source.indexOf(text) + text.length
        val place = NodeOrigin.Synthetic(span(source, end, end))
        assertEquals(listOf(place, place, place), listOf(added.origin, added.pattern.origin, added.body.origin))
        assertEquals(2, ((returned as ReturnExpression).value as IntLiteral).value)
    }

    @Test
    fun oneReturningArmStillNeedsOneFunctionEnd() {
        for (text in listOf("if (c) { return }", "if (c) { return } else { }", "if (c) { } else { return }")) {
            val source = "fun f(c: Boolean) { $text }"
            val (match, exit) = success(source).program.body().also { assertEquals(2, it.size) }
            assertEquals(UnitType, match.type)
            val brace = source.lastIndex
            assertEquals(NodeOrigin.Synthetic(span(source, brace, brace)), (exit as ReturnExpression).origin)
        }
    }

    @Test
    fun bodiesDiscardDifferentTypesAndConditionRunsOnce() {
        val program = success(
            "fun test(): Boolean { return true } fun number(): Int { return 1 } fun text(): String { return \"x\" } " +
                "fun f() { if (test()) { number() } else { text() } }",
        ).program
        val match = program.body().first() as MatchExpression
        assertEquals(UnitType, match.type)
        fun target(call: TypedExpression) = (call as CallExpression).target
        fun symbol(name: String) = program.functions.single { it.symbol.name == name }.symbol
        assertSame(symbol("test"), target(match.subject))
        val values = match.branches.map { (it.statements().single() as DiscardExpression).value }
        assertEquals(listOf(IntType, StringType), values.map { it.type })
        assertSame(symbol("number"), target(values.first()))
        assertSame(symbol("text"), target(values.last()))
    }

    @Test
    fun nestedArmsKeepTheirScopes() {
        val result = success(
            "fun f(c: Boolean, x: Int): Int { " +
                "if (c) { if (c) { val x: Int = 1 return x } else { return x } } else { val x: Int = 2 return x } }",
        )
        assertEquals(List(2) { DiagnosticCode.VARIABLE_OVERSHADOW }, result.warnings.map { it.category })
        val parameter = result.program.functions.single().parameters.last()
        val outer = result.program.body().single() as MatchExpression
        val inner = outer.branches.first().statements().single() as MatchExpression
        assertEquals(listOf(NeverType, NeverType), listOf(outer.type, inner.type))

        fun read(branch: MatchBranch) = ((branch.statements().last() as ReturnExpression).value as VariableReference).symbol
        fun local(branch: MatchBranch) = (branch.statements().first() as DeclarationExpression).symbol
        assertSame(local(inner.branches.first()), read(inner.branches.first()))
        assertSame(parameter, read(inner.branches.last()))
        assertSame(local(outer.branches.last()), read(outer.branches.last()))
        assertNotEquals(local(inner.branches.first()).id, local(outer.branches.last()).id)
    }

    @Test
    fun sourceErrorsInsideIfSurvive() {
        val errors = prepareSession("fun f() { if (1) { } }").swap().getOrElse { error("Accepted an Int condition") }
        assertTrue(errors.single().contains("TYPE_CHECKER_INCOMPATIBLE_TYPES"), "$errors")
        for (arms in listOf("{ g() + 1 }", "{ } else { g() + 1 }")) {
            val source = "fun g(): Int { return 1 } fun f(c: Boolean) { if (c) $arms }"
            val failure = TypedASTBuilder(session(source)).buildWithVariables() as FrontendResult.Failure
            assertEquals(DiagnosticCode.SYNTAX_ERROR, failure.errors.single().category)
        }
    }
}
