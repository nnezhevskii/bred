package org.nnezh.typedast

import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class LoopExpressionTest {
    private val source = NodeOrigin.Source(SourceSpan("a.bred", Position(1, 1, 0), Position(1, 2, 1)))
    private val answer = IntLiteral(42, source)
    private val text = StringLiteral("oops", source)
    private val unit = UnitLiteral(source)
    private val yes = BooleanLiteral(true, source)
    private val s = VariableReference(VariableSymbol(VariableId(1), "s", IntType, false, VariableKind.PARAMETER, source), source)

    private fun stop(value: TypedExpression) = BreakExpression(value, source)
    private fun loop(vararg body: TypedExpression) = LoopExpression(BlockExpression(body.toList(), source), source)
    private fun match(subject: TypedExpression, pattern: TypedExpression, body: TypedExpression, other: TypedExpression) =
        MatchExpression(subject, NonEmpty(listOf(
            MatchBranch(ValuePattern(pattern, source), body, source),
            MatchBranch(ElsePattern(source), other, source)
        )), source, discardResult = true)

    @Test
    fun iterationEndIsNotAnExit() {
        assertSame(NeverType, loop().type)
        val repeated = loop(answer)
        assertSame(NeverType, repeated.type)
        assertSame(answer, (repeated.body.expressions.single() as DiscardExpression).value)
        val condition = match(yes, BooleanLiteral(false, source), stop(unit), unit)
        assertSame(UnitType, loop(condition).type)
    }

    @Test
    fun payloadTransfersBeforeEnclosingExit() {
        assertSame(IntType, loop(stop(stop(answer))).type)
        assertSame(NeverType, loop(stop(ReturnExpression(answer, source))).type)
        assertSame(IntType, loop(ReturnExpression(stop(answer), source)).type)
    }

    @Test
    fun onlyReachableExitsOfThisLoopCount() {
        val dead = stop(text)
        val outer = loop(loop(stop(text)), stop(answer), dead)
        assertSame(IntType, outer.type)
        assertSame(dead, outer.body.expressions.last())
        assertSame(NeverType, loop(loop(), stop(answer)).type)
        assertSame(NeverType, loop(loop(stop(answer))).type)
    }

    @Test
    fun subjectAndPatternTransfersCutOffSelection() {
        assertSame(IntType, loop(match(s, stop(answer), unit, unit)).type)
        assertSame(IntType, loop(match(s, stop(answer), stop(text), stop(text))).type)
        assertSame(IntType, loop(match(stop(answer), stop(text), stop(text), stop(text))).type)
    }

    @Test
    fun discardKeepsExitTypesAndChecksEveryPossibleBranch() {
        val alternatives = match(yes, yes, stop(answer), stop(text))
        assertThrows<IllegalArgumentException> { discard(loop(alternatives)) }
        val partial = match(s, answer, stop(answer), unit)
        assertSame(IntType, loop(partial, stop(answer)).type)
        assertThrows<IllegalArgumentException> { loop(partial, stop(text)) }
        assertSame(IntType, (discard(loop(stop(answer))) as DiscardExpression).value.type)
    }

    @Test
    fun strictOperandsStopAtFirstTransfer() {
        val f = FunctionSymbol(FunctionId(1), "f", listOf(IntType, IntType), IntType, source)
        val call = CallExpression(f, listOf(stop(answer), stop(text)), source)
        assertSame(IntType, loop(call).type)
        val a = VariableSymbol(VariableId(2), "a", ArrayType(IntType), false, VariableKind.LOCAL, source)
        val elements = Explicit(listOf(answer, stop(answer), stop(text)), source)
        assertSame(IntType, loop(StaticArrayDeclaration(a, 3, elements, source)).type)
        val target = ArrayElementTarget(VariableReference(a, source), stop(answer), source)
        assertSame(IntType, loop(AssignmentExpression(target, stop(text), source)).type)
        assertThrows<IllegalArgumentException> { AssignmentExpression(target, text, source) }
    }
}
