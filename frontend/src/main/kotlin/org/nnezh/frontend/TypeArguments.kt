package org.nnezh.frontend

import org.nnezh.bred.ast.ASTNode
import org.nnezh.bred.ast.ArrayDeclarationASTNode
import org.nnezh.bred.ast.DeclareGlobalVariableASTNode
import org.nnezh.bred.ast.DeclareProductTypeASTNode
import org.nnezh.bred.ast.DeclareSumTypeASTNode
import org.nnezh.bred.ast.DeclareTypeASTNode
import org.nnezh.bred.ast.FunctionArgument
import org.nnezh.bred.ast.FunctionCallExpressionASTNode
import org.nnezh.bred.ast.FunctionDeclAstNode
import org.nnezh.bred.ast.InstanceDeclAstNode
import org.nnezh.bred.ast.NodeLocation
import org.nnezh.bred.ast.ProgramRoot
import org.nnezh.bred.ast.ScalarVariableInitializationASTNode
import org.nnezh.bred.ast.SumTypeVariantASTNode
import org.nnezh.bred.ast.SumTypeVariantFieldASTNode
import org.nnezh.bred.ast.TypeClassDeclAstNode
import org.nnezh.bred.ast.TypeClassMethodDeclAstNode
import org.nnezh.bred.ast.children
import org.nnezh.bred.common.TypeNames
import org.nnezh.bred.common.TypeSign
import org.nnezh.lexer.Token
import org.nnezh.typedast.NodeOrigin
import org.nnezh.typedast.SourceSpan

internal val builtInParameterCounts = with(TypeNames) {
    listOf(INT, LONG, DOUBLE, STRING, BOOLEAN, UNIT).associateWith { 0 } + (ARRAY to 1)
}

/**
 * GenericParam has no location in R0. Use the already parsed declaration headers
 * to point at the exact name token. A constraint after ':' or '+' is a use.
 */
internal fun reservedTypeName(tokens: List<Token>, file: String): Diagnostic? {
    fun checkName(token: Token): Diagnostic? {
        if (token.lexeme !in builtInParameterCounts) return null
        val range = checkNotNull(token.range)
        return Diagnostic(
            DiagnosticCode.RESERVED_TYPE_NAME,
            "Reserved type name '${token.lexeme}'",
            NodeOrigin.Source(SourceSpan(file, range.start.toPosition(), range.end.toPosition())),
        )
    }

    for ((index, keyword) in tokens.withIndex()) {
        if (keyword !is Token.Keyword.Type && keyword !is Token.Keyword.Fun && keyword !is Token.Keyword.Typeclass) continue
        val name = if (tokens[index + 1] is Token.Keyword.Mut) index + 2 else index + 1
        if (keyword is Token.Keyword.Type) checkName(tokens[name])?.let { return it }
        if (tokens[name + 1] !is Token.Operator.Lt) continue
        var cursor = name + 1
        while (tokens[cursor] !is Token.Operator.Gt) {
            if (tokens[cursor] is Token.Operator.Lt || tokens[cursor] is Token.Punctuation.Comma) {
                checkName(tokens[cursor + 1])?.let { return it }
            }
            cursor++
        }
    }
    return null
}

/**
 * Checks the names and the number of arguments of types wherever they are written, including unused templates.
 * Takes R0 before its context is collected: the collector and type resolution reject a wrong `Array`
 * with their own message, and specialization erases the templates and the arguments of calls.
 * A name that does not resolve is reported alone, because type resolution is the earlier stage.
 * The other errors of one file are in source order.
 */
internal fun checkTypeArguments(root: ProgramRoot, externalNames: Set<String>): List<Diagnostic> {
    // Built-in names cannot be redefined.
    val counts = root.types.associate { it.name to it.genericParams.size } + builtInParameterCounts
    val nodes = buildList { root.collectScoped(emptySet(), this) }
    nodes.firstNotNullOfOrNull { it.nameError(counts.keys) }?.let { return listOf(it) }

    val callees = CalleeParameterCounts(root, externalNames)
    return nodes.flatMap { callees.errors(it.node) + it.typeErrors(counts) }.inSourceOrder()
}

/** The calls of R0 written with type arguments. Specialization keeps their places but not the arguments. */
internal class ExplicitCalls(root: ProgramRoot) {
    val byPlace = buildList { root.collectScoped(emptySet(), this) }.map { it.node }
        .filterIsInstance<FunctionCallExpressionASTNode>()
        .filter { it.typeArguments.isNotEmpty() }
        .associateBy { it.place }

    // R3 also contains generated definitions. Only the original concrete owners take zero arguments.
    val concreteOwners = root.types.filter { it.genericParams.isEmpty() }.mapTo(mutableSetOf()) { it.name }
}

internal fun typeArgumentCountMismatch(name: String, expected: Set<Int>, actual: Int, origin: NodeOrigin) = Diagnostic(
    DiagnosticCode.TYPE_ARGUMENT_COUNT_MISMATCH,
    "$name expects ${expected.sorted().joinToString(" or ")} type arguments, got $actual",
    origin,
)

/** Keeps the files apart. Errors of one place stay in the given order. */
internal fun List<Diagnostic>.inSourceOrder(): List<Diagnostic> = groupBy { it.span.file }.values
    .flatMap { errors -> errors.sortedBy { it.span.start.offset } }

