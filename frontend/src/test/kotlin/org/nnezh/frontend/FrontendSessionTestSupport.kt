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

/** Runs the legacy phases in the order of A02. Left holds the messages of the first failed phase. */
internal fun prepareSession(
    source: String,
    library: String? = null,
    externals: List<ExternalFunctionSpec> = ExternalFunctionSpecs.specs,
): Either<List<String>, FrontendSession> = prepareSession(parseProgram(source, library), externals)

internal fun prepareSession(
    r0: ProgramRoot,
    externals: List<ExternalFunctionSpec> = ExternalFunctionSpecs.specs,
    providers: List<String> = externals.map { RUNTIME },
): Either<List<String>, FrontendSession> = either {
    val c0 = ProgramContextCollector(externals).collect(r0)
    val r1 = ProgramTypeResolver(c0).resolve(r0).mapLeft { listOf(it.message) }.bind()
    val c1 = ProgramContextCollector(externals).collect(r1)
    val r2 = TemplateInstantiator(c1).instantiate(r1).mapLeft { listOf(it.message) }.bind()
    val c2 = ProgramContextCollector(externals).collect(r2)
    val r3 = ProgramTypeResolver(c2).resolve(r2).mapLeft { listOf(it.message) }.bind()
    val analysis = SemanticAnalyzer(c2).analyzeWithResult(r3)
        .mapLeft { errors -> errors.map { SemanticDiagnosticFormatter().format(it) } }
        .bind()
    FrontendSession(r3, c2, analysis, providers, ExplicitCalls(r0))
}

internal fun session(source: String): FrontendSession = prepareSession(source).getOrElse { error("$it") }

internal const val USER_FILE = "user.bred"
internal const val LIBRARY_FILE = "library.bred"
internal const val RUNTIME = "runtime"

/** Produces R0. */
internal fun parseProgram(source: String, library: String? = null): ProgramRoot {
    val user = parse(source, USER_FILE)
    return library?.let { merge(parse(it, LIBRARY_FILE), user) } ?: user
}

/** The route to declarations: R0 is checked first, then the prepared session is projected. */
internal fun buildDeclarations(
    source: String,
    library: String? = null,
    externals: List<ExternalFunctionSpec> = ExternalFunctionSpecs.specs,
    providers: List<String> = externals.map { RUNTIME },
): Either<FrontendResult.Failure, ConcreteDeclarations> {
    val r0 = parseProgram(source, library)
    val errors = checkTypeArguments(r0, externals.map { it.name }.toSet()).getOrElse { error(it.message) }
    if (errors.isNotEmpty()) return FrontendResult.Failure(NonEmpty(errors), emptyList()).left()
    val session = prepareSession(r0, externals, providers).getOrElse { error("$it") }
    return TypedASTBuilder(session).buildDeclarations().mapLeft { FrontendResult.Failure(it, emptyList()) }
}

internal fun buildTypes(source: String, library: String? = null): Either<FrontendResult.Failure, List<TypeDefinition>> =
    buildDeclarations(source, library).map { it.types }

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
