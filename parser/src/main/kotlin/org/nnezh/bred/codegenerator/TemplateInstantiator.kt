package org.nnezh.bred.codegenerator

import arrow.core.Either
import org.nnezh.bred.ast.ASTError
import org.nnezh.bred.ast.ASTNode
import org.nnezh.bred.ast.ArrayDeclarationASTNode
import org.nnezh.bred.ast.ArrayElementAccessASTNode
import org.nnezh.bred.ast.ArrayInitializationExpressionASTNode
import org.nnezh.bred.ast.AssignmentStatementAstNode
import org.nnezh.bred.ast.AstCloner
import org.nnezh.bred.ast.BinaryExpressionASTNode
import org.nnezh.bred.ast.BlockAstNode
import org.nnezh.bred.ast.BooleanLiteralExpressionASTNode
import org.nnezh.bred.ast.CallFunctionStatementAstNode
import org.nnezh.bred.ast.DeclareGlobalVariableASTNode
import org.nnezh.bred.ast.DeclareProductTypeASTNode
import org.nnezh.bred.ast.DeclareSumTypeASTNode
import org.nnezh.bred.ast.DeclareTypeASTNode
import org.nnezh.bred.ast.DoubleLiteralExpressionASTNode
import org.nnezh.bred.ast.ExpressionASTNode
import org.nnezh.bred.ast.FieldAccessChainExpressionASTNode
import org.nnezh.bred.ast.ForStatementAstNode
import org.nnezh.bred.ast.FunctionArgument
import org.nnezh.bred.ast.FunctionCallExpressionASTNode
import org.nnezh.bred.ast.FunctionDeclAstNode
import org.nnezh.bred.ast.GenericParam
import org.nnezh.bred.ast.IfStatementAstNode
import org.nnezh.bred.ast.IntLiteralExpressionASTNode
import org.nnezh.bred.ast.LongLiteralExpressionASTNode
import org.nnezh.bred.ast.ProgramRoot
import org.nnezh.bred.ast.ReturnFunctionStatementAstNode
import org.nnezh.bred.ast.ScalarVariableInitializationASTNode
import org.nnezh.bred.ast.StatementAstNode
import org.nnezh.bred.ast.StringLiteralExpressionASTNode
import org.nnezh.bred.ast.SumTypeVariantASTNode
import org.nnezh.bred.ast.SumTypeVariantFieldASTNode
import org.nnezh.bred.ast.TypeClassDeclAstNode
import org.nnezh.bred.ast.UnaryExpressionASTNode
import org.nnezh.bred.ast.VariableExpressionASTNode
import org.nnezh.bred.ast.WhenBranchAstNode
import org.nnezh.bred.ast.WhenExpressionASTNode
import org.nnezh.bred.ast.WhenStatementAstNode
import org.nnezh.bred.ast.WhileStatementAstNode
import org.nnezh.bred.ast.atLocationOf
import org.nnezh.bred.ast.cloneSubtree
import org.nnezh.bred.common.ExternalFunctionSpecs.ExternalFunctionSpec
import org.nnezh.bred.common.FunctionSignature as ExternalSignature
import org.nnezh.bred.common.TypeNames
import org.nnezh.bred.common.TypeRef
import org.nnezh.bred.common.TypeSign
import org.nnezh.bred.common.toTypeRef
import org.nnezh.bred.context.DeclaredFunctionMeta
import org.nnezh.bred.context.InstanceMeta
import org.nnezh.bred.context.ProgramGlobalContext
import org.nnezh.bred.context.SumTypeDefinition
import org.nnezh.bred.context.mangleFunctionName
import org.nnezh.bred.typing.OperatorTypeRules

