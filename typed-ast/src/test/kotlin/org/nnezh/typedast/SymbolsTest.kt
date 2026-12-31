package org.nnezh.typedast

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class SymbolsTest {
    @Test
    fun eachCompilationHasFiveIndependentSequences() {
        val first = SymbolIds()
        val second = SymbolIds()

        fun checkRound(ids: SymbolIds, expected: Int) {
            assertEquals(TypeId(expected), ids.nextTypeId())
            assertEquals(VariantId(expected), ids.nextVariantId())
            assertEquals(FieldId(expected), ids.nextFieldId())
            assertEquals(FunctionId(expected), ids.nextFunctionId())
            assertEquals(VariableId(expected), ids.nextVariableId())
        }

        checkRound(first, 1)
        checkRound(first, 2)
        checkRound(second, 1)
        checkRound(first, 3)
        checkRound(second, 2)
    }

    @Test
    fun equalNumbersInDifferentCategoriesAreDistinctKeys() {
        val keys = setOf<SymbolId>(TypeId(1), VariantId(1), FieldId(1), FunctionId(1), VariableId(1))
        assertEquals(5, keys.size)
    }

    @Test
    fun typeSymbolKeysIgnoreNameAndOriginButDistinguishIds() {
        val span = SourceSpan("a.bred", Position(1, 1, 0), Position(1, 2, 1))
        val source = NodeOrigin.Source(span)
        val original = TypeSymbol(TypeId(1), "A", source)
        val index = hashMapOf(original to "found")

        val renamed = TypeSymbol(TypeId(1), "B", source)
        val relocated = TypeSymbol(TypeId(1), "A", NodeOrigin.Synthetic(span))
        for (alias in listOf(renamed, relocated)) {
            assertEquals(original, alias)
            assertEquals(original.hashCode(), alias.hashCode())
            assertEquals("found", index[alias])
        }
        assertNotEquals(original, TypeSymbol(TypeId(2), "A", source))
    }
}
