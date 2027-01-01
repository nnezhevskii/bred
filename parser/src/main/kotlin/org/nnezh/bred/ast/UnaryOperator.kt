package org.nnezh.bred.ast

import org.nnezh.lexer.Position
import org.nnezh.lexer.SourceRange
import org.nnezh.lexer.Token

enum class UnaryOperator(val lexeme: String) {
    Minus("-"),
    Not("!"),
}

data class LocatedUnaryOperator(
    val kind: UnaryOperator,
    val position: Position,
) {
    val lexeme: String get() = kind.lexeme

    /** Exact place of the operator token. Does not take part in equality. */
    var range: SourceRange? = null
        internal set
}

fun Token.Operator.toLocatedUnaryOperator(): LocatedUnaryOperator = when (this) {
    is Token.Operator.Minus -> LocatedUnaryOperator(UnaryOperator.Minus, position)
    is Token.Operator.Not -> LocatedUnaryOperator(UnaryOperator.Not, position)
    else -> error("not a unary operator: $this")
}

fun LocatedUnaryOperator.toToken(): Token.Operator = when (kind) {
    UnaryOperator.Minus -> Token.Operator.Minus(position)
    UnaryOperator.Not -> Token.Operator.Not(position)
}
