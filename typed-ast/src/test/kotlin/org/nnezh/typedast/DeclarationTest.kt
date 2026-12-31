package org.nnezh.typedast

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class DeclarationTest {
    private val ids = SymbolIds()
    private val span = SourceSpan("array.bred", Position(1, 1, 0), Position(1, 3, 2))
    private val origin = NodeOrigin.Source(span)
    private val absent = Uninitialized(NodeOrigin.Synthetic(SourceSpan("array.bred", span.end, span.end)))
    private val one = IntLiteral(1, origin)
    private val ints = ArrayType(IntType)

    private fun symbol(type: ValueType, mutable: Boolean = false, kind: VariableKind = VariableKind.LOCAL) =
        VariableSymbol(ids.nextVariableId(), "a", type, mutable, kind, origin)

    @Test
    fun ordinaryDeclarationPreservesAliasAndChecksType() {
        val reference = VariableReference(symbol(ints), origin)
        val alias = symbol(ints, true, VariableKind.GLOBAL)
        val declaration = DeclarationExpression(alias, reference, origin)
        assertSame(UnitType, declaration.type)
        assertSame(alias, declaration.symbol)
        assertSame(reference, declaration.initializer)
        assertSame(UnitType, DeclarationExpression(symbol(IntType), one, origin).type)
        assertThrows<IllegalArgumentException> { DeclarationExpression(symbol(LongType), one, origin) }
    }

    @Test
    fun zeroRetainsBothFormsAndOrigins() {
        val empty = Explicit(emptyList(), origin)
        for (kind in listOf(VariableKind.LOCAL, VariableKind.GLOBAL)) {
            for (initializer in listOf(empty, absent)) {
                val array = StaticArrayDeclaration(symbol(ints, kind = kind), 0, initializer, origin)
                assertSame(initializer, array.initializer)
                assertSame(UnitType, array.type)
            }
        }
        assertSame(origin, empty.origin)
        assertEquals(NodeOrigin.Synthetic(SourceSpan("array.bred", span.end, span.end)), absent.origin)
    }

    @Test
    fun explicitSnapshotsElementsInOrder() {
        val elements = mutableListOf(one, IntLiteral(2, origin), IntLiteral(3, origin))
        val expected = elements.toList()
        val explicit = Explicit(elements, origin)
        elements.clear()
        val array = StaticArrayDeclaration(symbol(ints), 3, explicit, origin)
        assertEquals(expected, explicit.elements)
        assertSame(UnitType, array.type)
    }

    @Test
    fun uninitializedStoresOnlySizeAndForm() {
        for (type in listOf(IntType, StringType, UnitType, SumType(TypeSymbol(ids.nextTypeId(), "Maybe", origin)))) {
            for (size in listOf(0, 3, 10, 1000)) {
                val array = StaticArrayDeclaration(symbol(ArrayType(type)), size, absent, origin)
                assertEquals(size, array.size)
                assertSame(absent, array.initializer)
                assertSame(UnitType, array.type)
            }
        }
    }

    @Test
    fun rejectsInvalidArrays() {
        val a = symbol(ints)
        assertThrows<IllegalArgumentException> { StaticArrayDeclaration(a, -1, absent, origin) }
        assertThrows<IllegalArgumentException> { StaticArrayDeclaration(symbol(IntType), 1, absent, origin) }
        assertThrows<IllegalArgumentException> { StaticArrayDeclaration(symbol(ints, true), 1, absent, origin) }
        assertThrows<IllegalArgumentException> { StaticArrayDeclaration(a, 0, Explicit(listOf(one), origin), origin) }
        assertThrows<IllegalArgumentException> { StaticArrayDeclaration(a, 1, Explicit(emptyList(), origin), origin) }
        val mixed = Explicit(listOf(one, LongLiteral(2, origin)), origin)
        assertThrows<IllegalArgumentException> { StaticArrayDeclaration(a, 2, mixed, origin) }
    }

    @Test
    fun neverPropagatesLocallyAndLaterTypesAreStillChecked() {
        val local = symbol(ints)
        val exit = ReturnExpression(IntLiteral(0, origin), origin)
        assertSame(NeverType, DeclarationExpression(symbol(IntType), exit, origin).type)
        fun array(first: TypedExpression, second: TypedExpression) =
            StaticArrayDeclaration(local, 2, Explicit(listOf(first, second), origin), origin)
        assertSame(UnitType, array(one, one).type)
        assertSame(NeverType, array(one, exit).type)
        assertSame(NeverType, array(exit, one).type)
        assertThrows<IllegalArgumentException> { array(exit, LongLiteral(1L, origin)) }
        val global = symbol(IntType, kind = VariableKind.GLOBAL)
        assertThrows<IllegalArgumentException> { DeclarationExpression(global, exit, origin) }
        val globalArray = symbol(ints, kind = VariableKind.GLOBAL)
        assertThrows<IllegalArgumentException> {
            StaticArrayDeclaration(globalArray, 2, Explicit(listOf(one, exit), origin), origin)
        }
    }

    @Test
    fun rejectsNonDeclarationKindsAndExternalInitializers() {
        for (kind in listOf(VariableKind.PARAMETER, VariableKind.PATTERN_BINDING)) {
            assertThrows<IllegalArgumentException> { DeclarationExpression(symbol(IntType, kind = kind), one, origin) }
            assertThrows<IllegalArgumentException> {
                StaticArrayDeclaration(symbol(ints, kind = kind), 0, absent, origin)
            }
        }
        val external = NodeOrigin.External("lib")
        assertThrows<IllegalArgumentException> { Explicit(emptyList(), external) }
        assertThrows<IllegalArgumentException> { Uninitialized(external) }
    }
}
