package org.nnezh.root

import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class EqualityExecutionTest : NativeProgramTestSupport() {
    @Test
    fun `an exact function match wins over an explicit variant inside a generic call`() {
        assertOutput("""
            type Pick<T> = Take(value: T) | Skip
            fun Take(x: Int): Int { printInt(9) return x }
            fun same<T>(x: T, y: T): Boolean { return x == y }
            fun main() {
                if (same(Take<Int>(2), 2)) { printInt(1) }
                if (same(Take<Int>(2), Take<Int>(2))) { printInt(1) }
            }
        """, listOf("9", "1", "9", "9", "1"))
    }

    @Test
    fun `a function with different parameters leaves the matching variant selected`() {
        assertOutput("""
            type Pick<T> = Take(value: T) | Skip
            fun Take(x: String): String { printInt(9) return x }
            fun same<T>(x: T, y: T): Boolean { return x == y }
            fun main() {
                val saved: Pick<Int> = Take<Int>(2)
                if (same(Take<Int>(2), saved)) { printInt(1) }
                if (same(Take(2), saved)) { printInt(2) }
            }
        """, listOf("1", "2"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["Take(2), get()", "get(), Take(2)"])
    fun `implicit variant sees a later return type in either argument order`(args: String) {
        assertOutput("""
            type Pick<T> = Take(value: T) | Skip
            fun Take(x: String): String { printInt(9) return x }
            fun same<T>(x: T, y: T): Boolean { return x == y }
            fun main() {
                if (same($args)) { printInt(1) }
            }
            fun get(): Pick<Int> { return Take<Int>(2) }
        """, listOf("1"))
    }

    @Test
    fun `function precedence includes externs and array parameters`() {
        assertOutput("""
            type Pick<T> = Take(value: T) | intToString(value: T)
            fun Take(xs: Int[]): Int { return xs[0] }
            fun same<T>(x: T, y: T): Boolean { return x == y }
            fun main() {
                val xs: Int[1] = [7]
                if (same(Take<Int>(xs), 7)) { printInt(1) }
                if (same(intToString<Int>(2), "2")) { printInt(2) }
            }
        """, listOf("1", "2"))
    }

    @Test
    fun `generic bodies see globals and both array spellings while nearer bindings win`() {
        assertOutput("""
            val g: Int = 2
            val xs: Int[1] = [3]
            val ys: Array<Int>[1] = [4]
            fun same<T>(x: T, y: T): Boolean { return x == y }
            fun first<T>(values: Array<T>): T { return values[0] }
            fun check<T>(expected: T) {
                if (same(g, expected)) { printInt(1) }
                if (same(first(xs), xs[0])) { printInt(2) }
                if (same(first(ys), ys[0])) { printInt(3) }
            }
            fun shadow(g: String) {
                if (same(g, "param")) { printInt(4) }
                if (true) {
                    val g: Boolean = true
                    if (same(g, true)) { printInt(5) }
                }
            }
            fun main() { check(2) shadow("param") }
        """, listOf("1", "2", "3", "4", "5"))
    }

    @ParameterizedTest
    @ValueSource(strings = [
        "same(p.a, get())",
        "same(get(), p.a)",
        "same(p.a, Box<Int>(2))",
        "same(p.a, Box<Int>(g))",
        "same(p.nested.v, get())",
        "same(p.a, saved)",
        "same(p, P(get(), p.nested))",
    ])
    fun `inference agrees for specialized fields calls constructors and locals`(comparison: String) {
        assertOutput("""
            val g: Int = 2
            type Box<T>(v: T)
            type P(a: Box<Int>, nested: Box<Box<Int>>)
            fun same<T>(x: T, y: T): Boolean { return x == y }
            fun get(): Box<Int> { return Box<Int>(2) }
            fun main() {
                val p: P = P(get(), Box<Box<Int>>(get()))
                val saved: Box<Int> = get()
                if ($comparison) { printInt(1) }
            }
        """, listOf("1"))
    }

    @Test
    fun `a constructor inside a generic call uses the enclosing type mapping`() {
        assertOutput("""
            type Box<T>(v: T)
            fun same<T>(x: T, y: T): Boolean { return x == y }
            fun check<T>(v: T): Boolean {
                val saved: Box<T> = Box<T>(v)
                return same(saved, Box<T>(v))
            }
            fun main() {
                if (check(2)) { printInt(1) }
                if (check("two")) { printInt(2) }
            }
        """, listOf("1", "2"))
    }

    @Test
    fun `underscores preserve variant and payload boundaries in constructors matching and equality`() {
        assertOutput("""
            type S = A(b_c: Int) | A_b(c: Int)
            fun read(x: S) {
                when (x) {
                    A(first) -> { printInt(first) }
                    A_b(second) -> { printInt(second) }
                }
            }
            fun main() {
                val a: S = A(1)
                if (a != A_b(1)) { printInt(1) }
                if (a == A(1)) { printInt(2) }
                if (A_b(3) != A_b(4)) { printInt(3) }
                read(A(11))
                read(A_b(22))
            }
        """, listOf("1", "2", "3", "11", "22"))
    }

    @Test
    fun `generic products inside fields and positional payloads retain their value types`() {
        assertOutput("""
            type Box<T>(value: T)
            type Person(name: String)
            type PersonBox(value: Box<Person>)
            type Pair(a: Box<Int>, b: Box<Box<Int>>)
            type Event = Idle | Changed<Box<Int>>
            fun same<T>(x: T, y: T): Boolean { return x == y }
            fun main() {
                val a: PersonBox = PersonBox(Box<Person>(Person("A")))
                val b: PersonBox = PersonBox(Box<Person>(Person("B")))
                if (a != b) { println(a.value.value.name) }
                val p: Pair = Pair(Box<Int>(7), Box<Box<Int>>(Box<Int>(7)))
                if (same(p.a, p.b.value)) { printInt(p.b.value.value) }
                val e: Event = Changed(p.a)
                if (e == Changed(Box<Int>(7))) { printInt(8) }
                if (e != Idle) { printInt(9) }
            }
        """, listOf("A", "7", "8", "9"))
    }

    @Test
    fun `nested products compare values including full string contents`() {
        assertOutput("""
            type Record(name: String, data: Metrics)
            type Metrics(count: Long, ratio: Double, ok: Boolean)
            fun main() {
                val a: Record = Record("é\0x", Metrics(7L, 0.0, true))
                val b: Record = Record("é" + "\0x", Metrics(7L, -0.0, true))
                if (a == b) { printInt(1) }
                if (a != b) { printInt(99) }
                if (a != Record("é\0y", b.data)) { printInt(2) }
                if (a != Record(a.name, Metrics(8L, 0.0, true))) { printInt(3) }
                if (a != Record(a.name, Metrics(7L, 1.0, true))) { printInt(4) }
                if (a != Record(a.name, Metrics(7L, 0.0, false))) { printInt(5) }
            }
        """, listOf("1", "2", "3", "4", "5"))
    }

    @Test
    fun `sum equality follows the tag and all fields of the selected variant`() {
        assertOutput("""
            type Envelope(result: Result)
            type Result = Missing | Found(item: Item, note: String) | Other(item: Item, note: String)
            type Item(id: Int)
            fun main() {
                val x: Result = Found(Item(2), "ok")
                val y: Result = Found(Item(2), "o" + "k")
                val empty: Result = Missing
                if (x == y) { printInt(1) }
                if (x != Found(Item(3), "ok")) { printInt(2) }
                if (x != Found(Item(2), "no")) { printInt(3) }
                if (x != Other(Item(2), "ok")) { printInt(4) }
                if (empty == Missing) { printInt(5) }
                if (empty == x) { printInt(99) }
                if (Envelope(x) == Envelope(y)) { printInt(6) }
                if (Envelope(x) != Envelope(empty)) { printInt(7) }
            }
        """, listOf("1", "2", "3", "4", "5", "6", "7"))
    }

    @Test
    fun `empty products compare equal and both operands run once in order`() {
        assertOutput("""
            type Empty()
            fun make(n: Int): Empty { printInt(n) return Empty() }
            fun main() {
                if (make(1) == make(2)) { printInt(3) }
                if (make(4) != make(5)) { printInt(99) }
            }
        """, listOf("1", "2", "3", "4", "5"))
    }

    @Test
    fun `specialized sum equality and product when use the same value rules`() {
        assertOutput("""
            type Key(code: Int)
            fun equal<T>(a: T, b: T): Boolean { return a == b }
            fun main() {
                val x: Maybe<Int> = Just<Int>(7)
                val y: Maybe<Int> = Just<Int>(8)
                if (equal(x, Just<Int>(7))) { printInt(1) }
                if (x != y) { printInt(2) }
                val k: Key = Key(42)
                when (k) {
                    Key(0) -> { printInt(99) }
                    Key(42) -> { printInt(3) }
                    else -> { printInt(98) }
                }
            }
        """, listOf("1", "2", "3"))
    }
}
