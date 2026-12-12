package org.nnezh

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.nnezh.bred.common.CallTargetKind
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class SemanticRegressionTest {
    @Test
    fun `analysis records function selection separately from bare variant selection`() {
        val result = analyzeAfterTemplateInstantiation("type Flag = Off | On fun Off(): Flag { return On } fun f() { Off() }")
            .fold(ifLeft = { error(it.toString()) }, ifRight = { it })
        val targets = result.resolvedCalls.values.associateBy { it.signature.name }
        assertEquals(CallTargetKind.FUNCTION, targets.getValue("Off").kind)
        assertEquals(CallTargetKind.SUM_CONSTRUCTOR, targets.getValue("On").kind)
        assertEquals("Flag", targets.getValue("Off").signature.resultType.name)
    }

    @Test
    fun `nested returning branches in for do not make its synthetic step an error`() {
        assertNoSemanticDiagnostics("fun f() { for (i in 0 to 2) { if (true) { return println(\"a\") } else { return println(\"b\") } } }")
    }

    @Test
    fun `source assignment after returning for body branches is still an error`() {
        assertSemanticError("fun f() { var n: Int = 0 for (i in 0 to 2) { if (true) { return println(\"a\") } else { return println(\"b\") } n = 1 } }",
            SemanticErrorType.BLOCK_CONTAINS_CODE_AFTER_RETURN)
    }

    @ParameterizedTest
    @ValueSource(strings = [
        "fun f(): Int { return [] }",
        "fun f() { val x: Boolean = [] == [] }",
        "fun f() { val x: Int = [1] }",
        "fun f() { val x: Int[1] = [[]] }",
        "fun f() { println([]) }",
    ])
    fun `array initializer outside a typed array declaration is a diagnostic`(source: String) {
        assertSemanticError(source, SemanticErrorType.TYPE_CHECKER_INCOMPATIBLE_TYPES)
    }

    @Test
    fun `global field initializer cannot refer to its own declaration`() {
        assertSemanticError("type P(n: Int) val p: P = P(p.n) fun f() {}", SemanticErrorType.UNKNOWN_VARIABLE)
    }

    @Test
    fun `for checks unreachable statements in the user body`() {
        assertSemanticError("fun f() { for (i in 0 to 2) { return println(\"first\") println(\"dead\") } }",
            SemanticErrorType.BLOCK_CONTAINS_CODE_AFTER_RETURN)
    }

    @Test
    fun `for allows return before the synthetic increment`() {
        assertNoSemanticDiagnostics("fun f() { for (i in 0 to 2) { return println(\"first\") } }")
    }

    @Test
    fun `empty explicitly sized array remains valid`() {
        assertNoSemanticDiagnostics("fun f() { val x: Int[0] = [] }")
    }
}
