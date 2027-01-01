package org.nnezh.bred.ast

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.nnezh.bred.common.TypeRef
import org.nnezh.lexer.Position
import org.nnezh.lexer.SourcePoint
import org.nnezh.lexer.SourceRange
import org.nnezh.lexer.Token

class ControlLocationTest {
    private fun LocatedSource.body() = root.functions.single().body

    @Test
    fun twoForLoopsKeepTheirOriginalHeaders() {
        val source = LocatedSource("fun f(n: Int) { for (i in 0 to n) { } for (i in (1) to (n) ) { g(i) } }")
        val (first, second) = source.body().statements.filterIsInstance<ForStatementAstNode>()

        source.assertNamed(16, "for (i in 0 to n) { }", 21, "i", first)
        source.assertAt(21, "i in 0", first.location!!.forHeader!!.counter)
        source.assertAt(26, "0 to n", first.location!!.forHeader!!.condition)
        source.assertNode(26, "0", first.bound(0))
        source.assertNode(31, "n", first.bound(1))
        source.assertNode(34, "{ }", first.sourceBody())

        source.assertNamed(38, "for (i in (1) to (n) ) { g(i) }", 43, "i", second)
        source.assertAt(43, "i in (1)", second.location!!.forHeader!!.counter)
        source.assertAt(48, "(1) to (n)", second.location!!.forHeader!!.condition)
        source.assertNode(49, "1", second.bound(0))
        source.assertNode(56, "n", second.bound(1))
        source.assertNode(61, "{ g(i) }", second.sourceBody())
    }

    @Test
    fun forDesugaringAndItsInstructionPositionsStay() {
        val source = LocatedSource("fun f(n: Int) { for (i in 0 to n) { } for (i in (1) to (n) ) { g(i) } }")
        val loops = source.body().statements.filterIsInstance<ForStatementAstNode>()
        // Column of `to`, which the old generator reports for the step.
        assertEquals(desugared(0, Position(1, 22), Position(1, 32), Position(1, 29), emptyList()), loops[0].desugaredContent)
        val call = FunctionCallExpressionASTNode("g", listOf(VariableExpressionASTNode(Token.Identifier("i", Position(1, 66)))))
        assertEquals(
            desugared(1, Position(1, 44), Position(1, 57), Position(1, 53), listOf(CallFunctionStatementAstNode(call))),
            loops[1].desugaredContent,
        )
    }

    @Test
    fun generatedNodesOfForHaveSyntheticPlaces() {
        val source = LocatedSource("fun f(n: Int) { for (i in (1) to (n) ) { g(i) } }")
        val loop = source.body().statements.filterIsInstance<ForStatementAstNode>().single()
        source.assertForPlaces(loop, 16, "for (i in (1) to (n) ) { g(i) }", 21, "i", "i in (1)", 26, "(1) to (n)", 34, "n")
    }

    @Test
    fun nestedBranchesOfIf() {
        val source = LocatedSource("fun f() { if (a) { if ((b)) { x() } } else { y() } while ((c)) { } }")
        val (outer, loop) = source.body().statements
        outer as IfStatementAstNode
        source.assertNode(10, "if (a) { if ((b)) { x() } } else { y() }", outer)
        source.assertNode(14, "a", outer.condition)
        source.assertNode(17, "{ if ((b)) { x() } }", outer.thenBlock)
        source.assertNode(43, "{ y() }", outer.elseBlock!!)

        val inner = outer.thenBlock.statements.single() as IfStatementAstNode
        source.assertNode(19, "if ((b)) { x() }", inner)
        source.assertNode(24, "b", inner.condition)
        source.assertNode(28, "{ x() }", inner.thenBlock)
        assertNull(inner.elseBlock)

        loop as WhileStatementAstNode
        source.assertNode(51, "while ((c)) { }", loop)
        source.assertNode(59, "c", loop.condition)
        source.assertNode(63, "{ }", loop.bodyBlock)
    }

