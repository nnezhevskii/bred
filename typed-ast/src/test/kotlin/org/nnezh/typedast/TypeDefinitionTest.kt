package org.nnezh.typedast

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class TypeDefinitionTest {
    private val ids = SymbolIds()
    private val origin = NodeOrigin.Source(SourceSpan("type.bred", Position(1, 1, 0), Position(1, 2, 1)))

    private fun type(name: String) = TypeSymbol(ids.nextTypeId(), name, origin)

    @Test
    fun emptyProductIsValidButEmptySumIsNot() {
        val marker = type("Marker")
        val product = ProductDefinition(marker, emptyList(), mutable = false, origin)
        assertSame(marker, product.symbol)
        assertTrue(product.fields.isEmpty())
        assertFalse(product.mutable)
        assertThrows<IllegalArgumentException> {
            SumDefinition(type("Empty"), NonEmpty(emptyList()), origin)
        }
    }

    @Test
    fun recursiveArrayRefersToTheProductSymbol() {
        val node = type("Node")
        val owner = FieldOwner.Product(node)
        val label = FieldSymbol(ids.nextFieldId(), "label", StringType, owner, origin)
        val children = FieldSymbol(ids.nextFieldId(), "children", ArrayType(ProductType(node)), owner, origin)
        val fields = arrayOf(children, label)
        val product = ProductDefinition(node, fields.asList(), mutable = true, origin)
        fields[0] = label

        assertTrue(product.mutable)
        assertEquals(listOf(children, label), product.fields)
        val first = product.fields.first()
        assertSame(product.symbol, (first.owner as FieldOwner.Product).type)
        val element = (first.type as ArrayType).elementType as ProductType
        assertSame(node, element.symbol)
    }

    @Test
    fun sumsPreserveVariantAndFieldOrderWithDistinctOwners() {
        val result = type("Result")
        val option = type("Option")
        val missing = VariantSymbol(ids.nextVariantId(), "Missing", emptyList(), origin)
        val successId = ids.nextVariantId()
        val someId = ids.nextVariantId()
        val owner = FieldOwner.Variant(successId)
        val code = FieldSymbol(ids.nextFieldId(), "code", IntType, owner, origin)
        val value = FieldSymbol(ids.nextFieldId(), "value", IntType, owner, origin)
        val payload = mutableListOf(value, code)
        val success = VariantSymbol(successId, "Success", payload, origin)
        val variants = mutableListOf(success, missing)
        val first = SumDefinition(result, NonEmpty(variants), origin)
        val other = FieldSymbol(ids.nextFieldId(), "value", IntType, FieldOwner.Variant(someId), origin)
        val some = VariantSymbol(someId, "Some", listOf(other), origin)
        val second = SumDefinition(option, NonEmpty(listOf(some)), origin)
        payload.clear()
        variants.clear()

        assertNotEquals(SumType(first.symbol), SumType(second.symbol))
        assertEquals(listOf(success, missing), first.variants)
        assertTrue(first.variants.last().fields.isEmpty())
        assertEquals(listOf(value, code), first.variants.first().fields)
        val left = first.variants.first().fields.first()
        val right = second.variants.single().fields.single()
        assertEquals("value", left.name)
        assertEquals(left.name, right.name)
        assertNotEquals(left, right)
        assertEquals(FieldOwner.Variant(success.id), left.owner)
        assertEquals(FieldOwner.Variant(some.id), right.owner)
        assertNotEquals(left.owner, right.owner)
    }

    @Test
    fun symbolEqualityIgnoresOriginButRespectsCategory() {
        val id = ids.nextVariantId()
        val field = FieldSymbol(ids.nextFieldId(), "value", IntType, FieldOwner.Variant(id), origin)
        val variant = VariantSymbol(id, "Some", listOf(field), origin)
        val changed = NodeOrigin.Source(origin.span.copy(file = "other.bred"))
        val sameField = FieldSymbol(field.id, field.name, field.type, field.owner, changed)
        val sameVariant = VariantSymbol(id, variant.name, variant.fields, changed)

        assertSame(origin, field.origin)
        assertSame(changed, sameField.origin)
        assertSame(origin, variant.origin)
        assertSame(changed, sameVariant.origin)
        assertEquals(field, sameField)
        assertEquals(field.hashCode(), sameField.hashCode())
        assertEquals(variant, sameVariant)
        assertEquals(variant.hashCode(), sameVariant.hashCode())
        assertNotEquals(field, variant)
    }
}
