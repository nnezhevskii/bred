package org.nnezh.frontend

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.nnezh.typedast.NodeOrigin

class DuplicateDeclarationTest {
    @Test
    fun typesShareOneNamespaceRegardlessOfShapeOrArity() {
        duplicate(DiagnosticCode.REDEFINE_TYPE, "type Foo<T>(x: T)", "type Foo<A, B>(y: B)")
        duplicate(DiagnosticCode.REDEFINE_TYPE, "type Foo()", "type Foo<T>(x: T)")
        duplicate(DiagnosticCode.REDEFINE_TYPE, "type Foo()", "type Foo = Yes | No")
    }

    @Test
    fun topLevelFunctionsCannotOverload() {
        duplicate(DiagnosticCode.REDEFINE_FUNCTION, "fun Foo<T>() {}", "fun Foo<A, B>() {}")
        duplicate(DiagnosticCode.REDEFINE_FUNCTION, "fun Foo<T>() {}", "fun Foo() {}")
        duplicate(DiagnosticCode.REDEFINE_FUNCTION, "fun Foo(x: Int) {}", "fun Foo(x: Double) {}")
    }

    @Test
    fun globalsCannotBeRedeclared() {
        duplicate(DiagnosticCode.VARIABLE_REDECLARATION, "val Foo: Int = 1", "val Foo: Int = 2")
    }

    private fun duplicate(code: DiagnosticCode, first: String, second: String) {
        for (library in listOf(null, first)) {
            val source = if (library == null) "$first\n$second" else second
            val phases = mutableListOf<FrontendPhase>()
            val result = buildProgram(source, library, onPhase = phases::add)
            val error = assertInstanceOf(FrontendResult.Failure::class.java, result, source).errors.single()
            assertEquals(code, error.category)
            assertEquals(if (code == DiagnosticCode.REDEFINE_TYPE) DiagnosticStage.TYPE_RESOLUTION
                else DiagnosticStage.SEMANTIC_ANALYSIS, error.stage)
            assertTrue("Foo" in error.message)
            val span = (error.origin as NodeOrigin.Source).span
            assertEquals(USER_FILE, span.file)
            assertEquals(source.lastIndexOf(second), span.start.offset)
            assertEquals(listOf(FrontendPhase.R0), phases)
        }
    }

    @Test
    fun namespacesAndCaseRemainDistinct() {
        val source = "type Foo() type foo() fun Foo() {} fun foo() {} val Foo: Int = 1 val foo: Int = 2"
        val program = assertInstanceOf(FrontendResult.Success::class.java, buildProgram(source)).program
        val names = listOf("Foo", "foo")
        assertEquals(names, program.types.map { it.symbol.name })
        assertEquals(names, program.functions.map { it.symbol.name })
        assertEquals(names, program.globals.map { it.symbol.name })
    }
}
