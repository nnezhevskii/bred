package org.nnezh.bred.ast

import org.nnezh.lexer.SourceRange

/**
 * Place of a node in the original text. [range] runs from the first to the last token of the construct.
 * Parentheses around a whole expression belong to the enclosing construct, not to the expression.
 * [nameRange] is the identifier token of a node that declares something or refers to it by name.
 * [initializer] belongs to static array declarations. It is the bracketed list, or the empty range
 * right after the `]` of the size when there is no list.
 * [fields] belongs to product types, whose fields have no nodes of their own.
 * [forHeader] belongs to `for`, whose desugared content keeps the two bounds and the body as written.
 * [unitValue] belongs to an explicit return without an expression node. It is the `Unit` token,
 * or the empty range right after `return` when nothing follows it.
 * [writtenType] is the result type of a function or a typeclass method, null when it is omitted.
 * For an instance it is the whole header type, such as `Show<Int>`.
 * [synthetic] marks a node that the compiler added. Its [range] is the construct that caused it.
 * [file] identifies the input given to [AbstractSyntaxTreeBuilder]. It also applies to [fields] and to
 * the operator of this node. Null when the input was not named.
 */
data class NodeLocation(
    val range: SourceRange,
    val nameRange: SourceRange? = null,
    val initializer: SourceRange? = null,
    val fields: Map<String, NodeLocation> = emptyMap(),
    val forHeader: ForHeaderLocation? = null,
    val unitValue: SourceRange? = null,
    val writtenType: SourceRange? = null,
    val synthetic: Boolean = false,
    val file: String? = null,
)

/**
 * For `for (i in lo to hi)` [counter] covers `i in lo` and [condition] covers `lo to hi`.
 * Both include parentheses written around a bound.
 */
data class ForHeaderLocation(val counter: SourceRange, val condition: SourceRange)

/**
 * Node that remembers where it was parsed. [location] does not take part in equality and is not
 * carried over by `copy`, so a pass that rebuilds a node passes it on with [atLocationOf].
 * It is null for nodes built outside the parser and for the implicit return.
 */
sealed class LocatedASTNode : ASTNode {
    override var location: NodeLocation? = null
        internal set
}

internal fun <T : LocatedASTNode> T.at(
    range: SourceRange?,
    nameRange: SourceRange? = null,
    initializer: SourceRange? = null,
    fields: Map<String, NodeLocation> = emptyMap(),
    forHeader: ForHeaderLocation? = null,
    unitValue: SourceRange? = null,
    writtenType: SourceRange? = null,
): T = apply {
    location = range?.let { NodeLocation(it, nameRange, initializer, fields, forHeader, unitValue, writtenType) }
}

internal fun <T : LocatedASTNode> T.atLocationOf(node: ASTNode): T = apply { location = node.location }

/** Places a generated node at the construct that caused it. */
internal fun <T : LocatedASTNode> T.syntheticAt(range: SourceRange?, nameRange: SourceRange? = null): T = apply {
    location = range?.let { NodeLocation(it, nameRange, synthetic = true) }
}

/** Names the input for every place below this node, so that merged programs keep their files apart. */
internal fun ASTNode.assignFile(file: String) {
    if (this is LocatedASTNode) location = location?.inFile(file)
    children().forEach { it.assignFile(file) }
}

private fun NodeLocation.inFile(file: String): NodeLocation =
    copy(file = file, fields = fields.mapValues { (_, field) -> field.inFile(file) })

/** Direct child nodes. */
fun ASTNode.children(): List<ASTNode> = when (this) {
    is ProgramRoot -> functions + globalVariables + types + typeClasses + instances
    is DeclareProductTypeASTNode -> emptyList()
    is DeclareSumTypeASTNode -> variants
    is SumTypeVariantASTNode -> fields
    is SumTypeVariantFieldASTNode -> emptyList()
    is FunctionDeclAstNode -> arguments + body
    is FunctionArgument -> emptyList()
    is TypeClassDeclAstNode -> methods
    is TypeClassMethodDeclAstNode -> arguments
    is InstanceDeclAstNode -> methods
    is DeclareGlobalVariableASTNode -> listOfNotNull(expression)
    is BlockAstNode -> statements
    is ScalarVariableInitializationASTNode -> listOf(expression)
    is ArrayDeclarationASTNode -> listOfNotNull(expression)
    is AssignmentStatementAstNode -> listOf(lValue, rValue)
    is CallFunctionStatementAstNode -> listOf(expression)
    is ReturnFunctionStatementAstNode -> listOfNotNull(expression)
    is IfStatementAstNode -> listOfNotNull(condition, thenBlock, elseBlock)
    is WhileStatementAstNode -> listOf(condition, bodyBlock)
    is ForStatementAstNode -> listOf(desugaredContent)
    is WhenStatementAstNode -> listOf(expression)
    is WhenBranchAstNode -> listOfNotNull(condition, bodyBlock)
    is ArrayInitializationExpressionASTNode -> args
    is ArrayElementAccessASTNode -> listOf(index)
    is FunctionCallExpressionASTNode -> arguments
    is WhenExpressionASTNode -> listOf(subject) + branches
    is BinaryExpressionASTNode -> listOf(left, right)
    is UnaryExpressionASTNode -> listOf(operand)
    is FieldAccessChainExpressionASTNode -> listOfNotNull(next)
    is VariableExpressionASTNode, is LiteralExpressionASTNode, EmptyNode -> emptyList()
}
