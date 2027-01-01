package org.nnezh.frontend

import arrow.core.Either
import arrow.core.getOrElse
import arrow.core.left
import arrow.core.raise.either
import org.nnezh.SemanticAnalyzer
import org.nnezh.SemanticDiagnosticFormatter
import org.nnezh.bred.ast.AbstractSyntaxTreeBuilder
import org.nnezh.bred.ast.ProgramRoot
import org.nnezh.bred.codegenerator.TemplateInstantiator
import org.nnezh.bred.common.ExternalFunctionSpecs
import org.nnezh.bred.common.ExternalFunctionSpecs.ExternalFunctionSpec
import org.nnezh.bred.context.ProgramContextCollector
import org.nnezh.bred.context.ProgramTypeResolver
import org.nnezh.lexer.Lexer
import org.nnezh.typedast.NonEmpty
import org.nnezh.typedast.TypeDefinition

/** The first failed step, with structured diagnostics for written types and conflicting type arguments. */
internal class PreparationFailure(val messages: List<String>, val errors: List<Diagnostic> = emptyList())

/** The only preparation. Checks the written types of R0 before the legacy phases, which run in the order of A02. */
private fun prepare(
    r0: ProgramRoot,
    externals: List<ExternalFunctionSpec>,
    providers: List<String>,
): Either<PreparationFailure, FrontendSession> = either {
    val typeErrors = checkTypeArguments(r0, externals.map { it.name }.toSet())
    if (typeErrors.isNotEmpty()) raise(PreparationFailure(typeErrors.map { it.message }, typeErrors))

    val c0 = ProgramContextCollector(externals).collect(r0)
    val r1 = ProgramTypeResolver(c0).resolve(r0).mapLeft { PreparationFailure(listOf(it.message)) }.bind()
    val c1 = ProgramContextCollector(externals).collect(r1)
    val r2 = TemplateInstantiator(c1).instantiate(r1).mapLeft { error ->
        val mismatch = error.typeArgumentMismatchAt?.let {
            Diagnostic(DiagnosticCode.TYPE_INFERENCE_FAILED, error.message, it.construct())
        }
        PreparationFailure(listOf(error.message), listOfNotNull(mismatch))
    }.bind()
    val c2 = ProgramContextCollector(externals).collect(r2)
    val r3 = ProgramTypeResolver(c2).resolve(r2).mapLeft { PreparationFailure(listOf(it.message)) }.bind()
    val analysis = SemanticAnalyzer(c2).analyzeWithResult(r3)
        .mapLeft { errors -> PreparationFailure(errors.map { SemanticDiagnosticFormatter().format(it) }) }
        .bind()
    FrontendSession(r3, c2, analysis, providers, ExplicitCalls(r0))
}

/** Left holds the messages of the first failed step. */
internal fun prepareSession(
    source: String,
    library: String? = null,
    externals: List<ExternalFunctionSpec> = ExternalFunctionSpecs.specs,
): Either<List<String>, FrontendSession> = prepareSession(parseProgram(source, library), externals)

internal fun prepareSession(
    r0: ProgramRoot,
    externals: List<ExternalFunctionSpec> = ExternalFunctionSpecs.specs,
    providers: List<String> = externals.map { RUNTIME },
): Either<List<String>, FrontendSession> = prepare(r0, externals, providers).mapLeft { it.messages }

internal fun session(source: String): FrontendSession = prepareSession(source).getOrElse { error("$it") }

internal const val USER_FILE = "user.bred"
internal const val LIBRARY_FILE = "library.bred"
internal const val RUNTIME = "runtime"

/** Produces R0. */
internal fun parseProgram(source: String, library: String? = null): ProgramRoot {
    val user = parse(source, USER_FILE)
    return library?.let { merge(parse(it, LIBRARY_FILE), user) } ?: user
}

/** The route to a complete program, including bodies. */
internal fun buildProgram(source: String): FrontendResult {
    val externals = ExternalFunctionSpecs.specs
    return prepare(parseProgram(source), externals, externals.map { RUNTIME })
        .fold({ it.toResult() }, { TypedASTBuilder(it).buildWithVariables() })
}

/** The route to declarations alone. */
internal fun buildDeclarations(
    source: String,
    library: String? = null,
    externals: List<ExternalFunctionSpec> = ExternalFunctionSpecs.specs,
    providers: List<String> = externals.map { RUNTIME },
): Either<FrontendResult.Failure, ConcreteDeclarations> {
    val session = prepare(parseProgram(source, library), externals, providers).getOrElse { return it.toResult().left() }
    return TypedASTBuilder(session).buildDeclarations().mapLeft { FrontendResult.Failure(it, emptyList()) }
}

internal fun buildTypes(source: String, library: String? = null): Either<FrontendResult.Failure, List<TypeDefinition>> =
    buildDeclarations(source, library).map { it.types }

private fun PreparationFailure.toResult(): FrontendResult.Failure {
    check(errors.isNotEmpty()) { messages.joinToString("\n") }
    return FrontendResult.Failure(NonEmpty(errors), emptyList())
}

private fun parse(source: String, file: String): ProgramRoot {
    val tokens = Lexer(source).tokenize().getOrElse { error("lexer: $it") }
    return AbstractSyntaxTreeBuilder().build(tokens, file).getOrElse { error("parser: $it") } as ProgramRoot
}

private fun merge(library: ProgramRoot, user: ProgramRoot) = ProgramRoot(
    functions = (library.functions + user.functions).toMutableList(),
    globalVariables = library.globalVariables + user.globalVariables,
    types = library.types + user.types,
    typeClasses = library.typeClasses + user.typeClasses,
    instances = library.instances + user.instances,
)
