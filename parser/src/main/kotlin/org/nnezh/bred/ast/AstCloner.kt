package org.nnezh.bred.ast

import org.nnezh.bred.common.TypeRef
import org.nnezh.bred.common.TypeSign
import org.nnezh.bred.common.toTypeRef
import org.nnezh.bred.context.ProgramGlobalContext
import org.nnezh.lexer.Position

fun <T : ASTNode> cloneSubtree(node: T): T = AstCloner.cloneSubtree(node)

fun <T : ASTNode> T.deepClone(): T = AstCloner.cloneSubtree(this)

fun <T : ASTNode> cloneSubtreeReplacingType(
    node: T,
    template: String,
    type: String,
    context: ProgramGlobalContext,
): T = AstCloner.cloneSubtreeReplacingType(node, template, type, context)

fun <T : ASTNode> T.deepCloneReplacingType(
    template: String,
    type: String,
    context: ProgramGlobalContext,
): T = AstCloner.cloneSubtreeReplacingType(this, template, type, context)

object AstCloner {
    @Suppress("UNCHECKED_CAST")
    fun <T : ASTNode> cloneSubtree(node: T): T = cloneNode(node, null) as T

    @Suppress("UNCHECKED_CAST")
    fun <T : ASTNode> cloneSubtreeReplacingType(
        node: T,
        template: String,
        type: String,
        context: ProgramGlobalContext,
    ): T = cloneNode(node, NamedReplacement(template, type, context)) as T

    internal fun cloneFunctionWithDeclarationTypes(
        node: FunctionDeclAstNode,
        transform: (TypeSign) -> TypeSign,
    ): FunctionDeclAstNode = cloneFunction(node, DeclarationTypes(transform))

    private sealed interface TypeReplacement

    private class DeclarationTypes(val transform: (TypeSign) -> TypeSign) : TypeReplacement

    private data class NamedReplacement(
        val template: String,
        val type: String,
        val context: ProgramGlobalContext,
    ) : TypeReplacement

    private fun cloneNode(node: ASTNode, replacement: TypeReplacement?): ASTNode =
        when (node) {
            is ProgramRoot -> ProgramRoot(
                functions = node.functions.map { cloneFunction(it, replacement) }.toMutableList(),
                globalVariables = node.globalVariables.map { cloneGlobalVariable(it, replacement) },
                types = node.types.map { cloneTypeDeclaration(it) },
                typeClasses = node.typeClasses.map { cloneTypeClass(it, replacement) },
                instances = node.instances.map { cloneInstance(it, replacement) },
            )
            is DeclareGlobalVariableASTNode -> cloneGlobalVariable(node, replacement)
            is DeclareTypeASTNode -> cloneTypeDeclaration(node)
            is SumTypeVariantASTNode -> cloneSumTypeVariant(node, replacement)
            is SumTypeVariantFieldASTNode -> cloneSumTypeVariantField(node, replacement)
            is WhenBranchAstNode -> cloneWhenBranch(node, replacement)
            is FunctionDeclAstNode -> cloneFunction(node, replacement)
            is BlockAstNode -> cloneBlock(node, replacement)
            is StatementAstNode -> cloneStatement(node, replacement)
            is TypeClassDeclAstNode -> cloneTypeClass(node, replacement)
            is TypeClassMethodDeclAstNode -> cloneTypeClassMethod(node, replacement)
            is InstanceDeclAstNode -> cloneInstance(node, replacement)
            is ExpressionASTNode -> cloneExpression(node, replacement)
            EmptyNode -> EmptyNode
            is FunctionArgument -> cloneFunctionArgument(node, replacement)
        }

    private fun cloneGlobalVariable(
        node: DeclareGlobalVariableASTNode,
        replacement: TypeReplacement?,
    ): DeclareGlobalVariableASTNode =
        DeclareGlobalVariableASTNode(
            name = node.name,
            type = node.type?.let { cloneTypeSign(it, replacement) },
            expression = node.expression?.let { cloneExpression(it, replacement) },
            isMutable = node.isMutable,
            size = node.size,
        ).atLocationOf(node)

    private fun cloneTypeDeclaration(node: DeclareTypeASTNode): DeclareTypeASTNode {
        return when (node) {
            is DeclareProductTypeASTNode -> DeclareProductTypeASTNode(
                name = node.name,
                isMutable = node.isMutable,
                fields = node.fields.toMutableMap(),
                genericParams = node.genericParams.map { cloneGenericParam(it) },
            ).atLocationOf(node)
            is DeclareSumTypeASTNode -> DeclareSumTypeASTNode(
                name = node.name,
                genericParams = node.genericParams.map { cloneGenericParam(it) },
                variants = node.variants.map { cloneSumTypeVariant(it, null) },
            ).atLocationOf(node)
        }
    }

