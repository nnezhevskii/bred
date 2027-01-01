package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.bred.ast.IfStatementAstNode
import org.nnezh.bred.ast.StatementAstNode
import org.nnezh.typedast.*

class VariableProjectionTest {
    private fun build(session: FrontendSession): FrontendResult.Success {
        val result = TypedASTBuilder(session).buildWithVariables()
        if (result is FrontendResult.InternalError) error(result.message)
        return result as FrontendResult.Success
    }

    @Test
    fun nestedWriteAndReadUseLocalButReturnUsesParameter() {
        val source = "fun f(x: Int): Int { if (true) { var x: Int = 1 x = x + 2 } return x }"
        val root = parseProgram(source)
        // A bare block exists in the AST only. Keep the parsed locations and analyze this tree from R0.
        val statements = root.functions.single().body.statements as MutableList<StatementAstNode>
        statements[0] = (statements.first() as IfStatementAstNode).thenBlock
        val result = build(prepareSession(root).getOrElse { error("$it") })
        val f = result.program.functions.single()
        val parameter = f.parameters.single()
        assertEquals(VariableKind.PARAMETER, parameter.kind)
        assertFalse(parameter.isReassignable)
        val (inner, returned) = (f.body as BlockExpression).expressions
        val (declaration, write) = (inner as BlockExpression).expressions
        val local = (declaration as DeclarationExpression).symbol
        assertEquals("x", local.name)
        assertEquals(VariableKind.LOCAL, local.kind)
        assertTrue(local.isReassignable)
        assertNotEquals(parameter.id, local.id)
        assertEquals(1, (declaration.initializer as IntLiteral).value)
        val warning = result.warnings.single()
        assertEquals(DiagnosticCode.VARIABLE_OVERSHADOW, warning.category)
        assertEquals(origin(source.indexOf("x: Int =")), local.origin)
        assertEquals(local.origin, warning.origin)
        val target = (write as AssignmentExpression).target as VariableTarget
        assertEquals(UnitType, write.type)
        assertSame(local, target.symbol)
        assertEquals(origin(source.indexOf("x = x")), target.origin)
        val read = (write.value as BinaryExpression).left as VariableReference
        assertSame(local, read.symbol)
        assertEquals(origin(source.indexOf("x +")), read.origin)
        assertSame(parameter, ((returned as ReturnExpression).value as VariableReference).symbol)
    }

    @Test
    fun globalThenLocalValAreVisibleAfterInitialization() {
        val result = build(session("val g: Int = 7 fun f(): Int { val y: Int = g return y }"))
        assertTrue(result.warnings.isEmpty())
        val global = result.program.globals.single() as DeclarationExpression
        assertEquals(VariableKind.GLOBAL, global.symbol.kind)
        assertFalse(global.symbol.isReassignable)
        assertEquals(7, (global.initializer as IntLiteral).value)
        val (local, returned) = (result.program.functions.single().body as BlockExpression).expressions
        local as DeclarationExpression
        assertEquals(VariableKind.LOCAL, local.symbol.kind)
        assertFalse(local.symbol.isReassignable)
        assertSame(global.symbol, (local.initializer as VariableReference).symbol)
        assertSame(local.symbol, ((returned as ReturnExpression).value as VariableReference).symbol)
    }

    @Test
    fun selfReferenceStillFailsDuringAnalysis() {
        for (source in listOf(
            "val g: Int = g fun f(): Int { return g }",
            "fun f(x: Int): Int { if (true) { var x: Int = x } return x }",
        )) {
            val errors = prepareSession(source).swap().getOrElse { error("Accepted $source") }
            assertTrue(errors.single().contains("UNKNOWN_VARIABLE"), errors.toString())
        }
    }

    private fun origin(i: Int) =
        NodeOrigin.Source(SourceSpan(USER_FILE, Position(1, i + 1, i), Position(1, i + 2, i + 1)))
}
