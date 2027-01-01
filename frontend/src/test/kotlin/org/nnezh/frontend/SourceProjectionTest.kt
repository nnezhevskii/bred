package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.bred.ast.AbstractSyntaxTreeBuilder
import org.nnezh.lexer.Lexer
import org.nnezh.typedast.*

class SourceProjectionTest {
    private fun origin(source: String, text: String): NodeOrigin.Source {
        val start = source.indexOf(text)
        require(start >= 0 && start == source.lastIndexOf(text))
        fun position(offset: Int): Position {
            val prefix = source.take(offset)
            return Position(1 + prefix.count { it == '\n' }, offset - prefix.lastIndexOf('\n'), offset)
        }
        return NodeOrigin.Source(SourceSpan(USER_FILE, position(start), position(start + text.length)))
    }

    @Test
    fun assignmentArrayAndConstructorCoverTheirOwnSource() {
        val source = """
            type Box(value: Int)
            fun main() {
                val items: Int[2] = [3, 5]
                var n: Int = 0
                n = items[1]
                val b: Box = Box(n)
            }
        """.trimIndent()
        val program = (buildProgram(source) as FrontendResult.Success).program
        val steps = (program.functions.single().body as BlockExpression).expressions
        val array = steps[0] as StaticArrayDeclaration
        val write = steps[2] as AssignmentExpression
        val read = write.value as ArrayElementAccess
        val box = (steps[3] as DeclarationExpression).initializer as ProductConstruction
        assertEquals(origin(source, "val items: Int[2] = [3, 5]"), array.origin)
        assertEquals(origin(source, "[3, 5]"), array.initializer.origin)
        assertEquals(origin(source, "n = items[1]"), write.origin)
        assertEquals(origin(source, "items[1]"), read.origin)
        assertSame(array.symbol, (read.array as VariableReference).symbol)
        assertEquals(origin(source, "Box(n)"), box.origin)
    }

    @Test
    fun invalidCallStatementCoversTheWholeExpression() {
        val source = "fun f(): Int { return 1 }\nfun main() { f() + 1 }"
        val error = (buildProgram(source) as FrontendResult.Failure).errors.single()
        assertEquals(DiagnosticCode.SYNTAX_ERROR, error.category)
        assertEquals(origin(source, "f() + 1"), error.origin)
    }

    @Test
    fun shadowWarningNamesTheLocalFromSource() {
        val source = "fun f(count: Int) { if (true) { val count: Int = 2 } }"
        val warning = (buildProgram(source) as FrontendResult.Success).warnings.single()
        assertEquals(DiagnosticCode.VARIABLE_OVERSHADOW, warning.category)
        assertEquals("Semantic warning VARIABLE_OVERSHADOW: variable overshadow in initializer for 'count: Int'.", warning.message)
    }

    @Test
    fun explicitGenericCallStatementFailsInTheParser() {
        fun source(call: String) = "fun pass<T>(v: T): T { return v } fun main() { $call }"
        val tokens = Lexer(source("pass<Int>(7)")).tokenize().getOrElse { error("$it") }
        val failure = AbstractSyntaxTreeBuilder().build(tokens, USER_FILE).leftOrNull()
        assertTrue(failure?.message?.contains("Expected assignable expression") == true, failure.toString())

        val program = (buildProgram(source("pass(7)")) as FrontendResult.Success).program
        val main = program.functions.single { it.symbol.name == "main" }
        val pass = program.functions.single { it !== main }
        val discard = (main.body as BlockExpression).expressions.first() as DiscardExpression
        assertSame(pass.symbol, (discard.value as CallExpression).target)
    }
}
