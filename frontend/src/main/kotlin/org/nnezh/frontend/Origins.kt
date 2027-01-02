package org.nnezh.frontend

import org.nnezh.bred.ast.ASTNode
import org.nnezh.bred.ast.NodeLocation
import org.nnezh.lexer.SourcePoint
import org.nnezh.lexer.SourceRange
import org.nnezh.typedast.NodeOrigin
import org.nnezh.typedast.Position
import org.nnezh.typedast.SourceSpan

/** The place of a construct that the parser must have recorded. */
internal val ASTNode.place: NodeLocation
    get() = checkNotNull(location) { "No place recorded for ${this::class.simpleName}" }

/** The whole construct. A node that the parser added for a `for` stays synthetic. */
internal fun NodeLocation.construct(): NodeOrigin = if (synthetic) generated() else NodeOrigin.Source(span(range))

/** The name token, which is the origin of a declared symbol. */
internal fun NodeLocation.declaredName(): NodeOrigin =
    NodeOrigin.Source(span(checkNotNull(nameRange) { "No name recorded at $range" }))

/** The origin of a local or global symbol. The saved bound of a `for` has no name in the source. */
internal fun NodeLocation.declaredSymbol(): NodeOrigin =
    if (synthetic && nameRange == null) generated() else declaredName()

/** The type recorded apart from the construct: a result or the header of an instance. */
internal fun NodeLocation.writtenType(): NodeOrigin =
    NodeOrigin.Source(span(checkNotNull(writtenType) { "No type recorded at $range" }))

/** For a node without a token of its own, caused by this construct. */
internal fun NodeLocation.generated(): NodeOrigin = NodeOrigin.Synthetic(span(range))

/** The empty place right after the last token, where a missing `else` would start. */
internal fun NodeLocation.afterEnd(): NodeOrigin = NodeOrigin.Synthetic(span(SourceRange(range.end, range.end)))

/** The `else` token that starts this branch of a `when`. */
internal fun NodeLocation.elseToken(): NodeOrigin {
    val start = range.start
    val length = "else".length
    return NodeOrigin.Source(span(range.copy(end = start.copy(column = start.column + length, offset = start.offset + length))))
}

internal fun NodeLocation.returnedUnit(): NodeOrigin {
    val value = span(checkNotNull(unitValue))
    return if (value.start == value.end) NodeOrigin.Synthetic(value) else NodeOrigin.Source(value)
}

internal fun NodeLocation.beforeClosingBrace(): NodeOrigin {
    val end = range.end
    val brace = Position(end.line, end.column - 1, end.offset - 1)
    return NodeOrigin.Synthetic(SourceSpan(checkNotNull(file), brace, brace))
}

private fun NodeLocation.span(range: SourceRange) =
    SourceSpan(checkNotNull(file) { "No file recorded at $range" }, range.start.toPosition(), range.end.toPosition())

internal fun SourcePoint.toPosition() = Position(line, column, offset)
