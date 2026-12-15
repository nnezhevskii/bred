package org.nnezh.root

import org.junit.jupiter.api.Test

class ArrayExecutionTest : NativeProgramTestSupport() {
    @Test
    fun `equality of empty arrays uses storage identity`() {
        assertOutput("""
            val global: Int[0] = []
            fun main() {
                val a: Int[0]
                val b: Int[0] = []
                val alias: Array<Int> = a
                if (a == alias) { printInt(1) }
                if (a != b) { printInt(2) }
                if (global != a) { printInt(3) }
            }
        """, listOf("1", "2", "3"))
    }

    @Test
    fun `aliases share storage and mutable bindings can switch arrays`() {
        assertOutput("""
            fun bump(xs: Int[]) { xs[0] = xs[0] + 1 }
            fun main() {
                val a: Int[1] = [3]
                val other: Int[1] = [10]
                val b: Array<Int> = a
                var c: Array<Int> = b
                b[0] = 4
                printInt(a[0])
                bump(c)
                printInt(b[0])
                c = other
                c[0] = 11
                printInt(other[0])
                printInt(a[0])
            }
        """, listOf("4", "5", "11", "5"))
    }

    @Test
    fun `returned views retain global and caller storage through calls`() {
        assertOutput("""
            val shared: Int[1] = [7]
            fun getShared(): Array<Int> { return shared }
            fun pass(xs: Int[]): Array<Int> { val alias: Array<Int> = xs return alias }
            fun first(xs: Array<Int>): Int { return xs[0] }
            fun main() {
                val local: Int[1] = [8]
                val result: Array<Int> = pass(local)
                result[0] = 9
                printInt(first(pass(local)))
                val other: Array<Int> = getShared()
                other[0] = 42
                printInt(shared[0])
            }
        """, listOf("9", "42"))
    }

    @Test
    fun `specialized identity preserves the caller array despite a shadowed name`() {
        assertOutput("""
            fun identity<T>(value: T): T { return value }
            fun keep(xs: Int[], flag: Boolean): Array<Int> {
                val saved: Array<Int> = identity(xs)
                if (flag) {
                    val xs: Int[1] = [99]
                    return saved
                }
                return xs
            }
            fun main() {
                val data: Int[1] = [17]
                val result: Array<Int> = keep(data, true)
                printInt(result[0])
            }
        """, listOf("17"))
    }

    @Test
    fun `empty arrays can be passed without reading an element`() {
        assertOutput("""
            val global: Int[0] = []
            val empty: Int[0]
            fun count(xs: Int[], n: Int): Int { return n }
            fun main() {
                val local: Int[0] = []
                val another: Int[0]
                val single: Int[1] = [6]
                printInt(count(global, 0) + count(empty, 0))
                printInt(count(local, 0) + count(another, 0))
                printInt(single[0])
            }
        """, listOf("0", "0", "6"))
    }
}
