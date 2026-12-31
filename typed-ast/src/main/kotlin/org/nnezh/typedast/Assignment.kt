package org.nnezh.typedast

sealed class TypedLValue(val type: ValueType, val origin: NodeOrigin) {
    init {
        require(origin !is NodeOrigin.External) { "A target cannot have an external origin" }
    }
}

class VariableTarget(val symbol: VariableSymbol, origin: NodeOrigin) : TypedLValue(symbol.type, origin) {
    init {
        require(symbol.isReassignable) { "Cannot reassign ${symbol.name}" }
    }
}

class FieldTarget(
    val root: VariableSymbol,
    val path: NonEmpty<FieldSymbol>,
    origin: NodeOrigin
) : TypedLValue(path.last().type, origin) {
    init {
        var receiver = root.type
        for (field in path) {
            val owner = field.owner
            require(owner is FieldOwner.Product && receiver.matches(ProductType(owner.type))) {
                "Wrong owner for ${field.name} in path from ${root.name}"
            }
            receiver = field.type
        }
    }
}

class ArrayElementTarget(val array: TypedExpression, val index: TypedExpression, origin: NodeOrigin) :
    TypedLValue(arrayTargetType(array.type, index.type), origin)

class ArrayElementAccess(val array: TypedExpression, val index: TypedExpression, origin: NodeOrigin) :
    TypedExpression(arrayAccessType(array.type, index.type), origin)

private fun checkIndex(index: ExpressionType) {
    require(index.isCompatibleWith(IntType)) { "Expected Int index, got $index" }
}

internal fun arrayTargetType(array: ExpressionType, index: ExpressionType): ValueType {
    require(array is ArrayType) { "Expected array target, got $array" }
    checkIndex(index)
    return array.elementType
}

internal fun arrayAccessType(array: ExpressionType, index: ExpressionType): ExpressionType {
    require(array is ArrayType || array == NeverType) { "Expected array, got $array" }
    checkIndex(index)
    return if (array is ArrayType && index != NeverType) array.elementType else NeverType
}

class AssignmentExpression(val target: TypedLValue, val value: TypedExpression, origin: NodeOrigin) :
    TypedExpression(assignmentType(target.type, (target as? ArrayElementTarget)?.index?.type, value.type), origin)

internal fun assignmentType(target: ValueType, index: ExpressionType?, value: ExpressionType): ExpressionType {
    require(value == NeverType || target.matches(value)) { "Cannot assign $value to $target" }
    return if (index == NeverType || value == NeverType) NeverType else UnitType
}