    private fun cloneSumTypeVariant(
        node: SumTypeVariantASTNode,
        replacement: TypeReplacement?,
    ): SumTypeVariantASTNode =
        SumTypeVariantASTNode(
            name = node.name,
            typeArguments = node.typeArguments.map { cloneTypeSign(it, replacement) },
            fields = node.fields.map { cloneSumTypeVariantField(it, replacement) },
        ).atLocationOf(node)

    private fun cloneSumTypeVariantField(
        node: SumTypeVariantFieldASTNode,
        replacement: TypeReplacement?,
    ): SumTypeVariantFieldASTNode =
        SumTypeVariantFieldASTNode(
            name = node.name,
            type = cloneTypeSign(node.type, replacement),
        ).atLocationOf(node)

    private fun cloneFunction(
        node: FunctionDeclAstNode,
        replacement: TypeReplacement?,
    ): FunctionDeclAstNode =
        FunctionDeclAstNode(
            name = node.name,
            genericParams = cloneGenericParams(node.genericParams, replacement),
            arguments = node.arguments.map { cloneFunctionArgument(it, replacement) },
            result = cloneTypeSign(node.result, replacement),
            body = cloneBlock(node.body, replacement),
        ).atLocationOf(node)

    private fun cloneBlock(
        node: BlockAstNode,
        replacement: TypeReplacement?,
    ): BlockAstNode =
        BlockAstNode(node.statements.map { cloneStatement(it, replacement) }).atLocationOf(node)

    private fun cloneStatement(
        node: StatementAstNode,
        replacement: TypeReplacement?,
    ): StatementAstNode =
        when (node) {
            is BlockAstNode -> cloneBlock(node, replacement)
            is ScalarVariableInitializationASTNode -> ScalarVariableInitializationASTNode(
                name = node.name,
                type = cloneTypeSign(node.type, replacement),
                expression = cloneExpression(node.expression, replacement),
                isMutable = node.isMutable,
            ).atLocationOf(node)
            is ArrayDeclarationASTNode -> ArrayDeclarationASTNode(
                name = node.name,
                type = cloneTypeSign(node.type, replacement),
                size = node.size,
                expression = node.expression?.let { cloneExpression(it, replacement) },
                isMutable = node.isMutable,
            ).atLocationOf(node)
            is AssignmentStatementAstNode -> AssignmentStatementAstNode(
                lValue = cloneExpression(node.lValue, replacement),
                rValue = cloneExpression(node.rValue, replacement),
                origin = node.origin,
            ).atLocationOf(node)
            is CallFunctionStatementAstNode -> CallFunctionStatementAstNode(
                expression = cloneExpression(node.expression, replacement),
            )
            is ReturnFunctionStatementAstNode -> ReturnFunctionStatementAstNode(
                expression = node.expression?.let { cloneExpression(it, replacement) },
                explicit = node.explicit,
            ).atLocationOf(node)
            is IfStatementAstNode -> IfStatementAstNode(
                condition = cloneExpression(node.condition, replacement),
                thenBlock = cloneBlock(node.thenBlock, replacement),
                elseBlock = node.elseBlock?.let { cloneBlock(it, replacement) },
            ).atLocationOf(node)
            is WhileStatementAstNode -> WhileStatementAstNode(
                condition = cloneExpression(node.condition, replacement),
                bodyBlock = cloneBlock(node.bodyBlock, replacement),
            ).atLocationOf(node)
            is ForStatementAstNode -> ForStatementAstNode(
                desugaredContent = cloneBlock(node.desugaredContent, replacement),
            ).atLocationOf(node)
            is WhenStatementAstNode -> WhenStatementAstNode(
                expression = cloneExpression(node.expression, replacement) as WhenExpressionASTNode,
            ).atLocationOf(node)
        }

    private fun cloneExpression(
        node: ExpressionASTNode,
        replacement: TypeReplacement?,
    ): ExpressionASTNode =
        when (node) {
            is IntLiteralExpressionASTNode -> IntLiteralExpressionASTNode(node.value).atLocationOf(node)
            is LongLiteralExpressionASTNode -> LongLiteralExpressionASTNode(node.value).atLocationOf(node)
            is DoubleLiteralExpressionASTNode -> DoubleLiteralExpressionASTNode(node.value).atLocationOf(node)
            is BooleanLiteralExpressionASTNode -> BooleanLiteralExpressionASTNode(node.value).atLocationOf(node)
            is StringLiteralExpressionASTNode -> StringLiteralExpressionASTNode(node.value).atLocationOf(node)
            is ArrayInitializationExpressionASTNode -> ArrayInitializationExpressionASTNode(
                args = node.args.map { cloneExpression(it, replacement) },
            ).atLocationOf(node)
            is VariableExpressionASTNode -> VariableExpressionASTNode(node.token).atLocationOf(node)
            is ArrayElementAccessASTNode -> ArrayElementAccessASTNode(
                name = node.name,
                index = cloneExpression(node.index, replacement),
            ).atLocationOf(node)
            is FunctionCallExpressionASTNode -> FunctionCallExpressionASTNode(
                name = node.name,
                arguments = node.arguments.map { cloneExpression(it, replacement) },
                typeArguments = node.typeArguments.map { cloneTypeSign(it, replacement as? NamedReplacement) },
            ).atLocationOf(node)
            is WhenExpressionASTNode -> WhenExpressionASTNode(
                subject = cloneExpression(node.subject, replacement),
                branches = node.branches.map { cloneWhenBranch(it, replacement) },
            ).atLocationOf(node)
            is BinaryExpressionASTNode -> BinaryExpressionASTNode(
                left = cloneExpression(node.left, replacement),
                operator = cloneLocatedBinaryOperator(node.operator),
                right = cloneExpression(node.right, replacement),
            ).atLocationOf(node)
            is UnaryExpressionASTNode -> UnaryExpressionASTNode(
                operator = cloneLocatedUnaryOperator(node.operator),
                operand = cloneExpression(node.operand, replacement),
            ).atLocationOf(node)

            is FieldAccessChainExpressionASTNode -> FieldAccessChainExpressionASTNode(
                root = node.root,
                next = node.next?.let { cloneExpression(it, replacement) as FieldAccessChainExpressionASTNode }
            ).atLocationOf(node)
        }

