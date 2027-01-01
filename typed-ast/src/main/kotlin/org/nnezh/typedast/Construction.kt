package org.nnezh.typedast

class FieldAccess(
    val receiver: TypedExpression,
    val field: FieldSymbol,
    definition: ProductDefinition,
    origin: NodeOrigin
) : TypedExpression(definition.accessType(receiver.type, field), origin)

internal fun ProductDefinition.accessType(receiver: ExpressionType, field: FieldSymbol): ExpressionType {
    require(fields.singleOrNull { it.id == field.id }?.matches(field) == true &&
        field.owner.matches(FieldOwner.Product(symbol))) { "Unknown field ${field.name} in ${symbol.name}" }
    if (receiver == NeverType) return NeverType
    require(receiver is ProductType && receiver.symbol.matches(symbol)) { "Wrong receiver for ${field.name}" }
    return field.type
}

class FieldInitializer(val field: FieldSymbol, val value: TypedExpression, val origin: NodeOrigin) {
    init {
        require(origin !is NodeOrigin.External) { "A field initializer cannot have an external origin" }
        require(value.type == NeverType || field.type.matches(value.type)) { "Wrong type for ${field.name}" }
    }
}

class ProductConstruction private constructor(
    definition: ProductDefinition,
    val product: ProductType,
    val initializers: List<FieldInitializer>,
    origin: NodeOrigin
) : TypedExpression(product.constructionType(initializers), origin) {
    constructor(definition: ProductDefinition, initializers: List<FieldInitializer>, origin: NodeOrigin) :
        this(definition, ProductType(definition.symbol), initializers.immutableCopy(), origin)

    init {
        checkInitializers(definition.fields, FieldOwner.Product(product.symbol), initializers)
    }
}

class SumConstruction private constructor(
    definition: SumDefinition,
    val sum: SumType,
    val variant: VariantSymbol,
    val initializers: List<FieldInitializer>,
    origin: NodeOrigin
) : TypedExpression(sum.constructionType(initializers), origin) {
    constructor(definition: SumDefinition, variant: VariantSymbol, initializers: List<FieldInitializer>, origin: NodeOrigin) :
        this(definition, SumType(definition.symbol), variant, initializers.immutableCopy(), origin)

    init {
        val declared = definition.requireVariant(variant)
        checkInitializers(declared.fields, FieldOwner.Variant(variant.id), initializers)
    }
}

internal fun SumDefinition.requireVariant(variant: VariantSymbol): VariantSymbol {
    val declared = variants.singleOrNull { it.id == variant.id }
    require(declared != null && declared.name == variant.name && declared.origin == variant.origin &&
        declared.fields.size == variant.fields.size &&
        declared.fields.indices.all { declared.fields[it].matches(variant.fields[it]) }) {
        "Unknown or inconsistent variant ${variant.name} in ${symbol.name}"
    }
    return declared
}

private fun ValueType.constructionType(initializers: List<FieldInitializer>): ExpressionType =
    if (initializers.any { it.value.type == NeverType }) NeverType else this

internal fun checkInitializers(fields: List<FieldSymbol>, owner: FieldOwner, initializers: List<FieldInitializer>) {
    require(fields.size == initializers.size) { "Expected ${fields.size} initializers, got ${initializers.size}" }
    val seen = mutableSetOf<FieldId>()
    fields.forEachIndexed { index, field ->
        require(seen.add(field.id) && field.owner.matches(owner) && field.matches(initializers[index].field)) {
            "Expected field ${field.name} of $owner at position ${index + 1}"
        }
    }
}

// Symbol equality checks only category and ID. Check declaration data at each nested reference too.
internal fun TypeSymbol.matches(other: TypeSymbol) =
    id == other.id && name == other.name && origin == other.origin

private fun FieldOwner.matches(other: FieldOwner) = when (this) {
    is FieldOwner.Product -> other is FieldOwner.Product && type.matches(other.type)
    is FieldOwner.Variant -> this == other
}

internal fun FieldSymbol.matches(other: FieldSymbol) =
    id == other.id && name == other.name && origin == other.origin &&
        owner.matches(other.owner) && type.matches(other.type)

internal fun ValueType.matches(other: ExpressionType): Boolean = when (this) {
    is ArrayType -> other is ArrayType && elementType.matches(other.elementType)
    is ProductType -> other is ProductType && symbol.matches(other.symbol)
    is SumType -> other is SumType && symbol.matches(other.symbol)
    else -> this == other
}