class TemplateInstantiator(
    private val context: ProgramGlobalContext,
) {
    private val operatorTypes = OperatorTypeRules(context)
    private lateinit var templates: Map<String, FunctionDeclAstNode>
    private lateinit var templateTypes: Map<String, DeclareTypeASTNode>
    private lateinit var templateVariantOwners: Map<String, List<DeclareSumTypeASTNode>>
    private lateinit var typeClassMethods: Map<String, List<TypeClassMethodOwner>>
    private lateinit var globalScope: Scope
    private var concreteExternals: List<ExternalSignature>? = null
    private val externsByName by lazy { (concreteExternals ?: context.externFunctionSignatures).groupBy { it.name } }

    private val generatedTemplates: MutableMap<TemplateInstanceKey, FunctionDeclAstNode> = mutableMapOf()
    private val generatedTypes: MutableMap<TypeInstanceKey, DeclareTypeASTNode> = mutableMapOf()
    private val activeTypes = linkedMapOf<String, String>()
    private val templatesInProgress: MutableSet<TemplateInstanceKey> = mutableSetOf()
    private val functionNames = mutableSetOf<String>()
    private val typeNames = mutableSetOf<String>()

    fun instantiate(root: ProgramRoot): Either<ASTError, ProgramRoot> =
        instantiate(root, specializeExternals = false)

    fun instantiateWithExternals(root: ProgramRoot): Either<ASTError, Pair<ProgramRoot, List<ExternalFunctionSpec>>> =
        instantiate(root, specializeExternals = true).map { program ->
            program to checkNotNull(concreteExternals).map {
                ExternalFunctionSpec(it.name, it.args.map(TypeSign::toTypeRef), it.resultType.toTypeRef())
            }
        }

    private fun instantiate(
        root: ProgramRoot,
        specializeExternals: Boolean,
    ): Either<ASTError, ProgramRoot> =
        try {
            Either.Right(instantiateOrAbort(root, specializeExternals))
        } catch (abort: InstantiationAbort) {
            Either.Left(abort.error)
        }

    private fun instantiateOrAbort(root: ProgramRoot, specializeExternals: Boolean): ProgramRoot {
        validateTypeClassesAndInstances(root)
        root.functions.filter { it.genericParams.isEmpty() }.mapTo(functionNames) { it.name }
        root.types.filter { it.genericParams.isEmpty() }.mapTo(typeNames) { it.name }

        templates = root.functions
            .filter { it.genericParams.isNotEmpty() }
            .associateBy { it.name }

        templateTypes = root.types
            .filter { it.genericParams.isNotEmpty() }
            .associateBy { it.name }
        templateVariantOwners = templateTypes.values
            .filterIsInstance<DeclareSumTypeASTNode>()
            .flatMap { sumType -> sumType.variants.map { variant -> variant.name to sumType } }
            .groupBy({ it.first }, { it.second })

        typeClassMethods = root.typeClasses
            .flatMap { typeClass -> typeClass.methods.map { method -> TypeClassMethodOwner(typeClass, method.name) } }
            .groupBy { it.methodName }

        // Resolve requests before bodies so inference and C2 see the same concrete signatures.
        if (specializeExternals) {
            concreteExternals = context.externFunctionSignatures.map { signature ->
                signature.copy(
                    args = signature.args.map { replaceType(it, emptyMap()) },
                    resultType = replaceType(signature.resultType, emptyMap()),
                )
            }
        }

        val instanceFunctions = root.instances.flatMap { instance ->
            instance.methods.map { method ->
                // Keep the dispatch name and call expressions unchanged while specializing types.
                val name = mangleFunctionName(method.name, method.arguments, method.result)
                if (!functionNames.add(name)) collision("function", name, method)
                AstCloner.cloneFunctionWithDeclarationTypes(method) { replaceType(it, emptyMap()) }
                    .copy(name = name).atLocationOf(method)
            }
        }

        val concreteTypes = root.types
            .filter { it.genericParams.isEmpty() }
            .map { instantiateTypeDeclaration(it, it.name, emptyMap()) }

        globalScope = Scope()
        for (global in root.globalVariables) {
            val type = replaceType(global.type ?: continue, emptyMap())
            val binding = if (global.size != null && !type.isArray) context.arrayOf(type) else type
            globalScope.bind(global.name, binding)
        }

        // Specializing a signature registers its constructors. Finish every
        // signature before inferring implicit variant calls in any body.
        val declarations = root.functions
            .filter { it.genericParams.isEmpty() }
            .map { function -> specializeSignature(cloneSubtree(function)) }
        val concreteFunctions = declarations.map(::transformConcreteBody)

        // The legacy routes do not run the frontend declaration check.
        val signatures = mutableMapOf<String, FunctionSignature>()
        for (function in concreteFunctions) {
            val signature = FunctionSignature(function.arguments.map { it.scopeType() }, function.result)
            val previous = signatures.put(function.name, signature)
            if (previous != null && previous != signature) fail("Generated function name collision for ${function.name}")
        }

        return ProgramRoot(
            functions = (concreteFunctions + instanceFunctions + generatedTemplates.values).toMutableList(),
            globalVariables = root.globalVariables.map { transformGlobalVariable(it, TemplateRewriteContext.empty()) },
            types = concreteTypes + generatedTypes.values,
            typeClasses = emptyList(),
            instances = emptyList(),
        )
    }

    private fun specializeSignature(function: FunctionDeclAstNode): FunctionDeclAstNode =
        function.copy(
            arguments = function.arguments.map { it.replaceTypes(emptyMap()) },
            result = replaceType(function.result, emptyMap()),
        ).atLocationOf(function)

    private fun transformConcreteBody(function: FunctionDeclAstNode): FunctionDeclAstNode {
        val scope = Scope(globalScope)
        function.arguments.forEach { scope.bind(it.name, it.scopeType()) }
        return function.copy(body = transformBlock(function.body, scope, TemplateRewriteContext.empty())).atLocationOf(function)
    }

    private fun generateTemplateFunction(
        template: FunctionDeclAstNode,
        mapping: Map<String, TypeSign>,
    ): FunctionDeclAstNode {
        val replacedArguments = template.arguments.map { it.replaceTypes(mapping) }
        val replacedResult = replaceType(template.result, mapping)
        val key = TemplateInstanceKey(template.name, replacedArguments.map { it.scopeType() }, replacedResult)
        generatedTemplates[key]?.let { return it }

        val generatedName = mangleFunctionName(template.name, replacedArguments, replacedResult)
        if (key in templatesInProgress) {
            return template.copy(
                name = generatedName,
                genericParams = emptyList(),
                arguments = replacedArguments,
                result = replacedResult,
            ).atLocationOf(template)
        }

        if (!functionNames.add(generatedName)) collision("function", generatedName, template)
        templatesInProgress.add(key)
        val scope = Scope(globalScope)
        replacedArguments.forEach { scope.bind(it.name, it.scopeType()) }
        val rewriteContext = TemplateRewriteContext.from(template.genericParams, mapping)
        val body = transformBlock(template.body, scope, rewriteContext)
        templatesInProgress.remove(key)

        val generated = FunctionDeclAstNode(
            name = generatedName,
            genericParams = emptyList(),
            arguments = replacedArguments,
            result = replacedResult,
            body = body,
        ).atLocationOf(template)
        generatedTemplates[key] = generated
        return generated
    }

    private fun transformBlock(
        block: BlockAstNode,
        parentScope: Scope,
        rewriteContext: TemplateRewriteContext,
    ): BlockAstNode {
        val scope = Scope(parentScope)
        return BlockAstNode(block.statements.map { transformStatement(it, scope, rewriteContext) }).atLocationOf(block)
    }

    private fun transformStatement(
        statement: StatementAstNode,
        scope: Scope,
        rewriteContext: TemplateRewriteContext,
    ): StatementAstNode =
        when (statement) {
            is BlockAstNode -> transformBlock(statement, scope, rewriteContext)
            is ScalarVariableInitializationASTNode -> {
                val expression = transformExpression(statement.expression, scope, rewriteContext)
                val transformed = statement.copy(
                    type = replaceType(statement.type, rewriteContext.typeMapping),
                    expression = expression,
                ).atLocationOf(statement)
                scope.bind(transformed.name, transformed.type)
                transformed
            }
            is ArrayDeclarationASTNode -> {
                val transformedType = replaceType(statement.type, rewriteContext.typeMapping)
                val transformed = statement.copy(
                    type = transformedType,
                    expression = statement.expression?.let { transformExpression(it, scope, rewriteContext) },
                ).atLocationOf(statement)
                scope.bind(transformed.name, transformed.arrayScopeType())
                transformed
            }
            is AssignmentStatementAstNode -> statement.copy(
                lValue = transformExpression(statement.lValue, scope, rewriteContext),
                rValue = transformExpression(statement.rValue, scope, rewriteContext),
            ).atLocationOf(statement)
            is CallFunctionStatementAstNode -> statement.copy(
                expression = transformExpression(statement.expression, scope, rewriteContext),
            )
            is ReturnFunctionStatementAstNode -> statement.copy(
                expression = statement.expression?.let { transformExpression(it, scope, rewriteContext) },
            ).atLocationOf(statement)
            is IfStatementAstNode -> statement.copy(
                condition = transformExpression(statement.condition, scope, rewriteContext),
                thenBlock = transformBlock(statement.thenBlock, scope, rewriteContext),
                elseBlock = statement.elseBlock?.let { transformBlock(it, scope, rewriteContext) },
            ).atLocationOf(statement)
            is WhileStatementAstNode -> statement.copy(
                condition = transformExpression(statement.condition, scope, rewriteContext),
                bodyBlock = transformBlock(statement.bodyBlock, scope, rewriteContext),
            ).atLocationOf(statement)
            is ForStatementAstNode -> statement.copy(
                desugaredContent = transformBlock(statement.desugaredContent, scope, rewriteContext),
            ).atLocationOf(statement)
            is WhenStatementAstNode -> statement.copy(
                expression = transformExpression(statement.expression, scope, rewriteContext) as WhenExpressionASTNode,
            ).atLocationOf(statement)
        }

    private fun transformExpression(
        expression: ExpressionASTNode,
        scope: Scope,
        rewriteContext: TemplateRewriteContext,
    ): ExpressionASTNode =
        when (expression) {
            // Analysis facts are keyed by node identity, so specializations must not share nodes.
            is IntLiteralExpressionASTNode,
            is LongLiteralExpressionASTNode,
            is DoubleLiteralExpressionASTNode,
            is BooleanLiteralExpressionASTNode,
            is StringLiteralExpressionASTNode,
            is VariableExpressionASTNode,
            is FieldAccessChainExpressionASTNode -> cloneSubtree(expression)
            is ArrayInitializationExpressionASTNode -> expression.copy(
                args = expression.args.map { transformExpression(it, scope, rewriteContext) },
            ).atLocationOf(expression)
            is ArrayElementAccessASTNode -> expression.copy(
                index = transformExpression(expression.index, scope, rewriteContext),
            ).atLocationOf(expression)
            is BinaryExpressionASTNode -> expression.copy(
                left = transformExpression(expression.left, scope, rewriteContext),
                right = transformExpression(expression.right, scope, rewriteContext),
            ).atLocationOf(expression)
            is UnaryExpressionASTNode -> expression.copy(
                operand = transformExpression(expression.operand, scope, rewriteContext),
            ).atLocationOf(expression)
            is FunctionCallExpressionASTNode -> transformCallExpression(expression, scope, rewriteContext)
            is WhenExpressionASTNode -> {
                val subject = transformExpression(expression.subject, scope, rewriteContext)
                val sum = if (expression.branches.any { it.condition is FunctionCallExpressionASTNode }) {
                    try {
                        context.sumDefinition(inferType(expression.subject, scope, rewriteContext))
                    } catch (_: InstantiationAbort) {
                        // Ordinary matches need no inference here. Preserve analyzer diagnostics.
                        null
                    }
                } else null
                expression.copy(
                    subject = subject,
                    branches = expression.branches.map { transformWhenBranch(it, sum, scope, rewriteContext) },
                ).atLocationOf(expression)
            }
        }

    private fun transformWhenBranch(
        branch: WhenBranchAstNode,
        sum: SumTypeDefinition?,
        scope: Scope,
        rewriteContext: TemplateRewriteContext,
    ): WhenBranchAstNode {
        val condition = branch.condition
        if (condition is FunctionCallExpressionASTNode) {
            val variant = sum?.variants?.singleOrNull { it.name == condition.name }
            if (variant != null) {
                // A variant pattern declares names, even if a template has the same name.
                val branchScope = Scope(scope)
                if (condition.arguments.size == variant.fields.size) {
                    condition.arguments.zip(variant.fields).forEach { (argument, field) ->
                        if (argument is VariableExpressionASTNode) {
                            branchScope.bind(argument.token.lexeme, replaceType(field.type, emptyMap()))
                        }
                    }
                }
                return branch.copy(
                    condition = cloneSubtree(condition),
                    bodyBlock = transformBlock(branch.bodyBlock, branchScope, rewriteContext),
                ).atLocationOf(branch)
            }
        }
        return branch.copy(
            condition = branch.condition?.let { transformExpression(it, scope, rewriteContext) },
            bodyBlock = transformBlock(branch.bodyBlock, scope, rewriteContext),
        ).atLocationOf(branch)
    }

    private fun transformCallExpression(
        expression: FunctionCallExpressionASTNode,
        scope: Scope,
        rewriteContext: TemplateRewriteContext,
    ): FunctionCallExpressionASTNode {
        val transformedArguments = expression.arguments.map { transformExpression(it, scope, rewriteContext) }
        val transformedTypeArguments = expression.typeArguments.map { replaceType(it, rewriteContext.typeMapping) }

        templates[expression.name]?.let { template ->
            val argumentTypes = expression.arguments.map { inferType(it, scope, rewriteContext) }
            val mapping = inferGenericMapping(template, argumentTypes)
            // Validate each call before the specialization cache can hide a conflicting request.
            // Arity is a separate check on R0 in the typed frontend.
            if (transformedTypeArguments.size == template.genericParams.size) {
                template.genericParams.forEachIndexed { index, parameter ->
                    val explicit = transformedTypeArguments[index]
                    val inferred = replaceType(mapping.getValue(parameter.name), emptyMap())
                    if (explicit != inferred) {
                        val message = "${template.name}: explicit ${parameter.name} is ${explicit.render()}, inferred ${inferred.render()}"
                        throw InstantiationAbort(ASTError(message, expression.location))
                    }
                }
            }
            val generated = generateTemplateFunction(template, mapping)
            return FunctionCallExpressionASTNode(generated.name, transformedArguments).atLocationOf(expression)
        }

        specializedConstructorType(expression, transformedTypeArguments)?.let { type ->
            val name = if (expression.name in templateTypes) type.name else expression.name
            return FunctionCallExpressionASTNode(name, transformedArguments).atLocationOf(expression)
        }

        if (expression.name in typeClassMethods) {
            val argumentTypes = expression.arguments.map { inferType(it, scope, rewriteContext) }
            var receiverType = argumentTypes.firstOrNull()
            if (receiverType?.isArray == true) {
                receiverType = receiverType.elementTypeOrNull
            }
            resolveTypeClassMethod(expression.name, receiverType, rewriteContext)?.let { method ->
                return FunctionCallExpressionASTNode(
                    name = mangleFunctionName(method.name, method.arguments, method.result),
                    arguments = transformedArguments,
                ).atLocationOf(expression)
            }
        }

        return FunctionCallExpressionASTNode(
            name = expression.name,
            arguments = transformedArguments,
            typeArguments = transformedTypeArguments,
        ).atLocationOf(expression)
    }

    private fun specializedConstructorType(expression: FunctionCallExpressionASTNode, typeArguments: List<TypeSign>): TypeSign? {
        if (typeArguments.isEmpty()) return null
        val name = expression.name
        templateTypes[name]?.let { return instantiateTemplateType(it, typeArguments) }
        val owners = templateVariantOwners[name] ?: return null
        val matching = owners.filter { it.genericParams.size == typeArguments.size }
        if (matching.size > 1) {
            val message = "Ambiguous template variant '$name' in ${matching.joinToString { it.name }}"
            throw InstantiationAbort(ASTError(message, ambiguousTemplateVariantAt = expression.location))
        }
        // Keep the existing arity diagnostic for a single owner on the standalone route.
        val owner = matching.singleOrNull() ?: owners.singleOrNull()
            ?: fail("No template variant '$name' takes ${typeArguments.size} type arguments")
        return instantiateTemplateType(owner, typeArguments)
    }

    private fun resolveTypeClassMethod(
        methodName: String,
        receiverType: TypeSign?,
        rewriteContext: TemplateRewriteContext,
    ): FunctionDeclAstNode? {
        receiverType ?: return null
        val owners = typeClassMethods[methodName].orEmpty()
        if (owners.isEmpty()) {
            return null
        }

        val allowedTypeClasses = rewriteContext.constraintsByConcreteType[receiverType.toManglePart()].orEmpty()
        val candidates = owners.filter { owner ->
            allowedTypeClasses.isEmpty() || owner.typeClass.name in allowedTypeClasses
        }
        if (candidates.isEmpty()) {
            return null
        }
        val owner = candidates.singleOrNull()
            ?: fail("Ambiguous typeclass method $methodName for type ${receiverType.name}")
        val instance: InstanceMeta = if (receiverType.isArray) {
            context.findInstance(owner.typeClass.name, receiverType.elementTypeOrNull ?: receiverType)
        } else {
            context.findInstance(owner.typeClass.name, receiverType)
        } ?: fail("Missing instance ${owner.typeClass.name}<${receiverType.name}> for method $methodName")
        return instance.methods[methodName]
            ?: fail("Instance ${owner.typeClass.name}<${receiverType.name}> does not implement $methodName")
    }

    private fun inferType(
        expression: ExpressionASTNode,
        scope: Scope,
        rewriteContext: TemplateRewriteContext,
    ): TypeSign =
        when (expression) {
            is IntLiteralExpressionASTNode -> context.intType
            is LongLiteralExpressionASTNode -> context.longType
            is DoubleLiteralExpressionASTNode -> context.doubleType
            is BooleanLiteralExpressionASTNode -> context.booleanType
            is StringLiteralExpressionASTNode -> context.stringType
            is VariableExpressionASTNode -> scope.lookup(expression.token.lexeme)
                ?: fail("Cannot infer type for variable ${expression.token.lexeme}")
            is ArrayElementAccessASTNode -> scope.lookup(expression.name)
                ?.arrayElementType()
                ?: fail("Cannot infer type for array ${expression.name}")
            is UnaryExpressionASTNode -> operatorTypes.produceUnaryType(
                expression.operator.kind, inferType(expression.operand, scope, rewriteContext),
            ) ?: fail("Cannot infer type for unary operator '${expression.operator.lexeme}'")
            is BinaryExpressionASTNode -> operatorTypes.produceBinaryType(
                expression.operator.kind,
                inferType(expression.left, scope, rewriteContext),
                inferType(expression.right, scope, rewriteContext),
            ) ?: fail("Cannot infer type for binary operator '${expression.operator.lexeme}'")
            is ArrayInitializationExpressionASTNode -> expression.args.firstOrNull()
                ?.let { inferType(it, scope, rewriteContext) }
                ?: fail("Cannot infer type for empty array initializer")
            is FunctionCallExpressionASTNode -> {
                val argumentTypes = expression.arguments.map { inferType(it, scope, rewriteContext) }
                templates[expression.name]?.let { template ->
                    val mapping = inferGenericMapping(template, argumentTypes)
                    return replaceType(template.result, mapping)
                }
                val typeArguments = expression.typeArguments.map { replaceType(it, rewriteContext.typeMapping) }
                val owner = specializedConstructorType(expression, typeArguments)
                // Products are renamed during rewriting. Variants keep their name,
                // so the analyzer will still try an exact function signature first.
                if (owner != null && expression.name in templateTypes) return owner
                if (owner == null) {
                    resolveTypeClassMethod(expression.name, argumentTypes.firstOrNull(), rewriteContext)?.let {
                        return replaceType(it.result, emptyMap())
                    }
                }
                matchingFunctionResult(expression.name, argumentTypes)
                    ?: owner
                    ?: context.constructorsByName(expression.name)
                        .singleOrNull { constructor ->
                            constructor.arguments.map { replaceType(it, emptyMap()) } == argumentTypes
                        }
                        ?.resultType
                    ?: fail("Cannot infer return type for function ${expression.name}")
            }

            is FieldAccessChainExpressionASTNode -> inferFieldAccessType(expression, scope)
            is WhenExpressionASTNode -> context.unitType
        }

    private fun matchingFunctionResult(name: String, argumentTypes: List<TypeSign>): TypeSign? {
        val function = (context.functions[name] as? DeclaredFunctionMeta)?.astNode
        if (function != null && function.arguments.size == argumentTypes.size) {
            val parameters = function.arguments.map { it.replaceTypes(emptyMap()).scopeType() }
            if (parameters == argumentTypes) return replaceType(function.result, emptyMap())
        }
        return externsByName[name]?.firstOrNull { it.args == argumentTypes }?.resultType
    }

    private fun inferGenericMapping(
        template: FunctionDeclAstNode,
        argumentTypes: List<TypeSign>,
    ): Map<String, TypeSign> {
        if (argumentTypes.size != template.arguments.size) {
            fail("Cannot instantiate ${template.name}: expected ${template.arguments.size} arguments but got ${argumentTypes.size}")
        }

        val genericNames = template.genericParams.map { it.name }.toSet()
        val mapping = mutableMapOf<String, TypeSign>()
        template.arguments.zip(argumentTypes).forEach { (parameter, argumentType) ->
            val parameterType = parameter.scopeType()
            inferGenericMappingFromParameter(parameter.name, parameterType, argumentType, genericNames, mapping)
        }

        template.genericParams.forEach { generic ->
            if (generic.name !in mapping) {
                fail("Cannot infer concrete type for generic parameter ${generic.name} in ${template.name}")
            }
        }

        return mapping
    }

    private fun inferGenericMappingFromParameter(
        parameterName: String,
        parameterType: TypeSign,
        argumentType: TypeSign,
        genericNames: Set<String>,
        mapping: MutableMap<String, TypeSign>,
    ) {
        val comparableArgumentType = remapGeneratedArgumentType(parameterType, argumentType)
        if (parameterType.arguments.isEmpty() && parameterType.name in genericNames) {
            bindGeneric(parameterType.name, comparableArgumentType, mapping)
            return
        }
        if (!containsGeneric(parameterType, genericNames)) {
            return
        }
        if (!sameGenericContainer(parameterType, comparableArgumentType) ||
            parameterType.arguments.size != comparableArgumentType.arguments.size
        ) {
            fail("Cannot infer generic type from complex parameter $parameterName: ${parameterType.render()}")
        }

        parameterType.arguments.zip(comparableArgumentType.arguments).forEach { (parameterArgument, argumentArgument) ->
            inferGenericMappingFromParameter(parameterName, parameterArgument, argumentArgument, genericNames, mapping)
        }
    }

    private fun remapGeneratedArgumentType(parameterType: TypeSign, argumentType: TypeSign): TypeSign {
        if (parameterType.name !in templateTypes) {
            return argumentType
        }
        val generated = generatedTypes.entries.firstOrNull { (key, generatedType) ->
            key.name == parameterType.name && generatedType.name == argumentType.name
        } ?: return argumentType
        return TypeRef(generated.key.name, generated.key.argumentTypes.map { it.toTypeRef() })
    }

    private fun bindGeneric(
        genericName: String,
        argumentType: TypeSign,
        mapping: MutableMap<String, TypeSign>,
    ) {
        val normalizedType = context.resolve(argumentType) ?: argumentType
        val previous = mapping.putIfAbsent(genericName, normalizedType)
        if (previous != null && previous != normalizedType) {
            fail("Conflicting concrete types for $genericName: ${previous.render()} and ${normalizedType.render()}")
        }
    }

    private fun sameGenericContainer(parameterType: TypeSign, argumentType: TypeSign): Boolean =
        if (parameterType.isArrayLike() || argumentType.isArrayLike()) {
            parameterType.isArrayLike() && argumentType.isArrayLike()
        } else {
            parameterType.name == argumentType.name
        }

    private fun TypeSign.isArrayLike(): Boolean =
        isArray || name == TypeNames.ARRAY

    private fun validateTypeClassesAndInstances(root: ProgramRoot) {
        val arities = root.types.associate { it.name to it.genericParams.size }
        fun validateArity(type: TypeSign, location: String, parameter: TypeSign? = null) {
            if (type == parameter) return
            val expected = if (type.isArray) 1 else arities[type.name] ?: 0
            if (type.arguments.size != expected) {
                fail("Invalid $location: ${type.name} expects $expected type arguments, got ${type.arguments.size}")
            }
            type.arguments.forEach { validateArity(it, location, parameter) }
        }

        val classes = root.typeClasses.indexUnique("typeclass") { it.name }
        val contracts = classes.mapValues { (name, declaration) ->
            declaration.methods.indexUnique("method in $name") { it.name }
        }

        // Implemented contracts are checked below after substitution, with the concrete instance in diagnostics.
        val implemented = root.instances.mapTo(mutableSetOf()) { it.typeClassName }
        for ((name, declaration) in classes) {
            if (name in implemented) continue
            val parameter = context.genericType(declaration.genericParam.name)
            for (method in declaration.methods) {
                val location = "typeclass signature $name.${method.name}"
                method.arguments.forEach { validateArity(it.scopeType(), location, parameter) }
                validateArity(method.result, location, parameter)
            }
        }

        val seen = mutableSetOf<Pair<String, TypeSign>>()
        for (instance in root.instances) {
            val name = instance.typeClassName
            val owner = "$name<${instance.type.render()}>"
            val declaration = classes[name] ?: fail("Unknown typeclass $name for instance $owner")
            validateArity(instance.type, "instance target $owner")
            if (!seen.add(name to instance.type)) fail("Duplicate instance $owner")

            val methods = instance.methods.indexUnique("method in $owner") { it.name }
            val contract = contracts.getValue(name)
            val mapping = mapOf(declaration.genericParam.name to instance.type)
            // Resolve nested type arguments without generating specializations during validation.
            fun substitute(type: TypeSign): TypeSign =
                context.resolve(type, mapping) ?: fail("Cannot resolve ${type.render()} in $owner")

            for ((method, required) in contract) {
                val implementation = methods[method] ?: fail("Instance $owner does not implement $method")
                if (implementation.genericParams.isNotEmpty()) fail("$owner.$method cannot be generic")
                val expected = FunctionSignature(
                    required.arguments.map { substitute(it.scopeType()) },
                    substitute(required.result),
                )
                val actual = FunctionSignature(implementation.arguments.map { it.scopeType() }, implementation.result)
                if (expected != actual) {
                    fail("Signature mismatch for $owner.$method: expected ${expected.render()}, got ${actual.render()}")
                }
                val location = "instance signature $owner.$method"
                actual.argumentTypes.forEach { validateArity(it, location) }
                validateArity(actual.result, location)
            }
            methods.keys.firstOrNull { it !in contract }?.let { fail("Unexpected method $owner.$it") }
        }
    }

    private fun <T> List<T>.indexUnique(kind: String, nameOf: (T) -> String): Map<String, T> =
        buildMap {
            for (item in this@indexUnique) {
                val name = nameOf(item)
                if (put(name, item) != null) fail("Duplicate $kind: $name")
            }
        }

    private fun replaceType(type: TypeSign, mapping: Map<String, TypeSign>): TypeSign {
        mapping[type.name]?.takeIf { type.arguments.isEmpty() }?.let { return it }
        if (type.isArray) {
            return context.arrayOf(replaceType(type.elementTypeOrNull ?: fail("Array type has no element type"), mapping))
        }
        if (type.arguments.isEmpty()) {
            return context.resolve(type) ?: type
        }

        val args = type.arguments.map { replaceType(it, mapping) }
        templateTypes[type.name]?.let { template ->
            return instantiateTemplateType(template, args)
        }
        return context.resolveOrThrow(TypeRef(type.name, args.map { it.toTypeRef() }))
    }

    private fun instantiateTemplateType(
        template: DeclareTypeASTNode,
        concreteArguments: List<TypeSign>,
    ): TypeSign {
        if (template.genericParams.size != concreteArguments.size) {
            fail("Cannot instantiate ${template.name}: expected ${template.genericParams.size} type arguments but got ${concreteArguments.size}")
        }

        val key = TypeInstanceKey(template.name, concreteArguments)
        generatedTypes[key]?.let { return context.resolveOrThrow(TypeRef(it.name)) }

        val typeName = TypeRef(template.name, concreteArguments.map { it.toTypeRef() }).toManglePart()
        val mapping = template.genericParams.zip(concreteArguments).associate { (generic, concreteType) ->
            generic.name to concreteType
        }

        // Arguments are specialized before we enter this scope, so Box<Box<Int>>
        // is finite. Re-entering a template through its fields is recursive even
        // if each step changes the arguments, as in Node<T> -> Node<Array<T>>.
        if (template.name in activeTypes) {
            val path = activeTypes.values + typeName
            fail("Recursive type specialization: ${path.joinToString(" -> ")}")
        }
        if (!typeNames.add(typeName)) collision("type", typeName, template)
        activeTypes[template.name] = typeName
        val generated = try {
            instantiateTypeDeclaration(template, typeName, mapping)
        } finally {
            activeTypes.remove(template.name)
        }
        generatedTypes[key] = generated
        registerGeneratedType(generated)
        return context.resolveOrThrow(TypeRef(typeName))
    }

    private fun registerGeneratedType(type: DeclareTypeASTNode) {
        when (type) {
            is DeclareProductTypeASTNode -> {
                context.declareProductType(type.name, type.fields, type.isMutable)
                context.addProductTypeConstructor(type.name)
            }
            is DeclareSumTypeASTNode -> context.declareSumType(type.name, type.genericParams, type.variants)
        }
    }

    private fun instantiateTypeDeclaration(
        template: DeclareTypeASTNode,
        typeName: String,
        mapping: Map<String, TypeSign>,
    ): DeclareTypeASTNode =
        when (template) {
            is DeclareProductTypeASTNode -> DeclareProductTypeASTNode(
                name = typeName,
                isMutable = template.isMutable,
                fields = template.fields.mapValues { (_, type) -> replaceType(type, mapping) },
                genericParams = emptyList(),
            ).atLocationOf(template)
            is DeclareSumTypeASTNode -> DeclareSumTypeASTNode(
                name = typeName,
                genericParams = emptyList(),
                variants = template.variants.map { instantiateSumTypeVariant(it, mapping) },
            ).atLocationOf(template)
        }

    private fun instantiateSumTypeVariant(
        variant: SumTypeVariantASTNode,
        mapping: Map<String, TypeSign>,
    ): SumTypeVariantASTNode =
        SumTypeVariantASTNode(
            name = variant.name,
            typeArguments = if (variant.fields.isEmpty() || mapping.isEmpty()) {
                variant.typeArguments.map { replaceType(it, mapping) }
            } else emptyList(),
            fields = variant.fields.map { instantiateSumTypeVariantField(it, mapping) },
        ).atLocationOf(variant)

    private fun instantiateSumTypeVariantField(
        field: SumTypeVariantFieldASTNode,
        mapping: Map<String, TypeSign>,
    ): SumTypeVariantFieldASTNode =
        SumTypeVariantFieldASTNode(
            name = field.name,
            type = replaceType(field.type, mapping),
        ).atLocationOf(field)

    private fun FunctionArgument.replaceTypes(mapping: Map<String, TypeSign>): FunctionArgument =
        copy(type = replaceType(type, mapping)).atLocationOf(this)

    private fun FunctionArgument.scopeType(): TypeSign =
        if (isArray) context.arrayOf(type) else type

    private fun ArrayDeclarationASTNode.arrayScopeType(): TypeSign =
        if (type.isArray) type else context.arrayOf(type)

    private fun TypeSign.arrayElementType(): TypeSign? =
        if (isArray) elementTypeOrNull else null

    private fun inferFieldAccessType(
        expression: FieldAccessChainExpressionASTNode,
        scope: Scope,
    ): TypeSign {
        var currentType = scope.lookup(expression.root)
            ?: fail("Cannot infer type for field access root ${expression.root}")
        var current = expression.next
            ?: fail("Cannot infer field access without field on ${expression.root}")

        while (true) {
            val fields = context.productFields(currentType)
                ?: fail("Cannot access field ${current.root} on non-product type ${currentType.render()}")
            val fieldType = fields[current.root]?.let { replaceType(it, emptyMap()) }
                ?: fail("Unknown field ${current.root} on type ${currentType.render()}")
            if (current.next == null) {
                return fieldType
            }
            currentType = fieldType
            current = current.next
        }
    }

    private fun containsGeneric(type: TypeSign, genericNames: Set<String>): Boolean =
        type.name in genericNames || type.arguments.any { containsGeneric(it, genericNames) }

    private fun transformGlobalVariable(
        node: DeclareGlobalVariableASTNode,
        rewriteContext: TemplateRewriteContext,
    ): DeclareGlobalVariableASTNode =
        node.copy(
            type = node.type?.let { replaceType(it, rewriteContext.typeMapping) },
            expression = node.expression?.let { transformExpression(it, Scope(), rewriteContext) },
        ).atLocationOf(node)

    private fun collision(kind: String, name: String, declaration: ASTNode): Nothing {
        val message = "Generated $kind name collision for $name"
        throw InstantiationAbort(ASTError(message, specializationNameCollisionAt = declaration.location))
    }

    private fun fail(message: String): Nothing =
        throw InstantiationAbort(ASTError(message))

    private data class Scope(
        private val parent: Scope? = null,
        private val bindings: MutableMap<String, TypeSign> = mutableMapOf(),
    ) {
        fun bind(name: String, type: TypeSign) {
            bindings[name] = type
        }

        fun lookup(name: String): TypeSign? =
            bindings[name] ?: parent?.lookup(name)
    }

    private data class TemplateRewriteContext(
        val typeMapping: Map<String, TypeSign>,
        val constraintsByConcreteType: Map<String, Set<String>>,
    ) {
        companion object {
            fun empty(): TemplateRewriteContext = TemplateRewriteContext(emptyMap(), emptyMap())

            fun from(
                genericParams: List<GenericParam>,
                mapping: Map<String, TypeSign>,
            ): TemplateRewriteContext =
                TemplateRewriteContext(
                    typeMapping = mapping,
                    constraintsByConcreteType = genericParams.mapNotNull { generic ->
                        val concreteType = mapping[generic.name] ?: return@mapNotNull null
                        concreteType.toManglePart() to generic.constraints.toSet()
                    }.toMap(),
                )
        }
    }

    private data class TypeClassMethodOwner(
        val typeClass: TypeClassDeclAstNode,
        val methodName: String,
    )

    private data class TemplateInstanceKey(
        val name: String,
        val argumentTypes: List<TypeSign>,
        val result: TypeSign,
    )

    private data class TypeInstanceKey(
        val name: String,
        val argumentTypes: List<TypeSign>,
    )

    private data class FunctionSignature(
        val argumentTypes: List<TypeSign>,
        val result: TypeSign,
    ) {
        fun render(): String =
            argumentTypes.joinToString(prefix = "(", postfix = "): ${result.render()}") { it.render() }
    }

    private class InstantiationAbort(
        val error: ASTError,
    ) : RuntimeException(error.message)
}
