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

class TypeSymbol(id: TypeId, val name: String, val origin: NodeOrigin) : Symbol<TypeId>(id) {
    init {
        require(origin !is NodeOrigin.External) { "A type symbol cannot have an external origin" }
    }
}

class FunctionSymbol(
    id: FunctionId,
    val name: String,
    parameterTypes: List<ValueType>,
    val returnType: ValueType,
    val origin: NodeOrigin
) : Symbol<FunctionId>(id) {
    val parameterTypes = parameterTypes.immutableCopy()
}

class ExternalFunction(val symbol: FunctionSymbol, val origin: NodeOrigin) {
    init {
        require(origin is NodeOrigin.External && symbol.origin == origin) {
            "External function and symbol must identify the same provider"
        }
    }
}

enum class VariableKind { GLOBAL, LOCAL, PARAMETER, PATTERN_BINDING }

class VariableSymbol(
    id: VariableId,
    val name: String,
    val type: ValueType,
    val isReassignable: Boolean,
    val kind: VariableKind,
    val origin: NodeOrigin
) : Symbol<VariableId>(id) {
    init {
        require(origin !is NodeOrigin.External) { "A variable cannot have an external origin" }
        require(!isReassignable || kind == VariableKind.GLOBAL || kind == VariableKind.LOCAL) {
            "$kind cannot be reassigned"
        }
    }
}
