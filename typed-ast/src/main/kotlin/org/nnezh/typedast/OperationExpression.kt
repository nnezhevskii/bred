package org.nnezh.typedast

enum class UnaryOperation {
    NEGATE, NOT;

    internal fun resultType(operand: ExpressionType): ExpressionType {
        if (operand == NeverType) return NeverType
        val valid = when (this) {
            NEGATE -> operand.isNumeric()
            NOT -> operand == BooleanType
        }
        require(valid) { "$this does not accept $operand" }
        return operand
    }
}

enum class BinaryOperation {
    ADD, SUBTRACT, MULTIPLY, DIVIDE, REMAINDER, STRING_CONCAT,
    EQUALS, NOT_EQUALS, LESS, LESS_OR_EQUAL, GREATER, GREATER_OR_EQUAL;

    internal fun resultType(left: ExpressionType, right: ExpressionType): ExpressionType {
        // Never fits any operand slot, but the other operand must still be valid.
        val type = inferCommonType(listOf(left, right))
        if (type == NeverType) return NeverType
        val result = when (this) {
            ADD, SUBTRACT, MULTIPLY, DIVIDE -> type.takeIf { it.isNumeric() }
            REMAINDER -> type.takeIf { it == IntType || it == LongType }
            STRING_CONCAT -> type.takeIf { it == StringType }
            EQUALS, NOT_EQUALS -> BooleanType
            LESS, LESS_OR_EQUAL, GREATER, GREATER_OR_EQUAL ->
                BooleanType.takeIf { type.isNumeric() || type == StringType }
        }
        requireNotNull(result) { "$this does not accept $left and $right" }
        return if (left == NeverType || right == NeverType) NeverType else result
    }
}

private fun ExpressionType.isNumeric() = this == IntType || this == LongType || this == DoubleType

class UnaryExpression(
    val operation: UnaryOperation,
    val operand: TypedExpression,
    origin: NodeOrigin
) : TypedExpression(operation.resultType(operand.type), origin)

class BinaryExpression(
    val operation: BinaryOperation,
    val left: TypedExpression,
    val right: TypedExpression,
    origin: NodeOrigin
) : TypedExpression(operation.resultType(left.type, right.type), origin)
