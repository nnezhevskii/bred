package org.nnezh.typedast

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ValueLayoutCycleTest {
    private val ids = SymbolIds()
    private val origin = NodeOrigin.Source(SourceSpan("type.bred", Position(1, 1, 0), Position(1, 2, 1)))
    private fun type(name: String) = TypeSymbol(ids.nextTypeId(), name, origin)

    private fun product(symbol: TypeSymbol, vararg types: ValueType): ProductDefinition {
        val fields = types.mapIndexed { index, type ->
            FieldSymbol(ids.nextFieldId(), "f$index", type, FieldOwner.Product(symbol), origin)
        }
        return ProductDefinition(symbol, fields, mutable = false, origin)
    }

    private fun sum(symbol: TypeSymbol, payload: ValueType): SumDefinition {
        val empty = VariantSymbol(ids.nextVariantId(), "Empty", emptyList(), origin)
        val id = ids.nextVariantId()
        val field = FieldSymbol(ids.nextFieldId(), "value", payload, FieldOwner.Variant(id), origin)
        val some = VariantSymbol(id, "Some", listOf(field), origin)
        return SumDefinition(symbol, NonEmpty(listOf(empty, some)), origin)
    }

    private fun assertCycle(definitions: List<TypeDefinition>, vararg expected: String) {
        val path = requireNotNull(findValueLayoutCycle(definitions))
        assertEquals(path.first(), path.last())
        val names = path.map { it.name }
        assertTrue(expected.indices.any { start ->
            val rotated = expected.drop(start) + expected.take(start)
            names == rotated + rotated.first()
        }) { "Expected a closed cycle through ${expected.toList()} in order, got $names" }
    }

    @Test
    fun detectsAnUnusedSelfLoop() {
        val a = type("A")
        assertCycle(listOf(product(type("Unused")), product(a, ProductType(a))), "A")
    }

    @Test
    fun detectsMutualProductRecursion() {
        val a = type("A")
        val b = type("B")
        assertCycle(listOf(product(a, ProductType(b)), product(b, ProductType(a))), "A", "B")
    }

    @Test
    fun emptyVariantDoesNotBreakMaybeCycle() {
        val node = type("Node")
        val maybe = type("Maybe<Node>")
        assertCycle(listOf(product(node, SumType(maybe)), sum(maybe, ProductType(node))), "Node", "Maybe<Node>")
    }

    @Test
    fun followsDirectedPayloadEdgesWithoutTheAcyclicPrefix() {
        val a = type("A")
        val b = type("B")
        val c = type("C")
        val definitions = listOf(
            product(type("Root"), ProductType(a)),
            product(a, IntType, SumType(c)),
            sum(b, ProductType(a)),
            sum(c, SumType(b))
        )
        assertCycle(definitions, "A", "C", "B")
    }

    @Test
    fun arraysBreakRecursionInFieldsAndPayloads() {
        val node = type("Node")
        val tree = type("Tree")
        assertNull(findValueLayoutCycle(listOf(
            product(node, ArrayType(ProductType(node))),
            sum(tree, ArrayType(SumType(tree)))
        )))
    }

    @Test
    fun sharedLeafInADiamondIsNotACycle() {
        val left = type("Left")
        val right = type("Right")
        val leaf = type("Leaf")
        assertNull(findValueLayoutCycle(listOf(
            product(type("Root"), ProductType(left), ProductType(right)),
            product(left, ProductType(leaf)),
            product(right, ProductType(leaf)),
            product(leaf, StringType)
        )))
    }

    @Test
    fun choosesOneCycleConsistently() {
        val a = type("A")
        val b = type("B")
        val definitions = listOf(product(a, ProductType(a)), product(b, ProductType(b)))
        val path = findValueLayoutCycle(definitions)
        assertTrue(path == listOf(a, a) || path == listOf(b, b))
        assertEquals(path, findValueLayoutCycle(definitions))
    }
}
