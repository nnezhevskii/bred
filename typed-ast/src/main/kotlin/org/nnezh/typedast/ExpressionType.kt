package org.nnezh.typedast

sealed interface ExpressionType
sealed interface ValueType : ExpressionType

data object IntType : ValueType
data object LongType : ValueType
data object DoubleType : ValueType
data object BooleanType : ValueType
data object StringType : ValueType
data object UnitType : ValueType

data class ArrayType(val elementType: ValueType) : ValueType
data class ProductType(val symbol: TypeSymbol) : ValueType
data class SumType(val symbol: TypeSymbol) : ValueType

data object NeverType : ExpressionType

fun ExpressionType.isCompatibleWith(expected: ExpressionType): Boolean =
    this == NeverType || this == expected

/** Returns Never for no normal exits. Distinct value types have no common type. */
fun inferCommonType(types: Iterable<ExpressionType>): ExpressionType {
    var result: ExpressionType = NeverType
    for (type in types) {
        if (result == NeverType) result = type
        else require(type.isCompatibleWith(result)) { "Incompatible types: $result and $type" }
    }
    return result
}
