package org.nnezh.typedast

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ExpressionTypeTest {
    private val origin = NodeOrigin.Source(SourceSpan("type.bred", Position(1, 1, 0), Position(1, 2, 1)))
    private fun symbol(id: Int, name: String) = TypeSymbol(TypeId(id), name, origin)

    @Test
    fun inferCommonTypeIgnoresNeverInEitherOrder() {
        assertEquals(NeverType, inferCommonType(emptyList()))
        assertEquals(NeverType, inferCommonType(listOf(NeverType, NeverType)))
        assertEquals(IntType, inferCommonType(listOf(IntType, NeverType)))
        assertEquals(IntType, inferCommonType(listOf(NeverType, IntType, IntType)))
    }

    @Test
    fun compatibilityIsDirectionalAndDoesNotWidenNumbers() {
        val values = listOf(IntType, LongType, DoubleType, BooleanType, StringType, UnitType)
        for (actual in values) {
            assertTrue(NeverType.isCompatibleWith(actual))
            assertFalse(actual.isCompatibleWith(NeverType))
            for (expected in values) {
                assertEquals(actual == expected, actual.isCompatibleWith(expected))
            }
        }
        assertThrows(IllegalArgumentException::class.java) { inferCommonType(listOf(IntType, NeverType, LongType)) }
        assertThrows(IllegalArgumentException::class.java) { inferCommonType(listOf(DoubleType, IntType)) }
    }

    @Test
    fun nominalTypesUseSymbolIdentityAndKind() {
        // Two empty products have the same shape. Only the declaration IDs distinguish them.
        val first = ProductType(symbol(1, "Point"))
        val second = ProductType(symbol(2, "Point"))
        val alias = ProductType(symbol(1, "Renamed"))
        assertEquals(first, inferCommonType(listOf(first, alias)))
        assertFalse(first.isCompatibleWith(second))
        assertThrows(IllegalArgumentException::class.java) { inferCommonType(listOf(first, second)) }
        assertFalse(first.isCompatibleWith(SumType(first.symbol)))
        assertEquals(SumType(first.symbol), SumType(alias.symbol))
        assertNotEquals(SumType(first.symbol), SumType(second.symbol))
        assertFalse(ProductType(symbol(3, "Int")).isCompatibleWith(IntType))
        assertFalse(ProductType(symbol(4, "Never")).isCompatibleWith(IntType))
    }

    @Test
    fun arraysDependOnlyOnElementType() {
        val empty = ArrayType(IntType) to 0
        val five = ArrayType(IntType) to 5
        assertEquals(empty.first, five.first)
        assertEquals(empty.first, inferCommonType(listOf(empty.first, five.first)))
        assertFalse(empty.first.isCompatibleWith(ArrayType(LongType)))
        assertEquals(ArrayType(ArrayType(IntType)), ArrayType(five.first))
    }

    @Test
    fun unitCanBeStoredButNeverCannot() {
        val unit: ValueType = UnitType
        assertEquals(unit, ArrayType(unit).elementType)
        val never: ExpressionType = NeverType
        assertFalse(never is ValueType)
        assertEquals(UnitType, inferCommonType(listOf(never, unit)))
    }
}
