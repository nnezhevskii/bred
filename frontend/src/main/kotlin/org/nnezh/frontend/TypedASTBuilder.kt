package org.nnezh.frontend

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import org.nnezh.SemanticDiagnosticFormatter
import org.nnezh.SemanticErrorType
import org.nnezh.bred.ast.*
import org.nnezh.bred.common.CallTargetKind
import org.nnezh.bred.common.FunctionSignature
import org.nnezh.bred.common.ResolvedCallTarget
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

/** C08. The right operand is evaluated only in its arm. An outer discard applies to the whole result. */
internal fun shortCircuit(
    and: Boolean, left: TypedExpression, right: TypedExpression, place: NodeOrigin, operator: NodeOrigin,
): MatchExpression {
    // Match does not compare its arms after a subject of type Never.
    require(right.type.isCompatibleWith(BooleanType)) { "Expected a Boolean operand, got ${right.type}" }
    val constant = BooleanLiteral(!and, operator)
    val selected = MatchBranch(ValuePattern(BooleanLiteral(true, operator), operator), if (and) right else constant, operator)
    val otherwise = MatchBranch(ElsePattern(operator), if (and) constant else right, operator)
    return MatchExpression(left, NonEmpty(listOf(selected, otherwise)), place)
}

/** A concrete function without its body, which is built only after every signature exists. */
internal class FunctionHeader(val symbol: FunctionSymbol, val parameters: List<VariableSymbol>, val origin: NodeOrigin)

/** Everything that bodies can refer to except globals, in the order of R3 and of the external profile. */
internal class ConcreteDeclarations(
    val types: List<TypeDefinition>,
    val functions: List<FunctionHeader>,
    val externals: List<ExternalFunction>,
)

internal fun valueLayoutError(definitions: List<TypeDefinition>): Diagnostic? {
    val ids = mutableSetOf<TypeId>()
    check(definitions.all { ids.add(it.symbol.id) }) { "Duplicate TypeId before layout validation" }
    val cycle = findValueLayoutCycle(definitions) ?: return null
    return Diagnostic(
        DiagnosticCode.CYCLIC_VALUE_LAYOUT,
        "Value layout cycle: ${cycle.joinToString(" -> ") { it.name }}",
        cycle.first().origin,
    )
}

/** Builds declarations or the first complete test program from one session. Use once. */
internal class TypedASTBuilder(private val session: FrontendSession) {
    private val context = session.context
    private val ids = SymbolIds()
    private val registered = linkedMapOf<String, RegisteredType>()
    private val variables = hashMapOf<SymbolId, VariableSymbol>()
    private val functions = hashMapOf<FunctionSignature, FunctionSymbol>()
    private val types = hashMapOf<TypeSymbol, TypeDefinition>()

    /** The concrete declarations, or the source errors that prevent them. */
    fun buildDeclarations(): Either<NonEmpty<Diagnostic>, ConcreteDeclarations> {
        val errors = selectedCallErrors()
        if (errors.isNotEmpty()) return NonEmpty(errors).left()

        session.root.types.forEach(::register)
        val definitions = registered.values.map(::define)
        valueLayoutError(definitions)?.let { return NonEmpty(listOf(it)).left() }
        return ConcreteDeclarations(
            definitions,
            session.root.functions.map(::declare),
            declareExternals(),
        ).right()
    }

    /** Test route without globals or warnings. */
    fun buildFirstFunction(): Either<NonEmpty<Diagnostic>, TypedProgram> {
        check(session.root.globalVariables.isEmpty() && session.analysis.warnings.isEmpty())
        return buildProgram()
    }

    fun buildWithVariables(): FrontendResult = frontendBoundary {
        val warnings = session.analysis.warnings.map {
            check(it.type == SemanticErrorType.VARIABLE_OVERSHADOW)
            Warning(DiagnosticCode.VARIABLE_OVERSHADOW, SemanticDiagnosticFormatter().format(it), it.where.place.declaredSymbol())
        }
        buildProgram().fold({ FrontendResult.Failure(it, warnings) }, { FrontendResult.Success(it, warnings) })
    }

