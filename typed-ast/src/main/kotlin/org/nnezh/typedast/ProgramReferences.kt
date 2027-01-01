package org.nnezh.typedast

/** Built only after all declaration IDs have been checked for uniqueness. */
internal class ProgramReferences(private val program: TypedProgram, declarations: List<VariableSymbol>) {
    private val variables = declarations.associateBy { it.id }
    private val visible = mutableSetOf<VariableId>()
    private val functions = (program.functions.map { it.symbol } + program.externals.map { it.symbol })
        .associateBy { it.id }
    private val types = program.types.associateBy { it.symbol.id }
    private val sums = program.types.filterIsInstance<SumDefinition>()
    private val productFields = program.types.filterIsInstance<ProductDefinition>()
        .flatMap { it.fields }.associateBy { it.id }

    fun validate() {
        for (definition in program.types) {
            when (definition) {
                is ProductDefinition -> {
                    for (field in definition.fields) {
                        val owner = field.owner
                        require(owner is FieldOwner.Product && owner.type.matches(definition.symbol)) {
                            "Wrong product owner for ${field.name}"
                        }
                        checkType(field.type)
                    }
                }
                is SumDefinition -> for (variant in definition.variants) {
                    for (field in variant.fields) {
                        require(field.owner == FieldOwner.Variant(variant.id)) { "Wrong variant owner for ${field.name}" }
                        checkType(field.type)
                    }
                }
            }
        }
        variables.values.forEach { checkType(it.type) }
        for (function in functions.values) {
            function.parameterTypes.forEach(::checkType)
            checkType(function.returnType)
        }
        // IDs are unique across scopes, so leaving a scope cannot hide an outer symbol.
        fun bind(symbol: VariableSymbol) { visible.add(symbol.id) }
        fun leave(symbol: VariableSymbol) { visible.remove(symbol.id) }
        for (global in program.globals) {
            global.walk(::bind, { checkExpression(it, null) }, ::leave, VariableKind.GLOBAL)
        }
        for (function in program.functions) {
            require(function.body.type == NeverType) { "Function ${function.symbol.name} can fall through" }
            function.parameters.forEach(::bind)
            function.body.walk(::bind, { checkExpression(it, function.symbol) }, ::leave)
            function.parameters.forEach(::leave)
        }
    }

    private inline fun <reified T : TypeDefinition> definition(symbol: TypeSymbol): T {
        val declared = types[symbol.id]
        require(declared is T && declared.symbol.matches(symbol)) { "Unknown or inconsistent type ${symbol.name}" }
        return declared
    }

    // Stop at the nominal reference. Its fields are checked separately, including array cycles.
    private fun checkType(type: ValueType) {
        when (type) {
            is ProductType -> definition<ProductDefinition>(type.symbol)
            is SumType -> definition<SumDefinition>(type.symbol)
            is ArrayType -> checkType(type.elementType)
            IntType, LongType, DoubleType, StringType, BooleanType, UnitType -> Unit
        }
    }

    private fun checkVariable(symbol: VariableSymbol) {
        val declared = variables[symbol.id]
        require(declared != null && declared.name == symbol.name && declared.origin == symbol.origin &&
            declared.kind == symbol.kind && declared.isReassignable == symbol.isReassignable &&
            declared.type.matches(symbol.type)) { "Unknown or inconsistent variable ${symbol.name}" }
        require(symbol.id in visible) { "Variable ${symbol.name} is out of scope" }
    }

    private fun checkFunction(symbol: FunctionSymbol) {
        val declared = functions[symbol.id]
        require(declared != null && declared.name == symbol.name && declared.origin == symbol.origin &&
            declared.returnType.matches(symbol.returnType) && declared.parameterTypes.size == symbol.parameterTypes.size &&
            declared.parameterTypes.indices.all { declared.parameterTypes[it].matches(symbol.parameterTypes[it]) }) {
            "Unknown or inconsistent function ${symbol.name}"
        }
    }

    private fun checkField(field: FieldSymbol) {
        require(productFields[field.id]?.matches(field) == true) { "Unknown or inconsistent field ${field.name}" }
    }

    private fun checkTarget(target: TypedLValue) {
        when (target) {
            is VariableTarget -> checkVariable(target.symbol)
            is FieldTarget -> {
                checkVariable(target.root)
                target.path.forEach(::checkField)
                val owner = target.path.last().owner as FieldOwner.Product // Guaranteed by FieldTarget.
                require(definition<ProductDefinition>(owner.type).mutable) { "Immutable product ${owner.type.name}" }
            }
            is ArrayElementTarget -> Unit // Both operands are visited by walk.
        }
    }

    private fun checkExpression(expression: TypedExpression, function: FunctionSymbol?) {
        when (expression) {
            is ReturnExpression -> {
                requireNotNull(function) { "Return outside a function" }
                require(expression.value.type.isCompatibleWith(function.returnType)) {
                    "Wrong return type in ${function.name}: expected ${function.returnType}, got ${expression.value.type}"
                }
            }
            is VariableReference -> checkVariable(expression.symbol)
            is CallExpression -> checkFunction(expression.target)
            is FieldAccess -> checkField(expression.field)
            is AssignmentExpression -> checkTarget(expression.target)
            is ProductConstruction -> {
                val product = definition<ProductDefinition>(expression.product.symbol)
                checkInitializers(product.fields, FieldOwner.Product(product.symbol), expression.initializers)
            }
            is SumConstruction -> definition<SumDefinition>(expression.sum.symbol).requireVariant(expression.variant)
            is MatchExpression -> checkPatterns(expression.subject.type, expression.branches, sums)
            else -> Unit // Other expressions derive their types from their declarations or children.
        }
    }
}
