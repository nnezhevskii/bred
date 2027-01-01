package org.nnezh.typedast

sealed class VariableDeclaration(val symbol: VariableSymbol, type: ExpressionType, origin: NodeOrigin) :
    TypedExpression(type, origin)

class DeclarationExpression(symbol: VariableSymbol, val initializer: TypedExpression, origin: NodeOrigin) :
    VariableDeclaration(symbol, declarationType(symbol, symbol.type, sequenceOf(initializer.type)), origin)

sealed class ArrayInitializer(val origin: NodeOrigin) {
    init {
        require(origin !is NodeOrigin.External) { "An array initializer cannot have an external origin" }
    }
}

class Explicit(elements: List<TypedExpression>, origin: NodeOrigin) : ArrayInitializer(origin) {
    val elements = elements.immutableCopy()
}

class Uninitialized(origin: NodeOrigin) : ArrayInitializer(origin)

class StaticArrayDeclaration(
    symbol: VariableSymbol,
    val size: Int,
    val initializer: ArrayInitializer,
    origin: NodeOrigin
) : VariableDeclaration(symbol, staticArrayType(symbol, size, initializer), origin)

private fun staticArrayType(symbol: VariableSymbol, size: Int, initializer: ArrayInitializer): ExpressionType {
    require(symbol.type is ArrayType) { "Expected array type for ${symbol.name}" }
    require(!symbol.isReassignable) { "Static array ${symbol.name} cannot be reassignable" }
    require(size >= 0) { "Negative array size: $size" }
    val types = when (initializer) {
        is Uninitialized -> emptySequence()
        is Explicit -> {
            require(initializer.elements.size == size) { "Expected $size elements, got ${initializer.elements.size}" }
            initializer.elements.asSequence().map { it.type }
        }
    }
    return declarationType(symbol, symbol.type.elementType, types)
}

internal fun declarationType(
    symbol: VariableSymbol,
    expected: ValueType,
    initializers: Sequence<ExpressionType>
): ExpressionType {
    require(symbol.kind == VariableKind.LOCAL || symbol.kind == VariableKind.GLOBAL) {
        "Invalid declaration kind: ${symbol.kind}"
    }
    var result: ExpressionType = UnitType
    for (actual in initializers) {
        require(actual == NeverType || expected.matches(actual)) { "Expected $expected for ${symbol.name}, got $actual" }
        if (actual == NeverType) result = NeverType
    }
    require(symbol.kind != VariableKind.GLOBAL || result == UnitType) { "Global declaration must complete normally" }
    return result
}
