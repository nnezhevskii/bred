package org.nnezh.frontend

import org.junit.jupiter.api.Assertions.assertSame
import org.nnezh.typedast.*

/** The only function with this exact concrete name, so a specialization needs its mangled name. */
internal fun TypedProgram.function(name: String): FunctionDefinition = functions.single { it.symbol.name == name }

internal fun FunctionDefinition.parameter(name: String): VariableSymbol = parameters.single { it.name == name }

/** The only variable or static array declared in the body with this name. */
internal fun FunctionDefinition.declaration(name: String): VariableDeclaration =
    body.subtree().filterIsInstance<VariableDeclaration>().single { it.symbol.name == name }

/** Every call in the body in evaluation order, including patterns and unreachable code. */
internal fun FunctionDefinition.calls(): List<CallExpression> =
    body.subtree().filterIsInstance<CallExpression>().toList()

internal fun FunctionDefinition.assignments(): List<AssignmentExpression> =
    body.subtree().filterIsInstance<AssignmentExpression>().toList()

/** Compares the declaration. Another function with an equal name or signature is a different target. */
internal fun assertTarget(expected: FunctionSymbol, call: CallExpression) =
    assertSame(expected, call.target) { "Expected a call of ${expected.name}, got ${call.target.name}" }

/** Operands come before the node that uses them. */
internal fun TypedExpression.subtree(): Sequence<TypedExpression> =
    children().asSequence().flatMap { it.subtree() } + this

private fun TypedExpression.children(): List<TypedExpression> = when (this) {
    is DeclarationExpression -> listOf(initializer)
    is StaticArrayDeclaration -> (initializer as? Explicit)?.elements.orEmpty()
    is AssignmentExpression -> when (val target = target) {
        is ArrayElementTarget -> listOf(target.array, target.index, value)
        is VariableTarget, is FieldTarget -> listOf(value)
    }
    is BlockExpression -> expressions
    is LoopExpression -> listOf(body)
    is MatchExpression -> listOf(subject) + branches.flatMap { listOfNotNull((it.pattern as? ValuePattern)?.value, it.body) }
    is ReturnExpression -> listOf(value)
    is BreakExpression -> listOf(value)
    is DiscardExpression -> listOf(value)
    is CallExpression -> arguments
    is ProductConstruction -> initializers.map { it.value }
    is SumConstruction -> initializers.map { it.value }
    is UnaryExpression -> listOf(operand)
    is BinaryExpression -> listOf(left, right)
    is FieldAccess -> listOf(receiver)
    is ArrayElementAccess -> listOf(array, index)
    is VariableReference, is IntLiteral, is LongLiteral, is DoubleLiteral,
    is BooleanLiteral, is StringLiteral, is UnitLiteral -> emptyList()
}
