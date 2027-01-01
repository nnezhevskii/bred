package org.nnezh.bred.ast.parsers

import arrow.core.raise.Raise
import org.nnezh.bred.ast.ASTError
import org.nnezh.bred.ast.AstErrorFactory
import org.nnezh.bred.ast.ExpressionASTNode
import org.nnezh.bred.ast.Parser
import org.nnezh.bred.ast.ReturnFunctionStatementAstNode
import org.nnezh.bred.ast.TokensContext
import org.nnezh.bred.ast.at
import org.nnezh.bred.ast.match
import org.nnezh.bred.ast.parseWith
import org.nnezh.lexer.SourceRange
import org.nnezh.lexer.Token

class ReturnValueParser(
    private val expressionParser: Parser<ExpressionASTNode>
): Parser<ReturnFunctionStatementAstNode> {
    override fun Raise<ASTError>.parse(context: TokensContext): ReturnFunctionStatementAstNode {
        val start = context.start()
        val keyword = match<Token.Keyword.Return>(context.consumeToken()) { AstErrorFactory.buildError("return", it) }
        if (context.top() is Token.Identifier && (context.top() as Token.Identifier).lexeme == "Unit") {
            val unit = context.consumeToken()
            return ReturnFunctionStatementAstNode(null, true).at(context.rangeFrom(start), unitValue = unit.range)
        } else if (context.top() is Token.Punctuation.RBrace) {
            val end = keyword.range?.end
            return ReturnFunctionStatementAstNode(null, true)
                .at(context.rangeFrom(start), unitValue = end?.let { SourceRange(it, it) })
        } else if (context.endOfInput) {
            raise(AstErrorFactory.unexpectedEOF(context.top()))
        }
        return ReturnFunctionStatementAstNode(parseWith(expressionParser, context), true).at(context.rangeFrom(start))
    }
}
