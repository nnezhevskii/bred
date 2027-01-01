package org.nnezh.frontend

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import org.nnezh.SemanticDiagnosticFormatter
import org.nnezh.SemanticErrorType
import org.nnezh.bred.ast.*
import org.nnezh.bred.common.CallTargetKind
import org.nnezh.bred.common.SymbolId
import org.nnezh.bred.common.TypeSign
import org.nnezh.typedast.*

/** BlockExpression uses the shared discard operation, including for the final statement here. */
internal fun functionBody(expressions: List<TypedExpression>, result: ValueType, place: NodeLocation): BlockExpression {
    val body = BlockExpression(expressions, place.construct(), discardResult = true)
    if (body.type == NeverType) return body
    check(result == UnitType) { "Missing explicit return after analysis" }
    val exit = place.beforeClosingBrace()
    return BlockExpression(body.expressions + ReturnExpression(UnitLiteral(exit), exit), body.origin)
}

/** A concrete function without its body, which is built only after every signature exists. */
internal class FunctionHeader(val symbol: FunctionSymbol, val parameters: List<VariableSymbol>, val origin: NodeOrigin)

/** Everything that bodies can refer to except globals, in the order of R3 and of the external profile. */
internal class ConcreteDeclarations(
    val types: List<TypeDefinition>,
    val functions: List<FunctionHeader>,
    val externals: List<ExternalFunction>,
)

/** Builds declarations or the first complete test program from one session. Use once. */
internal class TypedASTBuilder(private val session: FrontendSession) {
    private val context = session.context
    private val ids = SymbolIds()
    private val registered = linkedMapOf<String, RegisteredType>()
    private val variables = hashMapOf<SymbolId, VariableSymbol>()

    /** The concrete declarations, or the source errors that prevent them. */
    fun buildDeclarations(): Either<NonEmpty<Diagnostic>, ConcreteDeclarations> {
        val errors = selectedCallErrors()
        if (errors.isNotEmpty()) return NonEmpty(errors).left()

        session.root.types.forEach(::register)
        return ConcreteDeclarations(
            registered.values.map(::define),
            session.root.functions.map(::declare),
            declareExternals(),
        ).right()
    }

    /** Test route for one function without globals or warnings. */
    fun buildFirstFunction(): Either<NonEmpty<Diagnostic>, TypedProgram> {
        check(session.root.globalVariables.isEmpty() && session.analysis.warnings.isEmpty())
        return buildProgram()
    }

    fun buildWithVariables(): FrontendResult = frontendBoundary {
        val warnings = session.analysis.warnings.map {
            check(it.type == SemanticErrorType.VARIABLE_OVERSHADOW)
            Warning(DiagnosticCode.VARIABLE_OVERSHADOW, SemanticDiagnosticFormatter().format(it), it.where.place.declaredName())
        }
        buildProgram().fold({ FrontendResult.Failure(it, warnings) }, { FrontendResult.Success(it, warnings) })
    }

    private fun buildProgram(): Either<NonEmpty<Diagnostic>, TypedProgram> = buildDeclarations().map { declarations ->
        val root = session.root
        check(root.types.isEmpty() && root.typeClasses.isEmpty() && root.instances.isEmpty())
        val globals = root.globalVariables.map {
            check(!it.isMutable && it.size == null)
            declaration(it, it.name, checkNotNull(it.type), false, VariableKind.GLOBAL, checkNotNull(it.expression))
        }
        val header = declarations.functions.single()
        val source = root.functions.single().body
        val result = header.symbol.returnType
        val body = functionBody(statements(source, result), result, source.place)
        val function = FunctionDefinition(header.symbol, header.parameters, body, header.origin)
        TypedProgram(declarations.types, globals, listOf(function), declarations.externals)
    }

    private fun statements(node: BlockAstNode, result: ValueType): List<TypedExpression> =
        node.statements.mapNotNull { statement ->
            when (statement) {
                is BlockAstNode -> BlockExpression(statements(statement, result), statement.place.construct(), discardResult = true)
                is ScalarVariableInitializationASTNode -> declaration(
                    statement, statement.name, statement.type, statement.isMutable, VariableKind.LOCAL, statement.expression,
                )
                is AssignmentStatementAstNode -> {
                    val left = statement.lValue
                    check(left is VariableExpressionASTNode)
                    val target = VariableTarget(variable(left), left.place.construct())
                    AssignmentExpression(target, expression(statement.rValue), statement.place.construct())
                }
                is ReturnFunctionStatementAstNode -> {
                    if (!statement.explicit) {
                        check(statement.expression == null) { "Implicit return has an expression" }
                        return@mapNotNull null
                    }
                    val value = statement.expression?.let(::expression) ?: UnitLiteral(statement.place.returnedUnit())
                    check(value.type == result)
                    ReturnExpression(value, statement.place.construct())
                }
                else -> error("Unsupported test statement: ${statement::class.simpleName}")
            }
        }

