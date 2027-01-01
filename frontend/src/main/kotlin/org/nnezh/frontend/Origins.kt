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

/** The whole construct. */
internal fun NodeLocation.construct(): NodeOrigin = NodeOrigin.Source(span(range))

/** The name token, which is the origin of a declared symbol. */
internal fun NodeLocation.declaredName(): NodeOrigin =
    NodeOrigin.Source(span(checkNotNull(nameRange) { "No name recorded at $range" }))

/** The type recorded apart from the construct: a result or the header of an instance. */
internal fun NodeLocation.writtenType(): NodeOrigin =
    NodeOrigin.Source(span(checkNotNull(writtenType) { "No type recorded at $range" }))

/** For a declaration without a token of its own, caused by this construct. */
internal fun NodeLocation.generated(): NodeOrigin = NodeOrigin.Synthetic(span(range))

private fun NodeLocation.span(range: SourceRange) =
    SourceSpan(checkNotNull(file) { "No file recorded at $range" }, range.start.toPosition(), range.end.toPosition())

private fun SourcePoint.toPosition() = Position(line, column, offset)
