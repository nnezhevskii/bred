package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.typedast.*
import org.opentest4j.AssertionFailedError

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

    private val programA = """
        fun id<T>(x: T): T { return x }
        fun main() {
            val a: Int = id<Int>(42)
            val b: Double = id<Double>(3.14)
            val c: Int = id<Int>(100)
        }
    """.trimIndent()

    private fun programA(extra: String = ""): TypedProgram {
        val session = prepareSession(programA + extra, externals = emptyList()).getOrElse { error("$it") }
        return TypedASTBuilder(session).buildFirstFunction().getOrElse { error("$it") }
    }

    /** Everything that section 11 says about A except the absence of other functions. */
    private fun checkProgramA(program: TypedProgram) {
        val main = program.function("main")
        val ids = listOf(program.function("id_Int_Int") to IntType, program.function("id_Double_Double") to DoubleType)
        for ((id, type) in ids) {
            assertEquals(listOf(type), id.symbol.parameterTypes)
            assertEquals(type, id.symbol.returnType)
            val returned = id.steps().single() as ReturnExpression
            assertSame(id.parameter("x"), (returned.value as VariableReference).symbol)
        }

        val steps = main.steps()
        assertEquals(4, steps.size)
        assertEquals(listOf("a", "b", "c").map(main::declaration), steps.take(3))
        val exit = steps.last() as ReturnExpression
        assertTrue(exit.origin is NodeOrigin.Synthetic && exit.value is UnitLiteral)

        val (a, b, c) = main.calls().also { assertEquals(3, it.size) }
        assertEquals(listOf(a, b, c), steps.take(3).map { (it as DeclarationExpression).initializer })
        assertEquals(42, (a.arguments.single() as IntLiteral).value)
        assertEquals(3.14, (b.arguments.single() as DoubleLiteral).value)
        assertEquals(100, (c.arguments.single() as IntLiteral).value)
        val (int, double) = ids.map { it.first.symbol }
        assertTarget(int, a)
        assertTarget(double, b)
        assertTarget(int, c)
    }

    @Test
    fun programAUsesTwoConcreteIdentities() {
        val program = programA()
        assertTrue(program.externals.isEmpty())
        assertEquals(3, program.functions.size)
        checkProgramA(program)
    }

    @Test
    fun changedTargetOfTheSameTypeIsDetected() {
        val program = programA("\nfun int(x: Int): Int { return x }\nfun double(x: Double): Double { return x }")
        checkProgramA(program)
        for ((variable, expected, other) in listOf(
            Triple("a", "id_Int_Int", "int"), Triple("b", "id_Double_Double", "double"), Triple("c", "id_Int_Int", "int"),
        )) {
            // The copy is a valid program, so only the check can notice the change.
            val changed = program.redirected(variable, program.function(other).symbol)
            val error = assertThrows(AssertionFailedError::class.java) { checkProgramA(changed) }
            assertTrue(error.message!!.startsWith("Expected a call of $expected, got $other"), error.message)
        }
    }

    /** A copy of the program where the call that initializes this variable of main has another target. */
    private fun TypedProgram.redirected(variable: String, target: FunctionSymbol): TypedProgram {
        val main = function("main")
        val old = main.declaration(variable) as DeclarationExpression
        val call = old.initializer as CallExpression
        val new = DeclarationExpression(old.symbol, CallExpression(target, call.arguments, call.origin), old.origin)
        val body = BlockExpression(main.steps().map { if (it === old) new else it }, main.body.origin)
        val copy = FunctionDefinition(main.symbol, main.parameters, body, main.origin)
        return TypedProgram(types, globals, functions.map { if (it === main) copy else it }, externals)
    }
}
