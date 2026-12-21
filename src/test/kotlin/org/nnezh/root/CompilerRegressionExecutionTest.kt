package org.nnezh.root

import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class CompilerRegressionExecutionTest : NativeProgramTestSupport() {
    @Test
    fun `type parameters named after builtins preserve array suffixes and implicit results`() {
        assertOutput("""
            typeclass Emit<Unit> { fun emit(x: Unit) }
            instance Emit<Int> { fun emit(x: Int) { printInt(x) } }
            typeclass First<Array> { fun first(values: Array[]): Int }
            instance First<Int> { fun first(xs: Int[]): Int { return xs[0] } }
            fun main() {
                val a: Int[1] = [3]
                emit(first(a))
            }
        """, listOf("3"))
    }

    @Test
    fun `instance with a matching signature can rename its parameter`() {
        assertOutput("""
            typeclass Scored<T> { fun score(v: T): Int }
            instance Scored<Int> { fun score(value: Int): Int { return value } }
            fun main() { printInt(score(3)) }
        """, listOf("3"))
    }

    @Test
    fun `temporary-like names and later declarations preserve original inputs`() {
        assertOutput("""
            fun first(var3: Int): Int { val result: Int = var3 + 1 val var4: Int = 99 return result }
            fun second(var2: Int): Int { return var2 + 1 }
            fun main(): Int { printInt(first(7)) printInt(second(7)) return 0 }
        """, listOf("8", "8"))
    }

    @Test
    fun `same and different typed shadows preserve outer scalar and product bindings`() {
        assertOutput("""
            type P(x: Int)
            type Q(y: Int)
            fun read(p: P): Int { if (true) { val p: Q = Q(99) printInt(p.y) } return p.x }
            fun main(): Int {
                val n: Int = 1
                if (true) { val n: Int = 2 printInt(n) }
                printInt(n)
                if (true) { val n: String = "inner" println(n) }
                printInt(n)
                printInt(read(P(7)))
                return 0
            }
        """, listOf("2", "1", "inner", "1", "99", "7"))
    }

    @Test
    fun `C name conversion preserves Unicode variables through fields and calls`() {
        assertOutput("""
            type mut Cell(value: Int)
            val число: Int = 5
            fun read(ячейка: Cell): Int { ячейка.value = ячейка.value + число return ячейка.value }
            fun main(): Int { val ячейка: Cell = Cell(2) printInt(read(ячейка)) return 0 }
        """, listOf("7"))
    }

    @Test
    fun `generic returning for retains the origin of its synthetic step`() {
        assertOutput("""
            fun first<T>(value: T): T { for (i in 0 to 2) { return value } return value }
            fun main(): Int { printInt(first(7)) return 0 }
        """, listOf("7"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["Off()", "val flag: Flag = Off() when (flag) { Off -> { printInt(0) } On -> { printInt(1) } }"])
    fun `function sharing a sum constructor name retains its effect`(statement: String) {
        assertOutput("""
            type Flag = Off | On
            fun Off(): Flag { println("called") return On }
            fun main(): Int { $statement return 0 }
        """, if (statement == "Off()") listOf("called") else listOf("called", "1"))
    }

    @Test
    fun `function sharing a product constructor name remains a function`() {
        assertOutput("""
            type Box(value: Int)
            fun Box(): Box { println("called") return Box(7) }
            fun main(): Int { Box() val value: Box = Box() printInt(value.value) return 0 }
        """, listOf("called", "called", "7"))
    }

    @Test
    fun `Unit main exits with zero and permits wrapper-like local names`() {
        assertOutput("fun main() { val size: Int = 7 val arg: Int = 8 printInt(size + arg) }", listOf("15"))
    }

    @Test
    fun `global scalar storage is shared by functions and supports literal types`() {
        assertOutput("""
            val limit: Int = 7
            val low: Int = -2147483648
            val wide: Long = -2147483649L
            val ratio: Double = -1.5
            val enabled: Boolean = !false
            val title: String = "é😀\0x"
            val values: Int[2] = [-1, 2]
            fun first(): Int { return limit }
            fun second(): Int { return limit }
            fun main(): Int {
                printInt(first()) printInt(second()) printInt(low)
                printLong(wide) printDouble(ratio)
                if (enabled) { println(title + "!") }
                printInt(values[0])
                return 0
            }
        """, listOf("7", "7", "-2147483648", "-2147483649", "-1.500000", "é😀\u0000x!", "-1"))
    }

    @Test
    fun `generic operators specialize to their actual result type`() {
        assertOutput("""
            fun id<T>(value: T): T { return value }
            fun main(): Int {
                if (id(1 < 2)) { printInt(id(1 + 2)) }
                if (id(!false)) { printInt(id(-7)) }
                if (id("a" == "a")) { println(id("é" + "!")) }
                return 0
            }
        """, listOf("3", "-7", "é!"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["val", "var"])
    fun `shadowing loop counter terminates and preserves iteration count`(binding: String) {
        assertOutput("""
            fun main(): Int {
                var count: Int = 0
                for (i in 0 to 2) { $binding i: Int = 77 count = count + 1 printInt(i) }
                printInt(count)
                return 0
            }
        """, listOf("77", "77", "2"))
    }

    @Test
    fun `nested loops preserve user names and outer counters`() {
        assertOutput("""
            fun main(): Int {
                val _right_borderi: Int = 9
                for (i in 0 to 2) {
                    for (i in 0 to 2) { printInt(i) }
                    printInt(_right_borderi)
                    printInt(i)
                }
                return 0
            }
        """, listOf("0", "1", "9", "0", "0", "1", "9", "1"))
    }

    @Test
    fun `parameter shadows constructor while unshadowed name constructs a value`() {
        assertOutput("""
            type Flag = Off | On
            fun value(Off: Int): Int { return Off }
            fun flag(): Flag { return Off }
            fun main(): Int {
                printInt(value(7))
                val selected: Flag = flag()
                when (selected) { Off -> { printInt(1) } On -> { printInt(2) } }
                return 0
            }
        """, listOf("7", "1"))
    }

    @Test
    fun `Unit return performs its call once`() {
        assertOutput("""
            fun effect() { println("called") }
            fun delegate() { return effect() }
            fun main(): Int { delegate() return 0 }
        """, listOf("called"))
    }

    @Test
    fun `discarded constructors preserve argument effects`() {
        assertOutput("""
            type Pair(value: Int)
            type Choice = One(value: Int) | Empty
            fun next(): Int { println("effect") return 1 }
            fun main(): Int { Pair(next()) One(next()) return 0 }
        """, listOf("effect", "effect"))
    }

    @Test
    fun `copying and returning strings preserves content`() {
        assertOutput("""
            fun copy(value: String): String { val result: String = value return result }
            fun main(): Int {
                val original: String = "hello"
                var result: String = original
                println(copy(result))
                result = "goodbye"
                println(result)
                println(original)
                return 0
            }
        """, listOf("hello", "goodbye", "hello"))
    }

    @Test
    fun `local and global UTF-8 strings preserve bytes including embedded NUL`() {
        assertOutput("""
            val words: String[2] = ["é😀", "a\0b"]
            fun main(): Int {
                val local: String = "é😀"
                println(local + "!")
                println(words[0] + "!")
                println("a\0b" + "!")
                println(words[1] + "!")
                return 0
            }
        """, listOf("é😀!", "é😀!", "a\u0000b!", "a\u0000b!"))
    }

    @Test
    fun `string comparisons use content and length`() {
        assertOutput("""
            fun main(): Int {
                val first: String = "a" + "b"
                val second: String = "ab"
                if (first == second) { printInt(1) }
                if (first != "ac") { printInt(2) }
                if (first < "abc") { printInt(3) }
                if (first <= second) { printInt(4) }
                if ("b" > first) { printInt(5) }
                if (first >= second) { printInt(6) }
                if ("a\0b" != "a\0c") { printInt(7) }
                return 0
            }
        """, (1..7).map { it.toString() })
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "abc", "abc\n", "42"])
    fun `readInt terminates at EOF`(input: String) {
        assertOutput("fun main(): Int { printInt(readInt()) return 0 }",
            listOf(if (input == "42") "42" else "0"), input = input)
    }

    @Test
    fun `C keyword and generated function-like user names remain callable`() {
        assertOutput("""
            fun switch(value: Int): Int { return value + 1 }
            fun bred_fn_0(value: Int): Int { return switch(value) }
            fun main(): Int { printInt(bred_fn_0(7)) return 0 }
        """, listOf("8"))
    }
}
