package org.nnezh.frontend

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import org.nnezh.bred.ast.ASTError
import org.nnezh.bred.ast.ASTNode
import org.nnezh.bred.ast.ArrayDeclarationASTNode
import org.nnezh.bred.ast.DeclareGlobalVariableASTNode
import org.nnezh.bred.ast.DeclareProductTypeASTNode
import org.nnezh.bred.ast.DeclareSumTypeASTNode
import org.nnezh.bred.ast.DeclareTypeASTNode
import org.nnezh.bred.ast.FunctionDeclAstNode
import org.nnezh.bred.ast.InstanceDeclAstNode
import org.nnezh.bred.ast.ProgramRoot
import org.nnezh.bred.ast.ScalarVariableInitializationASTNode
import org.nnezh.bred.ast.SumTypeVariantASTNode
import org.nnezh.bred.ast.SumTypeVariantFieldASTNode
import org.nnezh.bred.ast.TypeClassDeclAstNode
import org.nnezh.bred.ast.TypeClassMethodDeclAstNode
import org.nnezh.bred.ast.children
import org.nnezh.bred.common.TypeNames
import org.nnezh.bred.common.TypeSign
import org.nnezh.typedast.NodeOrigin

private val builtInParameterCounts = with(TypeNames) {
    listOf(INT, LONG, DOUBLE, STRING, BOOLEAN, UNIT).associateWith { 0 } + (ARRAY to 1)
}

/** How many type arguments each known type takes. Built-in names cannot be redefined. */
internal fun typeParameterCounts(types: List<DeclareTypeASTNode>): Map<String, Int> =
    types.associate { it.name to it.genericParams.size } + builtInParameterCounts

/**
 * Checks the number of type arguments written in all type declarations, including unused templates.
 * Takes R0 before its context is collected: the collector and type resolution reject a wrong `Array`
 * with their own message, and specialization erases the templates. Left is a name that does not resolve
 * anywhere in the program: type resolution is the earlier stage, so that error comes first.
 */
internal fun checkTypeArguments(root: ProgramRoot): Either<ASTError, List<Diagnostic>> {
    val counts = typeParameterCounts(root.types)
    root.unresolvedName(counts.keys, emptySet())?.let { return ASTError(it).left() }
    return root.types.flatMap { it.typeArgumentErrors(counts) }.right()
}

/** Expects every name to be resolved, so [counts] must cover them all. */
internal fun DeclareTypeASTNode.typeArgumentErrors(counts: Map<String, Int>): List<Diagnostic> {
    val parameters = genericParams.map { it.name }.toSet()
    return writtenTypes().flatMap { (type, origin) -> type.withArguments().map { it to origin } }
        .filter { (type, _) -> type.name !in parameters }
        .mapNotNull { (type, origin) ->
            val expected = counts.getValue(type.name)
            val actual = type.arguments.size
            if (actual == expected) null
            else Diagnostic(
                DiagnosticCode.TYPE_ARGUMENT_COUNT_MISMATCH,
                "${type.name} expects $expected type arguments, got $actual",
                origin,
            )
        }
}

private fun ASTNode.unresolvedName(known: Set<String>, outer: Set<String>): String? {
    val parameters = outer + when (this) {
        is DeclareTypeASTNode -> genericParams
        is FunctionDeclAstNode -> genericParams
        is TypeClassDeclAstNode -> listOf(genericParam)
        else -> emptyList()
    }.map { it.name }
    val types = when (this) {
        is DeclareProductTypeASTNode -> fields.values
        is SumTypeVariantASTNode -> typeArguments
        is SumTypeVariantFieldASTNode -> listOf(type)
        is FunctionDeclAstNode -> arguments.map { it.type } + result
        is TypeClassMethodDeclAstNode -> arguments.map { it.type } + result
        is InstanceDeclAstNode -> listOf(type)
        is DeclareGlobalVariableASTNode -> listOfNotNull(type)
        is ScalarVariableInitializationASTNode -> listOf(type)
        is ArrayDeclarationASTNode -> listOf(type)
        else -> emptyList()
    }
    return types.firstNotNullOfOrNull { it.unresolvedName(known, parameters) }
        ?: children().firstNotNullOfOrNull { it.unresolvedName(known, parameters) }
}

/** Uses the messages of `TypeRegistry`, which reports them only after the count of `Array`. */
private fun TypeSign.unresolvedName(known: Set<String>, parameters: Set<String>): String? = when {
    name in parameters -> if (arguments.isEmpty()) null else "Generic type '$name' cannot have type arguments"
    name !in known -> "Unknown type '$name'"
    else -> arguments.firstNotNullOfOrNull { it.unresolvedName(known, parameters) }
}

/** A positional payload is written inside its variant, so the variant is its place. */
private fun DeclareTypeASTNode.writtenTypes(): List<Pair<TypeSign, NodeOrigin>> = when (this) {
    is DeclareProductTypeASTNode -> fields.map { (name, type) -> type to place.fields.getValue(name).construct() }
    is DeclareSumTypeASTNode -> variants.flatMap { variant ->
        variant.typeArguments.map { it to variant.place.construct() } +
            variant.fields.map { it.type to it.place.construct() }
    }
}

private fun TypeSign.withArguments(): List<TypeSign> = listOf(this) + arguments.flatMap { it.withArguments() }
