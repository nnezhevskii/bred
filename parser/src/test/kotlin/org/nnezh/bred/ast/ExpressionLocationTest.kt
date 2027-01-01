package org.nnezh.bred.ast

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.nnezh.lexer.Lexer
import org.nnezh.lexer.Position
import org.nnezh.lexer.SourcePoint
import org.nnezh.lexer.SourceRange
import org.nnezh.lexer.Token

/** Expected offsets are counted by hand. A range is written as `start..end`, the end is exclusive. */
class ExpressionLocationTest {
    private val prefix = "val v: Int = "

    /** Parses [source] as the initializer of a global. Offsets in the tests are relative to [source]. */
    private fun expression(source: String): ExpressionASTNode = program(prefix + source).globalVariables.single().expression!!

    private fun program(source: String): ProgramRoot {
        val tokens = Lexer(source).tokenize().getOrElse { error("lexer: $it") }
        return AbstractSyntaxTreeBuilder().build(tokens).getOrElse { error("parser: $it") } as ProgramRoot
    }

    private fun SourceRange?.offsets() = this?.let { "${start.offset - prefix.length}..${end.offset - prefix.length}" }
    private fun ASTNode.range() = location?.range.offsets()
    private fun ASTNode.name() = location?.nameRange.offsets()

    @TestFactory
    fun literalsAndNames(): List<DynamicTest> = listOf(
        "42" to "0..2",
        "42L" to "0..3",
        "1.5" to "0..3",
        "true" to "0..4",
        "false" to "0..5",
        "\"a\\n\"" to "0..5",
        "\"😀\"" to "0..4",
        "foo" to "0..3",
        " ( foo ) " to "3..6",
    ).map { (source, expected) -> dynamicTest(source) { assertEquals(expected, expression(source).range()) } }

    @TestFactory
    fun everyBinaryLevelCoversBothOperands(): List<DynamicTest> = BinaryOperator.entries.map { operator ->
        dynamicTest(operator.lexeme) {
            val width = operator.lexeme.length
            // a OP b OP c: the left pair is the operand of the outer node.
            val outer = expression("a ${operator.lexeme} b ${operator.lexeme} c") as BinaryExpressionASTNode
            val inner = outer.left as BinaryExpressionASTNode
            assertEquals("0..${7 + 2 * width}", outer.range())
            assertEquals("${5 + width}..${5 + 2 * width}", outer.operator.range.offsets())
            assertEquals("0..${4 + width}", inner.range())
            assertEquals("2..${2 + width}", inner.operator.range.offsets())
            assertEquals("0..1", inner.left.range())
            assertEquals("${3 + width}..${4 + width}", inner.right.range())
            assertEquals("${6 + 2 * width}..${7 + 2 * width}", outer.right.range())
        }
    }

    @Test
    fun unaryNodeAndItsOperandDiffer() {
        val negation = expression("-42") as UnaryExpressionASTNode
        assertEquals("0..3", negation.range())
        assertEquals("0..1", negation.operator.range.offsets())
        assertEquals(IntLiteralExpressionASTNode(42), negation.operand)
        assertEquals("1..3", negation.operand.range())

        val outer = expression("!!ok") as UnaryExpressionASTNode
        assertEquals("0..4", outer.range())
        assertEquals("1..4", outer.operand.range())
        assertEquals("2..4", (outer.operand as UnaryExpressionASTNode).operand.range())
    }

    @Test
    fun minimalIntStartsAtTheMinus() {
        val cases = listOf("-2147483648" to "0..11", "- 2147483648" to "0..12", "(-2147483648)" to "1..12")
        for ((source, expected) in cases) {
            val node = expression(source)
            assertEquals(IntLiteralExpressionASTNode(Int.MIN_VALUE), node)
            assertEquals(expected, node.range(), source)
        }

        val neighbour = expression("-2147483647") as UnaryExpressionASTNode
        assertEquals("0..11", neighbour.range())
        assertEquals("1..11", neighbour.operand.range())
    }

    @Test
    fun parenthesesBelongToTheEnclosingConstruct() {
        val product = expression("(1 + 2) * (3)") as BinaryExpressionASTNode
        assertEquals("0..13", product.range())
        assertEquals("1..6", product.left.range())
        assertEquals("11..12", product.right.range())

        val negation = expression("-(a)") as UnaryExpressionASTNode
        assertEquals("0..4", negation.range())
        assertEquals("2..3", negation.operand.range())

        val call = expression("f((a), b )") as FunctionCallExpressionASTNode
        assertEquals("0..10", call.range())
        assertEquals(listOf("3..4", "7..8"), call.arguments.map { it.range() })
    }

