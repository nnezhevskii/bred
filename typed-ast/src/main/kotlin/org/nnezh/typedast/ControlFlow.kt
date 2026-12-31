package org.nnezh.typedast

class ReturnExpression(val value: TypedExpression, origin: NodeOrigin) : TypedExpression(NeverType, origin)

class BreakExpression(val value: TypedExpression, origin: NodeOrigin) : TypedExpression(NeverType, origin)

class BlockExpression private constructor(
    origin: NodeOrigin,
    val expressions: List<TypedExpression>
) : TypedExpression(blockType(expressions), origin) {
    constructor(expressions: List<TypedExpression>, origin: NodeOrigin, discardResult: Boolean = false) :
        this(origin, expressions.mapIndexed { index, expression ->
            if (discardResult || index != expressions.lastIndex) discard(expression) else expression
        }.immutableCopy())
}

private fun blockType(expressions: List<TypedExpression>): ExpressionType {
    if (expressions.any { it.type == NeverType }) return NeverType
    return expressions.lastOrNull()?.type ?: UnitType
}
