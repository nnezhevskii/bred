package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.typedast.*

class WhileProjectionTest {
    private fun program(source: String): TypedProgram {
        val result = TypedASTBuilder(session(source)).buildWithVariables()
        if (result is FrontendResult.InternalError) error(result.message)
        return (result as FrontendResult.Success).program
    }

    private fun TypedProgram.function(name: String = "f") = functions.single { it.symbol.name == name }

    private fun TypedProgram.body(name: String = "f"): List<TypedExpression> {
        val block = function(name).body as BlockExpression
        assertEquals(NeverType, block.type)
        return block.expressions
    }

    /** Checks the shape of C10 and returns the check and the source body. */
    private fun parts(loop: TypedExpression): Pair<MatchExpression, BlockExpression> {
        val (check, body) = (loop as LoopExpression).body.expressions.also { assertEquals(2, it.size) }
        check as MatchExpression
        assertEquals(UnitType, check.type)
        val (leave, stay) = check.branches.also { assertEquals(2, it.size) }
        assertFalse(((leave.pattern as ValuePattern).value as BooleanLiteral).value)
        assertTrue((leave.body as BreakExpression).value is UnitLiteral)
        assertTrue(stay.pattern is ElsePattern)
        assertTrue(stay.body is UnitLiteral)
        return check to body as BlockExpression
    }

    private fun span(source: String, text: String): SourceSpan {
        val start = source.indexOf(text)
        assertEquals(start, source.lastIndexOf(text))
        fun position(offset: Int): Position {
            val before = source.take(offset)
            return Position(before.count { it == '\n' } + 1, offset - before.lastIndexOf('\n'), offset)
        }
        return SourceSpan(USER_FILE, position(start), position(start + text.length))
    }

    @Test
    fun checkRunsBeforeTheBodyOnEveryIteration() {
        val program = program(
            "fun test(): Boolean { return false } fun number(): Int { return 1 } " +
                "fun f() { while (test()) { number() } }",
        )
        val (loop, exit) = program.body().also { assertEquals(2, it.size) }
        assertEquals(UnitType, loop.type)
        assertTrue((exit as ReturnExpression).value is UnitLiteral)
        // The call is inside the loop, so each iteration repeats it, and it precedes the body.
        val (check, body) = parts(loop)
        assertSame(program.function("test").symbol, (check.subject as CallExpression).target)
        val value = (body.expressions.single() as DiscardExpression).value
        assertSame(program.function("number").symbol, (value as CallExpression).target)
    }

    @Test
    fun generatedNodesPointToTheConditionOrTheWholeLoop() {
        val condition = "c == true"
        val body = "{\r\n  return\r\n }"
        val text = "while (($condition)) $body"
        val source = "fun f(c: Boolean) {\r\n $text  }"
        val loop = program(source).body().first() as LoopExpression
        val (check, written) = parts(loop)
        val whole = NodeOrigin.Synthetic(span(source, text))
        assertEquals(listOf(whole, whole), listOf(loop.origin, loop.body.origin))

        val (leave, stay) = check.branches
        val stop = leave.body as BreakExpression
        for (origin in listOf(
            check.origin, leave.origin, leave.pattern.origin, (leave.pattern as ValuePattern).value.origin,
            stop.origin, stop.value.origin, stay.origin, stay.pattern.origin, stay.body.origin,
        )) assertEquals(NodeOrigin.Synthetic(span(source, condition)), origin)
        assertEquals(NodeOrigin.Source(span(source, condition)), check.subject.origin)
        assertEquals(NodeOrigin.Source(span(source, body)), written.origin)
        assertEquals(NodeOrigin.Source(span(source, "return")), written.expressions.single().origin)
    }

    @Test
    fun constantConditionStillHasAnExit() {
        for (body in listOf("", "return")) {
            val (loop, exit) = program("fun f() { while (true) { $body } }").body().also { assertEquals(2, it.size) }
            assertEquals(UnitType, loop.type)
            assertTrue((parts(loop).first.subject as BooleanLiteral).value)
            assertTrue(exit is ReturnExpression)
            // Without the generated check nothing leaves the loop.
            val origin = loop.origin
            assertEquals(NeverType, LoopExpression(BlockExpression(emptyList(), origin), origin).type)
        }
    }

    @Test
    fun innerExitBelongsToTheInnerLoop() {
        val program = program("fun f(a: Boolean, b: Boolean): Int { while (a) { while (b) { return 1 } } return 2 }")
        val (a, b) = program.function().parameters
        val (outer, returned) = program.body().also { assertEquals(2, it.size) }
        val (outerCheck, outerBody) = parts(outer)
        val inner = outerBody.expressions.single()
        val (innerCheck, innerBody) = parts(inner)
        assertSame(a, (outerCheck.subject as VariableReference).symbol)
        assertSame(b, (innerCheck.subject as VariableReference).symbol)
        assertNotSame(outerCheck.branches.first().body, innerCheck.branches.first().body)
        assertEquals(listOf(UnitType, UnitType), listOf(outer.type, inner.type))
        // The exit of the inner loop does not leave a loop around it.
        assertEquals(NeverType, LoopExpression(outerBody, outer.origin).type)
        assertEquals(NeverType, innerBody.type)
        assertEquals(1, ((innerBody.expressions.single() as ReturnExpression).value as IntLiteral).value)
        assertEquals(2, ((returned as ReturnExpression).value as IntLiteral).value)
    }

    @Test
    fun bodyKeepsItsScopeAndWritesTheOuterVariable() {
        val program = program(
            "fun f(n: Int) { var i: Int = 0 while (i < n) { i = i + 1 var i: Int = 5 i = 6 } while (i < n) { } }",
        )
        val (declaration, first, second) = program.body()
        val outer = (declaration as DeclarationExpression).symbol
        val (check, body) = parts(first)
        fun counter(match: MatchExpression) = ((match.subject as BinaryExpression).left as VariableReference).symbol
        val (step, shadow, write) = body.expressions
        val inner = (shadow as DeclarationExpression).symbol
        assertNotEquals(outer.id, inner.id)
        assertSame(outer, counter(check))
        assertSame(outer, ((step as AssignmentExpression).target as VariableTarget).symbol)
        assertSame(inner, ((write as AssignmentExpression).target as VariableTarget).symbol)
        assertSame(outer, counter(parts(second).first))
    }

    @Test
    fun sourceErrorsInsideWhileSurvive() {
        for ((code, source) in listOf(
            "TYPE_CHECKER_INCOMPATIBLE_TYPES" to "fun f() { while (1) { } }",
            "UNKNOWN_VARIABLE" to "fun f() { while (true) { val x: Int = 1 } val y: Int = x }",
            "EXPLICIT_RETURN_IS_EXPECTED" to "fun f(): Int { while (true) { return 1 } }",
        )) {
            val errors = prepareSession(source).swap().getOrElse { error("Accepted $source") }
            assertTrue(errors.single().contains(code), "$source produced $errors")
        }
        val source = "fun g(): Int { return 1 } fun f() { while (true) { g() + 1 } }"
        val failure = TypedASTBuilder(session(source)).buildWithVariables() as FrontendResult.Failure
        assertEquals(DiagnosticCode.SYNTAX_ERROR, failure.errors.single().category)
    }
}
