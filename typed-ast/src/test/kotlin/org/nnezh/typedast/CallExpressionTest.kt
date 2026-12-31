package org.nnezh.typedast

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class CallExpressionTest {
    private val source = NodeOrigin.Source(SourceSpan("a.bred", Position(1, 3, 2), Position(1, 12, 11)))
    private val external = NodeOrigin.External("io")
    private val read = FunctionSymbol(FunctionId(1), "read", emptyList(), IntType, external)
    private val target = FunctionSymbol(FunctionId(2), "f", listOf(IntType, StringType), IntType, source)
    private val first = CallExpression(read, emptyList(), source)
    private val second = StringLiteral("x", source)

    @Test
    fun discardKeepsCallAndOrderedArgumentsExactlyOnce() {
        val arguments = mutableListOf<TypedExpression>(first, second)
        val call = CallExpression(target, arguments, source)
        arguments.clear()
        val discarded = discard(call) as DiscardExpression
        assertSame(IntType, call.type)
        assertSame(target, call.target)
        assertEquals(listOf(first, second), call.arguments)
        assertSame(source, call.origin)
        assertSame(call, discarded.value)
        assertSame(UnitType, discarded.type)
        assertEquals(NodeOrigin.Synthetic(source.span), discarded.origin)
        assertSame(discarded, discard(discarded))
        assertThrows<IllegalArgumentException> { DiscardExpression(discarded) }
    }

    @Test
    fun externalCallSurvivesDiscard() {
        assertSame(first, (discard(first) as DiscardExpression).value)
        assertSame(read, first.target)
        assertThrows<IllegalArgumentException> { CallExpression(read, emptyList(), external) }
    }

    @Test
    fun unitCallNeedsNoWrapper() {
        val effect = FunctionSymbol(FunctionId(3), "effect", emptyList(), UnitType, source)
        val call = CallExpression(effect, emptyList(), source)
        assertSame(UnitType, call.type)
        assertSame(call, discard(call))
        assertThrows<IllegalArgumentException> { DiscardExpression(call) }
    }

    @Test
    fun discardAlsoNormalizesNonCalls() {
        val synthetic = NodeOrigin.Synthetic(source.span)
        val value = BooleanLiteral(true, synthetic)
        val discarded = discard(value) as DiscardExpression
        assertSame(value, discarded.value)
        assertEquals(synthetic, discarded.origin)
    }

    @Test
    fun rejectsMissingExtraReorderedAndMistypedArguments() {
        assertThrows<IllegalArgumentException> { CallExpression(target, listOf(first), source) }
        assertThrows<IllegalArgumentException> { CallExpression(target, listOf(first, second, first), source) }
        assertThrows<IllegalArgumentException> { CallExpression(target, listOf(second, first), source) }
        assertThrows<IllegalArgumentException> { CallExpression(target, listOf(LongLiteral(1, source), second), source) }
        assertThrows<IllegalArgumentException> { CallExpression(target, listOf(first, first), source) }
    }

    @Test
    fun neverPropagatesButLaterArgumentsAreStillChecked() {
        val exit = ReturnExpression(IntLiteral(1, source), source)
        assertSame(NeverType, CallExpression(target, listOf(exit, second), source).type)
        assertSame(NeverType, CallExpression(target, listOf(first, exit), source).type)
        assertFalse(NeverType.needsDiscard())
        assertThrows<IllegalArgumentException> { CallExpression(target, listOf(exit, first), source) }
    }
}
