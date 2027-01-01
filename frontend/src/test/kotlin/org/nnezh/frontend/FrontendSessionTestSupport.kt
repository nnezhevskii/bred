package org.nnezh.frontend

import arrow.core.Either
import arrow.core.getOrElse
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

/** Runs the legacy phases in the order of A02. Left holds the messages of the first failed phase. */
internal fun prepareSession(
    source: String,
    library: String? = null,
    externals: List<ExternalFunctionSpec> = ExternalFunctionSpecs.specs,
): Either<List<String>, FrontendSession> = either {
    val user = parse(source)
    val r0 = library?.let { merge(parse(it), user) } ?: user
    val c0 = ProgramContextCollector(externals).collect(r0)
    val r1 = ProgramTypeResolver(c0).resolve(r0).mapLeft { listOf(it.message) }.bind()
    val c1 = ProgramContextCollector(externals).collect(r1)
    val r2 = TemplateInstantiator(c1).instantiate(r1).mapLeft { listOf(it.message) }.bind()
    val c2 = ProgramContextCollector(externals).collect(r2)
    val r3 = ProgramTypeResolver(c2).resolve(r2).mapLeft { listOf(it.message) }.bind()
    val analysis = SemanticAnalyzer(c2).analyzeWithResult(r3)
        .mapLeft { errors -> errors.map { SemanticDiagnosticFormatter().format(it) } }
        .bind()
    FrontendSession(r3, c2, analysis)
}

internal fun session(source: String): FrontendSession = prepareSession(source).getOrElse { error("$it") }

private fun parse(source: String): ProgramRoot {
    val tokens = Lexer(source).tokenize().getOrElse { error("lexer: $it") }
    return AbstractSyntaxTreeBuilder().build(tokens).getOrElse { error("parser: $it") } as ProgramRoot
}

private fun merge(library: ProgramRoot, user: ProgramRoot) = ProgramRoot(
    functions = (library.functions + user.functions).toMutableList(),
    globalVariables = library.globalVariables + user.globalVariables,
    types = library.types + user.types,
    typeClasses = library.typeClasses + user.typeClasses,
    instances = library.instances + user.instances,
)
