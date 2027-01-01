package org.nnezh.bred.ast

import org.nnezh.bred.common.TypeNames
import org.nnezh.bred.common.TypeSign
import org.nnezh.lexer.Position

data class ProgramRoot(
    val functions: MutableList<FunctionDeclAstNode>,
    val globalVariables: List<DeclareGlobalVariableASTNode>,
    val types: List<DeclareTypeASTNode>,
    val typeClasses: List<TypeClassDeclAstNode> = emptyList(),
    val instances: List<InstanceDeclAstNode> = emptyList(),
) : ASTNode

//data class DeclareTypeASTNode(val name: String) : ASTNode
sealed interface DeclareTypeASTNode: ASTNode {
    val name: String
    val genericParams: List<GenericParam>
}

data class DeclareProductTypeASTNode(
    override val name: String,
    val isMutable: Boolean,
    val fields: Map<String, TypeSign>,
    override val genericParams: List<GenericParam> = listOf(), // TODO: support it later
) : LocatedASTNode(), DeclareTypeASTNode

data class DeclareSumTypeASTNode(
    override val name: String,
    override val genericParams: List<GenericParam>,
    val variants: List<SumTypeVariantASTNode>,
) : LocatedASTNode(), DeclareTypeASTNode

data class SumTypeVariantASTNode(
    val name: String,
    val typeArguments: List<TypeSign> = emptyList(),
    val fields: List<SumTypeVariantFieldASTNode> = emptyList(),
) : LocatedASTNode()

data class SumTypeVariantFieldASTNode(
    val name: String,
    val type: TypeSign,
) : LocatedASTNode()



sealed interface LeftValue

data class FunctionDeclAstNode(
    val name: String,
    val genericParams: List<GenericParam>,
    val arguments: List<FunctionArgument>,
    val result: TypeSign,
    val body: BlockAstNode,
) : LocatedASTNode()

data class GenericParam(val name: String, val constraints: List<String>)
data class FunctionArgument(
    val name: String,
    val type: TypeSign,
    val isArray: Boolean = false,
    val namePosition: Position? = null,
): LocatedASTNode()

data class BlockAstNode(val statements: List<StatementAstNode>) : LocatedASTNode(), StatementAstNode

data class WhenBranchAstNode(
    val condition: ExpressionASTNode?,
    val bodyBlock: BlockAstNode,
) : LocatedASTNode()

sealed interface StatementAstNode : ASTNode

sealed interface DeclareVariableASTNode : StatementAstNode

data class ScalarVariableInitializationASTNode(
    val name: String,
    val type: TypeSign,
    val expression: ExpressionASTNode,
    val isMutable: Boolean,
) : LocatedASTNode(), DeclareVariableASTNode

data class DeclareGlobalVariableASTNode(
    val name: String,
    val type: TypeSign? = null,
    val expression: ExpressionASTNode? = null,
    val isMutable: Boolean = false,
    val size: Int? = null,
) : LocatedASTNode()

data class ArrayDeclarationASTNode(
    val name: String,
    val type: TypeSign,
    val size: Int,
    val expression: ExpressionASTNode?,
    val isMutable: Boolean,
) : LocatedASTNode(), DeclareVariableASTNode

enum class AssignmentOrigin { SOURCE, FOR_INCREMENT }

data class AssignmentStatementAstNode(
    val lValue: ExpressionASTNode,
    val rValue: ExpressionASTNode,
    val origin: AssignmentOrigin = AssignmentOrigin.SOURCE,
) : LocatedASTNode(), StatementAstNode

data class CallFunctionStatementAstNode(
    val expression: ExpressionASTNode,
) : StatementAstNode

data class ReturnFunctionStatementAstNode(
    val expression: ExpressionASTNode?,
    val explicit: Boolean,
) : LocatedASTNode(), StatementAstNode

data class IfStatementAstNode(
    val condition: ExpressionASTNode,
    val thenBlock: BlockAstNode,
    val elseBlock: BlockAstNode?,
) : LocatedASTNode(), StatementAstNode

data class WhileStatementAstNode(
    val condition: ExpressionASTNode,
    val bodyBlock: BlockAstNode,
) : LocatedASTNode(), StatementAstNode

data class ForStatementAstNode(
    val desugaredContent: BlockAstNode,
) : LocatedASTNode(), StatementAstNode

data class WhenStatementAstNode(
    val expression: WhenExpressionASTNode,
) : LocatedASTNode(), StatementAstNode

data class TypeClassDeclAstNode(
    val name: String,
    val genericParam: GenericParam,
    val methods: List<TypeClassMethodDeclAstNode>,
) : ASTNode

data class TypeClassMethodDeclAstNode @JvmOverloads constructor(
    val name: String,
    val arguments: List<FunctionArgument>,
    val result: TypeSign,
    val hasExplicitResult: Boolean = true,
) : LocatedASTNode() {
    // Keep the original copy and copy$default JVM descriptors. Only plain Unit can stay implicit.
    fun copy(
        name: String = this.name,
        arguments: List<FunctionArgument> = this.arguments,
        result: TypeSign = this.result,
    ): TypeClassMethodDeclAstNode = copy(
        name, arguments, result,
        hasExplicitResult = hasExplicitResult || result.name != TypeNames.UNIT || result.arguments.isNotEmpty(),
    )
}

data class InstanceDeclAstNode(
    val typeClassName: String,
    val type: TypeSign,
    val methods: List<FunctionDeclAstNode>,
) : LocatedASTNode()