    @Test
    fun whenBranchesAndBindings() {
        val source = LocatedSource("fun f() { when (m) { Ok(v, code) -> { g(v) } Nope -> { } else -> { when (1) { 1 -> { } } } } }")
        val statement = source.body().statements.first() as WhenStatementAstNode
        val covered = "when (m) { Ok(v, code) -> { g(v) } Nope -> { } else -> { when (1) { 1 -> { } } } }"
        source.assertNode(10, covered, statement)
        source.assertNode(10, covered, statement.expression)
        source.assertNode(16, "m", statement.expression.subject)

        val (ok, nope, otherwise) = statement.expression.branches
        source.assertNode(21, "Ok(v, code) -> { g(v) }", ok)
        source.assertNamed(21, "Ok(v, code)", 21, "Ok", ok.condition!!)
        val (v, code) = (ok.condition as FunctionCallExpressionASTNode).arguments
        source.assertNode(24, "v", v)
        source.assertNode(27, "code", code)
        source.assertNode(36, "{ g(v) }", ok.bodyBlock)
        source.assertNode(45, "Nope -> { }", nope)
        source.assertNode(45, "Nope", nope.condition!!)

        source.assertNode(57, "else -> { when (1) { 1 -> { } } }", otherwise)
        assertNull(otherwise.condition)
        val nested = (otherwise.bodyBlock.statements.single() as WhenStatementAstNode).expression
        source.assertNode(67, "when (1) { 1 -> { } }", nested)
        source.assertNode(78, "1 -> { }", nested.branches.single())
    }

    @Test
    fun explicitReturns() {
        val source = LocatedSource("fun f(): Int { if (a) { return } if (b) { return Unit } if (c) { return (Unit) } return (1) }")
        val statements = source.body().statements
        val (empty, unit, parenthesized) = statements.filterIsInstance<IfStatementAstNode>()
            .map { it.thenBlock.statements.single() as ReturnFunctionStatementAstNode }

        source.assertNode(24, "return", empty)
        source.assertAt(30, "", empty.location!!.unitValue)
        source.assertNode(42, "return Unit", unit)
        source.assertAt(49, "Unit", unit.location!!.unitValue)
        assertEquals(empty, unit)
        assertNotEquals(empty.location, unit.location)

        // Here Unit is an ordinary expression with its own node.
        source.assertNode(65, "return (Unit)", parenthesized)
        source.assertNode(73, "Unit", parenthesized.expression!!)
        assertNull(parenthesized.location!!.unitValue)

        val last = statements.last() as ReturnFunctionStatementAstNode
        source.assertNode(81, "return (1)", last)
        source.assertNode(89, "1", last.expression!!)
    }

    @Test
    fun implicitReturnHasNoPlaceButTheBodyBraceIsKnown() {
        val source = LocatedSource("fun f() {\r\n\tg()\r\n}")
        val body = source.body()
        val end = body.statements.last() as ReturnFunctionStatementAstNode
        assertFalse(end.explicit)
        assertNull(end.location)
        source.assertNode(8, "{\r\n\tg()\r\n}", body)
        assertEquals(SourceRange(SourcePoint(1, 9, 8), SourcePoint(3, 2, 18)), body.location!!.range)
    }

    private fun ForStatementAstNode.bound(index: Int) =
        (desugaredContent.statements[index] as ScalarVariableInitializationASTNode).expression

    private fun ForStatementAstNode.sourceBody() =
        (desugaredContent.statements[2] as WhileStatementAstNode).bodyBlock.statements[0]

    /** The expansion written out by hand, without any locations. */
    private fun desugared(low: Int, counterAt: Position, limitAt: Position, toAt: Position, body: List<StatementAstNode>): BlockAstNode {
        val counter = VariableExpressionASTNode(Token.Identifier("i", counterAt))
        val limit = "\$_right_borderi"
        val step = BinaryExpressionASTNode(counter, LocatedBinaryOperator(BinaryOperator.Plus, toAt), IntLiteralExpressionASTNode(1))
        val high = VariableExpressionASTNode(Token.Identifier("n", limitAt))
        return BlockAstNode(
            listOf(
                ScalarVariableInitializationASTNode("i", TypeRef("Int"), IntLiteralExpressionASTNode(low), isMutable = true),
                ScalarVariableInitializationASTNode(limit, TypeRef("Int"), high, isMutable = false),
                WhileStatementAstNode(
                    BinaryExpressionASTNode(
                        counter, LocatedBinaryOperator(BinaryOperator.Lt, toAt), VariableExpressionASTNode(Token.Identifier(limit, toAt)),
                    ),
                    BlockAstNode(listOf(BlockAstNode(body), AssignmentStatementAstNode(counter, step, AssignmentOrigin.FOR_INCREMENT))),
                ),
            ),
        )
    }
}
