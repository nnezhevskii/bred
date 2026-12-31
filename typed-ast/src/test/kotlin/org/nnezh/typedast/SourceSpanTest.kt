package org.nnezh.typedast

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class SourceSpanTest {
    private val start = Position(1, 1, 0)

    @Test
    fun acceptsFileStartAndEmptyEof() {
        val span = SourceSpan("a.bred", start, Position(1, 2, 1))
        assertEquals(Position(1, 1, 0), span.start)
        val eof = SourceSpan(span.file, span.end, Position(1, 2, 1))
        assertEquals(eof.start, eof.end)
    }

    @Test
    fun acceptsColumnResetOnNextLine() {
        val span = SourceSpan("a.bred", Position(1, 3, 2), Position(2, 1, 4))
        assertEquals(Position(2, 1, 4), span.end)
    }

    @Test
    fun rejectsInvalidCoordinates() {
        assertThrows<IllegalArgumentException> { Position(0, 1, 0) }
        assertThrows<IllegalArgumentException> { Position(1, 0, 0) }
        assertThrows<IllegalArgumentException> { Position(-1, 1, 0) }
        assertThrows<IllegalArgumentException> { Position(1, -1, 0) }
        assertThrows<IllegalArgumentException> { Position(1, 1, -1) }
    }

    @Test
    fun rejectsEmptyFile() {
        assertThrows<IllegalArgumentException> { SourceSpan("", start, start) }
    }

    @Test
    fun rejectsReversedOffsetLineOrSameLineColumnIndependently() {
        val from = Position(2, 3, 5)
        assertThrows<IllegalArgumentException> { SourceSpan("a.bred", from, Position(2, 4, 4)) }
        assertThrows<IllegalArgumentException> { SourceSpan("a.bred", from, Position(1, 7, 6)) }
        assertThrows<IllegalArgumentException> { SourceSpan("a.bred", from, Position(2, 2, 6)) }
    }

    @Test
    fun rejectsDifferentPositionsAtEqualOffsets() {
        assertThrows<IllegalArgumentException> { SourceSpan("a.bred", start, Position(1, 2, 0)) }
        assertThrows<IllegalArgumentException> { SourceSpan("a.bred", start, Position(2, 1, 0)) }
    }
}
