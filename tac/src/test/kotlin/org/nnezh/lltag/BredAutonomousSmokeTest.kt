package org.nnezh.lltag

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.bred.common.TypeNames
import org.nnezh.org.nnezh.ICGenerator.*
import org.nnezh.org.nnezh.compiler.TACCompilerImpl

class BredAutonomousSmokeTest {
    private val compiler = TACCompilerImpl()

    @Test
    fun programAReusesTheIntSpecialization() {
        val code = compiler.compile("""
            fun id<T>(x: T): T { return x }

            fun main() {
                val a: Int = id<Int>(42)
                val b: Double = id<Double>(3.14)
                val c: Int = id<Int>(100)
            }
        """.trimIndent())

        val functions = code.filterIsInstance<LLTACFunc>()
        assertEquals(3, functions.size)
        val main = functions.single { it.name == "main" }
        val identities = functions.filter { it.name.startsWith("id_") }
        val intId = identities.single { it.type.name == TypeNames.INT }
        val doubleId = identities.single { it.type.name == TypeNames.DOUBLE }
        assertNotEquals(intId.name, doubleId.name)
        assertIdentity(code, intId)
        assertIdentity(code, doubleId)

        val body = code.bodyOf(main)
        val calls = body.filterIsInstance<LLTACInstruction>().filter { it.opcode == LLTACOperation.LLTAC_CALL }
        assertEquals(3, calls.size)
        val expected = listOf("a" to intId, "b" to doubleId, "c" to intId)
        for ((call, binding) in calls.zip(expected)) {
            val (name, target) = binding
            val local = call.destination as Operand.Variable
            assertTrue(local.name.startsWith("local_${name}_"), call.toString())
            assertEquals(target.type, local.type)
            assertEquals(Operand.FunctionCall(target.name, target.type), call.arg1)
        }
        assertEquals(listOf(LLTACRetInstruction(null)), body.filterIsInstance<LLTACRetInstruction>())
    }

    @Test
    fun retainsUncalledFunctionWithoutMain() {
        repeat(2) {
            val code = compiler.compile("fun f(x: Int): Int { return x }")
            val function = code.filterIsInstance<LLTACFunc>().single()
            assertEquals("f", function.name)
            assertEquals(TypeNames.INT, function.type.name)
            assertIdentity(code, function)
        }
    }

    @Test
    fun reportsUnknownVariable() {
        val error = assertThrows(IllegalStateException::class.java) {
            compiler.compile("fun f(x: Int): Int { return missing }")
        }
        assertTrue("UNKNOWN_VARIABLE" in error.message.orEmpty(), error.message)
        assertTrue("unknown variable 'missing'" in error.message.orEmpty(), error.message)
    }

    @Test
    fun doesNotInjectStandardLibrary() {
        val error = assertThrows(IllegalStateException::class.java) {
            compiler.compile("fun main(): Unit { printInt(42) }")
        }
        assertTrue("FUNCTION_NOT_FOUND" in error.message.orEmpty(), error.message)
        assertTrue("function 'printInt'" in error.message.orEmpty(), error.message)
    }

    private fun assertIdentity(code: List<LLTACElement>, function: LLTACFunc) {
        val body = code.bodyOf(function)
        val parameter = body.filterIsInstance<LLTACInstruction>()
            .single { it.opcode == LLTACOperation.LLTAC_GET_PARAM }.destination as Operand.Variable
        assertEquals(function.type, parameter.type)
        assertEquals(parameter.name to parameter.type, body.filterIsInstance<LLTACRetInstruction>().single().value)
    }

    private fun List<LLTACElement>.bodyOf(function: LLTACFunc): List<LLTACElement> =
        drop(indexOf(function) + 1).takeWhile { it !is LLTACFunc }
}