    @Test
    fun equalCallsHaveTheirOwnRanges() {
        val sum = expression("f(1) + f(1)") as BinaryExpressionASTNode
        val first = sum.left as FunctionCallExpressionASTNode
        val second = sum.right as FunctionCallExpressionASTNode

        assertEquals(first, second)
        assertNotEquals(first.location, second.location)
        assertEquals("0..4", first.range())
        assertEquals("7..11", second.range())
        assertEquals("0..1", first.name())
        assertEquals("7..8", second.name())
        assertEquals("2..3", first.arguments.single().range())
        assertEquals("9..10", second.arguments.single().range())
    }

    @Test
    fun nestedAndGenericCalls() {
        val outer = expression("f( g(x), id<Int>(2) , h() )") as FunctionCallExpressionASTNode
        assertEquals("0..27", outer.range())
        assertEquals(listOf("3..7", "9..19", "22..25"), outer.arguments.map { it.range() })
        assertEquals(listOf("3..4", "9..11", "22..23"), outer.arguments.map { it.name() })
        assertEquals("5..6", (outer.arguments[0] as FunctionCallExpressionASTNode).arguments.single().range())
        assertEquals("17..18", (outer.arguments[1] as FunctionCallExpressionASTNode).arguments.single().range())
    }

    @Test
    fun referencesExposeEveryName() {
        val element = expression("xs[ i + 1 ]") as ArrayElementAccessASTNode
        assertEquals("0..11", element.range())
        assertEquals("0..2", element.name())
        assertEquals("4..9", element.index.range())

        val root = expression("p.left.x") as FieldAccessChainExpressionASTNode
        val left = root.next!!
        val x = left.next!!
        assertEquals("0..8", root.range())
        assertEquals(listOf("0..1", "2..6", "7..8"), listOf(root.name(), left.name(), x.name()))
        assertEquals(listOf("2..8", "7..8"), listOf(left.range(), x.range()))
    }

    @Test
    fun lineAndColumnFollowTheOriginalText() {
        val body = program("fun f(): Int {\r\n\treturn g(\r\n\t\t1)\r\n}").functions.single().body
        val call = (body.statements.single() as ReturnFunctionStatementAstNode).expression as FunctionCallExpressionASTNode

        assertEquals(SourceRange(SourcePoint(2, 9, 24), SourcePoint(3, 5, 32)), call.location!!.range)
        assertEquals(SourceRange(SourcePoint(3, 3, 30), SourcePoint(3, 4, 31)), call.arguments.single().location!!.range)
    }

    @Test
    fun expressionsInStatementsAreLocated() {
        val source = prefix + "0 fun f(): Int { g(a) x = b return c }"
        val (call, assignment, result) = program(source).functions.single().body.statements
        assertEquals("17..21", (call as CallFunctionStatementAstNode).expression.range())
        assertEquals("22..23", (assignment as AssignmentStatementAstNode).lValue.range())
        assertEquals("26..27", assignment.rValue.range())
        assertEquals("35..36", (result as ReturnFunctionStatementAstNode).expression!!.range())
    }

    @Test
    fun locationIsNotPartOfTheTree() {
        val parsed = expression("a + 1")
        val built = BinaryExpressionASTNode(
            VariableExpressionASTNode(Token.Identifier("a", Position(1, 14))),
            LocatedBinaryOperator(BinaryOperator.Plus, Position(1, 16)),
            IntLiteralExpressionASTNode(1),
        )
        assertEquals(built, parsed)
        assertEquals(built.hashCode(), parsed.hashCode())
        assertEquals(built.toString(), parsed.toString())
        assertNull(built.location)
    }

    @Test
    fun handBuiltTokensParseWithoutLocations() {
        val at = Position(1, 1)
        val tokens = listOf(
            Token.Keyword.Val(at), Token.Identifier("v", at), Token.Punctuation.Colon(at), Token.Identifier("Int", at),
            Token.Operator.Assign(at), Token.Operator.Minus(at), Token.Identifier("a", at), Token.Eof(at),
        )
        val root = AbstractSyntaxTreeBuilder().build(tokens).getOrElse { error("parser: $it") } as ProgramRoot
        val negation = root.globalVariables.single().expression as UnaryExpressionASTNode
        assertTrue(listOf(negation.location, negation.operand.location, negation.operator.range).all { it == null })
    }
}