    private fun declaration(
        node: ASTNode, name: String, type: TypeSign, mutable: Boolean, kind: VariableKind, initializer: ExpressionASTNode,
    ): DeclarationExpression {
        val value = expression(initializer)
        val symbol = VariableSymbol(ids.nextVariableId(), name, valueType(type), mutable, kind, node.place.declaredName())
        registerVariable(node, symbol)
        return DeclarationExpression(symbol, value, node.place.construct())
    }

    private fun registerVariable(node: ASTNode, symbol: VariableSymbol) {
        val id = checkNotNull(session.analysis.resolvedSymbols[node]) { "No resolved symbol for ${symbol.name}" }
        check(variables.put(id, symbol) == null) { "Two declarations share the symbol of ${symbol.name}" }
    }

    private fun expression(node: ExpressionASTNode): TypedExpression {
        val origin = node.place.construct()
        val type = valueType(session.analysis.expressionTypes.getValue(node))
        val result = when (node) {
            is VariableExpressionASTNode -> VariableReference(variable(node), origin)
            is IntLiteralExpressionASTNode -> IntLiteral(node.value, origin)
            is LongLiteralExpressionASTNode -> LongLiteral(node.value, origin)
            is DoubleLiteralExpressionASTNode -> DoubleLiteral(node.value, origin)
            is BooleanLiteralExpressionASTNode -> BooleanLiteral(node.value, origin)
            is StringLiteralExpressionASTNode -> StringLiteral(node.value, origin)
            is UnaryExpressionASTNode -> {
                val operation = when (node.operator.kind) {
                    UnaryOperator.Minus -> UnaryOperation.NEGATE
                    UnaryOperator.Not -> UnaryOperation.NOT
                }
                UnaryExpression(operation, expression(node.operand), origin)
            }
            is BinaryExpressionASTNode -> {
                val operation = when (node.operator.kind) {
                    BinaryOperator.Plus -> if (type == StringType) BinaryOperation.STRING_CONCAT else BinaryOperation.ADD
                    BinaryOperator.Minus -> BinaryOperation.SUBTRACT
                    BinaryOperator.Star -> BinaryOperation.MULTIPLY
                    BinaryOperator.Slash -> BinaryOperation.DIVIDE
                    BinaryOperator.Percent -> BinaryOperation.REMAINDER
                    BinaryOperator.Eq -> BinaryOperation.EQUALS
                    BinaryOperator.Neq -> BinaryOperation.NOT_EQUALS
                    BinaryOperator.Lt -> BinaryOperation.LESS
                    BinaryOperator.Le -> BinaryOperation.LESS_OR_EQUAL
                    BinaryOperator.Gt -> BinaryOperation.GREATER
                    BinaryOperator.Ge -> BinaryOperation.GREATER_OR_EQUAL
                    BinaryOperator.And, BinaryOperator.Or -> error("Short circuit requires Match")
                }
                BinaryExpression(operation, expression(node.left), expression(node.right), origin)
            }
            else -> error("Unsupported test expression: ${node::class.simpleName}")
        }
        check(result.type == type)
        return result
    }

    /** The symbol of the declaration that the analyzer bound to this node. */
    fun variable(node: ASTNode): VariableSymbol {
        val id = checkNotNull(session.analysis.resolvedSymbols[node]) { "No resolved symbol for ${node::class.simpleName}" }
        return checkNotNull(variables[id]) { "No declaration for ${id.debugName}" }
    }

    /**
     * A specialized variant keeps its name. Analysis can select a concrete function or a constructor
     * of another type with that name instead. Both take zero type arguments.
     */
    private fun selectedCallErrors(): List<Diagnostic> {
        val explicit = session.explicitCalls
        val invalid = session.analysis.resolvedCalls.entries.mapNotNullTo(mutableSetOf()) { (call, target) ->
            val written = explicit.byPlace[call.place] ?: return@mapNotNullTo null
            val concrete = when (target.kind) {
                CallTargetKind.FUNCTION -> target.signature.name == written.name
                CallTargetKind.PRODUCT_CONSTRUCTOR, CallTargetKind.SUM_CONSTRUCTOR ->
                    target.signature.resultType.name in explicit.concreteOwners
            }
            call.place.takeIf { concrete }
        }
        // A template can produce several calls at one source location.
        return explicit.byPlace.filterKeys { it in invalid }.values
            .map { typeArgumentCountMismatch(it.name, setOf(0), it.typeArguments.size, it.place.construct()) }
            .inSourceOrder()
    }

