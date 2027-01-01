package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.typedast.*

class CallProjectionTest {
    private fun FunctionDefinition.steps() = (body as BlockExpression).expressions

    @Test
    fun callsPreserveEffectsAndSelectedOverloads() {
        val source = """
            fun main() { effect() next(1, 2) return effect() }
            fun effect() { println(7) println("seven") }
            fun println(n: Int) {}
            fun next(a: Int, b: Int): Int { return next(b, a) }
        """.trimIndent()
        val program = TypedASTBuilder(session(source)).buildFirstFunction().getOrElse { error("$it") }
        val functions = program.functions.associateBy { it.symbol.name }
        val effect = functions.getValue("effect")
        val next = functions.getValue("next")
        val steps = functions.getValue("main").steps()
        assertEquals(3, steps.size)
        assertSame(effect.symbol, (steps[0] as CallExpression).target)
        val discarded = (steps[1] as DiscardExpression).value as CallExpression
        assertSame(next.symbol, discarded.target)
        assertEquals(listOf(1, 2), discarded.arguments.map { (it as IntLiteral).value })
        assertSame(effect.symbol, ((steps[2] as ReturnExpression).value as CallExpression).target)
        val recursive = (next.steps().single() as ReturnExpression).value as CallExpression
        assertSame(next.symbol, recursive.target)
        assertEquals(next.parameters.reversed(), recursive.arguments.map { (it as VariableReference).symbol })
        val calls = effect.steps()
        assertEquals(3, calls.size)
        assertSame(functions.getValue("println").symbol, (calls[0] as CallExpression).target)
        val external = program.externals.single { it.symbol.name == "println" && it.symbol.parameterTypes == listOf(StringType) }
        assertSame(external.symbol, (calls[1] as CallExpression).target)
        assertTrue(calls.last() is ReturnExpression)
    }

    @Test
    fun semanticFailurePrecedesInvalidCallStatementCheck() {
        fun source(body: String) = "fun f(): Int { return 1 } fun main() { $body }"
        val errors = prepareSession(source("val x: Int = missing f() + 1")).leftOrNull()
        assertTrue(errors?.single()?.contains("UNKNOWN_VARIABLE") == true, errors.toString())

        val failure = buildProgram(source("val x: Int = 0 f() + 1")) as FrontendResult.Failure
        assertEquals(DiagnosticCode.SYNTAX_ERROR, failure.errors.single().category)
        val program = (buildProgram(source("val x: Int = 0 f()")) as FrontendResult.Success).program
        val main = program.functions.single { it.symbol.name == "main" }
        val discarded = main.steps()[1] as DiscardExpression
        assertSame(program.functions.single { it.symbol.name == "f" }.symbol, (discarded.value as CallExpression).target)
    }

    @Test
    fun invalidStatementPositionsAreRejectedBeforeNormalization() {
        for ((statement, message) in listOf("f() + 1" to "call", "return when (1) { else -> {} }" to "when")) {
            val source = "fun f(): Int { return 1 } fun main() { $statement }"
            val failure = TypedASTBuilder(session(source)).buildWithVariables() as FrontendResult.Failure
            val error = failure.errors.single()
            assertEquals(DiagnosticCode.SYNTAX_ERROR, error.category)
            assertTrue(error.message.contains(message))
            assertTrue(error.origin is NodeOrigin.Source)
        }
    }

    @Test
    fun programAUsesTwoConcreteIdentities() {
        val session = prepareSession("""
            fun id<T>(x: T): T { return x }
            fun main() {
                val a: Int = id<Int>(42)
                val b: Double = id<Double>(3.14)
                val c: Int = id<Int>(100)
            }
        """.trimIndent(), externals = emptyList()).getOrElse { error("$it") }
        val program = TypedASTBuilder(session).buildFirstFunction().getOrElse { error("$it") }
        assertTrue(program.externals.isEmpty())
        assertEquals(3, program.functions.size)
        val steps = program.functions.single { it.symbol.name == "main" }.steps()
        assertEquals(4, steps.size)
        val exit = steps.last() as ReturnExpression
        assertTrue(exit.origin is NodeOrigin.Synthetic && exit.value is UnitLiteral)
        val declarations = steps.take(3).map { it as DeclarationExpression }
        assertEquals(listOf("a", "b", "c"), declarations.map { it.symbol.name })
        val (a, b, c) = declarations.map { it.initializer as CallExpression }
        assertSame(a.target, c.target)
        assertNotSame(a.target, b.target)
        assertEquals(42, (a.arguments.single() as IntLiteral).value)
        assertEquals(3.14, (b.arguments.single() as DoubleLiteral).value)
        assertEquals(100, (c.arguments.single() as IntLiteral).value)
        for ((call, type) in listOf(a to IntType, b to DoubleType)) {
            val definition = program.functions.single { it.symbol === call.target }
            assertEquals(listOf(type), definition.symbol.parameterTypes)
            assertEquals(type, definition.symbol.returnType)
            val returned = definition.steps().single() as ReturnExpression
            assertSame(definition.parameters.single(), (returned.value as VariableReference).symbol)
        }
    }
}
