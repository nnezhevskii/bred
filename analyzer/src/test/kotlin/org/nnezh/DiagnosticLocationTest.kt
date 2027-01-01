package org.nnezh

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.nnezh.lexer.SourceRange

/** A diagnostic about a node generated for `for` must lead to the text that caused it. */
class DiagnosticLocationTest {
    @Test
    fun wrongUpperBoundPointsToTheBound() {
        val source = "fun f() { for (i in 0 to 5L) { } }"
        val error = analyzeAfterTemplateInstantiation(source).swap().getOrElse { error("no error: $it") }.single()
        error as SemanticError.TypeSemanticError
        assertEquals(SemanticErrorType.TYPE_CHECKER_INCOMPATIBLE_TYPES, error.errorType)
        assertEquals(25 to "5L", source.covered(error.where.location?.range))
    }

    @Test
    fun shadowingCounterPointsToItsName() {
        val source = "fun f(i: Int) { for (i in 0 to 3) { } }"
        val warning = analyzeAfterTemplateInstantiation(source).getOrElse { error("$it") }.warnings.single()
        assertEquals(SemanticErrorType.VARIABLE_OVERSHADOW, warning.type)
        assertEquals(21 to "i", source.covered(warning.where.location?.nameRange))
    }

    @Test
    fun ordinaryDeclarationPointsToItself() {
        val source = "fun f() { val x: Int = 5L }"
        val error = analyzeAfterTemplateInstantiation(source).swap().getOrElse { error("no error: $it") }.single()
        error as SemanticError.TypeSemanticError
        assertEquals(10 to "val x: Int = 5L", source.covered(error.where.location?.range))
    }

    private fun String.covered(range: SourceRange?) = range?.let { it.start.offset to substring(it.start.offset, it.end.offset) }
}
