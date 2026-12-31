package org.nnezh.typedast

sealed interface TypeDefinition {
    val symbol: TypeSymbol
    val origin: NodeOrigin
}

class ProductDefinition(
    override val symbol: TypeSymbol,
    fields: List<FieldSymbol>,
    val mutable: Boolean,
    override val origin: NodeOrigin
) : TypeDefinition {
    val fields = fields.immutableCopy()
}

class SumDefinition(
    override val symbol: TypeSymbol,
    val variants: NonEmpty<VariantSymbol>,
    override val origin: NodeOrigin
) : TypeDefinition

sealed interface FieldOwner {
    data class Product(val type: TypeSymbol) : FieldOwner
    data class Variant(val variant: VariantId) : FieldOwner
}

class FieldSymbol(
    id: FieldId,
    val name: String,
    val type: ValueType,
    val owner: FieldOwner,
    val origin: NodeOrigin
) : Symbol<FieldId>(id)

class VariantSymbol(
    id: VariantId,
    val name: String,
    fields: List<FieldSymbol>,
    val origin: NodeOrigin
) : Symbol<VariantId>(id) {
    val fields = fields.immutableCopy()
}
