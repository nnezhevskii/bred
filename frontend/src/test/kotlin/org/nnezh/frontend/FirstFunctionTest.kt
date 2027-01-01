package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.bred.ast.ReturnFunctionStatementAstNode
import org.nnezh.typedast.*
import java.util.IdentityHashMap

class FirstFunctionTest {
    private val source = "fun f(x: Int): Int { return x }"

    private fun analyzed(text: String = source) =
        prepareSession(text, externals = emptyList()).getOrElse { error("$it") }

    private fun build(session: FrontendSession): FrontendResult = frontendBoundary {
        TypedASTBuilder(session).buildFirstFunction().fold(
            { FrontendResult.Failure(it, emptyList()) },
            { FrontendResult.Success(it, emptyList()) },
        )
    }

    @Test
    fun bothRunsReturnTheirOwnParameter() {
        val first = analyzed()
        val a = build(first) as FrontendResult.Success
        val b = build(analyzed()) as FrontendResult.Success
        first.root.functions.clear()
        assertNotSame(a.program.functions.single().parameters.single(), b.program.functions.single().parameters.single())
        // One function and one variable in each run. Both map to declaration 0 in their category.
        for (result in listOf(a, b)) {
            assertTrue(result.warnings.isEmpty())
            val program = result.program
            assertTrue(program.types.isEmpty() && program.globals.isEmpty() && program.externals.isEmpty())
            val f = program.functions.single()
            assertEquals("f", f.symbol.name)
            assertEquals(listOf(IntType), f.symbol.parameterTypes)
            assertEquals(IntType, f.symbol.returnType)
            assertEquals(origin(source), f.origin)
            assertEquals(origin("f", source.indexOf("f(")), f.symbol.origin)
            val x = f.parameters.single()
            assertEquals("x", x.name)
            assertEquals(VariableKind.PARAMETER, x.kind)
            assertFalse(x.isReassignable)
            assertEquals(IntType, x.type)
            assertEquals(origin("x"), x.origin)
            val block = f.body as BlockExpression
            assertEquals(NeverType, block.type)
            assertEquals(origin("{ return x }"), block.origin)
            val returned = block.expressions.single() as ReturnExpression
            assertEquals(NeverType, returned.type)
            assertEquals(origin("return x"), returned.origin)
            val read = returned.value as VariableReference
            assertSame(x, read.symbol)
            assertEquals(IntType, read.type)
            assertEquals(origin("x", source.lastIndexOf('x')), read.origin)
        }
    }

    @Test
    fun missingReadBindingStopsPublication() {
        val session = analyzed()
        val f = session.root.functions.single()
        val read = (f.body.statements.single() as ReturnFunctionStatementAstNode).expression!!
        val symbols = IdentityHashMap(session.analysis.resolvedSymbols)
        val parameter = symbols.getValue(f.arguments.single())
        assertEquals(parameter, symbols.remove(read))
        val broken = FrontendSession(
            session.root, session.context, session.analysis.copy(resolvedSymbols = symbols),
            session.externalProviders, session.explicitCalls,
        )
        val error = build(broken) as FrontendResult.InternalError
        assertEquals("No resolved symbol for VariableExpressionASTNode", error.message)
        assertEquals(parameter, session.analysis.resolvedSymbols[read])
        assertInstanceOf(FrontendResult.Success::class.java, build(session))
    }

    @Test
    fun extraGlobalCannotBeSilentlyDropped() {
        assertInstanceOf(FrontendResult.InternalError::class.java, build(analyzed("val g: Int = 1\n$source")))
    }

    private fun origin(text: String, start: Int = source.indexOf(text)): NodeOrigin {
        fun position(offset: Int) = Position(1, offset + 1, offset)
        return NodeOrigin.Source(SourceSpan(USER_FILE, position(start), position(start + text.length)))
    }
}
