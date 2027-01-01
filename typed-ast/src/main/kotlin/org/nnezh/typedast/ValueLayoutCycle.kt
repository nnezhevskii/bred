package org.nnezh.typedast

/** Returns a closed path in declaration and field order, or null for an acyclic layout.
 * The input is the complete set of concrete definitions with unique symbols.
 */
fun findValueLayoutCycle(definitions: List<TypeDefinition>): List<TypeSymbol>? {
    val byId = definitions.associateBy { it.symbol.id }
    val complete = mutableSetOf<TypeSymbol>()
    // Insertion order is the current DFS path. Each iterator resumes after its child.
    val active = linkedMapOf<TypeSymbol, Iterator<TypeSymbol>>()

    for (root in definitions) {
        if (root.symbol in complete) continue
        active[root.symbol] = root.directDependencies().iterator()
        while (active.isNotEmpty()) {
            val (symbol, edges) = active.lastEntry()
            if (!edges.hasNext()) {
                active.remove(symbol)
                complete.add(symbol)
                continue
            }
            val next = edges.next()
            if (next in active) {
                val cycle = active.keys.dropWhile { it != next }
                return (cycle + cycle.first()).immutableCopy()
            }
            if (next !in complete) {
                val child = requireNotNull(byId[next.id]) { "Missing definition for ${next.name}" }
                active[child.symbol] = child.directDependencies().iterator()
            }
        }
    }
    return null
}

private fun TypeDefinition.directDependencies(): Sequence<TypeSymbol> {
    val fields = when (this) {
        is ProductDefinition -> fields.asSequence()
        is SumDefinition -> variants.asSequence().flatMap { it.fields }
    }
    return fields.mapNotNull { field ->
        when (val type = field.type) {
            is ProductType -> type.symbol
            is SumType -> type.symbol
            is ArrayType, IntType, LongType, DoubleType, BooleanType, StringType, UnitType -> null
        }
    }
}
