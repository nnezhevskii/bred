package org.nnezh.bred.ast

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.nnezh.lexer.Lexer

class ParserRegressionTest {
    @Test
    fun `for increment origin survives AST cloning while source assignment remains source`() {
        val root = parse("fun f() { for (i in 0 to 2) { var n: Int = 0 n = 1 } }")
            .getOrElse { error(it.toString()) } as ProgramRoot
        for (tree in listOf(root, root.deepClone())) {
            val loop = tree.functions.single().body.statements.first() as ForStatementAstNode
            val body = (loop.desugaredContent.statements.last() as WhileStatementAstNode).bodyBlock
            assertEquals(AssignmentOrigin.FOR_INCREMENT, (body.statements.last() as AssignmentStatementAstNode).origin)
            val sourceBody = body.statements.first() as BlockAstNode
            assertEquals(AssignmentOrigin.SOURCE, (sourceBody.statements.last() as AssignmentStatementAstNode).origin)
        }
    }

    private fun parse(source: String) = AbstractSyntaxTreeBuilder().build(
        Lexer(source).tokenize().getOrElse { error("Unexpected lexer error: $it") },
    )

    @Test
    fun `signed Int boundary is preserved before narrowing`() {
        val root = parse("fun minimum(): Int { return -2147483648 }")
            .getOrElse { error(it.toString()) } as ProgramRoot
        val returned = root.functions.single().body.statements.single() as ReturnFunctionStatementAstNode
        assertEquals(IntLiteralExpressionASTNode(Int.MIN_VALUE), returned.expression)
    }

    @ParameterizedTest
    @ValueSource(strings = ["2147483648", "4294967296", "-2147483649", "1 - 2147483648"])
    fun `out of range Int expression is rejected without wrapping`(expression: String) {
        val result = parse("fun f(): Int { return $expression }")
        assertTrue(result.isLeft(), result.toString())
        result.onLeft { assertTrue(it.toString().contains("out of range"), it.toString()) }
    }

    @Test
    fun `Long suffix preserves wider literal`() {
        val root = parse("fun wide(): Long { return 2147483648L }").getOrElse { error(it.toString()) } as ProgramRoot
        val returned = root.functions.single().body.statements.single() as ReturnFunctionStatementAstNode
        assertEquals(LongLiteralExpressionASTNode(2147483648L), returned.expression)
    }

    @ParameterizedTest
    @ValueSource(strings = ["2147483648", "4294967296"])
    fun `oversized array is rejected before narrowing`(size: String) {
        val result = parse("fun f() { val values: Int[$size] }")
        assertTrue(result.isLeft(), result.toString())
    }

    @ParameterizedTest
    @ValueSource(strings = ["type P(x: Int y: Long)", "type P(x: Int", "type P(x: Int,)"])
    fun `product fields require delimiters`(source: String) {
        assertTrue(parse(source).isLeft())
    }

    @Test
    fun `product fields separated by commas remain valid`() {
        val root = parse("type P(x: Int, y: Long)").getOrElse { error(it.toString()) } as ProgramRoot
        assertEquals(listOf("x", "y"), (root.types.single() as DeclareProductTypeASTNode).fields.keys.toList())
    }
}
