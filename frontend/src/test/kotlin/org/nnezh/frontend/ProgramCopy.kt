package org.nnezh.frontend

import org.nnezh.typedast.*

/** Rebuilds a program with new symbols. A test overrides one function to get a copy with one difference. */
internal open class ProgramCopy(private val source: TypedProgram) {
    private val types = hashMapOf<TypeId, TypeSymbol>()
    private val variants = hashMapOf<VariantId, VariantSymbol>()
    private val fields = hashMapOf<FieldId, FieldSymbol>()
    private val functions = hashMapOf<FunctionId, FunctionSymbol>()
    private val variables = hashMapOf<VariableId, VariableSymbol>()
    private val definitions by lazy { source.types.map(::definition) }

    protected open fun number(id: Int): Int = id
    protected open fun name(symbol: Symbol<*>, name: String): String = name
    protected open fun origin(old: NodeOrigin): NodeOrigin = old
    protected open fun mutable(definition: ProductDefinition): Boolean = definition.mutable

    fun build() = TypedProgram(
        definitions,
        source.globals.map { expression(it) as VariableDeclaration },
        source.functions.map { FunctionDefinition(function(it.symbol), it.parameters.map(::variable), expression(it.body), origin(it.origin)) },
        source.externals.map { ExternalFunction(function(it.symbol), origin(it.origin)) },
    )

    private fun type(old: TypeSymbol) =
        types.getOrPut(old.id) { TypeSymbol(TypeId(number(old.id.value)), name(old, old.name), origin(old.origin)) }

    private fun type(old: ValueType): ValueType = when (old) {
        is ArrayType -> ArrayType(type(old.elementType))
        is ProductType -> ProductType(type(old.symbol))
        is SumType -> SumType(type(old.symbol))
        IntType, LongType, DoubleType, BooleanType, StringType, UnitType -> old
    }

    private fun field(old: FieldSymbol) = fields.getOrPut(old.id) {
        val owner = when (val owner = old.owner) {
            is FieldOwner.Product -> FieldOwner.Product(type(owner.type))
            is FieldOwner.Variant -> FieldOwner.Variant(VariantId(number(owner.variant.value)))
        }
        FieldSymbol(FieldId(number(old.id.value)), name(old, old.name), type(old.type), owner, origin(old.origin))
    }

    private fun variant(old: VariantSymbol) = variants.getOrPut(old.id) {
        VariantSymbol(VariantId(number(old.id.value)), name(old, old.name), old.fields.map(::field), origin(old.origin))
    }

    private fun definition(old: TypeDefinition): TypeDefinition = when (old) {
        is ProductDefinition -> ProductDefinition(type(old.symbol), old.fields.map(::field), mutable(old), origin(old.origin))
        is SumDefinition -> SumDefinition(type(old.symbol), NonEmpty(old.variants.map(::variant)), origin(old.origin))
    }

    private inline fun <reified T : TypeDefinition> definition(old: TypeSymbol): T =
        definitions.single { it.symbol === type(old) } as T

    protected fun function(old: FunctionSymbol) = functions.getOrPut(old.id) {
        val id = FunctionId(number(old.id.value))
        FunctionSymbol(id, name(old, old.name), old.parameterTypes.map(::type), type(old.returnType), origin(old.origin))
    }

    protected fun variable(old: VariableSymbol) = variables.getOrPut(old.id) {
        val id = VariableId(number(old.id.value))
        VariableSymbol(id, name(old, old.name), type(old.type), old.isReassignable, old.kind, origin(old.origin))
    }

    private fun initializers(old: List<FieldInitializer>) =
        old.map { FieldInitializer(field(it.field), expression(it.value), origin(it.origin)) }

    private fun target(old: TypedLValue): TypedLValue = when (old) {
        is VariableTarget -> VariableTarget(variable(old.symbol), origin(old.origin))
        is FieldTarget -> FieldTarget(variable(old.root), NonEmpty(old.path.map(::field)), origin(old.origin))
        is ArrayElementTarget -> ArrayElementTarget(expression(old.array), expression(old.index), origin(old.origin))
    }

    private fun pattern(old: TypedPattern): TypedPattern = when (old) {
        is ValuePattern -> ValuePattern(expression(old.value), origin(old.origin))
        is VariantPattern -> VariantPattern(
            variant(old.variant), old.bindings.map { PatternBinding(field(it.field), variable(it.variable), origin(it.origin)) }, origin(old.origin),
        )
        is ElsePattern -> ElsePattern(origin(old.origin))
    }

    protected open fun expression(old: TypedExpression): TypedExpression = when (old) {
        is IntLiteral -> IntLiteral(old.value, origin(old.origin))
        is LongLiteral -> LongLiteral(old.value, origin(old.origin))
        is DoubleLiteral -> DoubleLiteral(old.value, origin(old.origin))
        is BooleanLiteral -> BooleanLiteral(old.value, origin(old.origin))
        is StringLiteral -> StringLiteral(old.value, origin(old.origin))
        is UnitLiteral -> UnitLiteral(origin(old.origin))
        is VariableReference -> VariableReference(variable(old.symbol), origin(old.origin))
        is DeclarationExpression -> DeclarationExpression(variable(old.symbol), expression(old.initializer), origin(old.origin))
        is StaticArrayDeclaration -> StaticArrayDeclaration(variable(old.symbol), old.size, when (val list = old.initializer) {
            is Explicit -> Explicit(list.elements.map(::expression), origin(list.origin))
            is Uninitialized -> Uninitialized(origin(list.origin))
        }, origin(old.origin))
        is AssignmentExpression -> AssignmentExpression(target(old.target), expression(old.value), origin(old.origin))
        is BlockExpression -> BlockExpression(old.expressions.map(::expression), origin(old.origin))
        is LoopExpression -> LoopExpression(expression(old.body) as BlockExpression, origin(old.origin))
        is MatchExpression -> MatchExpression(
            expression(old.subject),
            NonEmpty(old.branches.map { MatchBranch(pattern(it.pattern), expression(it.body), origin(it.origin)) }),
            origin(old.origin), sums = definitions.filterIsInstance<SumDefinition>(),
        )
        is ReturnExpression -> ReturnExpression(expression(old.value), origin(old.origin))
        is BreakExpression -> BreakExpression(expression(old.value), origin(old.origin))
        is DiscardExpression -> DiscardExpression(expression(old.value))
        is CallExpression -> CallExpression(function(old.target), old.arguments.map(::expression), origin(old.origin))
        is ProductConstruction -> ProductConstruction(definition(old.product.symbol), initializers(old.initializers), origin(old.origin))
        is SumConstruction ->
            SumConstruction(definition(old.sum.symbol), variant(old.variant), initializers(old.initializers), origin(old.origin))
        is UnaryExpression -> UnaryExpression(old.operation, expression(old.operand), origin(old.origin))
        is BinaryExpression -> BinaryExpression(old.operation, expression(old.left), expression(old.right), origin(old.origin))
        is FieldAccess -> FieldAccess(
            expression(old.receiver), field(old.field), definition((old.field.owner as FieldOwner.Product).type), origin(old.origin),
        )
        is ArrayElementAccess -> ArrayElementAccess(expression(old.array), expression(old.index), origin(old.origin))
    }
}
