package org.nnezh.typedast

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ConstructionTest {
    private val ids = SymbolIds()
    private val source = NodeOrigin.Source(SourceSpan("point.bred", Position(1, 1, 0), Position(1, 2, 1)))
    private val use = NodeOrigin.Synthetic(source.span)
    private val point = TypeSymbol(ids.nextTypeId(), "Point", source)
    private val owner = FieldOwner.Product(point)
    private val x = FieldSymbol(ids.nextFieldId(), "x", IntType, owner, source)
    private val y = FieldSymbol(ids.nextFieldId(), "y", IntType, owner, source)
    private val definition = ProductDefinition(point, listOf(x, y), false, source)
    private val first = FieldInitializer(x, IntLiteral(1, source), source)
    private val second = FieldInitializer(y, IntLiteral(2, source), source)

    private fun variant(name: String): VariantSymbol {
        val id = ids.nextVariantId()
        val field = FieldSymbol(ids.nextFieldId(), "x", IntType, FieldOwner.Variant(id), source)
        return VariantSymbol(id, name, listOf(field), source)
    }

    private val left = variant("Left")
    private val right = variant("Right")
    private val none = VariantSymbol(ids.nextVariantId(), "None", emptyList(), source)
    private val choice = SumDefinition(TypeSymbol(ids.nextTypeId(), "Choice", source),
        NonEmpty(listOf(left, right, none)), source)
    private val payload = FieldInitializer(left.fields.single(), first.value, source)

    @Test
    fun emptyTargetsRetainTheirOwnTypesAndRejectExtraFields() {
        val marker = ProductDefinition(TypeSymbol(ids.nextTypeId(), "Marker", source), emptyList(), false, source)
        val product = ProductConstruction(marker, emptyList(), use)
        val sum = SumConstruction(choice, none, emptyList(), use)
        assertSame(marker.symbol, product.product.symbol)
        assertEquals(product.product, product.type)
        assertSame(choice.symbol, sum.sum.symbol)
        assertEquals(sum.sum, sum.type)
        assertSame(none, sum.variant)
        assertThrows<IllegalArgumentException> { ProductConstruction(marker, listOf(first), use) }
        assertThrows<IllegalArgumentException> { SumConstruction(choice, none, listOf(payload), use) }
    }

    @Test
    fun immutableProductsSupportNestedReadsAndPreserveArgumentOrder() {
        val args = mutableListOf(first, second)
        val value = ProductConstruction(definition, args, use)
        args.reverse()
        assertEquals(listOf(first, second), value.initializers)
        assertSame(source, value.initializers.first().origin)
        val player = TypeSymbol(ids.nextTypeId(), "Player", source)
        val position = FieldSymbol(ids.nextFieldId(), "position", ProductType(point), FieldOwner.Product(player), source)
        val outer = ProductDefinition(player, listOf(position), false, source)
        val p = ProductConstruction(outer, listOf(FieldInitializer(position, value, source)), use)
        val read = FieldAccess(p, position, outer, use)
        val nested = FieldAccess(read, x, definition, use)
        assertSame(read, nested.receiver)
        assertSame(x, nested.field)
        assertSame(IntType, nested.type)
        assertSame(use, nested.origin)
        assertThrows<IllegalArgumentException> { FieldAccess(p, x, definition, use) }
        assertThrows<IllegalArgumentException> { FieldInitializer(position, p, source) }
    }

    @Test
    fun rejectsReorderingOmissionRepetitionAndWrongValueType() {
        for (args in listOf(listOf(second, first), listOf(first), listOf(first, first))) {
            assertThrows<IllegalArgumentException> { ProductConstruction(definition, args, use) }
        }
        assertThrows<IllegalArgumentException> { FieldInitializer(x, LongLiteral(1, source), source) }
        val invalid = ProductDefinition(point, listOf(payload.field), false, source)
        assertThrows<IllegalArgumentException> { ProductConstruction(invalid, listOf(payload), use) }
    }

    @Test
    fun payloadBelongsOnlyToSelectedVariantAndCannotBeReadDirectly() {
        val args = mutableListOf(payload)
        val sum = SumConstruction(choice, left, args, use)
        args.clear()
        assertSame(payload, sum.initializers.single())
        assertThrows<IllegalArgumentException> { SumConstruction(choice, right, listOf(payload), use) }
        val foreign = VariantSymbol(ids.nextVariantId(), none.name, emptyList(), source)
        assertThrows<IllegalArgumentException> { SumConstruction(choice, foreign, emptyList(), use) }
        assertThrows<IllegalArgumentException> { FieldAccess(sum, payload.field, definition, use) }
        val invalid = ProductDefinition(point, listOf(payload.field), false, source)
        assertThrows<IllegalArgumentException> { invalid.accessType(ProductType(point), payload.field) }
        val fake = VariantSymbol(left.id, left.name, right.fields, source)
        assertThrows<IllegalArgumentException> { SumConstruction(choice, fake, listOf(payload), use) }
        val changed = VariantSymbol(left.id, left.name, left.fields, use)
        assertThrows<IllegalArgumentException> { SumConstruction(choice, changed, listOf(payload), use) }
    }

    @Test
    fun neverReceiverStillRequiresRealProductField() {
        val exit = ReturnExpression(first.value, source)
        assertSame(NeverType, FieldAccess(exit, x, definition, use).type)
        val changed = TypeSymbol(point.id, point.name, use)
        for (fake in listOf(
            FieldSymbol(x.id, x.name, x.type, owner, use),
            FieldSymbol(x.id, x.name, x.type, FieldOwner.Product(changed), source),
            FieldSymbol(x.id, "z", x.type, owner, source),
            FieldSymbol(x.id, x.name, LongType, owner, source)
        )) {
            assertEquals(x, fake)
            assertThrows<IllegalArgumentException> { FieldAccess(exit, fake, definition, use) }
        }
        assertThrows<IllegalArgumentException> { definition.accessType(ProductType(changed), x) }
        val forged = FieldInitializer(FieldSymbol(x.id, x.name, x.type, owner, use), first.value, source)
        assertThrows<IllegalArgumentException> { ProductConstruction(definition, listOf(forged, second), use) }
    }

    @Test
    fun returnInInitializerPropagatesWithoutRelaxingLaterFields() {
        val exit = ReturnExpression(first.value, source)
        val stop = FieldInitializer(x, exit, source)
        assertSame(NeverType, ProductConstruction(definition, listOf(stop, second), use).type)
        val last = FieldInitializer(y, exit, source)
        assertSame(NeverType, ProductConstruction(definition, listOf(first, last), use).type)
        assertThrows<IllegalArgumentException> { ProductConstruction(definition, listOf(stop, first), use) }
        val argument = FieldInitializer(payload.field, exit, source)
        assertSame(NeverType, SumConstruction(choice, left, listOf(argument), use).type)
    }

    @Test
    fun nestedNominalOriginIsCheckedInsideArrays() {
        val changed = TypeSymbol(point.id, point.name, use)
        val field = FieldSymbol(ids.nextFieldId(), "kids", ArrayType(ProductType(point)), owner, source)
        val fake = FieldSymbol(field.id, field.name, ArrayType(ProductType(changed)), owner, source)
        val tree = ProductDefinition(point, listOf(field), false, source)
        assertThrows<IllegalArgumentException> { tree.accessType(ProductType(point), fake) }
        val variable = VariableSymbol(ids.nextVariableId(), "kids", fake.type, false, VariableKind.LOCAL, source)
        assertThrows<IllegalArgumentException> { FieldInitializer(field, VariableReference(variable, use), source) }
    }
}
