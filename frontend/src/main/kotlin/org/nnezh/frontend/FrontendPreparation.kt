package org.nnezh.frontend

import arrow.core.Either
import arrow.core.getOrElse
import arrow.core.raise.Raise
import arrow.core.raise.either
import org.nnezh.SemanticAnalyzer
import org.nnezh.SemanticDiagnosticFormatter
import org.nnezh.bred.ast.ASTNode
import org.nnezh.bred.ast.AbstractSyntaxTreeBuilder
import org.nnezh.bred.ast.ProgramRoot
import org.nnezh.bred.codegenerator.TemplateInstantiator
import org.nnezh.bred.common.ExternalFunctionSpecs
import org.nnezh.bred.common.ExternalFunctionSpecs.ExternalFunctionSpec
import org.nnezh.bred.context.ProgramContextCollector
import org.nnezh.bred.context.ProgramTypeResolver
import org.nnezh.lexer.Lexer
import org.nnezh.typedast.NonEmpty
import org.nnezh.typedast.NodeOrigin
import org.nnezh.typedast.Position
import org.nnezh.typedast.SourceSpan

/** The first failed step, with structured diagnostics where available. */
internal class PreparationFailure(val messages: List<String>, val errors: List<Diagnostic> = emptyList())

internal enum class FrontendPhase { R0, TYPE_ARGUMENTS, C0, R1, C1, R2, C2, R3, ANALYSIS, BUILD }

/** The only preparation. Checks the written types of R0 before the legacy phases, which run in the order of A02. */
internal fun prepare(
    r0: ProgramRoot,
    externals: List<ExternalFunctionSpec>,
    providers: List<String>,
    onPhase: (FrontendPhase) -> Unit = {},
): Either<PreparationFailure, FrontendSession> = either {
    // Even the written-type check indexes templates by name.
    checkDeclarations(r0)
    checkExternalTypes(r0, externals, providers)
    onPhase(FrontendPhase.TYPE_ARGUMENTS)
    val typeErrors = checkTypeArguments(r0, externals.map { it.name }.toSet())
    if (typeErrors.isNotEmpty()) raise(PreparationFailure(typeErrors.map { it.message }, typeErrors))

    onPhase(FrontendPhase.C0)
    val c0 = ProgramContextCollector(externals).collect(r0)
    checkExternalKeys(c0, providers)
    onPhase(FrontendPhase.R1)
    val r1 = ProgramTypeResolver(c0).resolve(r0).mapLeft { PreparationFailure(listOf(it.message)) }.bind()
    onPhase(FrontendPhase.C1)
    val c1 = ProgramContextCollector(externals).collect(r1)
    onPhase(FrontendPhase.R2)
    val (r2, concreteExternals) = TemplateInstantiator(c1).instantiateWithExternals(r1).mapLeft { error ->
        val diagnostic = error.specializationNameCollisionAt?.let {
            Diagnostic(DiagnosticCode.SPECIALIZATION_NAME_COLLISION, error.message, it.construct())
        } ?: error.ambiguousTemplateVariantAt?.let {
            Diagnostic(DiagnosticCode.AMBIGUOUS_TEMPLATE_VARIANT, error.message, it.construct())
        } ?: error.typeArgumentMismatchAt?.let {
            Diagnostic(DiagnosticCode.TYPE_INFERENCE_FAILED, error.message, it.construct())
        } ?: if (error.message.startsWith("Recursive type specialization: ")) {
            // This R2 failure carries only a message, without a source location.
            Diagnostic(DiagnosticCode.RECURSIVE_TYPE_SPECIALIZATION, error.message, null)
        } else null
        PreparationFailure(listOf(error.message), listOfNotNull(diagnostic))
    }.bind()
    onPhase(FrontendPhase.C2)
    val c2 = ProgramContextCollector(concreteExternals).collect(r2)
    onPhase(FrontendPhase.R3)
    val r3 = ProgramTypeResolver(c2).resolve(r2).mapLeft { PreparationFailure(listOf(it.message)) }.bind()
    checkExternalConflicts(r3, c2)
    onPhase(FrontendPhase.ANALYSIS)
    val analysis = SemanticAnalyzer(c2).analyzeWithResult(r3)
        .mapLeft { errors -> PreparationFailure(errors.map { SemanticDiagnosticFormatter().format(it) }) }
        .bind()
    FrontendSession(r3, c2, analysis, providers, ExplicitCalls(r0))
}

