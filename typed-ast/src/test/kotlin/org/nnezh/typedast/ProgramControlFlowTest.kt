package org.nnezh.typedast

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ProgramControlFlowTest {
    private val source = NodeOrigin.Source(SourceSpan("f", Position(1, 1, 0), Position(1, 2, 1)))
    private val synthetic = NodeOrigin.Synthetic(source.span)
    private val zero = IntLiteral(0, source)
    private val wrong = ReturnExpression(StringLiteral("bad", source), source)
    private fun block(vararg items: TypedExpression) = BlockExpression(items.toList(), source)
    private fun ret(value: TypedExpression) = ReturnExpression(value, source)
    private fun function(body: TypedExpression, result: ValueType = IntType) =
        FunctionDefinition(FunctionSymbol(FunctionId(1), "f", emptyList(), result, source),
            emptyList(), body, source)

    private fun publish(body: TypedExpression, result: ValueType = IntType) =
        TypedProgram(emptyList(), emptyList(), listOf(function(body, result)), emptyList())

    @Test
    fun acceptsNeverBodiesAndChecksNestedReturns() {
        publish(ret(ret(zero)))
        publish(LoopExpression(block(), source))
        publish(ret(LoopExpression(block(BreakExpression(zero, source)), source)))
    }

    @Test
    fun rejectsFallthroughEvenForUnit() {
        assertThrows<IllegalArgumentException> { publish(block(zero)) }
        assertThrows<IllegalArgumentException> { publish(block(), UnitType) }
    }

    @Test
    fun checksReturnInValuePatternAndItsUnreachableBodySeparately() {
        val valid = ret(IntLiteral(1, source))
        fun selection(pattern: TypedExpression, body: TypedExpression) = MatchExpression(zero, NonEmpty(listOf(
            MatchBranch(ValuePattern(pattern, source), body, source),
            MatchBranch(ElsePattern(source), zero, source)
        )), source)

        publish(selection(valid, zero))
        for (match in listOf(selection(wrong, zero), selection(valid, wrong))) {
            assertEquals(NeverType, match.type)
            val error = assertThrows<IllegalArgumentException> { publish(match) }
            assertEquals("Wrong return type in f: expected $IntType, got $StringType", error.message)
        }
    }

    @Test
    fun checksDeadMatchBranchAndStrictOperands() {
        fun match(dead: TypedExpression) = MatchExpression(ret(zero), NonEmpty(listOf(
            MatchBranch(ElsePattern(source), dead, source)
        )), source)
        publish(match(ret(zero)))
        assertThrows<IllegalArgumentException> { publish(match(wrong)) }
        assertThrows<IllegalArgumentException> { publish(BinaryExpression(BinaryOperation.ADD, ret(zero), wrong, source)) }
        assertThrows<IllegalArgumentException> { publish(ret(wrong)) }
    }

    @Test
    fun globalWithNormalExitCannotReturn() {
        val x = VariableSymbol(VariableId(1), "x", IntType, false, VariableKind.GLOBAL, source)
        fun global(exit: TypedExpression): TypedProgram {
            val loop = LoopExpression(block(BreakExpression(zero, source), exit), source)
            return TypedProgram(emptyList(), listOf(DeclarationExpression(x, loop, source)), emptyList(), emptyList())
        }
        global(BreakExpression(zero, source))
        assertThrows<IllegalArgumentException> { global(ret(zero)) }
    }

    @Test
    fun breakNeedsAnEnclosingLoopAtEachOccurrence() {
        val exit = BreakExpression(zero, source)
        val loop = LoopExpression(block(exit), source)
        publish(ret(loop))
        assertThrows<IllegalArgumentException> { publish(block(ret(loop), exit)) }
        assertThrows<IllegalArgumentException> { publish(exit) }
    }

    @Test
    fun preservesExplicitAndSyntheticUnitReturns() {
        val effect = function(ret(UnitLiteral(source)), UnitType)
        val call = CallExpression(effect.symbol, emptyList(), source)
        val end = ReturnExpression(UnitLiteral(synthetic), synthetic)
        val caller = FunctionSymbol(FunctionId(2), "caller", emptyList(), UnitType, source)
        for (body in listOf(block(ret(call)), block(call, end))) {
            val f = FunctionDefinition(caller, emptyList(), body, source)
            val program = TypedProgram(emptyList(), emptyList(), listOf(effect, f), emptyList())
            val visited = mutableListOf<TypedExpression>()
            program.functions.last().body.walk(inspect = visited::add)
            assertEquals(listOf(call), visited.filterIsInstance<CallExpression>())
            assertEquals(body.expressions.last(), visited.filterIsInstance<ReturnExpression>().single())
        }
        assertThrows<IllegalArgumentException> { publish(end) }
    }

    @Test
    fun walksAllExpressionFormsIncludingSyntheticNodes() {
        val box = TypeSymbol(TypeId(1), "Box", source)
        val field = FieldSymbol(FieldId(1), "x", IntType, FieldOwner.Product(box), source)
        val product = ProductDefinition(box, listOf(field), false, source)
        val value = ProductConstruction(product, listOf(FieldInitializer(field, zero, source)), source)
        val variant = VariantSymbol(VariantId(1), "Empty", emptyList(), source)
        val sum = SumDefinition(TypeSymbol(TypeId(2), "Option", source), NonEmpty(listOf(variant)), source)
        val x = VariableSymbol(VariableId(1), "x", IntType, false, VariableKind.LOCAL, source)
        val a = VariableSymbol(VariableId(2), "a", ArrayType(IntType), false, VariableKind.LOCAL, source)
        val array = VariableReference(a, source)
        val match = MatchExpression(BooleanLiteral(true, source), NonEmpty(listOf(
            MatchBranch(ValuePattern(BooleanLiteral(false, source), source), StringLiteral("s", source), source),
            MatchBranch(ElsePattern(synthetic), StringLiteral("", synthetic), synthetic)
        )), source)
        val f = FunctionSymbol(FunctionId(2), "g", listOf(IntType), UnitType, source)
        val call = CallExpression(f, listOf(ret(zero)), source)
        val exit = BreakExpression(UnitLiteral(synthetic), synthetic)
        val body = block(
            DeclarationExpression(x, FieldAccess(value, field, product, source), source),
            StaticArrayDeclaration(a, 1, Explicit(listOf(VariableReference(x, source)), source), source),
            AssignmentExpression(ArrayElementTarget(array, zero, source), ArrayElementAccess(array, zero, source), source),
            SumConstruction(sum, variant, emptyList(), source),
            UnaryExpression(UnaryOperation.NEGATE, LongLiteral(1L, source), source),
            BinaryExpression(BinaryOperation.ADD, DoubleLiteral(1.0, source), DoubleLiteral(2.0, source), source),
            match, LoopExpression(block(exit), source), call
        )
        val g = FunctionDefinition(f, listOf(VariableSymbol(VariableId(3), "p", IntType, false,
            VariableKind.PARAMETER, source)), ret(UnitLiteral(source)), source)
        val program = TypedProgram(listOf(product, sum), emptyList(), listOf(function(body), g), emptyList())
        val visited = mutableListOf<TypedExpression>()
        program.functions.first().body.walk(inspect = visited::add)
        assertEquals(23, visited.map { it::class }.toSet().size)
        assertEquals(listOf(match.branches.last().body, exit, exit.value),
            visited.filter { it.origin == synthetic && it !is DiscardExpression })
    }
}
