package org.nnezh.typedast

sealed class TypedExpression(val type: ExpressionType, val origin: NodeOrigin) {
    init {
        require(origin !is NodeOrigin.External) { "An expression cannot have an external origin" }
    }
}

class IntLiteral(val value: Int, origin: NodeOrigin) : TypedExpression(IntType, origin)
class LongLiteral(val value: Long, origin: NodeOrigin) : TypedExpression(LongType, origin)
class DoubleLiteral(val value: Double, origin: NodeOrigin) : TypedExpression(DoubleType, origin)
class BooleanLiteral(val value: Boolean, origin: NodeOrigin) : TypedExpression(BooleanType, origin)
class UnitLiteral(origin: NodeOrigin) : TypedExpression(UnitType, origin)

class StringLiteral(val value: String, origin: NodeOrigin) : TypedExpression(StringType, origin) {
    init {
        var index = 0
        while (index < value.length) {
            val char = value[index]
            if (char.isSurrogate()) {
                require(char.isHighSurrogate() && value.getOrNull(index + 1)?.isLowSurrogate() == true) {
                    "Unpaired surrogate at UTF-16 offset $index"
                }
                index++
            }
            index++
        }
    }
}

class VariableReference(val symbol: VariableSymbol, origin: NodeOrigin) : TypedExpression(symbol.type, origin)
