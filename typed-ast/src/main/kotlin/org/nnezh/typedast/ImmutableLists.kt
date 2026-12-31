package org.nnezh.typedast

/** Snapshot one level. Freeze nested lists from the inside out before publishing. */
internal fun <T : Any> List<T>.immutableCopy(): List<T> = java.util.List.copyOf(this)

/** Like immutableCopy, requires immutable elements. */
class NonEmpty<out T : Any>(elements: List<T>) : AbstractList<T>() {
    private val values = elements.immutableCopy()

    init {
        require(values.isNotEmpty()) { "Expected at least one element" }
    }

    override val size: Int get() = values.size
    override fun get(index: Int): T = values[index]
}
