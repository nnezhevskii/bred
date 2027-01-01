package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.typedast.*

class OperationProjectionTest {
    private fun project(type: String, text: String): TypedExpression {
        val source = "fun f(): $type { return $text }"
        val session = prepareSession(source, externals = emptyList()).getOrElse { error("$it") }
        val program = TypedASTBuilder(session).buildFirstFunction().getOrElse { error("$it") }
        val block = program.functions.single().body as BlockExpression
        val returned = block.expressions.single() as ReturnExpression
        return returned.value.also { assertEquals(origin(type, text), it.origin) }
    }

    private fun origin(type: String, text: String, offset: Int = 0): NodeOrigin {
        val start = "fun f(): $type { return ".length + offset
        fun point(i: Int) = Position(1, i + 1, i)
        return NodeOrigin.Source(SourceSpan(USER_FILE, point(start), point(start + text.length)))
    }

    @Test
    fun minimumIsOneLiteralButOrdinaryMinusHasAnOperand() {
        for (text in listOf("-2147483648", "- 2147483648")) {
            assertEquals(Int.MIN_VALUE, (project("Int", text) as IntLiteral).value)
        }
        val minus = project("Int", "-42") as UnaryExpression
        assertEquals(UnaryOperation.NEGATE, minus.operation)
        assertEquals(42, (minus.operand as IntLiteral).value)
        assertEquals(origin("Int", "42", 1), minus.operand.origin)
    }

    @Test
    fun negativeZeroKeepsNegationOfPositiveZero() {
        val minus = project("Double", "-0.0") as UnaryExpression
        assertEquals(UnaryOperation.NEGATE, minus.operation)
        assertEquals(0L, (minus.operand as DoubleLiteral).value.toRawBits())
        assertEquals(origin("Double", "0.0", 1), minus.operand.origin)
    }

    @Test
    fun notKeepsBoolean() {
        val not = project("Boolean", "!false") as UnaryExpression
        assertEquals(UnaryOperation.NOT, not.operation)
        assertFalse((not.operand as BooleanLiteral).value)
        assertEquals(origin("Boolean", "false", 1), not.operand.origin)
    }

    @Test
    fun arithmeticAndComparisonsKeepOrderedOperands() {
        for ((token, operation) in mapOf(
            "+" to BinaryOperation.ADD, "-" to BinaryOperation.SUBTRACT,
            "*" to BinaryOperation.MULTIPLY, "/" to BinaryOperation.DIVIDE,
            "%" to BinaryOperation.REMAINDER,
            "==" to BinaryOperation.EQUALS, "!=" to BinaryOperation.NOT_EQUALS,
            "<" to BinaryOperation.LESS, "<=" to BinaryOperation.LESS_OR_EQUAL,
            ">" to BinaryOperation.GREATER, ">=" to BinaryOperation.GREATER_OR_EQUAL,
        )) {
            val type = if (token in listOf("+", "-", "*", "/", "%")) "Long" else "Boolean"
            val binary = project(type, "7L $token 3L") as BinaryExpression
            assertEquals(operation, binary.operation)
            assertEquals(7L, (binary.left as LongLiteral).value)
            assertEquals(3L, (binary.right as LongLiteral).value)
            assertEquals(origin(type, "7L"), binary.left.origin)
            assertEquals(origin(type, "3L", 4 + token.length), binary.right.origin)
        }
    }

    @Test
    fun stringPrefixAndDecodedNulKeepOriginalSpans() {
        val prefix = "\"😀\""
        val suffix = "\"\\0b\""
        val sum = "$prefix + $suffix"
        val less = project("Boolean", "$prefix < $sum") as BinaryExpression
        assertEquals(BinaryOperation.LESS, less.operation)
        assertEquals(origin("Boolean", prefix), less.left.origin)
        assertEquals("😀", (less.left as StringLiteral).value)
        val concat = less.right as BinaryExpression
        val start = prefix.length + 3
        assertEquals(BinaryOperation.STRING_CONCAT, concat.operation)
        assertEquals(origin("Boolean", sum, start), concat.origin)
        assertEquals(origin("Boolean", prefix, start), concat.left.origin)
        assertEquals(origin("Boolean", suffix, start * 2), concat.right.origin)
        assertEquals("😀", (concat.left as StringLiteral).value)
        assertEquals("\u0000b", (concat.right as StringLiteral).value)
    }
}
