package org.nnezh.frontend

import arrow.core.getOrElse
import arrow.core.raise.Raise
import arrow.core.raise.either
import org.nnezh.bred.ast.ProgramRoot
import org.nnezh.bred.common.ExternalFunctionSpecs.ExternalFunctionSpec
import org.nnezh.bred.common.TypeNames
import org.nnezh.bred.common.TypeRef
import org.nnezh.bred.common.TypeSign
import org.nnezh.bred.context.ProgramGlobalContext
import org.nnezh.typedast.NodeOrigin

/** Preserve the distinction between a built-in and a malformed Named before adapting to TypeRef. */
internal fun buildProgram(source: FrontendInput, environment: FrontendEnvironment): FrontendResult {
    val specs = either {
        environment.externals.map { signature ->
            fun ref(type: ExternalType): TypeRef = when (type) {
                ExternalType.Int -> TypeRef(TypeNames.INT)
                ExternalType.Long -> TypeRef(TypeNames.LONG)
                ExternalType.Double -> TypeRef(TypeNames.DOUBLE)
                ExternalType.Boolean -> TypeRef(TypeNames.BOOLEAN)
                ExternalType.String -> TypeRef(TypeNames.STRING)
                ExternalType.Unit -> TypeRef(TypeNames.UNIT)
                is ExternalType.Array -> TypeRef(TypeNames.ARRAY, listOf(ref(type.element)))
                is ExternalType.Named -> {
                    if (type.name in builtInParameterCounts) {
                        invalid(signature.providerId, "Expected a nominal type, got '${type.name}'")
                    }
                    TypeRef(type.name, type.typeArguments.map(::ref))
                }
            }
            ExternalFunctionSpec(signature.name, signature.parameterTypes.map(::ref), ref(signature.returnType))
        }
    }.getOrElse { return it.toResult() }
    return buildProgram(source, environment.standardLibrary, specs, environment.externals.map { it.providerId })
}

private val externalName = Regex("[A-Za-z_][A-Za-z0-9_]*")

internal fun Raise<PreparationFailure>.checkExternalTypes(
    root: ProgramRoot,
    specs: List<ExternalFunctionSpec>,
    providers: List<String>,
) {
    if (specs.size != providers.size) invalid(null, "Every external signature needs one provider")
    val arities = root.types.associate { it.name to it.genericParams.size } + builtInParameterCounts
    for ((index, spec) in specs.withIndex()) {
        val provider = providers[index]
        if (provider.isEmpty()) invalid(null, "Missing provider for '${spec.name}'")
        if (!externalName.matches(spec.name)) invalid(provider, "Invalid external name '${spec.name}'")

        fun checkType(ref: TypeRef) {
            if (ref.name.isEmpty() || ref.name.first().isDigit() || ref.name.any { !it.isLetterOrDigit() && it != '_' }) {
                invalid(provider, "Invalid type name '${ref.name}' in '${spec.name}'")
            }
            val expected = arities[ref.name] ?: reject(
                DiagnosticCode.UNKNOWN_EXTERNAL_TYPE, "Unknown external type '${ref.name}'", NodeOrigin.External(provider),
            )
            if (expected != ref.args.size) reject(
                DiagnosticCode.EXTERNAL_TYPE_ARITY_MISMATCH,
                "${ref.name} expects $expected type arguments, got ${ref.args.size}",
                NodeOrigin.External(provider),
            )
            ref.args.forEach(::checkType)
        }
        spec.args.forEach(::checkType)
        checkType(spec.result)
    }
}

private data class ExternalKey(val name: String, val parameters: List<TypeSign>)

/** The context retains the entire ordered profile independently of the function name index. */
internal fun Raise<PreparationFailure>.checkExternalKeys(context: ProgramGlobalContext, providers: List<String>) {
    val seen = mutableSetOf<ExternalKey>()
    for ((index, signature) in context.externFunctionSignatures.withIndex()) {
        if (!seen.add(ExternalKey(signature.name, signature.args))) reject(
            DiagnosticCode.DUPLICATE_EXTERN_SIGNATURE,
            "Duplicate external signature for '${signature.name}'",
            NodeOrigin.External(providers[index]),
        )
    }
}

internal fun Raise<PreparationFailure>.checkExternalConflicts(root: ProgramRoot, context: ProgramGlobalContext) {
    val keys = context.externFunctionSignatures.mapTo(mutableSetOf()) { ExternalKey(it.name, it.args) }
    for (function in root.functions) {
        val parameters = function.arguments.map { if (it.isArray) context.arrayOf(it.type) else it.type }
        if (ExternalKey(function.name, parameters) in keys) reject(
            DiagnosticCode.REDEFINE_FUNCTION,
            "Function '${function.name}' matches an external signature",
            function.place.construct(),
        )
    }
}

private fun Raise<PreparationFailure>.invalid(provider: String?, message: String): Nothing =
    reject(DiagnosticCode.INVALID_EXTERNAL_SIGNATURE, message, provider?.let { NodeOrigin.External(it) })

private fun Raise<PreparationFailure>.reject(code: DiagnosticCode, message: String, origin: NodeOrigin?): Nothing =
    raise(PreparationFailure(listOf(message), listOf(Diagnostic(code, message, origin))))
