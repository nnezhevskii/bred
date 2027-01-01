package org.nnezh.bred.ast.parsers

import arrow.core.raise.Raise
import org.nnezh.bred.ast.AssignmentStatementAstNode
import org.nnezh.bred.ast.AssignmentOrigin
import org.nnezh.bred.ast.ASTError
import org.nnezh.bred.ast.AstErrorFactory.buildError
import org.nnezh.bred.ast.BinaryExpressionASTNode
import org.nnezh.bred.ast.BinaryOperator
import org.nnezh.bred.ast.BlockAstNode
import org.nnezh.bred.ast.ExpressionASTNode
import org.nnezh.bred.ast.ForHeaderLocation
import org.nnezh.bred.ast.ForStatementAstNode
import org.nnezh.bred.ast.IntLiteralExpressionNode
import org.nnezh.bred.ast.LocatedBinaryOperator
import org.nnezh.bred.ast.Parser
import org.nnezh.bred.ast.ScalarVariableInitializationASTNode
import org.nnezh.bred.ast.TokensContext
import org.nnezh.bred.ast.VariableExpressionNode
import org.nnezh.bred.ast.WhileStatementAstNode
import org.nnezh.bred.ast.at
import org.nnezh.bred.ast.match
import org.nnezh.bred.ast.parseWith
import org.nnezh.bred.ast.syntheticAt
import org.nnezh.bred.common.TypeNames
import org.nnezh.bred.common.TypeRef
import org.nnezh.lexer.SourceRange
import org.nnezh.lexer.Token

class ForParser(
    private val expressionParser: Parser<ExpressionASTNode>,
    private val blockParser: Lazy<Parser<BlockAstNode>>,
) : Parser<ForStatementAstNode> {
    override fun Raise<ASTError>.parse(context: TokensContext): ForStatementAstNode {
        val start = context.start()
        match<Token.Keyword.For>(context.consumeToken()) { buildError("for", it) }
        match<Token.Punctuation.LParen>(context.consumeToken()) { buildError("(", it) }
        val counterName = match<Token.Identifier>(context.consumeToken()) { buildError("for-variable", it) }
        match<Token.Keyword.In>(context.consumeToken()) { buildError("in", it) }
        val conditionStart = context.start()
        val initialValue = parseWith(expressionParser, context)
        val counterRange = context.rangeFrom(counterName.range?.start)
        val toKeyword = match<Token.Keyword.To>(context.consumeToken()) { buildError("to", it) }
        val finalValue = parseWith(expressionParser, context)
        val conditionRange = context.rangeFrom(conditionStart)
        match<Token.Punctuation.RParen>(context.consumeToken()) { buildError(")", it) }
        val innerBlock = parseWith(blockParser.value, context)
        val loopRange = context.rangeFrom(start)
        val syntheticOpPosition = toKeyword.position
        // Generated nodes take the places listed in D03. The instructions still report the position of `to`.
        val counterInit = ScalarVariableInitializationASTNode(
            counterName.lexeme, TypeRef(TypeNames.INT), initialValue, isMutable = true,
        ).syntheticAt(counterRange, nameRange = counterName.range)
        val toVariableName = "\$_right_border${counterName.lexeme}"
        val rightBorderInit = ScalarVariableInitializationASTNode(
            toVariableName, TypeRef(TypeNames.INT), finalValue, isMutable = false,
        ).syntheticAt(finalValue.location?.range)
        val limitToken = Token.Identifier(toVariableName, syntheticOpPosition)
        // Each occurrence of the counter is a node of its own, because analysis facts are keyed by identity.
        fun counterAt(range: SourceRange?) = VariableExpressionNode(counterName).syntheticAt(range)
        val desugared = listOf(
            counterInit,
            rightBorderInit,
            WhileStatementAstNode(
                BinaryExpressionASTNode(
                    counterAt(conditionRange),
                    LocatedBinaryOperator(BinaryOperator.Lt, syntheticOpPosition),
                    VariableExpressionNode(limitToken).syntheticAt(conditionRange),
                ).syntheticAt(conditionRange),
                bodyBlock = BlockAstNode(
                    listOf(
                        // Body declarations must not capture the synthetic increment.
                        innerBlock,
                        AssignmentStatementAstNode(
                            counterAt(loopRange),
                            BinaryExpressionASTNode(
                                counterAt(loopRange),
                                LocatedBinaryOperator(BinaryOperator.Plus, syntheticOpPosition),
                                IntLiteralExpressionNode(1).syntheticAt(loopRange),
                            ).syntheticAt(loopRange),
                            origin = AssignmentOrigin.FOR_INCREMENT,
                        ).syntheticAt(loopRange),
                    ),
                ).syntheticAt(loopRange),
            ).syntheticAt(loopRange),
        )
        return ForStatementAstNode(BlockAstNode(desugared).syntheticAt(loopRange)).at(
            loopRange,
            nameRange = counterName.range,
            forHeader = if (counterRange != null && conditionRange != null) ForHeaderLocation(counterRange, conditionRange) else null,
        )
    }
}