private fun Raise<PreparationFailure>.checkDeclarations(root: ProgramRoot) {
    fun <T : ASTNode> unique(nodes: List<T>, code: DiagnosticCode, nameOf: (T) -> String) {
        val seen = mutableSetOf<String>()
        for (node in nodes) {
            val name = nameOf(node)
            if (!seen.add(name)) {
                val error = Diagnostic(code, "Duplicate declaration '$name'", node.place.construct())
                raise(PreparationFailure(listOf(error.message), listOf(error)))
            }
        }
    }

    unique(root.types, DiagnosticCode.REDEFINE_TYPE) { it.name }
    unique(root.functions, DiagnosticCode.REDEFINE_FUNCTION) { it.name }
    unique(root.globalVariables, DiagnosticCode.VARIABLE_REDECLARATION) { it.name }
}

internal const val RUNTIME = "runtime"

/** Validate both original texts before either lexer can discard comments. */
internal fun parseProgram(
    source: FrontendInput,
    library: FrontendInput?,
): Either<PreparationFailure, ProgramRoot> = either {
    val errors = listOfNotNull(library?.encodingError(), source.encodingError())
    if (errors.isNotEmpty()) raise(PreparationFailure(errors.map { it.message }, errors))
    val user = parse(source.text, source.sourceId)
    library?.let { merge(parse(it.text, it.sourceId), user) } ?: user
}

private fun FrontendInput.encodingError(): Diagnostic? {
    var offset = 0
    var line = 1
    var lineStart = 0
    while (offset < text.length) {
        val char = text[offset]
        when {
            char.isHighSurrogate() && text.getOrNull(offset + 1)?.isLowSurrogate() == true -> offset++
            char.isSurrogate() -> {
                val column = offset - lineStart + 1
                val start = Position(line, column, offset)
                val end = Position(line, column + 1, offset + 1)
                return Diagnostic(
                    DiagnosticCode.UNPAIRED_SURROGATE, "Unpaired surrogate at UTF-16 offset $offset",
                    NodeOrigin.Source(SourceSpan(sourceId, start, end)),
                )
            }
            char == '\n' -> {
                line++
                lineStart = offset + 1
            }
        }
        offset++
    }
    return null
}

/** The route to a complete program, including bodies. */
internal fun buildProgram(
    source: FrontendInput,
    library: FrontendInput? = null,
    externals: List<ExternalFunctionSpec> = ExternalFunctionSpecs.specs,
    providers: List<String> = externals.map { RUNTIME },
    onPhase: (FrontendPhase) -> Unit = {},
): FrontendResult {
    onPhase(FrontendPhase.R0)
    val root = parseProgram(source, library).getOrElse { return it.toResult() }
    val session = prepare(root, externals, providers, onPhase).getOrElse { return it.toResult() }
    onPhase(FrontendPhase.BUILD)
    return TypedASTBuilder(session).buildWithVariables()
}

internal fun PreparationFailure.toResult(): FrontendResult.Failure {
    check(errors.isNotEmpty()) { messages.joinToString("\n") }
    return FrontendResult.Failure(NonEmpty(errors), emptyList())
}

private fun Raise<PreparationFailure>.parse(source: String, file: String): ProgramRoot {
    val tokens = Lexer(source).tokenize().getOrElse { error("lexer: $it") }
    val root = AbstractSyntaxTreeBuilder().build(tokens, file).getOrElse { error("parser: $it") } as ProgramRoot
    reservedTypeName(tokens, file)?.let { raise(PreparationFailure(listOf(it.message), listOf(it))) }
    return root
}

private fun merge(library: ProgramRoot, user: ProgramRoot) = ProgramRoot(
    functions = (library.functions + user.functions).toMutableList(),
    globalVariables = library.globalVariables + user.globalVariables,
    types = library.types + user.types,
    typeClasses = library.typeClasses + user.typeClasses,
    instances = library.instances + user.instances,
)
