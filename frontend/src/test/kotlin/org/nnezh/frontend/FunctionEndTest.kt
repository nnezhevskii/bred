package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.bred.ast.IntLiteralExpressionASTNode
import org.nnezh.bred.ast.ReturnFunctionStatementAstNode
import org.nnezh.bred.ast.StatementAstNode
import org.nnezh.typedast.*

class FunctionEndTest {
    private fun body(source: String): List<TypedExpression> {
        val program = TypedASTBuilder(session(source)).buildFirstFunction().getOrElse { error("$it") }
        val block = program.functions.single().body as BlockExpression
        assertEquals(NeverType, block.type)
        return block.expressions
    }

    private fun span(start: Int, end: Int): SourceSpan =
        SourceSpan(USER_FILE, Position(1, start + 1, start), Position(1, end + 1, end))

    @Test
    fun implicitExitIsAtClosingBraceOnlyOnce() {
        for (prefix in listOf("", "val x: Int = 1")) {
            val source = "fun f() { $prefix\r\n  }"
            val expressions = body(source)
            assertEquals(if (prefix.isEmpty()) 1 else 2, expressions.size)
            if (prefix.isNotEmpty()) assertTrue(expressions.first() is DeclarationExpression)
            val exit = expressions.last() as ReturnExpression
            val brace = Position(2, 3, source.lastIndex)
            assertEquals(NodeOrigin.Synthetic(SourceSpan(USER_FILE, brace, brace)), exit.origin)
            assertTrue(exit.value is UnitLiteral)
            assertEquals(exit.origin, exit.value.origin)
        }
    }

    @Test
    fun explicitUnitTokenAndBareReturnHaveDistinctOrigins() {
        for (text in listOf("return Unit", "return")) {
            val source = "fun f(): Unit { $text }"
            val exit = body(source).single() as ReturnExpression
            val start = source.indexOf("return")
            val end = start + text.length
            assertEquals(NodeOrigin.Source(span(start, end)), exit.origin)
            assertTrue(exit.value is UnitLiteral)
            val expected = if (text == "return") NodeOrigin.Synthetic(span(end, end))
                else NodeOrigin.Source(span(end - 4, end))
            assertEquals(expected, exit.value.origin)
        }
    }

    @Test
    fun parenthesesSelectTheVariableNamedUnit() {
        val source = "fun f(): Int { val Unit: Int = 1 return Unit }"
        rejected(source, "METHOD_HAS_WRONG_RETURN")
        val (declaration, exit) = body(source.replace("return Unit", "return (Unit)"))
        val local = declaration as DeclarationExpression
        assertEquals(1, (local.initializer as IntLiteral).value)
        assertSame(local.symbol, ((exit as ReturnExpression).value as VariableReference).symbol)
    }

    @Test
    fun malformedImplicitReturnIsInternalError() {
        val root = parseProgram("fun f() { return }")
        val statements = root.functions.single().body.statements as MutableList<StatementAstNode>
        statements[0] = ReturnFunctionStatementAstNode(IntLiteralExpressionASTNode(1), false)
        val session = prepareSession(root).getOrElse { error("$it") }
        val result = TypedASTBuilder(session).buildWithVariables() as FrontendResult.InternalError
        assertEquals("Implicit return has an expression", result.message)
    }

    @Test
    fun onlyValuesNeedDiscardAndNeverNeedsNoExit() {
        val place = parseProgram("fun f() {}").functions.single().body.place
        val origin = place.construct()
        fun call(type: ValueType) = CallExpression(
            FunctionSymbol(FunctionId(1), "effect", emptyList(), type, origin), emptyList(), origin,
        )
        val value = call(IntType)
        val effect = call(UnitType)
        val implicit = functionBody(listOf(effect, value), UnitType, place).expressions
        assertEquals(3, implicit.size)
        assertSame(effect, implicit.first())
        assertSame(value, (implicit[1] as DiscardExpression).value)
        assertTrue(implicit.last() is ReturnExpression)
        val returned = ReturnExpression(effect, origin)
        val nested = BlockExpression(listOf(returned), origin)
        assertSame(nested, functionBody(listOf(nested), UnitType, place).expressions.single())
        assertSame(effect, returned.value)
        assertThrows(IllegalStateException::class.java) { functionBody(listOf(value), IntType, place) }
    }

    @Test
    fun controlFlowIsCheckedBeforeNormalization() {
        for (statement in listOf(
            "", "if (true) { return 1 }", "while (true) { return 1 }",
            "for (i in 0 to 2) { return 1 }",
            "when (1) { 1 -> { return 1 } else -> { return 2 } }",
            "when (\"x\") { \"x\" -> { return 1 } else -> { return 2 } }",
        )) {
            rejected("fun f(): Int { $statement }", "EXPLICIT_RETURN_IS_EXPECTED")
        }
        rejected(
            "type T = A | B fun f(x: T): Int { when (x) { A -> { return 1 } B -> { return 2 } } }",
            "EXPLICIT_RETURN_IS_EXPECTED",
        )
        rejected("fun f(): Int { return 1 return 2 }", "BLOCK_CONTAINS_MORE_THAN_ONE_RETURN")
        rejected("fun f(): Int { return 1 val x: Int = 2 }", "BLOCK_CONTAINS_CODE_AFTER_RETURN")
        for (type in listOf("Int", "Unit")) {
            val value = if (type == "Int") "1" else "Unit"
            val session = session("fun f(): $type { if (true) { return $value } else { return $value } }")
            val end = session.root.functions.single().body.statements.last() as ReturnFunctionStatementAstNode
            assertFalse(end.explicit)
            assertNull(end.expression)
        }
    }

    private fun rejected(source: String, code: String) {
        val errors = prepareSession(source).swap().getOrElse { error("Accepted $source") }
        assertTrue(errors.single().contains(code), "$source produced $errors")
    }
}
