package org.nnezh.typedast

class CallExpression private constructor(
    val target: FunctionSymbol,
    origin: NodeOrigin,
    val arguments: List<TypedExpression>
) : TypedExpression(target.callResultType(arguments.map { it.type }), origin) {
    constructor(target: FunctionSymbol, arguments: List<TypedExpression>, origin: NodeOrigin) :
        this(target, origin, arguments.immutableCopy())
}

internal fun FunctionSymbol.callResultType(argumentTypes: List<ExpressionType>): ExpressionType {
    require(argumentTypes.size == parameterTypes.size) {
        "$name expects ${parameterTypes.size} arguments, got ${argumentTypes.size}"
    }
    var result: ExpressionType = returnType
    argumentTypes.forEachIndexed { index, actual ->
        val expected = parameterTypes[index]
        require(actual.isCompatibleWith(expected)) {
            "$name argument ${index + 1} expects $expected, got $actual"
        }
        if (actual == NeverType) result = NeverType
    }
    return result
}

internal fun ExpressionType.needsDiscard() = this != UnitType && this != NeverType

fun discard(value: TypedExpression): TypedExpression =
    if (value.type.needsDiscard()) DiscardExpression(value) else value

class DiscardExpression(val value: TypedExpression) : TypedExpression(UnitType, when (val origin = value.origin) {
    is NodeOrigin.Source -> NodeOrigin.Synthetic(origin.span)
    is NodeOrigin.Synthetic -> origin
    is NodeOrigin.External -> error("An expression cannot have an external origin")
}) {
    init {
        require(value.type.needsDiscard()) { "Cannot wrap ${value.type} in DiscardExpression" }
    }
}
