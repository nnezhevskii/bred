package org.nnezh.typedast

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.nnezh.typedast.BinaryOperation.*

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OperationExpressionTest {
    private val source = NodeOrigin.Source(SourceSpan("a.bred", Position(1, 1, 0), Position(1, 2, 1)))
    private val origin = NodeOrigin.Synthetic(source.span)
    private val exit = ReturnExpression(IntLiteral(1, source), source)
    private val numbers = listOf(IntType, LongType, DoubleType)
    private val values = numbers + listOf(
        BooleanType, StringType, UnitType, ArrayType(UnitType), ArrayType(IntType),
        ProductType(TypeSymbol(TypeId(1), "Box", source)),
        ProductType(TypeSymbol(TypeId(2), "Box", source)),
        SumType(TypeSymbol(TypeId(3), "Option", source))
    )

    private fun read(type: ValueType, id: Int) = VariableReference(
        VariableSymbol(VariableId(id), "x$id", type, false, VariableKind.LOCAL, source), source
    )

    fun unaryCases() = listOf(
        Arguments.of(UnaryOperation.NEGATE, numbers),
        Arguments.of(UnaryOperation.NOT, listOf(BooleanType))
    )

    @ParameterizedTest
    @MethodSource("unaryCases")
    fun unaryMatrix(op: UnaryOperation, allowed: List<ValueType>) {
        assertSame(NeverType, UnaryExpression(op, exit, origin).type)
        for (type in values) {
            val operand = read(type, 1)
            if (type in allowed) {
                val node = UnaryExpression(op, operand, origin)
                assertEquals(type, node.type)
                assertSame(op, node.operation)
                assertSame(operand, node.operand)
                assertSame(origin, node.origin)
            } else {
                assertThrows<IllegalArgumentException>("$op $type") { UnaryExpression(op, operand, origin) }
            }
        }
    }

    fun binaryCases() = buildList {
        for (op in listOf(ADD, SUBTRACT, MULTIPLY, DIVIDE)) add(Arguments.of(op, numbers, false))
        add(Arguments.of(REMAINDER, listOf(IntType, LongType), false))
        add(Arguments.of(STRING_CONCAT, listOf(StringType), false))
        for (op in listOf(LESS, LESS_OR_EQUAL, GREATER, GREATER_OR_EQUAL)) {
            add(Arguments.of(op, numbers + StringType, true))
        }
        for (op in listOf(EQUALS, NOT_EQUALS)) add(Arguments.of(op, values, true))
    }

    @ParameterizedTest
    @MethodSource("binaryCases")
    fun binaryMatrix(op: BinaryOperation, allowed: List<ValueType>, comparison: Boolean) {
        for (a in values) for (b in values) {
            val left = read(a, 1)
            val right = read(b, 2)
            if (a == b && a in allowed) {
                val node = BinaryExpression(op, left, right, origin)
                assertEquals(if (comparison) BooleanType else a, node.type, "$a $op $b")
                assertSame(op, node.operation)
                assertSame(left, node.left)
                assertSame(right, node.right)
                assertSame(origin, node.origin)
            } else {
                assertThrows<IllegalArgumentException>("$a $op $b") { BinaryExpression(op, left, right, origin) }
            }
        }
    }

    @ParameterizedTest
    @MethodSource("binaryCases")
    fun neverPropagatesWithoutHidingInvalidOperands(op: BinaryOperation, allowed: List<ValueType>) {
        assertSame(NeverType, BinaryExpression(op, exit, exit, origin).type)
        for (type in values) {
            val operand = read(type, 1)
            if (type in allowed) {
                assertSame(NeverType, BinaryExpression(op, operand, exit, origin).type)
                assertSame(NeverType, BinaryExpression(op, exit, operand, origin).type)
            } else {
                assertThrows<IllegalArgumentException> { BinaryExpression(op, operand, exit, origin) }
                assertThrows<IllegalArgumentException> { BinaryExpression(op, exit, operand, origin) }
            }
        }
    }

    @Test
    fun onlyStrictOperationsAreRepresented() {
        assertEquals(setOf("NEGATE", "NOT"), UnaryOperation.entries.map { it.name }.toSet())
        assertEquals(
            setOf("ADD", "SUBTRACT", "MULTIPLY", "DIVIDE", "REMAINDER", "STRING_CONCAT",
                "EQUALS", "NOT_EQUALS", "LESS", "LESS_OR_EQUAL", "GREATER", "GREATER_OR_EQUAL"),
            BinaryOperation.entries.map { it.name }.toSet()
        )
    }

    @Test
    fun nestedOperationsPreserveLiteralOperands() {
        val prefix = StringLiteral("a\u0000", source)
        val suffix = StringLiteral("\uD83D\uDE00", source)
        val concat = BinaryExpression(STRING_CONCAT, prefix, suffix, origin)
        val less = BinaryExpression(LESS, prefix, concat, origin)
        assertSame(BooleanType, less.type)
        assertSame(prefix, less.left)
        assertSame(concat, less.right)
        assertSame(suffix, concat.right)

        val zero = DoubleLiteral(0.0, source)
        val minus = UnaryExpression(UnaryOperation.NEGATE, zero, origin)
        val nan = DoubleLiteral(Double.NaN, source)
        assertSame(zero, minus.operand)
        assertSame(nan, BinaryExpression(EQUALS, minus, nan, origin).right)
    }
}
