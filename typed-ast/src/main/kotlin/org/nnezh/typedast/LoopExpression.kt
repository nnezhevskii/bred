package org.nnezh.typedast

class LoopExpression(body: BlockExpression, origin: NodeOrigin) : TypedExpression(loopType(body), origin) {
    val body = if (body.expressions.lastOrNull()?.type?.needsDiscard() == true) {
        BlockExpression(body.expressions, body.origin, discardResult = true)
    } else body
}

private fun loopType(body: BlockExpression): ExpressionType {
    val exits = mutableListOf<ExpressionType>()

    // Return whether evaluation can continue to the next strict operand.
    fun visit(expression: TypedExpression): Boolean {
        when (expression) {
            is BreakExpression -> if (visit(expression.value)) exits.add(expression.value.type)
            is ReturnExpression -> visit(expression.value)
            is LoopExpression -> Unit // Its exits belong to that loop.
            is BlockExpression -> expression.expressions.all(::visit)
            is MatchExpression -> if (visit(expression.subject)) {
                for (branch in expression.branches) {
                    val pattern = branch.pattern
                    if (pattern is ValuePattern && !visit(pattern.value)) break
                    visit(branch.body)
                }
            }
            is DiscardExpression -> visit(expression.value)
            is DeclarationExpression -> visit(expression.initializer)
            is StaticArrayDeclaration -> (expression.initializer as? Explicit)?.elements?.all(::visit)
            is CallExpression -> expression.arguments.all(::visit)
            is ProductConstruction -> expression.initializers.all { visit(it.value) }
            is SumConstruction -> expression.initializers.all { visit(it.value) }
            is UnaryExpression -> visit(expression.operand)
            is BinaryExpression -> if (visit(expression.left)) visit(expression.right)
            is FieldAccess -> visit(expression.receiver)
            is ArrayElementAccess -> if (visit(expression.array)) visit(expression.index)
            is AssignmentExpression -> {
                val target = expression.target
                if (target !is ArrayElementTarget || (visit(target.array) && visit(target.index))) {
                    visit(expression.value)
                }
            }
            is VariableReference, is IntLiteral, is LongLiteral, is DoubleLiteral,
            is BooleanLiteral, is StringLiteral, is UnitLiteral -> Unit
        }
        return expression.type != NeverType
    }

    visit(body)
    return inferCommonType(exits)
}
