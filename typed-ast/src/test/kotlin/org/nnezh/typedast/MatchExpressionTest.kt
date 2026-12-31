package org.nnezh.typedast

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class MatchExpressionTest {
    private val source = NodeOrigin.Source(SourceSpan("a.bred", Position(1, 1, 0), Position(1, 2, 1)))
    private fun parameter(id: Int, name: String, type: ValueType) =
        VariableReference(VariableSymbol(VariableId(id), name, type, false, VariableKind.PARAMETER, source), source)

    private val c = parameter(1, "c", BooleanType)
    private val s = parameter(2, "s", IntType)
    private val yes = BooleanLiteral(true, source)
    private val answer = IntLiteral(42, source)
    private val text = StringLiteral("x", source)
    private val exit = ReturnExpression(IntLiteral(1, source), source)
    private val unit = UnitLiteral(source)

    private fun case(value: TypedExpression, body: TypedExpression) = MatchBranch(ValuePattern(value, source), body, source)
    private fun fallback(body: TypedExpression) = MatchBranch(ElsePattern(source), body, source)
    private fun match(subject: TypedExpression, vararg branches: MatchBranch, discardResult: Boolean = false) =
        MatchExpression(subject, NonEmpty(branches.toList()), source, discardResult)

    @Test
    fun onlyNormallyCompletingBodiesContribute() {
        val otherExit = ReturnExpression(IntLiteral(-1, source), source)
        assertEquals(IntType, match(c, case(yes, answer), fallback(otherExit)).type)
        assertEquals(NeverType, match(c, case(yes, exit), fallback(otherExit)).type)
        assertEquals(StringType, match(c, case(yes, exit), fallback(text)).type)
    }

    @Test
    fun discardNormalizesBothBodiesBeforeJoining() {
        val first = case(yes, answer)
        val last = fallback(text)
        assertThrows<IllegalArgumentException> { match(c, first, last) }
        val result = match(c, first, last, discardResult = true)
        assertEquals(UnitType, result.type)
        assertSame(answer, (result.branches.first().body as DiscardExpression).value)
        assertSame(text, (result.branches.last().body as DiscardExpression).value)
        assertSame(first.pattern, result.branches.first().pattern)
    }

    @Test
    fun neverSubjectStillRequiresCoverageAndKeepsBodies() {
        val first = case(answer, IntLiteral(2, source))
        assertThrows<IllegalArgumentException> { match(exit, first) }
        val result = match(exit, first, fallback(StringLiteral("oops", source)))
        assertEquals(NeverType, result.type)
        assertSame(first, result.branches.first())
        assertEquals(StringType, result.branches.last().body.type)
    }

    @Test
    fun neverPatternCutsOffItsOwnBodyAndSuffixButKeepsEarlierResults() {
        assertEquals(NeverType, match(s, case(exit, IntLiteral(2, source)), fallback(IntLiteral(3, source))).type)
        val first = case(IntLiteral(10, source), IntLiteral(100, source))
        assertEquals(IntType, match(s, first, case(exit, text), fallback(yes)).type)
        assertThrows<IllegalArgumentException> { match(s, first, case(exit, text)) }
        assertThrows<IllegalArgumentException> { match(s, case(exit, text), case(yes, answer), fallback(yes)) }
        val discarded = match(s, case(exit, text), fallback(yes), discardResult = true)
        assertEquals(NeverType, discarded.type)
        assertEquals(listOf(UnitType, UnitType), discarded.branches.map { it.body.type })
    }

    @Test
    fun breakInPatternSurvivesDiscardInLoopBody() {
        val stop = BreakExpression(answer, source)
        val result = match(s, case(stop, unit), fallback(unit), discardResult = true)
        val block = BlockExpression(listOf(result), source, discardResult = true)
        assertEquals(NeverType, block.type)
        assertSame(result, block.expressions.single())
        assertSame(stop, (result.branches.first().pattern as ValuePattern).value)
        assertSame(unit, result.branches.first().body)
    }

    @Test
    fun duplicateLiteralStillContributesEvenWithConstantSubject() {
        val no = BooleanLiteral(false, source)
        assertThrows<IllegalArgumentException> { match(yes, case(yes, answer), case(yes, text), case(no, answer)) }
        assertEquals(IntType, match(yes, case(yes, answer), case(yes, answer), case(no, answer)).type)
    }

    @Test
    fun unitComparisonsLeaveAllFollowingBodiesPossible() {
        fun effect(id: Int) = CallExpression(
            FunctionSymbol(FunctionId(id), "effect$id", emptyList(), UnitType, source), emptyList(), source
        )
        val subject = effect(1)
        val first = case(effect(2), IntLiteral(1, source))
        val second = case(effect(3), text)
        assertThrows<IllegalArgumentException> { match(subject, first, second, fallback(yes)) }
        assertThrows<IllegalArgumentException> { match(subject, first, fallback(yes)) }
        assertEquals(UnitType, match(subject, first, second, fallback(yes), discardResult = true).type)
    }

    @Test
    fun variantBodyParticipatesInJoinWithValuePattern() {
        val empty = VariantSymbol(VariantId(1), "Empty", emptyList(), source)
        val sum = SumDefinition(TypeSymbol(TypeId(1), "Option", source), NonEmpty(listOf(empty)), source)
        val subject = parameter(3, "option", SumType(sum.symbol))
        val variant = MatchBranch(VariantPattern(empty, emptyList(), source), answer, source)
        fun mixed(body: TypedExpression) =
            MatchExpression(subject, NonEmpty(listOf(case(subject, body), variant)), source, sums = listOf(sum))
        assertEquals(IntType, mixed(exit).type)
        assertThrows<IllegalArgumentException> { mixed(text) }
    }
}
