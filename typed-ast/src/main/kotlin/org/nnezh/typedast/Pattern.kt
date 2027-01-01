package org.nnezh.typedast

sealed class TypedPattern(val origin: NodeOrigin) {
    init {
        require(origin !is NodeOrigin.External) { "A pattern cannot have an external origin" }
    }
}

class ValuePattern(val value: TypedExpression, origin: NodeOrigin) : TypedPattern(origin)

class VariantPattern(
    val variant: VariantSymbol,
    bindings: List<PatternBinding>,
    origin: NodeOrigin
) : TypedPattern(origin) {
    val bindings = bindings.immutableCopy()
}

class ElsePattern(origin: NodeOrigin) : TypedPattern(origin)

class PatternBinding(val field: FieldSymbol, val variable: VariableSymbol, val origin: NodeOrigin) {
    init {
        require(origin !is NodeOrigin.External) { "A binding cannot have an external origin" }
    }
}

class MatchBranch(val pattern: TypedPattern, val body: TypedExpression, val origin: NodeOrigin) {
    init {
        require(origin !is NodeOrigin.External) { "A branch cannot have an external origin" }
    }
}

/** Check static coverage independently of reachability. Supply the sums referenced by the subject and patterns. */
fun checkPatterns(
    subject: ExpressionType,
    branches: List<MatchBranch>,
    sums: List<SumDefinition> = emptyList()
) {
    val sum = if (subject is SumType) {
        requireNotNull(sums.singleOrNull { subject.matches(SumType(it.symbol)) }) { "Unknown subject sum" }
    } else null
    val variants = mutableSetOf<VariantId>()
    val literals = mutableSetOf<Boolean>()
    branches.forEachIndexed { index, branch ->
        when (val pattern = branch.pattern) {
            is ElsePattern -> require(index == branches.lastIndex) { "Else must be last" }
            is ValuePattern -> {
                val value = pattern.value
                require(subject == NeverType || value.type == NeverType ||
                    (subject is ValueType && subject.matches(value.type))) { "Wrong pattern type for $subject" }
                if (value is BooleanLiteral) literals.add(value.value)
            }
            is VariantPattern -> {
                val id = pattern.variant.id
                require(variants.add(id)) { "Repeated variant $id" }
                // Never has no subject sum. Resolve each variant independently.
                val owner = if (subject == NeverType) {
                    sums.singleOrNull { definition -> definition.variants.any { it.id == id } }
                } else sum
                requireNotNull(owner) { "No matching sum for $id" }
                pattern.checkBindings(owner.requireVariant(pattern.variant))
            }
        }
    }
    require(branches.lastOrNull()?.pattern is ElsePattern ||
        (subject == BooleanType && literals.size == 2) ||
        (sum != null && sum.variants.all { it.id in variants })) { "Incomplete pattern coverage" }
}

/** No bindings means that only the tag is checked. Otherwise every field has one, in declaration order. */
private fun VariantPattern.checkBindings(declared: VariantSymbol) {
    if (bindings.isEmpty()) return
    require(bindings.size == declared.fields.size) { "Expected ${declared.fields.size} bindings for ${declared.name}" }
    val names = mutableSetOf<String>()
    val ids = mutableSetOf<VariableId>()
    val fields = mutableSetOf<FieldId>()
    bindings.forEachIndexed { index, binding ->
        val field = declared.fields[index]
        require(fields.add(field.id) && field.owner == FieldOwner.Variant(declared.id) && field.matches(binding.field)) {
            "Expected field ${field.name} at position ${index + 1}"
        }
        val variable = binding.variable
        require(variable.kind == VariableKind.PATTERN_BINDING && field.type.matches(variable.type)) {
            "Invalid binding for ${field.name}"
        }
        require(names.add(variable.name) && ids.add(variable.id)) { "Repeated binding ${variable.name}" }
    }
}
