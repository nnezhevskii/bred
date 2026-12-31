package org.nnezh.typedast

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class TypedExpressionTest {
    private val source = NodeOrigin.Source(SourceSpan("a.bred", Position(1, 5, 4), Position(1, 6, 5)))
    private val readSpan = SourceSpan("a.bred", Position(2, 1, 10), Position(2, 2, 11))
    private val variable = VariableSymbol(VariableId(1), "x", ArrayType(IntType), true, VariableKind.LOCAL, source)

    @Test
    fun literalsPreserveValuesAndDetermineTheirOwnTypes() {
        val int = IntLiteral(Int.MIN_VALUE, source)
        val long = LongLiteral(Long.MAX_VALUE, source)
        val double = DoubleLiteral(-0.0, source)
        val boolean = BooleanLiteral(true, source)
        val string = StringLiteral("a\u0000\uD83D\uDE00b", source)
        assertEquals(Int.MIN_VALUE, int.value)
        assertEquals(Long.MAX_VALUE, long.value)
        assertEquals(-0.0, double.value)
        assertEquals(true, boolean.value)
        assertEquals("a\u0000\uD83D\uDE00b", string.value)

        val literals = listOf(int, long, double, boolean, string, UnitLiteral(source))
        assertEquals(listOf(IntType, LongType, DoubleType, BooleanType, StringType, UnitType), literals.map { it.type })
        literals.forEach { assertSame(source, it.origin) }
        val synthetic = NodeOrigin.Synthetic(readSpan)
        assertSame(synthetic, UnitLiteral(synthetic).origin)
    }

    @Test
    fun stringRejectsUnpairedSurrogatesEvenAfterAValidPair() {
        for (invalid in listOf("\uD800", "\uDC00", "a\uD800b", "\uD83D\uDE00\uDC00")) {
            assertThrows<IllegalArgumentException> { StringLiteral(invalid, source) }
        }
    }

    @Test
    fun readKeepsTheDeclaredSymbolAndHasItsOwnOrigin() {
        for (origin in listOf(NodeOrigin.Source(readSpan), NodeOrigin.Synthetic(readSpan))) {
            val read = VariableReference(variable, origin)
            assertSame(variable, read.symbol)
            assertSame(variable.type, read.type)
            assertSame(source, read.symbol.origin)
            assertSame(origin, read.origin)
        }
    }

    @Test
    fun leavesRejectExternalOrigins() {
        val external = NodeOrigin.External("runtime")
        assertThrows<IllegalArgumentException> { IntLiteral(1, external) }
        assertThrows<IllegalArgumentException> { LongLiteral(1L, external) }
        assertThrows<IllegalArgumentException> { DoubleLiteral(1.0, external) }
        assertThrows<IllegalArgumentException> { BooleanLiteral(false, external) }
        assertThrows<IllegalArgumentException> { StringLiteral("", external) }
        assertThrows<IllegalArgumentException> { UnitLiteral(external) }
        assertThrows<IllegalArgumentException> { VariableReference(variable, external) }
    }
}
