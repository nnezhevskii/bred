package org.nnezh.frontend

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import org.nnezh.bred.ast.DeclareProductTypeASTNode
import org.nnezh.bred.ast.DeclareSumTypeASTNode
import org.nnezh.bred.ast.DeclareTypeASTNode
import org.nnezh.bred.common.TypeSign
import org.nnezh.typedast.*

/** Builds the typed program of one session. So far it covers the type definitions. Use once. */
internal class TypedASTBuilder(private val session: FrontendSession) {
    private val context = session.context
    private val ids = SymbolIds()
    private val registered = linkedMapOf<String, RegisteredType>()

    /** Every concrete product and sum of R3 in its order, or the source errors that prevent a definition. */
    fun buildTypes(): Either<NonEmpty<Diagnostic>, List<TypeDefinition>> {
        val types = session.root.types
        // A signature or a body can request a specialization with wrong arguments, such as Box<Box>.
        val counts = session.typeParameterCounts + typeParameterCounts(types)
        val errors = types.flatMap { it.typeArgumentErrors(counts) }
        if (errors.isNotEmpty()) return NonEmpty(errors).left()

        types.forEach(::register)
        return registered.values.map(::define).right()
    }

    // Fields can refer to any type and need their owner, so all symbols and variant IDs come first.
    private fun register(node: DeclareTypeASTNode) {
        val symbol = TypeSymbol(ids.nextTypeId(), node.name, node.place.declaredName())
        val type = when (node) {
            is DeclareProductTypeASTNode -> RegisteredType.Product(node, ProductType(symbol))
            is DeclareSumTypeASTNode -> RegisteredType.Sum(node, SumType(symbol), node.variants.map { ids.nextVariantId() })
        }
        check(registered.put(node.name, type) == null) { "Two concrete types are named ${node.name}" }
    }

    private fun define(type: RegisteredType): TypeDefinition = when (type) {
        is RegisteredType.Product -> {
            val symbol = type.valueType.symbol
            val declared = context.productTypes.getValue(symbol.name)
            val places = type.node.place.fields
            ProductDefinition(
                symbol,
                declared.fields.map { (name, fieldType) ->
                    field(name, fieldType, FieldOwner.Product(symbol), places.getValue(name).declaredName())
                },
                declared.isMutable,
                type.node.place.construct(),
            )
        }
        is RegisteredType.Sum -> {
            val symbol = type.valueType.symbol
            val declared = context.sumTypes.getValue(symbol.name).variants
            val variants = type.node.variants.mapIndexed { index, node ->
                val id = type.variants[index]
                // A positional payload has no name token. D03 then uses the construct that caused it.
                val fields = declared[index].fields.mapIndexed { position, payload ->
                    val origin = node.fields.getOrNull(position)?.place?.declaredName() ?: node.place.generated()
                    field(payload.name, payload.type, FieldOwner.Variant(id), origin)
                }
                VariantSymbol(id, node.name, fields, node.place.declaredName())
            }
            SumDefinition(symbol, NonEmpty(variants), type.node.place.construct())
        }
    }

    private fun field(name: String, type: TypeSign, owner: FieldOwner, origin: NodeOrigin) =
        FieldSymbol(ids.nextFieldId(), name, valueType(type), owner, origin)

    private fun valueType(type: TypeSign): ValueType = when (type) {
        context.intType -> IntType
        context.longType -> LongType
        context.doubleType -> DoubleType
        context.booleanType -> BooleanType
        context.stringType -> StringType
        context.unitType -> UnitType
        else -> type.elementTypeOrNull?.let { ArrayType(valueType(it)) }
            // Comparing the whole type keeps a type parameter from passing for a definition of the same name.
            ?: registered[type.name]?.takeIf { type == context.findType(type.name) }?.valueType
            ?: error("No concrete definition for ${type.render()}")
    }

    private sealed interface RegisteredType {
        val valueType: ValueType

        class Product(val node: DeclareProductTypeASTNode, override val valueType: ProductType) : RegisteredType
        class Sum(
            val node: DeclareSumTypeASTNode,
            override val valueType: SumType,
            val variants: List<VariantId>,
        ) : RegisteredType
    }
}
