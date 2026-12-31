package org.nnezh.typedast

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.nnezh.typedast.NodeOrigin.External
import org.nnezh.typedast.NodeOrigin.Source
import org.nnezh.typedast.NodeOrigin.Synthetic

class OriginAndListsTest {
    private val span = SourceSpan("a.bred", Position(1, 1, 0), Position(1, 2, 1))

    @Test
    fun distinguishesOriginsAtTheSameSpan() {
        assertEquals(span, Source(span).span)
        assertEquals(span, Synthetic(span).span)
        assertNotEquals(Source(span), Synthetic(span))
    }

    @Test
    fun validatesProviderOnConstructionAndCopy() {
        val external = External("runtime")
        assertEquals("runtime", external.providerId)
        assertThrows<IllegalArgumentException> { External("") }
        assertThrows<IllegalArgumentException> { external.copy(providerId = "") }
    }

    private class Groups(rows: List<List<Int>>) {
        val rows = NonEmpty(rows.map { it.immutableCopy() })

        fun copy(rows: List<List<Int>> = this.rows) = Groups(rows)
    }

    @Test
    fun snapshotsNestedListsOnConstructionAndCopy() {
        val row = mutableListOf(3, 1, 3)
        val rows = mutableListOf(row, mutableListOf())
        val original = Groups(rows)
        row.clear()
        rows.clear()
        assertEquals(listOf(listOf(3, 1, 3), emptyList()), original.rows)

        val values = arrayOf(7, 2)
        val replacement = mutableListOf(values.asList())
        val copy = original.copy(replacement)
        values[0] = 0
        replacement.clear()
        assertEquals(listOf(listOf(7, 2)), copy.rows)
        assertEquals(listOf(3, 1, 3), original.rows.first())
        assertThrows<IllegalArgumentException> { original.copy(emptyList()) }
    }

    @Test
    fun nonEmptySnapshotsItsInputAndRejectsEmptyLists() {
        assertThrows<IllegalArgumentException> { NonEmpty(emptyList<Int>()) }
        val input = mutableListOf(2, 1)
        val snapshot = NonEmpty(input)
        input.clear()
        assertEquals(listOf(2, 1), snapshot)
    }

    @Test
    fun publishedListsRejectWrites() {
        val rows: List<List<Int>> = Groups(listOf(listOf(1, 2))).rows
        assertThrows<ClassCastException> { (rows as MutableList).clear() }
        assertThrows<UnsupportedOperationException> { (rows.first() as MutableList).clear() }
    }
}
