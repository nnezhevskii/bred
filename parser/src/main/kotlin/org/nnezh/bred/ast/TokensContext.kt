package org.nnezh.bred.ast

import org.nnezh.lexer.SourcePoint
import org.nnezh.lexer.SourceRange
import org.nnezh.lexer.Token

data class TokensContext(private val tokens: List<Token>) {
    private var pointer: Int = 0

    fun top(offset: Int = 0): Token {
        return tokens[pointer + offset]
    }

    fun consumeToken(): Token {
        return tokens[pointer++]
    }

    /** Start of the next token, to be passed to [rangeFrom] once the construct is consumed. */
    internal fun start(): SourcePoint? = top().range?.start

    /** Range from [start] to the end of the last consumed token. Null when the tokens carry no ranges. */
    internal fun rangeFrom(start: SourcePoint?): SourceRange? {
        val end = tokens[pointer - 1].range?.end
        return if (start != null && end != null) SourceRange(start, end) else null
    }

    val endOfInput: Boolean
        get() = tokens[pointer] is Token.Eof
}