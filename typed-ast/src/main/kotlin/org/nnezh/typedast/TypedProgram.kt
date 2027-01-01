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
        val variables = checkDeclarationIds()
        ProgramReferences(this, variables).validate()
        findValueLayoutCycle(this.types)?.let { cycle ->
            throw IllegalArgumentException("Value layout cycle: ${cycle.joinToString(" -> ") { it.name }}")
        }
    }
}

private fun TypedProgram.checkDeclarationIds(): List<VariableSymbol> {
    // SymbolId equality includes the category. Only declaration sites enter this set.
    val seen = mutableSetOf<SymbolId>()
    val variables = mutableListOf<VariableSymbol>()
    fun declare(symbol: Symbol<*>) {
        require(seen.add(symbol.id)) { "Duplicate declaration: ${symbol.id}" }
        if (symbol is VariableSymbol) variables.add(symbol)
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
        global.walk(declare = ::declare, declarationKind = VariableKind.GLOBAL)
    }
    for (function in functions) {
        declare(function.symbol)
        function.parameters.forEach(::declare)
        function.body.walk(declare = ::declare)
    }
    externals.forEach { declare(it.symbol) }
    return variables
}

// Include unreachable operands and branches. A shared subtree counts once per occurrence.
internal fun TypedExpression.walk(
    declare: (VariableSymbol) -> Unit = {},
    inspect: (TypedExpression) -> Unit = {},
    leave: (VariableSymbol) -> Unit = {},
    declarationKind: VariableKind? = null,
    insideLoop: Boolean = false
) {
    if (this is VariableDeclaration) {
        require(symbol.kind == declarationKind) { "Invalid declaration position for ${symbol.name}" }
    }
    inspect(this)
    fun visit(child: TypedExpression) = child.walk(declare, inspect, leave, insideLoop = insideLoop)
    when (this) {
        is DeclarationExpression -> {
            visit(initializer)
            declare(symbol)
        }
        is StaticArrayDeclaration -> {
            if (initializer is Explicit) initializer.elements.forEach(::visit)
            declare(symbol)
        }
        is BlockExpression -> {
            expressions.forEach { it.walk(declare, inspect, leave, VariableKind.LOCAL, insideLoop) }
            expressions.forEach { if (it is VariableDeclaration) leave(it.symbol) }
        }
        is LoopExpression -> body.walk(declare, inspect, leave, insideLoop = true)
        is MatchExpression -> {
            visit(subject)
            for (branch in branches) {
                val pattern = branch.pattern
                when (pattern) {
                    is ValuePattern -> visit(pattern.value)
                    is VariantPattern -> pattern.bindings.forEach { declare(it.variable) }
                    is ElsePattern -> Unit
                }
                visit(branch.body)
                if (pattern is VariantPattern) pattern.bindings.forEach { leave(it.variable) }
            }
        }
        is ReturnExpression -> visit(value)
        is BreakExpression -> {
            require(insideLoop) { "Break outside a loop" }
            visit(value)
        }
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