    private fun cloneWhenBranch(
        node: WhenBranchAstNode,
        replacement: TypeReplacement?,
    ): WhenBranchAstNode =
        WhenBranchAstNode(
            condition = node.condition?.let { cloneExpression(it, replacement) },
            bodyBlock = cloneBlock(node.bodyBlock, replacement),
        ).atLocationOf(node)

    private fun cloneTypeClass(
        node: TypeClassDeclAstNode,
        replacement: TypeReplacement?,
    ): TypeClassDeclAstNode =
        TypeClassDeclAstNode(
            name = node.name,
            genericParam = cloneGenericParam(node.genericParam),
            methods = node.methods.map { cloneTypeClassMethod(it, replacement) },
        )

    private fun cloneTypeClassMethod(
        node: TypeClassMethodDeclAstNode,
        replacement: TypeReplacement?,
    ): TypeClassMethodDeclAstNode =
        node.copy(
            arguments = node.arguments.map { cloneFunctionArgument(it, replacement) },
            result = cloneTypeSign(node.result, if (node.hasExplicitResult) replacement else null),
        ).atLocationOf(node)

    private fun cloneInstance(
        node: InstanceDeclAstNode,
        replacement: TypeReplacement?,
    ): InstanceDeclAstNode =
        InstanceDeclAstNode(
            typeClassName = node.typeClassName,
            type = cloneTypeSign(node.type, replacement),
            methods = node.methods.map { cloneFunction(it, replacement) },
        ).atLocationOf(node)

    fun cloneTypeSign(node: TypeSign): TypeSign = cloneTypeSign(node, null)

    fun cloneTypeSignReplacingType(
        node: TypeSign,
        template: String,
        type: String,
        context: ProgramGlobalContext,
    ): TypeSign = cloneTypeSign(node, NamedReplacement(template, type, context))

    private fun cloneTypeSign(node: TypeSign, replacement: TypeReplacement?): TypeSign =
        when (replacement) {
            is DeclarationTypes -> replacement.transform(node)
            is NamedReplacement -> {
                val name = if (node.name == replacement.template) replacement.type else node.name
                val ref = TypeRef(name, node.arguments.map { cloneTypeSign(it, replacement).toTypeRef() })
                replacement.context.resolve(ref) ?: ref
            }
            null -> if (node.isResolved) node else node.toTypeRef()
        }

    private fun cloneGenericParams(
        nodes: List<GenericParam>,
        replacement: TypeReplacement?,
    ): List<GenericParam> =
        nodes
            .filterNot { it.name == (replacement as? NamedReplacement)?.template }
            .map { cloneGenericParam(it) }

    private fun cloneGenericParam(node: GenericParam): GenericParam =
        GenericParam(
            name = node.name,
            constraints = node.constraints.toList(),
        )

    private fun cloneFunctionArgument(
        node: FunctionArgument,
        replacement: TypeReplacement?,
    ): FunctionArgument =
        FunctionArgument(
            name = node.name,
            type = cloneTypeSign(node.type, replacement),
            isArray = node.isArray,
            namePosition = node.namePosition?.let { clonePosition(it) },
        ).atLocationOf(node)

    private fun cloneLocatedBinaryOperator(node: LocatedBinaryOperator): LocatedBinaryOperator =
        LocatedBinaryOperator(node.kind, clonePosition(node.position)).also { it.range = node.range }

    private fun cloneLocatedUnaryOperator(node: LocatedUnaryOperator): LocatedUnaryOperator =
        LocatedUnaryOperator(node.kind, clonePosition(node.position)).also { it.range = node.range }

    private fun clonePosition(position: Position): Position =
        Position(position.line, position.column)
}
