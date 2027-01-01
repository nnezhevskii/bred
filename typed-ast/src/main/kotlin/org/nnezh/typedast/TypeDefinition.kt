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

    init {
        require(origin !is NodeOrigin.External) { "A product cannot have an external origin" }
    }
}

class SumDefinition(
    override val symbol: TypeSymbol,
    val variants: NonEmpty<VariantSymbol>,
    override val origin: NodeOrigin
) : TypeDefinition {
    init {
        require(origin !is NodeOrigin.External) { "A sum cannot have an external origin" }
    }
}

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
) : Symbol<FieldId>(id) {
    init {
        require(origin !is NodeOrigin.External) { "A field cannot have an external origin" }
    }
}

class VariantSymbol(
    id: VariantId,
    val name: String,
    fields: List<FieldSymbol>,
    val origin: NodeOrigin
) : Symbol<VariantId>(id) {
    val fields = fields.immutableCopy()

    init {
        require(origin !is NodeOrigin.External) { "A variant cannot have an external origin" }
    }
}
