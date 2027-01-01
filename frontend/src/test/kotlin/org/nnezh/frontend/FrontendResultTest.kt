package org.nnezh.frontend

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.nnezh.SemanticErrorType
import org.nnezh.frontend.DiagnosticCode.*
import org.nnezh.frontend.DiagnosticStage.*
import org.nnezh.typedast.NodeOrigin
import org.nnezh.typedast.NonEmpty
import org.nnezh.typedast.Position
import org.nnezh.typedast.SourceSpan
import org.nnezh.typedast.TypedProgram

class FrontendResultTest {
    private fun source(offset: Int) = NodeOrigin.Source(
        SourceSpan("user.bred", Position(1, offset + 1, offset), Position(1, offset + 2, offset + 1))
    )

    @Test
    fun failureRequiresErrorsAndKeepsOrderedSnapshotsIncludingWarnings() {
        val first = Warning(VARIABLE_OVERSHADOW, "shadow x", source(8))
        val second = Warning(VARIABLE_OVERSHADOW, "shadow y", source(2))
        val warnings = mutableListOf(first, second)
        assertThrows<IllegalArgumentException> { FrontendResult.Failure(NonEmpty(emptyList()), warnings) }

        val missing = Diagnostic(UNKNOWN_VARIABLE, "unknown z", source(12))
        val external = Diagnostic(UNKNOWN_EXTERNAL_TYPE, "unknown Ghost", NodeOrigin.External("sensor"))
        val errors = mutableListOf(missing, external, external)
        val result = FrontendResult.Failure(NonEmpty(errors), warnings)
        errors.clear()
        warnings.clear()

        assertEquals(listOf(missing, external, external), result.errors)
        assertEquals(listOf(first, second), result.warnings)
        assertEquals(listOf(SEMANTIC_ANALYSIS, ENVIRONMENT, ENVIRONMENT), result.errors.map { it.stage })
        assertEquals("UNKNOWN_EXTERNAL_TYPE", result.errors[1].code)
        assertEquals("unknown Ghost", result.errors[1].message)
        assertEquals(NodeOrigin.External("sensor"), result.errors[1].origin)
        assertEquals(source(12), result.errors.first().origin)
        assertEquals(SEMANTIC_ANALYSIS, result.warnings.first().stage)
        assertEquals("VARIABLE_OVERSHADOW", result.warnings.first().code)
        assertEquals("shadow x", result.warnings.first().message)
        assertEquals(listOf(source(8), source(2)), result.warnings.map { it.origin })
        assertThrows<UnsupportedOperationException> { (result.warnings as MutableList).clear() }
    }

    @Test
    fun successPublishesOnlyTheProgramAndFrozenWarnings() {
        val program = TypedProgram(emptyList(), emptyList(), emptyList(), emptyList())
        val warning = Warning(VARIABLE_OVERSHADOW, "shadow x", source(0))
        val input = mutableListOf(warning)
        val result = FrontendResult.Success(program, input)
        input.clear()
        assertSame(program, result.program)
        assertEquals(listOf(warning), result.warnings)
        assertThrows<UnsupportedOperationException> { (result.warnings as MutableList).clear() }
    }

    @Test
    fun modelChecksAndImplementationFailuresAreSeparateFromInputDiagnostics() {
        val report = ModelValidationReport("missing binding", source(5))
        assertEquals(MODEL_VALIDATION, report.stage)
        assertFalse(DiagnosticCode.entries.any { it.stage == MODEL_VALIDATION })
        val cause = IllegalStateException(report.message)
        val failure = FrontendResult.InternalError(report.message, cause, report.origin)
        assertEquals("missing binding", failure.message)
        assertSame(cause, failure.cause)
        assertEquals(source(5), failure.origin)
        assertThrows<IllegalArgumentException> { Diagnostic(VARIABLE_OVERSHADOW, "shadow", null) }
        assertThrows<IllegalArgumentException> { Warning(UNKNOWN_VARIABLE, "missing", null) }
    }

    @Test
    fun registryPreservesAnalyzerNamesAndRequiredStages() {
        fun codes(stage: DiagnosticStage) = DiagnosticCode.entries.filter { it.stage == stage }.map { it.name }.toSet()
        assertEquals(SemanticErrorType.entries.map { it.name }.toSet(), codes(SEMANTIC_ANALYSIS))
        assertEquals(listOf(VARIABLE_OVERSHADOW), DiagnosticCode.entries.filter { it.isWarning })
        assertEquals(
            setOf("UNKNOWN_EXTERNAL_TYPE", "EXTERNAL_TYPE_ARITY_MISMATCH", "INVALID_EXTERNAL_SIGNATURE", "DUPLICATE_EXTERN_SIGNATURE"),
            codes(ENVIRONMENT)
        )
        assertEquals(
            setOf("UNKNOWN_TYPE", "TYPE_PARAMETER_HAS_ARGUMENTS", "REDEFINE_TYPE", "RESERVED_TYPE_NAME", "CYCLIC_VALUE_LAYOUT"),
            codes(TYPE_RESOLUTION)
        )
        assertEquals(
            setOf("AMBIGUOUS_TEMPLATE_VARIANT", "SPECIALIZATION_NAME_COLLISION", "RECURSIVE_TYPE_SPECIALIZATION",
                "TYPE_ARGUMENT_COUNT_MISMATCH", "TYPE_INFERENCE_FAILED", "MISSING_INSTANCE", "AMBIGUOUS_TYPECLASS_METHOD",
                "INVALID_TYPECLASS", "INVALID_INSTANCE"),
            codes(MONOMORPHIZATION)
        )
        assertEquals(LEXER, UNPAIRED_SURROGATE.stage)
        assertEquals(PARSER, SYNTAX_ERROR.stage)
        assertThrows<IllegalArgumentException> { DiagnosticCode.valueOf("") }
        assertThrows<IllegalArgumentException> { DiagnosticCode.valueOf("NOT_REGISTERED") }
    }
}
