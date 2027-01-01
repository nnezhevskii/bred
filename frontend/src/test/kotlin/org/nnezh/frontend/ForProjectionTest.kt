package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.typedast.*

class ForProjectionTest {
    private fun success(source: String): FrontendResult.Success {
        val result = TypedASTBuilder(session(source)).buildWithVariables()
        if (result is FrontendResult.InternalError) error(result.message)
        return result as FrontendResult.Success
    }

    private fun program(source: String) = success(source).program

    private fun TypedProgram.body(name: String = "f") = body(functions.single { it.symbol.name == name })

    private fun body(function: FunctionDefinition): List<TypedExpression> {
        val block = function.body as BlockExpression
        assertEquals(NeverType, block.type)
        return block.expressions
    }

    private class Parts(
        val counter: DeclarationExpression, val limit: DeclarationExpression, val loop: LoopExpression,
        val check: MatchExpression, val body: BlockExpression, val step: AssignmentExpression,
    )

    private fun symbol(expression: TypedExpression) = (expression as VariableReference).symbol

    private fun target(assignment: TypedExpression) = ((assignment as AssignmentExpression).target as VariableTarget).symbol

    /** Checks the shape of C10. There are exactly two declarations, one loop and one step. */
    private fun parts(node: TypedExpression): Parts {
        val (counter, limit, loop) = (node as BlockExpression).expressions.also { assertEquals(3, it.size) }
        counter as DeclarationExpression
        limit as DeclarationExpression
        val (check, body, step) = (loop as LoopExpression).body.expressions.also { assertEquals(3, it.size) }
        check as MatchExpression
        assertTrue(counter.symbol.isReassignable)
        assertFalse(limit.symbol.isReassignable)
        assertEquals(listOf(IntType, IntType), listOf(counter.symbol.type, limit.symbol.type))

        val less = check.subject as BinaryExpression
        assertEquals(BinaryOperation.LESS, less.operation)
        assertSame(counter.symbol, symbol(less.left))
        assertSame(limit.symbol, symbol(less.right))
        val (leave, stay) = check.branches.also { assertEquals(2, it.size) }
        assertFalse(((leave.pattern as ValuePattern).value as BooleanLiteral).value)
        assertTrue((leave.body as BreakExpression).value is UnitLiteral)
        assertTrue(stay.pattern is ElsePattern && stay.body is UnitLiteral)

        assertSame(counter.symbol, target(step))
        val sum = (step as AssignmentExpression).value as BinaryExpression
        assertEquals(BinaryOperation.ADD, sum.operation)
        assertSame(counter.symbol, symbol(sum.left))
        assertEquals(1, (sum.right as IntLiteral).value)
        assertEquals(UnitType, loop.type)
        return Parts(counter, limit, loop, check, body as BlockExpression, step)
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
    fun boundsAreCalledOnceInOrderBeforeTheLoop() {
        val program = program(
            "fun lo(): Int { return 0 } fun hi(): Int { return 3 } fun use(x: Int) { } " +
                "fun f() { for (i in lo() to hi()) { use(i) } }",
        )
        fun function(name: String) = program.functions.single { it.symbol.name == name }.symbol
        val (loop, exit) = program.body().also { assertEquals(2, it.size) }
        assertTrue(exit is ReturnExpression)
        val parts = parts(loop)
        // parts() has checked that the loop itself reads only the two variables.
        assertSame(function("lo"), (parts.counter.initializer as CallExpression).target)
        assertSame(function("hi"), (parts.limit.initializer as CallExpression).target)
        val call = parts.body.expressions.single() as CallExpression
        assertSame(function("use"), call.target)
        assertSame(parts.counter.symbol, symbol(call.arguments.single()))
    }

    @Test
    fun everyGeneratedNodeHasThePlaceOfD03() {
        val body = "{\r\n  g(\"Ы😀\", i)\r\n }"
        val text = "for (i in a(5) to b(7)) $body"
        val source = "fun a(x: Int): Int { return x } fun b(x: Int): Int { return x } fun g(s: String, x: Int) { }\r\n" +
            "fun f() {\r\n g(\"😀\", 1)\r\n $text\r\n}"
        val block = program(source).body()[1] as BlockExpression
        val parts = parts(block)
        fun synthetic(covered: String) = NodeOrigin.Synthetic(span(source, covered))
        fun written(covered: String) = NodeOrigin.Source(span(source, covered))
        fun assertPlaces(expected: NodeOrigin, vararg actual: NodeOrigin) = actual.forEach { assertEquals(expected, it) }

        val whole = synthetic(text)
        val sum = parts.step.value as BinaryExpression
        assertPlaces(whole, block.origin, parts.loop.origin, parts.loop.body.origin)
        assertPlaces(whole, parts.step.origin, parts.step.target.origin, sum.origin, sum.left.origin, sum.right.origin)

        val less = parts.check.subject as BinaryExpression
        val (leave, stay) = parts.check.branches
        val stop = leave.body as BreakExpression
        assertPlaces(
            synthetic("a(5) to b(7)"), parts.check.origin, less.origin, less.left.origin, less.right.origin,
            leave.origin, leave.pattern.origin, (leave.pattern as ValuePattern).value.origin, stop.origin, stop.value.origin,
            stay.origin, stay.pattern.origin, stay.body.origin,
        )

        assertPlaces(synthetic("i in a(5)"), parts.counter.origin)
        assertPlaces(synthetic("b(7)"), parts.limit.origin, parts.limit.symbol.origin)
        assertPlaces(written("a(5)"), parts.counter.initializer.origin)
        assertPlaces(written("b(7)"), parts.limit.initializer.origin)
        assertPlaces(written("7"), (parts.limit.initializer as CallExpression).arguments.single().origin)
        assertPlaces(written(body), parts.body.origin)
        // The counter is a source symbol, and its read in the body is a source occurrence.
        val name = span(source, "i in a(5)").let { it.copy(end = it.start.copy(column = it.start.column + 1, offset = it.start.offset + 1)) }
        assertPlaces(NodeOrigin.Source(name), parts.counter.symbol.origin)
        val read = (parts.body.expressions.single() as CallExpression).arguments.last()
        assertSame(parts.counter.symbol, symbol(read))
        val end = span(source, ", i)").end
        assertPlaces(
            NodeOrigin.Source(SourceSpan(USER_FILE, end.copy(column = end.column - 2, offset = end.offset - 2),
                end.copy(column = end.column - 1, offset = end.offset - 1))),
            read.origin,
        )
    }

    @Test
    fun shadowingInTheBodyDoesNotCaptureTheStep() {
        val result = success("fun f() { for (i in 0 to 10) { i = i + 2 var i: Int = 0 i = i + 3 } }")
        val parts = parts(result.program.body().first())
        val (write, shadow, local) = parts.body.expressions.also { assertEquals(3, it.size) }
        val inner = (shadow as DeclarationExpression).symbol
        assertNotEquals(parts.counter.symbol.id, inner.id)
        assertSame(parts.counter.symbol, target(write))
        assertSame(inner, target(local))
        assertEquals(listOf(inner.origin), result.warnings.map { it.origin })
    }

    @Test
    fun stepStaysAfterAReturningBody() {
        val parts = parts(program("fun f(): Int { for (i in 0 to 2) { return i } return 5 }").body().first())
        assertEquals(NeverType, parts.body.type)
        assertSame(parts.counter.symbol, symbol((parts.body.expressions.single() as ReturnExpression).value))
        assertEquals(NeverType, parts.loop.body.type)
        assertSame(parts.step, parts.loop.body.expressions.last())
    }

    @Test
    fun separateAndNestedLoopsHaveTheirOwnSymbols() {
        val source = "fun f(n: Int) { for (i in 0 to n) { for (i in 2 to 7) { } } for (i in 1 to n) { } }"
        val result = success(source)
        val (first, second) = result.program.body()
        val outer = parts(first)
        val inner = parts(outer.body.expressions.single())
        val last = parts(second)
        val all = listOf(outer, inner, last).flatMap { listOf(it.counter.symbol, it.limit.symbol) }
        assertEquals(6, all.map { it.id }.toSet().size)
        // The saved bound also hides the outer one, but its name is not in the source (D01).
        val warning = result.warnings.single()
        assertEquals(DiagnosticCode.VARIABLE_OVERSHADOW, warning.category)
        assertEquals("Semantic warning VARIABLE_OVERSHADOW: variable overshadow in initializer for 'i: Int'.", warning.message)
        assertEquals(inner.counter.symbol.origin, warning.origin)
        assertEquals(NodeOrigin.Synthetic(span(source, "7")), inner.limit.symbol.origin)
    }

    @Test
    fun specializationsDoNotShareTheCounter() {
        val program = program(
            "fun g<T>(x: T): T { for (i in 0 to 2) { val y: T = x } return x } " +
                "fun f() { val a: Int = g<Int>(1) val b: Double = g<Double>(2.0) }",
        )
        val (first, second) = program.functions.filter { it.symbol.name != "f" }.also { assertEquals(2, it.size) }
            .map { parts(body(it).first()) }
        assertNotEquals(first.counter.symbol.id, second.counter.symbol.id)
        assertNotEquals(first.limit.symbol.id, second.limit.symbol.id)
        assertEquals(first.counter.symbol.origin, second.counter.symbol.origin)
        assertEquals(first.step.origin, second.step.origin)
    }

    @Test
    fun sourceErrorsInsideForSurvive() {
        for ((code, source) in listOf(
            "TYPE_CHECKER_INCOMPATIBLE_TYPES" to "fun f() { for (i in 0L to 2) { } }",
            "TYPE_CHECKER_INCOMPATIBLE_TYPES" to "fun f() { for (i in 0 to 2L) { } }",
            "UNKNOWN_VARIABLE" to "fun f() { for (i in 0 to 2) { } val x: Int = i }",
            "BLOCK_CONTAINS_CODE_AFTER_RETURN" to "fun f() { for (i in 0 to 2) { if (true) { return } else { return } i = 1 } }",
        )) {
            val errors = prepareSession(source).swap().getOrElse { error("Accepted $source") }
            assertTrue(errors.single().contains(code), "$source produced $errors")
        }
        val source = "fun g(): Int { return 1 } fun f() { for (i in 0 to 2) { g() + 1 } }"
        val failure = TypedASTBuilder(session(source)).buildWithVariables() as FrontendResult.Failure
        assertEquals(DiagnosticCode.SYNTAX_ERROR, failure.errors.single().category)
    }
}