    private fun declare(node: FunctionDeclAstNode): FunctionHeader {
        val origin = node.place.declaredName()
        val parameters = node.arguments.map { argument ->
            val type = valueType(argument.type).let { if (argument.isArray) ArrayType(it) else it }
            val place = argument.place.declaredName()
            VariableSymbol(ids.nextVariableId(), argument.name, type, false, VariableKind.PARAMETER, place).also {
                registerVariable(argument, it)
            }
        }
        val symbol = FunctionSymbol(
            ids.nextFunctionId(), node.name, parameters.map { it.type }, valueType(node.result), origin,
        )
        return FunctionHeader(symbol, parameters, node.place.construct())
    }

    private fun declareExternals(): List<ExternalFunction> {
        val signatures = context.externFunctionSignatures
        check(signatures.size == session.externalProviders.size) { "Every external function needs a provider" }
        return signatures.zip(session.externalProviders) { signature, provider ->
            val origin = NodeOrigin.External(provider)
            val parameterTypes = signature.args.map(::valueType)
            ExternalFunction(
                FunctionSymbol(ids.nextFunctionId(), signature.name, parameterTypes, valueType(signature.resultType), origin),
                origin,
            )
        }
    }

    // Fields can refer to any type and need their owner, so all symbols and variant IDs come first.
    private fun register(node: DeclareTypeASTNode) {
        val symbol = TypeSymbol(ids.nextTypeId(), node.name, node.place.declaredName())
        val type = when (node) {
            is DeclareProductTypeASTNode -> RegisteredType.Product(node, ProductType(symbol))
            is DeclareSumTypeASTNode -> RegisteredType.Sum(node, SumType(symbol), node.variants.map { ids.nextVariantId() })
        }
        check(registered.put(node.name, type) == null) { "Two concrete types are named ${node.name}" }
    }

    private fun define(type: RegisteredType): TypeDefinition = when (type) {
        is RegisteredType.Product -> {
            val symbol = type.valueType.symbol
            val declared = context.productTypes.getValue(symbol.name)
            val places = type.node.place.fields
            ProductDefinition(
                symbol,
                declared.fields.map { (name, fieldType) ->
                    field(name, fieldType, FieldOwner.Product(symbol), places.getValue(name).declaredName())
                },
                declared.isMutable,
                type.node.place.construct(),
            )
        }
        is RegisteredType.Sum -> {
            val symbol = type.valueType.symbol
            val declared = context.sumTypes.getValue(symbol.name).variants
            val variants = type.node.variants.mapIndexed { index, node ->
                val id = type.variants[index]
                // A positional payload has no name token. D03 then uses the construct that caused it.
                val fields = declared[index].fields.mapIndexed { position, payload ->
                    val origin = node.fields.getOrNull(position)?.place?.declaredName() ?: node.place.generated()
                    field(payload.name, payload.type, FieldOwner.Variant(id), origin)
                }
                VariantSymbol(id, node.name, fields, node.place.declaredName())
            }
            SumDefinition(symbol, NonEmpty(variants), type.node.place.construct())
        }
    }

    private fun field(name: String, type: TypeSign, owner: FieldOwner, origin: NodeOrigin) =
        FieldSymbol(ids.nextFieldId(), name, valueType(type), owner, origin)

    private fun valueType(type: TypeSign): ValueType = when (type) {
        context.intType -> IntType
        context.longType -> LongType
        context.doubleType -> DoubleType
        context.booleanType -> BooleanType
        context.stringType -> StringType
        context.unitType -> UnitType
        else -> type.elementTypeOrNull?.let { ArrayType(valueType(it)) }
            // Comparing the whole type keeps a type parameter from passing for a definition of the same name.
            ?: registered[type.name]?.takeIf { type == context.findType(type.name) }?.valueType
            ?: error("No concrete definition for ${type.render()}")
    }

    private sealed interface RegisteredType {
        val valueType: ValueType

        class Product(val node: DeclareProductTypeASTNode, override val valueType: ProductType) : RegisteredType
        class Sum(
            val node: DeclareSumTypeASTNode,
            override val valueType: SumType,
            val variants: List<VariantId>,
        ) : RegisteredType
    }
}
