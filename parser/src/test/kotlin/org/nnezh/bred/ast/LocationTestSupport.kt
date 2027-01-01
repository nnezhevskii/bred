package org.nnezh.bred.ast

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.assertEquals
import org.nnezh.lexer.Lexer
import org.nnezh.lexer.SourceRange

/** A parsed source whose ranges are checked by a hand-counted start offset and the exact covered text. */
internal class LocatedSource(val text: String, file: String? = null) {
    val root: ProgramRoot = run {
        val tokens = Lexer(text).tokenize().getOrElse { error("lexer: $it") }
        AbstractSyntaxTreeBuilder().build(tokens, file).getOrElse { error("parser: $it") } as ProgramRoot
    }

    fun assertAt(start: Int, covered: String, range: SourceRange?) =
        assertEquals(start to covered, range?.let { it.start.offset to text.substring(it.start.offset, it.end.offset) })

    fun assertNode(start: Int, covered: String, node: ASTNode) = assertAt(start, covered, node.location?.range)

    /** Checks the whole construct and the name inside it. */
    fun assertNamed(start: Int, covered: String, nameStart: Int, name: String, node: ASTNode) {
        assertNode(start, covered, node)
        assertAt(nameStart, name, node.location?.nameRange)
    }

    /** Checks every node the parser adds for a `for` against the table of D03. */
    fun assertForPlaces(
        loop: ForStatementAstNode,
        start: Int, whole: String,
        nameStart: Int, name: String, counter: String,
        conditionStart: Int, condition: String,
        highStart: Int, high: String,
    ) {
        assertNamed(start, whole, nameStart, name, loop)
        assertEquals(false, loop.location!!.synthetic)
        fun assertSynthetic(at: Int, covered: String, node: ASTNode, nameRange: SourceRange? = null) {
            assertNode(at, covered, node)
            assertEquals(true, node.location!!.synthetic, "$node")
            assertEquals(nameRange, node.location!!.nameRange, "$node")
        }

        val (counterInit, limitInit, cycle) = loop.desugaredContent.statements
        assertSynthetic(start, whole, loop.desugaredContent)
        assertSynthetic(nameStart, counter, counterInit, loop.location!!.nameRange)
        assertSynthetic(highStart, high, limitInit)
        cycle as WhileStatementAstNode
        assertSynthetic(start, whole, cycle)
        assertSynthetic(start, whole, cycle.bodyBlock)
        val check = cycle.condition as BinaryExpressionASTNode
        listOf(check, check.left, check.right).forEach { assertSynthetic(conditionStart, condition, it) }
        val step = cycle.bodyBlock.statements[1] as AssignmentStatementAstNode
        assertEquals(AssignmentOrigin.FOR_INCREMENT, step.origin)
        val sum = step.rValue as BinaryExpressionASTNode
        listOf(step, step.lValue, sum, sum.left, sum.right).forEach { assertSynthetic(start, whole, it) }

        val sources = listOf(counterInit, limitInit).map { (it as ScalarVariableInitializationASTNode).expression } + cycle.bodyBlock.statements[0]
        assertEquals(listOf(false, false, false), sources.map { it.location!!.synthetic })
    }
}
