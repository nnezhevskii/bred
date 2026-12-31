package org.nnezh.typedast

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class SymbolsTest {
    private val span = SourceSpan("a.bred", Position(1, 1, 0), Position(1, 2, 1))
    private val source = NodeOrigin.Source(span)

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

    @Test
    fun symbolKeysIgnoreFlagsAndSignaturesButDistinguishIdsAndCategories() {
        val local = VariableSymbol(VariableId(1), "x", IntType, false, VariableKind.LOCAL, source)
        val writable = VariableSymbol(local.id, "x", IntType, true, VariableKind.LOCAL, source)
        assertEquals(local, writable)
        assertEquals(local.hashCode(), writable.hashCode())
        val parameter = VariableSymbol(VariableId(2), "x", IntType, false, VariableKind.PARAMETER, source)
        assertNotEquals(local, parameter)

        val function = FunctionSymbol(FunctionId(1), "f", listOf(IntType), UnitType, source)
        val changed = FunctionSymbol(function.id, "g", emptyList(), LongType, NodeOrigin.External("test"))
        assertEquals(function, changed)
        assertEquals(function.hashCode(), changed.hashCode())
        assertNotEquals(function, FunctionSymbol(FunctionId(2), "f", listOf(IntType), UnitType, source))
        assertNotEquals(function, local)
    }

    @Test
    fun signatureKeepsAnImmutableOrderedSnapshot() {
        val types = mutableListOf<ValueType>(IntType, StringType)
        val function = FunctionSymbol(FunctionId(1), "f", types, UnitType, source)
        types.reverse()
        assertEquals(listOf(IntType, StringType), function.parameterTypes)
        assertThrows<UnsupportedOperationException> {
            (function.parameterTypes as MutableList<ValueType>).clear()
        }
    }

    @Test
    fun externalFunctionAndSymbolShareTheProvider() {
        val external = NodeOrigin.External("runtime")
        val symbol = FunctionSymbol(FunctionId(1), "f", listOf(UnitType), UnitType, external)
        val declaration = ExternalFunction(symbol, NodeOrigin.External("runtime"))
        assertSame(symbol, declaration.symbol)
        assertEquals(external, declaration.origin)
        assertThrows<IllegalArgumentException> { ExternalFunction(symbol, NodeOrigin.External("other")) }
        val ordinary = FunctionSymbol(FunctionId(2), "f", emptyList(), UnitType, source)
        assertThrows<IllegalArgumentException> { ExternalFunction(ordinary, external) }
        assertThrows<IllegalArgumentException> { ExternalFunction(ordinary, source) }
    }

    @Test
    fun onlyGlobalsAndLocalsCanBeReassignedAndNoVariableIsExternal() {
        for (kind in VariableKind.entries) {
            fun variable(writable: Boolean, origin: NodeOrigin) =
                VariableSymbol(VariableId(1), "x", IntType, writable, kind, origin)

            assertEquals(false, variable(false, source).isReassignable)
            assertThrows<IllegalArgumentException> { variable(false, NodeOrigin.External("runtime")) }
            when (kind) {
                VariableKind.GLOBAL, VariableKind.LOCAL -> assertEquals(true, variable(true, source).isReassignable)
                VariableKind.PARAMETER, VariableKind.PATTERN_BINDING ->
                    assertThrows<IllegalArgumentException> { variable(true, source) }
            }
        }
    }
}
