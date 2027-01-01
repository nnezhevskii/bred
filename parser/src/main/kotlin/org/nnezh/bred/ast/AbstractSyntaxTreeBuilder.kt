package org.nnezh.bred.ast

import arrow.core.Either
import arrow.core.raise.either
import org.nnezh.lexer.Token

class AbstractSyntaxTreeBuilder(
    expressionParser: Parser<ExpressionASTNode>? = null,
    factory: ParserFactory = ParserFactory(expressionParser = expressionParser),
) {
    private val programParser = factory.programParser()

    /** [file] identifies the source in the place of every node. Needed when several inputs are merged. */
    fun build(tokens: List<Token>, file: String? = null): Either<ASTError, ASTNode> = either {
        parseWith(programParser, TokensContext(tokens)).also { if (file != null) it.assignFile(file) }
    }
}
