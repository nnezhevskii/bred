package org.nnezh.frontend

import arrow.core.Either
import arrow.core.getOrElse
import arrow.core.left
import org.nnezh.bred.ast.ProgramRoot
import org.nnezh.bred.common.ExternalFunctionSpecs
import org.nnezh.bred.common.ExternalFunctionSpecs.ExternalFunctionSpec
import org.nnezh.typedast.TypeDefinition

internal const val USER_FILE = "user.bred"
internal const val LIBRARY_FILE = "library.bred"

private fun String?.asLibrary() = this?.let { FrontendInput(LIBRARY_FILE, it) }

internal fun parseProgram(source: String, library: String? = null): ProgramRoot =
    parseProgram(FrontendInput(USER_FILE, source), library.asLibrary()).getOrElse { error("${it.messages}") }

internal fun buildProgram(
    source: String,
    library: String? = null,
    externals: List<ExternalFunctionSpec> = ExternalFunctionSpecs.specs,
    providers: List<String> = externals.map { RUNTIME },
    onPhase: (FrontendPhase) -> Unit = {},
): FrontendResult = buildProgram(FrontendInput(USER_FILE, source), library.asLibrary(), externals, providers, onPhase)

/** Left holds the messages of the first failed step. */
internal fun prepareSession(
    source: String,
    library: String? = null,
    externals: List<ExternalFunctionSpec> = ExternalFunctionSpecs.specs,
): Either<List<String>, FrontendSession> {
    val root = parseProgram(FrontendInput(USER_FILE, source), library.asLibrary())
        .getOrElse { return it.messages.left() }
    return prepareSession(root, externals)
}

internal fun prepareSession(
    r0: ProgramRoot,
    externals: List<ExternalFunctionSpec> = ExternalFunctionSpecs.specs,
    providers: List<String> = externals.map { RUNTIME },
): Either<List<String>, FrontendSession> = prepare(r0, externals, providers).mapLeft { it.messages }

internal fun session(source: String): FrontendSession = prepareSession(source).getOrElse { error("$it") }

/** The route to declarations alone. */
internal fun buildDeclarations(
    source: String,
    library: String? = null,
    externals: List<ExternalFunctionSpec> = ExternalFunctionSpecs.specs,
    providers: List<String> = externals.map { RUNTIME },
): Either<FrontendResult.Failure, ConcreteDeclarations> {
    val root = parseProgram(FrontendInput(USER_FILE, source), library.asLibrary()).getOrElse { return it.toResult().left() }
    val session = prepare(root, externals, providers).getOrElse { return it.toResult().left() }
    return TypedASTBuilder(session).buildDeclarations().mapLeft { FrontendResult.Failure(it, emptyList()) }
}

internal fun buildTypes(source: String, library: String? = null): Either<FrontendResult.Failure, List<TypeDefinition>> =
    buildDeclarations(source, library).map { it.types }