    private fun buildProgram(): Either<NonEmpty<Diagnostic>, TypedProgram> = buildDeclarations().map { declarations ->
        val root = session.root
        check(root.typeClasses.isEmpty() && root.instances.isEmpty())
        declarations.types.associateByTo(types) { it.symbol }
        val globals = root.globalVariables.map {
            check(!it.isMutable)
            val type = checkNotNull(it.type)
            val size = it.size
            if (size == null) declaration(it, it.name, type, false, VariableKind.GLOBAL, checkNotNull(it.expression))
            else staticArray(it, it.name, type, size, VariableKind.GLOBAL, it.expression)
        }
        val definitions = root.functions.zip(declarations.functions) { node, header ->
            val source = node.body
            val result = header.symbol.returnType
            val body = functionBody(statements(source, result), result, source.place)
            FunctionDefinition(header.symbol, header.parameters, body, header.origin)
        }
        TypedProgram(declarations.types, globals, definitions, declarations.externals)
    }

    private fun statements(node: BlockAstNode, result: ValueType): List<TypedExpression> =
        node.statements.mapNotNull { statement ->
            when (statement) {
                is CallFunctionStatementAstNode -> expression(statement.expression)
                is ArrayDeclarationASTNode -> staticArray(
                    statement, statement.name, statement.type, statement.size, VariableKind.LOCAL, statement.expression,
                )
                is BlockAstNode -> block(statement, result)
                is IfStatementAstNode -> ifMatch(statement, result)
                is WhenStatementAstNode -> whenMatch(statement.expression, result)
                is WhileStatementAstNode -> whileLoop(statement, result)
                is ForStatementAstNode -> block(statement.desugaredContent, result)
                is ScalarVariableInitializationASTNode -> declaration(
                    statement, statement.name, statement.type, statement.isMutable, VariableKind.LOCAL, statement.expression,
                )
                is AssignmentStatementAstNode -> {
                    val target = when (val left = statement.lValue) {
                        is VariableExpressionASTNode -> VariableTarget(variable(left), left.place.construct())
                        is FieldAccessChainExpressionASTNode -> {
                            val root = variable(left)
                            val fields = mutableListOf<FieldSymbol>()
                            walkFields(left, root) { _, field, _ -> fields.add(field) }
                            FieldTarget(root, NonEmpty(fields), left.place.construct())
                        }
                        is ArrayElementAccessASTNode ->
                            ArrayElementTarget(arrayReference(left), expression(left.index), left.place.construct())
                        else -> error("Unsupported test assignment: ${left::class.simpleName}")
                    }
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
            }
        }

    private fun block(node: BlockAstNode, result: ValueType) =
        BlockExpression(statements(node, result), node.place.construct(), discardResult = true)

    /** The source has neither patterns nor branches, so both take the whole `if` as a synthetic place. */
    private fun ifMatch(node: IfStatementAstNode, result: ValueType): MatchExpression {
        val generated = node.place.generated()
        val condition = expression(node.condition)
        val yes = MatchBranch(ValuePattern(BooleanLiteral(true, generated), generated), block(node.thenBlock, result), generated)
        val no = node.elseBlock?.let { MatchBranch(ElsePattern(generated), block(it, result), generated) }
            ?: missingElse(node.place)
        return MatchExpression(condition, NonEmpty(listOf(yes, no)), node.place.construct(), discardResult = true)
    }

    /** Each iteration starts with the check. Its exit belongs to this loop, also when the condition is `true`. */
    private fun whileLoop(node: WhileStatementAstNode, result: ValueType): LoopExpression {
        val place = node.place.generated()
        val check = node.condition.place.generated()
        val leave = MatchBranch(
            ValuePattern(BooleanLiteral(false, check), check), BreakExpression(UnitLiteral(check), check), check,
        )
        val stay = MatchBranch(ElsePattern(check), UnitLiteral(check), check)
        val test = MatchExpression(expression(node.condition), NonEmpty(listOf(leave, stay)), check, discardResult = true)
        // The parser wraps the body and the step of a `for`. They follow the check directly.
        val repeated = if (node.place.synthetic) statements(node.bodyBlock, result) else listOf(block(node.bodyBlock, result))
        return LoopExpression(BlockExpression(listOf(test) + repeated, place, discardResult = true), place)
    }

    private fun whenMatch(node: WhenExpressionASTNode, result: ValueType): MatchExpression {
        val subject = expression(node.subject)
        val written = node.branches.map { branch ->
            val pattern = when (val condition = branch.condition) {
                null -> ElsePattern(branch.place.elseToken())
                else -> variantPattern(condition, subject.type) ?: ValuePattern(expression(condition), condition.place.construct())
            }
            MatchBranch(pattern, block(branch.bodyBlock, result), branch.place.construct())
        }
        // Analysis requires every variant of a sum without else, so there an added branch could only hide a defect.
        val complete = subject.type is SumType || written.last().pattern is ElsePattern ||
            written.mapNotNull { ((it.pattern as? ValuePattern)?.value as? BooleanLiteral)?.value }.toSet().size == 2
        val branches = if (complete) written else written + missingElse(node.place)
        val sums = types.values.filterIsInstance<SumDefinition>()
        return MatchExpression(subject, NonEmpty(branches), node.place.construct(), discardResult = true, sums = sums)
    }

    /** Null when analysis treated the pattern as an ordinary value. A bare variant checks only the tag. */
    private fun variantPattern(node: ExpressionASTNode, subject: ExpressionType): VariantPattern? {
        val selected = session.analysis.resolvedVariants[node] ?: return null
        val sum = types.getValue((subject as SumType).symbol) as SumDefinition
        check(sum.symbol.name == selected.ownerTypeName) { "Variant ${selected.name} belongs to ${selected.ownerTypeName}" }
        // Both lists follow the declaration, so the tag is the position of the variant.
        val variant = sum.variants[selected.tag]
        val written = (node as? FunctionCallExpressionASTNode)?.arguments.orEmpty()
        val bindings = written.zip(variant.fields) { binding, field ->
            val name = (binding as VariableExpressionASTNode).token.lexeme
            val origin = binding.place.declaredName()
            val symbol = VariableSymbol(ids.nextVariableId(), name, field.type, false, VariableKind.PATTERN_BINDING, origin)
            registerVariable(binding, symbol)
            PatternBinding(field, symbol, origin)
        }
        return VariantPattern(variant, bindings, node.place.construct())
    }

    private fun missingElse(place: NodeLocation): MatchBranch {
        val end = place.afterEnd()
        return MatchBranch(ElsePattern(end), UnitLiteral(end), end)
    }

    private fun arrayReference(node: ArrayElementAccessASTNode) =
        VariableReference(variable(node), node.place.declaredName())

    private fun staticArray(
        node: ASTNode, name: String, type: TypeSign, size: Int, kind: VariableKind, initializer: ExpressionASTNode?,
    ): StaticArrayDeclaration {
        val place = node.place
        val list = place.copy(range = checkNotNull(place.initializer))
        val contents = when (initializer) {
            null -> Uninitialized(list.generated())
            is ArrayInitializationExpressionASTNode -> Explicit(initializer.args.map(::expression), list.construct())
            else -> error("Expected array initializer for $name")
        }
        // Match the analyzer's asArrayType: Array<Int>[2] still declares an Array<Int>.
        val arrayType = if (type.isArray) type else context.arrayOf(type)
        val symbol = VariableSymbol(ids.nextVariableId(), name, valueType(arrayType), false, kind, place.declaredName())
        registerVariable(node, symbol)
        return StaticArrayDeclaration(symbol, size, contents, place.construct())
    }

    private fun declaration(
        node: ASTNode, name: String, type: TypeSign, mutable: Boolean, kind: VariableKind, initializer: ExpressionASTNode,
    ): DeclarationExpression {
        val value = expression(initializer)
        val symbol = VariableSymbol(ids.nextVariableId(), name, valueType(type), mutable, kind, node.place.declaredSymbol())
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
            is ArrayElementAccessASTNode -> ArrayElementAccess(arrayReference(node), expression(node.index), origin)
            is FieldAccessChainExpressionASTNode -> {
                val root = variable(node)
                var read: TypedExpression = VariableReference(root, node.place.declaredName())
                walkFields(node, root) { owner, field, part ->
                    val range = node.place.range.copy(end = checkNotNull(part.nameRange).end)
                    read = FieldAccess(read, field, owner, node.place.copy(range = range).construct())
                }
                read
            }
            is FunctionCallExpressionASTNode ->
                call(session.analysis.resolvedCalls.getValue(node), node.arguments.map(::expression), origin)
            is VariableExpressionASTNode -> session.analysis.resolvedCalls[node]?.let { call(it, emptyList(), origin) }
                ?: VariableReference(variable(node), origin)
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
                    BinaryOperator.And, BinaryOperator.Or -> null
                }
                val left = expression(node.left)
                val right = expression(node.right)
                if (operation != null) BinaryExpression(operation, left, right, origin)
                else {
                    val token = node.place.copy(range = checkNotNull(node.operator.range)).generated()
                    shortCircuit(node.operator.kind == BinaryOperator.And, left, right, node.place.generated(), token)
                }
            }
            else -> error("Unsupported test expression: ${node::class.simpleName}")
        }
        check(result.type == type)
        return result
    }

    private fun walkFields(
        node: FieldAccessChainExpressionASTNode,
        root: VariableSymbol,
        visit: (ProductDefinition, FieldSymbol, NodeLocation) -> Unit,
    ) {
        var type = root.type
        var part = node.next
        while (part != null) {
            val owner = types.getValue((type as ProductType).symbol) as ProductDefinition
            val name = part.root
            val field = owner.fields.single { it.name == name }
            visit(owner, field, part.place)
            type = field.type
            part = part.next
        }
    }

    private fun call(target: ResolvedCallTarget, arguments: List<TypedExpression>, origin: NodeOrigin): TypedExpression {
        fun initializers(fields: List<FieldSymbol>): List<FieldInitializer> {
            check(fields.size == arguments.size)
            return fields.zip(arguments) { field, argument -> FieldInitializer(field, argument, argument.origin) }
        }

        val signature = target.signature
        return when (target.kind) {
            CallTargetKind.FUNCTION -> CallExpression(functions.getValue(signature), arguments, origin)
            CallTargetKind.PRODUCT_CONSTRUCTOR -> {
                val product = valueType(signature.resultType) as ProductType
                val definition = types.getValue(product.symbol) as ProductDefinition
                ProductConstruction(definition, initializers(definition.fields), origin)
            }
            CallTargetKind.SUM_CONSTRUCTOR -> {
                val sum = valueType(signature.resultType) as SumType
                val definition = types.getValue(sum.symbol) as SumDefinition
                val variant = definition.variants.single { it.name == signature.name }
                SumConstruction(definition, variant, initializers(variant.fields), origin)
            }
        }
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
        // The legacy route rejects G-14 and value-position when only at TAC generation.
        // On this test route classify these invalid statement positions as PARSER/SYNTAX_ERROR
        // before normalization can turn them into valid discarded expressions.
        fun invalidStatement(node: ASTNode, parent: ASTNode?): Diagnostic? {
            if (node is WhenExpressionASTNode && parent !is WhenStatementAstNode) {
                return Diagnostic(DiagnosticCode.SYNTAX_ERROR, "Expected when in statement position", node.place.construct())
            }
            if (node is CallFunctionStatementAstNode && node.expression !is FunctionCallExpressionASTNode) {
                return Diagnostic(DiagnosticCode.SYNTAX_ERROR, "Expected a call statement", node.expression.place.construct())
            }
            return node.children().firstNotNullOfOrNull { invalidStatement(it, node) }
        }
        invalidStatement(session.root, null)?.let { return listOf(it) }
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
        val args = node.arguments.map { if (it.isArray) context.arrayOf(it.type) else it.type }
        check(functions.put(FunctionSignature(node.name, args, node.result), symbol) == null)
        return FunctionHeader(symbol, parameters, node.place.construct())
    }

    private fun declareExternals(): List<ExternalFunction> {
        val signatures = context.externFunctionSignatures
        check(signatures.size == session.externalProviders.size) { "Every external function needs a provider" }
        return signatures.zip(session.externalProviders) { signature, provider ->
            val origin = NodeOrigin.External(provider)
            val parameterTypes = signature.args.map(::valueType)
            val symbol = FunctionSymbol(ids.nextFunctionId(), signature.name, parameterTypes, valueType(signature.resultType), origin)
            check(functions.put(signature, symbol) == null)
            ExternalFunction(symbol, origin)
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
