package org.nnezh.root

import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class ProductFieldExecutionTest : NativeProgramTestSupport() {
    @Test
    fun `deep forward constructors and field reads agree on the innermost type`() {
        assertOutput("""
            type A(b: B)
            type B(c: C)
            type C(d: D)
            type D(n: Int)
            fun main() {
                val value: A = A(B(C(D(71))))
                printInt(value.b.c.d.n)
            }
        """, listOf("71"))
    }

    @ParameterizedTest
    @ValueSource(strings = [
        "type A(b: B) type Other(n: Int) type B(n: Int)",
        "type B(n: Int) type Other(n: Int) type A(b: B)",
    ])
    fun `nested products work in either declaration order`(types: String) {
        assertOutput("""
            $types
            fun main() {
                val a: A = A(B(7))
                val other: Other = Other(11)
                printInt(a.b.n)
                printInt(other.n)
            }
        """, listOf("7", "11"))
    }

    @Test
    fun `product can precede a sum whose payload is declared last`() {
        assertOutput("""
            type Holder(choice: Choice)
            type Choice = None | Some(cell: Cell)
            type Cell(n: Int)
            fun report(h: Holder) {
                when (h.choice) {
                    Some(c) -> { printInt(c.n) }
                    None -> { printInt(0) }
                }
            }
            fun main() {
                report(Holder(Some(Cell(8))))
                report(Holder(None))
            }
        """, listOf("8", "0"))
    }

    @Test
    fun `empty products can be constructed passed and stored alongside ordinary fields`() {
        assertOutput("""
            type Record(marker: Empty, value: Int)
            type Empty()
            fun wrap(e: Empty): Record { return Record(e, 42) }
            fun main() {
                val e: Empty = Empty()
                val record: Record = wrap(e)
                Empty()
                printInt(record.value)
            }
        """, listOf("42"))
    }

    @Test
    fun `writing a shadowed counter leaves the outer counter intact`() {
        assertOutput(
            """
            type mut Counter(value: Int)

            fun main(): Int {
                val item: Counter = Counter(7)
                if (true) {
                    val item: Counter = Counter(40)
                    item.value = item.value + 2
                    printInt(item.value)
                }
                printInt(item.value)
                return 0
            }
            """,
            listOf("42", "7"),
        )
    }

    @Test
    fun `writing a nested field preserves its sibling with the same field name`() {
        assertOutput(
            """
            type mut Cell(value: Int)
            type PairOfCells(left: Cell, right: Cell)

            fun main(): Int {
                val pair: PairOfCells = PairOfCells(Cell(3), Cell(11))
                pair.left.value = pair.right.value + 2
                printInt(pair.left.value)
                printInt(pair.right.value)
                return 0
            }
            """,
            listOf("13", "11"),
        )
    }

    @Test
    fun `when branches read the selected payload even with identical binding names`() {
        assertOutput(
            """
            type Cell(value: Int)
            type Choice = First(cell: Cell) | Second(cell: Cell)

            fun report(choice: Choice): Unit {
                when (choice) {
                    First(item) -> { printInt(item.value + 100) }
                    Second(item) -> { printInt(item.value + 200) }
                }
            }

            fun main(): Int {
                report(Second(Cell(7)))
                report(First(Cell(3)))
                return 0
            }
            """,
            listOf("207", "103"),
        )
    }
}
