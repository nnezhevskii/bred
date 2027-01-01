package org.nnezh.frontend

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.nnezh.bred.ast.ExpressionASTNode
import org.nnezh.bred.ast.FunctionCallExpressionASTNode
import org.nnezh.bred.ast.FunctionDeclAstNode
import org.nnezh.bred.ast.ReturnFunctionStatementAstNode
import org.nnezh.bred.ast.VariableExpressionASTNode
import org.nnezh.bred.common.CallTargetKind
import org.nnezh.bred.common.SymbolId
import org.nnezh.bred.context.DeclaredFunctionMeta

class FrontendSessionTest {
    private val source = """
        fun f(x: Int): Int { return x }
        fun g(x: Double): Double { return x }
        fun h(): Int { return f(7) }
    """.trimIndent()

    @Test
    fun readsTypeAndSymbolForTheExactNodeOfR3() {
        val session = session(source)
        val facts = session.analysis

        val f = session.function("f")
        val x = assertInstanceOf(VariableExpressionASTNode::class.java, f.returned())
        assertEquals(session.context.intType, facts.expressionTypes[x])
        val parameter = assertInstanceOf(SymbolId.Param::class.java, facts.resolvedSymbols[f.arguments.single()])
        assertEquals("x", parameter.debugName)
        assertSame(parameter, facts.resolvedSymbols[x])

        val g = session.function("g")
        assertEquals(session.context.doubleType, facts.expressionTypes[g.returned()])
        assertSame(facts.resolvedSymbols[g.arguments.single()], facts.resolvedSymbols[g.returned()])
        assertNotEquals(parameter, facts.resolvedSymbols[g.returned()])

        val call = assertInstanceOf(FunctionCallExpressionASTNode::class.java, session.function("h").returned())
        val target = facts.resolvedCalls.getValue(call)
        assertEquals(CallTargetKind.FUNCTION, target.kind)
        assertEquals("f", target.signature.name)
        assertEquals(listOf(session.context.intType), target.signature.args)
    }

    @Test
    fun contextDescribesTheSpecializedProgram() {
        val session = session(
            """
            type Box<T>(value: T)
            fun id<T>(x: T): T { return x }
            fun f(b: Box<Int>): Int { return id<Int>(b.value) + id<Int>(1) }
            """.trimIndent()
        )
        val functions = session.root.functions
        val box = session.root.types.single()

        assertEquals(2, functions.size)
        assertTrue(functions.all { it.genericParams.isEmpty() })
        assertTrue(functions.none { it.name == "id" })
        assertTrue(box.genericParams.isEmpty())
        assertEquals(functions.map { it.name }.toSet(), session.context.functions.filterValues { it is DeclaredFunctionMeta }.keys)
        assertEquals(setOf(box.name), session.context.productTypes.keys)
    }

    @Test
    fun equalCopyOfANodeHasNoFacts() {
        val session = session(source)
        val facts = session.analysis
        val x = session.function("f").returned() as VariableExpressionASTNode
        val copy = x.copy()

        assertEquals(x, copy)
        assertNotSame(x, copy)
        assertTrue(facts.expressionTypes.containsKey(x))
        assertTrue(facts.resolvedSymbols.containsKey(x))
        assertFalse(facts.expressionTypes.containsKey(copy))
        assertFalse(facts.resolvedSymbols.containsKey(copy))

        val call = session.function("h").returned() as FunctionCallExpressionASTNode
        assertEquals(call, call.copy())
        assertTrue(facts.resolvedCalls.containsKey(call))
        assertFalse(facts.resolvedCalls.containsKey(call.copy()))
    }

    @Test
    fun compilationsShareNoState() {
        val first = session(source)
        val x = first.function("f").returned()
        val types = first.analysis.expressionTypes.entries.map { it.key to it.value }
        val symbols = first.analysis.resolvedSymbols.entries.map { it.key to it.value }
        val calls = first.analysis.resolvedCalls.entries.map { it.key to it.value }
        val knownTypes = first.context.types.keys.toSet()

        val second = session("$source\ntype Extra(value: Int)\nfun k(e: Extra): Int { return e.value }")

        assertNotSame(first.root, second.root)
        assertNotSame(first.context, second.context)
        assertEquals(x, second.function("f").returned())
        assertFalse(second.analysis.expressionTypes.containsKey(x))
        assertFalse(second.analysis.resolvedSymbols.containsKey(x))
        assertFalse(first.analysis.expressionTypes.containsKey(second.function("f").returned()))
        assertNotNull(second.context.types["Extra"])
        assertEquals(knownTypes, first.context.types.keys)
        assertEquals(types.size, first.analysis.expressionTypes.size)
        assertEquals(symbols.size, first.analysis.resolvedSymbols.size)
        assertEquals(calls.size, first.analysis.resolvedCalls.size)
        types.forEach { (node, type) -> assertSame(type, first.analysis.expressionTypes[node]) }
        symbols.forEach { (node, symbol) -> assertSame(symbol, first.analysis.resolvedSymbols[node]) }
        calls.forEach { (node, call) -> assertSame(call, first.analysis.resolvedCalls[node]) }
    }

    @Test
    fun eachSpecializationReadsItsOwnParameter() {
        for (arguments in listOf(listOf("1", "3"), listOf("1", "2.0", "3"), listOf("2.0", "1", "3"))) {
            val session = session(
                """
                type P(x: Int)
                fun read<T>(p: P, t: T): Int { return p.x }
                fun f(p: P): Int { return ${arguments.joinToString(" + ") { "read(p, $it)" }} }
                """.trimIndent()
            )
            val facts = session.analysis
            val reads = session.root.functions.filter { it.name != "f" }
            assertEquals(arguments.map { "." in it }.toSet().size, reads.size)
            for (read in reads) {
                val own = assertInstanceOf(SymbolId.Param::class.java, facts.resolvedSymbols[read.arguments.first()])
                assertSame(own, facts.resolvedSymbols[read.returned()], "$arguments ${read.name}")
                assertEquals(session.context.intType, facts.expressionTypes[read.returned()])
            }
        }
    }

    private fun FrontendSession.function(name: String): FunctionDeclAstNode = root.functions.single { it.name == name }

    private fun FunctionDeclAstNode.returned(): ExpressionASTNode =
        (body.statements.single() as ReturnFunctionStatementAstNode).expression!!
}