private val Diagnostic.span get() = (origin as NodeOrigin.Source).span

/** A node with the names of the type parameters visible in it. */
private class ScopedNode(val node: ASTNode, val parameters: Set<String>) {
    fun nameError(known: Set<String>): Diagnostic? = node.writtenTypes().firstNotNullOfOrNull { written ->
        written.type.nameError(known, parameters)?.let { (code, message) -> Diagnostic(code, message, written.origin()) }
    }

    /** Expects every name to be resolved, so [counts] must cover them all. */
    fun typeErrors(counts: Map<String, Int>): List<Diagnostic> = node.writtenTypes().flatMap { written ->
        written.type.withArguments().filter { it.name !in parameters }.mapNotNull { type ->
            val expected = counts.getValue(type.name)
            val actual = type.arguments.size
            if (actual == expected) null
            else typeArgumentCountMismatch(type.name, setOf(expected), actual, written.origin())
        }
    }
}

private fun ASTNode.collectScoped(outer: Set<String>, nodes: MutableList<ScopedNode>) {
    val parameters = outer + when (this) {
        is DeclareTypeASTNode -> genericParams
        is FunctionDeclAstNode -> genericParams
        is TypeClassDeclAstNode -> listOf(genericParam)
        else -> emptyList()
    }.map { it.name }
    nodes += ScopedNode(this, parameters)
    children().forEach { it.collectScoped(parameters, nodes) }
}

/** The origin is read only for an error, because an omitted result type has no place. */
private class WrittenType(val type: TypeSign, val origin: () -> NodeOrigin)

/** The types that belong to this node itself. Parameters belong to their signature, before its result. */
private fun ASTNode.writtenTypes(): List<WrittenType> {
    fun written(type: TypeSign) = WrittenType(type) { place.construct() }
    fun signature(arguments: List<FunctionArgument>, result: TypeSign) =
        arguments.map { WrittenType(it.type) { it.place.construct() } } + WrittenType(result) { place.writtenType() }
    return when (this) {
        is DeclareProductTypeASTNode -> fields.map { (name, type) ->
            WrittenType(type) { place.fields.getValue(name).construct() }
        }
        // A positional payload is written inside its variant, so the variant is its place.
        is SumTypeVariantASTNode -> typeArguments.map(::written)
        is SumTypeVariantFieldASTNode -> listOf(written(type))
        is FunctionDeclAstNode -> signature(arguments, result)
        is TypeClassMethodDeclAstNode -> signature(arguments, result)
        is InstanceDeclAstNode -> listOf(WrittenType(type) { place.writtenType() })
        is DeclareGlobalVariableASTNode -> listOfNotNull(type).map(::written)
        is ScalarVariableInitializationASTNode -> listOf(written(type))
        is ArrayDeclarationASTNode -> listOf(written(type))
        is FunctionCallExpressionASTNode -> typeArguments.map(::written)
        else -> emptyList()
    }
}

/** Uses the messages of `TypeRegistry`, which reports them only after the count of `Array`. */
private fun TypeSign.nameError(known: Set<String>, parameters: Set<String>): Pair<DiagnosticCode, String>? = when {
    name in parameters ->
        if (arguments.isEmpty()) null
        else DiagnosticCode.TYPE_PARAMETER_HAS_ARGUMENTS to "Generic type '$name' cannot have type arguments"
    name !in known -> DiagnosticCode.UNKNOWN_TYPE to "Unknown type '$name'"
    else -> arguments.firstNotNullOfOrNull { it.nameError(known, parameters) }
}

private fun TypeSign.withArguments(): List<TypeSign> = listOf(this) + arguments.flatMap { it.withArguments() }

/**
 * How many type arguments a call by name can take. The order is the one in which `TemplateInstantiator`
 * selects a declaration: a function template, a type template, a variant of a type template.
 * Everything else takes none. Several counts remain only when the name itself is ambiguous.
 */
private class CalleeParameterCounts(root: ProgramRoot, externalNames: Set<String>) {
    private val templates: List<Map<String, Set<Int>>> = run {
        val types = root.types.filter { it.genericParams.isNotEmpty() }
        listOf(
            root.functions.filter { it.genericParams.isNotEmpty() }.map { it.name to it.genericParams.size },
            types.map { it.name to it.genericParams.size },
            types.filterIsInstance<DeclareSumTypeASTNode>()
                .flatMap { type -> type.variants.map { it.name to type.genericParams.size } },
        ).map { declared -> declared.groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() } }
    }
    private val concrete: Set<String> = externalNames +
        root.functions.map { it.name } +
        root.typeClasses.flatMap { it.methods }.map { it.name } +
        root.types.map { it.name } +
        root.types.filterIsInstance<DeclareSumTypeASTNode>().flatMap { it.variants }.map { it.name }

    /** A call without type arguments infers them. An unknown name is left to semantic analysis. */
    fun errors(node: ASTNode): List<Diagnostic> {
        if (node !is FunctionCallExpressionASTNode || node.typeArguments.isEmpty()) return emptyList()
        val expected = templates.firstNotNullOfOrNull { it[node.name] }
            ?: if (node.name in concrete) setOf(0) else return emptyList()
        val actual = node.typeArguments.size
        return if (actual in expected) emptyList()
        else listOf(typeArgumentCountMismatch(node.name, expected, actual, node.place.construct()))
    }
}
