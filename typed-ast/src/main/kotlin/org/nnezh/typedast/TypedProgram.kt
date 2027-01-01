package org.nnezh.typedast

class FunctionDefinition(
    val symbol: FunctionSymbol,
    parameters: List<VariableSymbol>,
    val body: TypedExpression,
    val origin: NodeOrigin
) {
    val parameters = parameters.immutableCopy()

    init {
        require(origin !is NodeOrigin.External && symbol.origin !is NodeOrigin.External) {
            "A function definition cannot be external"
        }
        require(this.parameters.size == symbol.parameterTypes.size) { "Wrong parameter count for ${symbol.name}" }
        this.parameters.forEachIndexed { index, parameter ->
            require(parameter.kind == VariableKind.PARAMETER && parameter.type.matches(symbol.parameterTypes[index])) {
                "Invalid parameter at position ${index + 1} of ${symbol.name}"
            }
        }
    }
}

class TypedProgram(
    types: List<TypeDefinition>,
    globals: List<VariableDeclaration>,
    functions: List<FunctionDefinition>,
    externals: List<ExternalFunction>
) {
    val types = types.immutableCopy()
    val globals = globals.immutableCopy()
    val functions = functions.immutableCopy()
    val externals = externals.immutableCopy()

    init {
        checkDeclarationIds()
        findValueLayoutCycle(this.types)?.let { cycle ->
            throw IllegalArgumentException("Value layout cycle: ${cycle.joinToString(" -> ") { it.name }}")
        }
    }
}

private fun TypedProgram.checkDeclarationIds() {
    // SymbolId equality includes the category. Only declaration sites enter this set.
    val seen = mutableSetOf<SymbolId>()
    fun declare(symbol: Symbol<*>) {
        require(seen.add(symbol.id)) { "Duplicate declaration: ${symbol.id}" }
    }

    for (definition in types) {
        declare(definition.symbol)
        when (definition) {
            is ProductDefinition -> definition.fields.forEach(::declare)
            is SumDefinition -> for (variant in definition.variants) {
                declare(variant)
                variant.fields.forEach(::declare)
            }
        }
    }
    for (global in globals) {
        require(global.symbol.kind == VariableKind.GLOBAL) { "Expected a global declaration" }
        global.visitDeclarations(::declare)
    }
    for (function in functions) {
        declare(function.symbol)
        function.parameters.forEach(::declare)
        function.body.visitDeclarations(::declare)
    }
    externals.forEach { declare(it.symbol) }
}

// Include unreachable operands and branches. A shared subtree counts once per occurrence.
private fun TypedExpression.visitDeclarations(declare: (VariableSymbol) -> Unit) {
    fun visit(child: TypedExpression) = child.visitDeclarations(declare)
    when (this) {
        is DeclarationExpression -> {
            declare(symbol)
            visit(initializer)
        }
        is StaticArrayDeclaration -> {
            declare(symbol)
            if (initializer is Explicit) initializer.elements.forEach(::visit)
        }
        is BlockExpression -> expressions.forEach(::visit)
        is LoopExpression -> visit(body)
        is MatchExpression -> {
            visit(subject)
            for (branch in branches) {
                when (val pattern = branch.pattern) {
                    is ValuePattern -> visit(pattern.value)
                    is VariantPattern -> pattern.bindings.forEach { declare(it.variable) }
                    is ElsePattern -> Unit
                }
                visit(branch.body)
            }
        }
        is ReturnExpression -> visit(value)
        is BreakExpression -> visit(value)
        is DiscardExpression -> visit(value)
        is CallExpression -> arguments.forEach(::visit)
        is ProductConstruction -> initializers.forEach { visit(it.value) }
        is SumConstruction -> initializers.forEach { visit(it.value) }
        is UnaryExpression -> visit(operand)
        is BinaryExpression -> {
            visit(left)
            visit(right)
        }
        is FieldAccess -> visit(receiver)
        is ArrayElementAccess -> {
            visit(array)
            visit(index)
        }
        is AssignmentExpression -> {
            if (target is ArrayElementTarget) {
                visit(target.array)
                visit(target.index)
            }
            visit(value)
        }
        is VariableReference, is IntLiteral, is LongLiteral, is DoubleLiteral,
        is BooleanLiteral, is StringLiteral, is UnitLiteral -> Unit
    }
}
