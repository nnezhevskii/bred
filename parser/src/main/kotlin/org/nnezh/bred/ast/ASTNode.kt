package org.nnezh.bred.ast

import org.nnezh.bred.common.TypeSign
import org.nnezh.lexer.Token

sealed interface ASTNode {
    /** Null when the parser did not record a place for this node. */
    val location: NodeLocation?
        get() = null
}

object EmptyNode : ASTNode

sealed interface ExpressionASTNode : ASTNode

sealed interface LiteralExpressionASTNode : ExpressionASTNode
data class IntLiteralExpressionASTNode(val value: Int) : LocatedASTNode(), LiteralExpressionASTNode
data class LongLiteralExpressionASTNode(val value: Long) : LocatedASTNode(), LiteralExpressionASTNode
data class DoubleLiteralExpressionASTNode(val value: Double) : LocatedASTNode(), LiteralExpressionASTNode
data class BooleanLiteralExpressionASTNode(val value: Boolean) : LocatedASTNode(), LiteralExpressionASTNode
data class StringLiteralExpressionASTNode(val value: String) : LocatedASTNode(), LiteralExpressionASTNode
data class ArrayInitializationExpressionASTNode(val args: List<ExpressionASTNode>) : LocatedASTNode(), ExpressionASTNode
data class VariableExpressionASTNode(val token: Token) : LocatedASTNode(), ExpressionASTNode, LeftValue
data class ArrayElementAccessASTNode(val name: String, val index: ExpressionASTNode) : LocatedASTNode(), ExpressionASTNode, LeftValue
data class FunctionCallExpressionASTNode(
    val name: String,
    val arguments: List<ExpressionASTNode>,
    val typeArguments: List<TypeSign> = emptyList()
) : LocatedASTNode(), ExpressionASTNode
data class FieldAccessChainExpressionASTNode(val root: String, val next: FieldAccessChainExpressionASTNode? = null) : LocatedASTNode(), ExpressionASTNode, LeftValue
data class WhenExpressionASTNode(
    val subject: ExpressionASTNode,
    val branches: List<WhenBranchAstNode>,
) : LocatedASTNode(), ExpressionASTNode

data class BinaryExpressionASTNode(
    val left: ExpressionASTNode,
    val operator: LocatedBinaryOperator,
    val right: ExpressionASTNode
): LocatedASTNode(), ExpressionASTNode

data class UnaryExpressionASTNode(
    val operator: LocatedUnaryOperator,
    val operand: ExpressionASTNode,
) : LocatedASTNode(), ExpressionASTNode

typealias IntLiteralExpressionNode = IntLiteralExpressionASTNode
typealias LongLiteralExpressionNode = LongLiteralExpressionASTNode
typealias VariableExpressionNode = VariableExpressionASTNode
typealias StaticArrayInitializationExpressionsListNode = ArrayInitializationExpressionASTNode
