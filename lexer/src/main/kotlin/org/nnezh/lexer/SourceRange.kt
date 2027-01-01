package org.nnezh.lexer

/**
 * A point in the original text. [line] and [column] are 1-based, [offset] is 0-based.
 * Columns and offsets count UTF-16 code units. Only LF starts a new line.
 */
data class SourcePoint(val line: Int, val column: Int, val offset: Int)

/** Half-open range: [start] is inclusive, [end] is exclusive. Equal points denote an empty range. */
data class SourceRange(val start: SourcePoint, val end: SourcePoint)
