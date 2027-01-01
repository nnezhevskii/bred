package org.nnezh.typedast

import org.junit.jupiter.api.Assertions.assertEquals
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
    fun productFieldAndSumPayloadEachSupplyTheOnlyExit() {
        val box = TypeSymbol(TypeId(1), "Box", source)
        val id = VariantId(1)
        fun fields(owner: FieldOwner) = listOf(
            FieldSymbol(FieldId(1), "x", IntType, owner, source),
            FieldSymbol(FieldId(2), "y", IntType, owner, source)
        )
        val product = ProductDefinition(box, fields(FieldOwner.Product(box)), false, source)
        val pair = VariantSymbol(id, "Pair", fields(FieldOwner.Variant(id)), source)
        val sum = SumDefinition(TypeSymbol(TypeId(2), "Choice", source), NonEmpty(listOf(pair)), source)

        fun check(fields: List<FieldSymbol>, build: (List<FieldInitializer>) -> TypedExpression) {
            fun construct(first: TypedExpression, second: TypedExpression): TypedExpression {
                val values = listOf(first, second)
                val expression = build(fields.zip(values) { field, value -> FieldInitializer(field, value, source) })
                checkVisits(expression, values)
                return expression
            }
            assertSame(IntType, loop(construct(IntLiteral(0, source), stop(answer))).type)
            assertSame(IntType, loop(construct(stop(answer), stop(text))).type)
            assertSame(NeverType, loop(construct(ReturnExpression(answer, source), stop(text))).type)
        }
        check(product.fields) { ProductConstruction(product, it, source) }
        check(pair.fields) { SumConstruction(sum, pair, it, source) }
    }

    private fun checkVisits(expression: TypedExpression, children: List<TypedExpression>) {
        val visited = mutableListOf<TypedExpression>()
        BlockExpression(listOf(expression), source).walk(inspect = visited::add, insideLoop = true)
        assertEquals(children, visited.filter { node -> children.any { it === node } })
    }

    @Test
    fun eachOperandIsVisitedAndCanSupplyTheOnlyExit() {
        val array = VariableSymbol(VariableId(2), "a", ArrayType(IntType), false, VariableKind.LOCAL, source)
        val read = VariableReference(array, source)
        val f = FunctionSymbol(FunctionId(1), "f", listOf(IntType, IntType), IntType, source)
        val box = TypeSymbol(TypeId(1), "Box", source)
        val field = FieldSymbol(FieldId(1), "x", IntType, FieldOwner.Product(box), source)
        val product = ProductDefinition(box, listOf(field), false, source)
        val local = VariableSymbol(VariableId(3), "x", IntType, false, VariableKind.LOCAL, source)
        val exit = stop(answer)
        fun check(expression: TypedExpression) {
            checkVisits(expression, listOf(exit))
            assertSame(IntType, loop(expression).type, expression.javaClass.simpleName)
        }
        check(DeclarationExpression(local, exit, source))
        check(UnaryExpression(UnaryOperation.NEGATE, exit, source))
        check(FieldAccess(exit, field, product, source))
        check(ArrayElementAccess(exit, stop(text), source))
        check(ArrayElementAccess(read, exit, source))
        fun write(a: TypedExpression, i: TypedExpression, value: TypedExpression) =
            AssignmentExpression(ArrayElementTarget(a, i, source), value, source)
        // An array target and a discarded value must have a normal path as well.
        val partial = MatchExpression(yes, NonEmpty(listOf(
            MatchBranch(ValuePattern(yes, source), exit, source),
            MatchBranch(ElsePattern(source), read, source)
        )), source)
        check(discard(partial))
        check(write(partial, answer, answer))
        check(write(read, exit, stop(text)))
        check(write(read, answer, exit))
        for (args in listOf(listOf(exit, stop(text)), listOf(answer, exit))) {
            check(BinaryExpression(BinaryOperation.ADD, args.first(), args.last(), source))
            check(CallExpression(f, args, source))
            check(StaticArrayDeclaration(array, 2, Explicit(args, source), source))
        }
        check(match(exit, yes, unit, unit))
        check(match(yes, exit, stop(text), stop(text)))
        check(match(yes, yes, unit, exit))
        check(ReturnExpression(exit, source))
        check(stop(exit))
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
