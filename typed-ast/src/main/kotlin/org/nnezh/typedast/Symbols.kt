package org.nnezh.typedast

sealed interface SymbolId

@JvmInline value class TypeId(val value: Int) : SymbolId
@JvmInline value class VariantId(val value: Int) : SymbolId
@JvmInline value class FieldId(val value: Int) : SymbolId
@JvmInline value class FunctionId(val value: Int) : SymbolId
@JvmInline value class VariableId(val value: Int) : SymbolId

/** Create one allocator per compilation. */
class SymbolIds {
    private var nextType = 1
    private var nextVariant = 1
    private var nextField = 1
    private var nextFunction = 1
    private var nextVariable = 1

    fun nextTypeId() = TypeId(nextType++)
    fun nextVariantId() = VariantId(nextVariant++)
    fun nextFieldId() = FieldId(nextField++)
    fun nextFunctionId() = FunctionId(nextFunction++)
    fun nextVariableId() = VariableId(nextVariable++)
}

sealed class Symbol<I : SymbolId>(val id: I) {
    // The ID's runtime type identifies the category, even when numbers coincide.
    final override fun equals(other: Any?): Boolean = other is Symbol<*> && id == other.id
    final override fun hashCode(): Int = 31 * id.javaClass.hashCode() + id.hashCode()
}

class TypeSymbol(id: TypeId, val name: String, val origin: NodeOrigin) : Symbol<TypeId>(id)
