package org.nnezh.typedast

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class PatternTest {
    private val source = NodeOrigin.Source(SourceSpan("a.bred", Position(1, 1, 0), Position(1, 2, 1)))
    private val unit = UnitLiteral(source)
    private val yes = ValuePattern(BooleanLiteral(true, source), source)
    private val no = ValuePattern(BooleanLiteral(false, source), source)
    private val fallback = ElsePattern(source)
    private val empty = VariantSymbol(VariantId(1), "Empty", emptyList(), source)
    private val owner = FieldOwner.Variant(VariantId(2))
    private val x = FieldSymbol(FieldId(1), "x", IntType, owner, source)
    private val y = FieldSymbol(FieldId(2), "y", IntType, owner, source)
    private val pair = VariantSymbol(owner.variant, "Pair", listOf(x, y), source)
    private val sum = SumDefinition(TypeSymbol(TypeId(1), "Point", source), NonEmpty(listOf(empty, pair)), source)
    private val type = SumType(sum.symbol)
    private val other = VariantSymbol(VariantId(3), "Empty", emptyList(), source)
    private val second = SumDefinition(TypeSymbol(TypeId(2), "Other", source), NonEmpty(listOf(other)), source)
    private val firstCase = VariantPattern(empty, emptyList(), source)
    private val otherCase = VariantPattern(other, emptyList(), source)

    private fun binding(field: FieldSymbol, name: String = field.name, type: ValueType = field.type,
                        kind: VariableKind = VariableKind.PATTERN_BINDING) =
        PatternBinding(field, VariableSymbol(VariableId(field.id.value), name, type, false, kind, source), source)

    private fun payload(vararg bindings: PatternBinding) = VariantPattern(pair, bindings.toList(), source)

    private fun check(type: ExpressionType, vararg patterns: TypedPattern) =
        checkPatterns(type, patterns.map { MatchBranch(it, unit, source) }, listOf(sum, second))

    @Test
    fun onlyDistinctBooleanLiteralsProveCoverage() {
        val call = CallExpression(FunctionSymbol(FunctionId(1), "flag", emptyList(), BooleanType, source), emptyList(), source)
        assertThrows<IllegalArgumentException> { check(BooleanType, yes, yes) }
        assertThrows<IllegalArgumentException> { check(BooleanType, yes, ValuePattern(call, source)) }
        check(BooleanType, yes, yes, no)
        check(BooleanType, yes, yes, fallback)
    }

    @Test
    fun elseMustBeUniqueAndLast() {
        assertThrows<IllegalArgumentException> { check(BooleanType, fallback, fallback) }
        assertThrows<IllegalArgumentException> { check(BooleanType, fallback, yes) }
        assertThrows<IllegalArgumentException> { check(UnitType, ValuePattern(unit, source)) }
        check(UnitType, ValuePattern(unit, source), fallback)
    }

    @Test
    fun valuesMustMatchEvenAfterAnExit() {
        val stop = ValuePattern(BreakExpression(unit, source), source)
        check(IntType, stop, fallback)
        assertThrows<IllegalArgumentException> { check(IntType, stop, yes, fallback) }
        assertThrows<IllegalArgumentException> { check(IntType, stop) }
    }

    @Test
    fun onlyVariantPatternsCoverSums() {
        val value = ValuePattern(SumConstruction(sum, empty, emptyList(), source), source)
        val full = payload(binding(x, "_"), binding(y))
        assertThrows<IllegalArgumentException> { check(type, full) }
        assertThrows<IllegalArgumentException> { check(type, value, full) }
        check(type, value, full, value, firstCase)
        check(type, full, fallback)
    }

    @Test
    fun variantsMustBeUniqueAndBelongToSubject() {
        val copy = VariantSymbol(empty.id, empty.name, emptyList(), source)
        assertThrows<IllegalArgumentException> { check(type, firstCase, VariantPattern(copy, emptyList(), source), fallback) }
        assertThrows<IllegalArgumentException> { check(type, otherCase, fallback) }
        assertThrows<IllegalArgumentException> { check(BooleanType, firstCase, fallback) }
    }

    @Test
    fun neverRequiresElseButAllowsUnrelatedPatterns() {
        assertThrows<IllegalArgumentException> { check(NeverType, yes, no) }
        assertThrows<IllegalArgumentException> { check(NeverType, firstCase, payload(binding(x), binding(y))) }
        check(NeverType, firstCase, yes, otherCase, fallback)
        assertThrows<IllegalArgumentException> { check(NeverType, firstCase, firstCase, fallback) }
        assertThrows<IllegalArgumentException> { check(NeverType, payload(binding(x)), fallback) }
        assertThrows<IllegalArgumentException> { checkPatterns(NeverType, listOf(
            MatchBranch(firstCase, unit, source), MatchBranch(fallback, unit, source)
        )) }
    }

    @Test
    fun bindingsFollowDeclaredFieldsExactlyOnce() {
        assertThrows<IllegalArgumentException> { check(type, payload(binding(x)), fallback) }
        assertThrows<IllegalArgumentException> { check(type, payload(binding(x), binding(y), binding(x)), fallback) }
        assertThrows<IllegalArgumentException> { check(type, payload(binding(y), binding(x)), fallback) }
        assertThrows<IllegalArgumentException> { check(type, payload(binding(x, "_"), binding(y, "_")), fallback) }
        assertThrows<IllegalArgumentException> { check(type, payload(binding(x, type = LongType), binding(y)), fallback) }
        assertThrows<IllegalArgumentException> { check(type, payload(binding(x, kind = VariableKind.LOCAL), binding(y)), fallback) }
        val foreign = FieldSymbol(x.id, x.name, x.type, FieldOwner.Variant(other.id), source)
        assertThrows<IllegalArgumentException> { check(type, payload(binding(foreign), binding(y)), fallback) }
        val swapped = VariantSymbol(pair.id, pair.name, listOf(y, x), source)
        val pattern = VariantPattern(swapped, listOf(binding(y), binding(x)), source)
        assertThrows<IllegalArgumentException> { check(type, pattern, fallback) }
    }

    @Test
    fun bindingsAreEitherAbsentOrComplete() {
        val tagOnly = payload()
        val full = payload(binding(x), binding(y))
        check(type, firstCase, tagOnly)
        check(type, firstCase, full)
        check(NeverType, tagOnly, fallback)
        for (partial in listOf(payload(binding(x)), payload(binding(y)))) {
            assertThrows<IllegalArgumentException> { check(type, firstCase, partial) }
            assertThrows<IllegalArgumentException> { check(NeverType, partial, fallback) }
        }
        // Without bindings the tag still proves coverage, belongs to the subject and cannot repeat.
        assertThrows<IllegalArgumentException> { check(type, tagOnly) }
        assertThrows<IllegalArgumentException> { check(type, tagOnly, full, fallback) }
        assertThrows<IllegalArgumentException> { check(SumType(second.symbol), tagOnly, fallback) }
        val swapped = VariantSymbol(pair.id, pair.name, listOf(y, x), source)
        assertThrows<IllegalArgumentException> { check(type, VariantPattern(swapped, emptyList(), source), fallback) }
    }

    @Test
    fun variantSnapshotsBindings() {
        val input = mutableListOf(binding(x), binding(y))
        val pattern = VariantPattern(pair, input, source)
        input.clear()
        assertEquals(listOf(x, y), pattern.bindings.map { it.field })
        check(type, firstCase, pattern)
    }
}
