package org.nnezh.typedast

/** Line and column start at 1. Column and offset count UTF-16 code units in the original file. */
data class Position(val line: Int, val column: Int, val offset: Int) {
    init {
        require(line >= 1) { "Line must be positive" }
        require(column >= 1) { "Column must be positive" }
        require(offset >= 0) { "Offset must be non-negative" }
    }
}

/** Half-open range from start (inclusive) to end (exclusive). */
data class SourceSpan(val file: String, val start: Position, val end: Position) {
    init {
        require(file.isNotEmpty()) { "File identifier must be non-empty" }
        require(start.offset <= end.offset) { "End offset precedes start offset" }
        require(start.line <= end.line) { "End line precedes start line" }
        require(start.line != end.line || start.column <= end.column) { "End column precedes start column on the same line" }
        require(start.offset != end.offset || start == end) { "Empty span must have identical positions" }
    }
}
