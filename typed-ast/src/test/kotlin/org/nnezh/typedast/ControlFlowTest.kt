package org.nnezh.typedast

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ControlFlowTest {
    private val source = NodeOrigin.Source(SourceSpan("a.bred", Position(1, 1, 0), Position(1, 2, 1)))
    private val value = IntLiteral(3, source)
    private val exit = ReturnExpression(value, source)

    @Test
    fun emptyBlockYieldsUnit() {
        assertSame(UnitType, BlockExpression(emptyList(), source).type)
    }

    @Test
    fun blockPreservesCallAndDiscardsOnlyUnusedResults() {
        val read = FunctionSymbol(FunctionId(1), "readInt", emptyList(), IntType, source)
        val call = CallExpression(read, emptyList(), source)
        val input = mutableListOf<TypedExpression>(call, value)
        val block = BlockExpression(input, source)
        input.clear()
        assertSame(IntType, block.type)
        assertSame(call, (block.expressions.first() as DiscardExpression).value)
        assertSame(value, block.expressions.last())
        val discarded = BlockExpression(block.expressions, source, discardResult = true)
        assertSame(UnitType, discarded.type)
        assertSame(block.expressions.first(), discarded.expressions.first())
        assertSame(value, (discarded.expressions.last() as DiscardExpression).value)
    }

    @Test
    fun exitsKeepTheirPayloadAndCannotBeWrapped() {
        val unit = UnitLiteral(source)
        val stop = BreakExpression(unit, source)
        assertSame(unit, stop.value)
        assertSame(value, exit.value)
        for (transfer in listOf(exit, stop)) {
            assertSame(NeverType, transfer.type)
            assertSame(transfer, discard(transfer))
            assertThrows<IllegalArgumentException> { DiscardExpression(transfer) }
            val block = BlockExpression(listOf(transfer, unit, value), source)
            assertSame(NeverType, block.type)
            assertEquals(listOf(transfer, unit, value), block.expressions)
        }
    }

    @Test
    fun returnInRequiredArgumentPreventsNormalCallResult() {
        val target = FunctionSymbol(FunctionId(2), "f", listOf(IntType, StringType), IntType, source)
        val text = StringLiteral("x", source)
        assertSame(IntType, CallExpression(target, listOf(value, text), source).type)
        val call = CallExpression(target, listOf(exit, text), source)
        assertSame(NeverType, call.type)
        assertSame(NeverType, BlockExpression(listOf(call, value), source, discardResult = true).type)
        assertThrows<IllegalArgumentException> { CallExpression(target, listOf(exit, value), source) }
    }
}
