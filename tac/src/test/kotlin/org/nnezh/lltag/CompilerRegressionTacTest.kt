package org.nnezh.lltag

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.nnezh.bred.common.CallTargetKind
import org.nnezh.bred.common.SymbolId
import org.nnezh.bred.common.toTacName
import org.nnezh.org.nnezh.ICGenerator.*
import org.nnezh.org.nnezh.compiler.TACCompilerImpl

class CompilerRegressionTacTest {
    @Test
    fun `for steps keep reporting the position of to`() {
        val code = TACCompilerImpl().compile("""
            fun f(n: Int) {
                for (i in 0 to n) { }
                for (i in (1) to (n)) { }
            }
        """.trimIndent())
        val steps = code.filterIsInstance<LLTACInstruction>().filter { it.opcode == LLTACOperation.LLTAC_ADD_I32 }
        assertEquals(listOf("2:17", "3:19"), steps.map { it.location })
    }

    @Test
    fun `TAC call preserves the selected kind when a function shares a variant name`() {
        val code = TACCompilerImpl().compile("""
            type Flag = Off | On
            fun Off(): Flag { println("called") return On }
            fun f() { Off() val value: Flag = Off() }
        """.trimIndent())
        val calls = code.filterIsInstance<LLTACInstruction>().filter { it.opcode == LLTACOperation.LLTAC_CALL }
        val offCalls = calls.filter { (it.arg1 as Operand.FunctionCall).name == "Off" }
        assertEquals(2, offCalls.size)
        assertTrue(offCalls.all { (it.arg1 as Operand.FunctionCall).kind == CallTargetKind.FUNCTION })
        assertNull(offCalls[0].destination)
        assertNotNull(offCalls[1].destination)
        assertEquals(CallTargetKind.SUM_CONSTRUCTOR,
            calls.map { it.arg1 as Operand.FunctionCall }.single { it.name == "On" }.kind)
    }

    @ParameterizedTest
    @ValueSource(strings = ["var2", "var3"])
    fun `temporaries cannot capture parameters or a later local declaration`(parameterName: String) {
        val code = TACCompilerImpl().compile("fun f($parameterName: Int): Int { val result: Int = $parameterName + 1 val var4: Int = 99 return result }")
        val instructions = code.filterIsInstance<LLTACInstruction>()
        val parameter = instructions.single { it.opcode == LLTACOperation.LLTAC_GET_PARAM }.destination
        val addition = instructions.single { it.opcode == LLTACOperation.LLTAC_ADD_I32 }
        val laterLocal = instructions.single { it.opcode == LLTACOperation.LLTAC_ASSIGN && it.arg1 == Operand.IntConst(99) }.destination
        assertEquals(parameter, addition.arg1)
        assertNotEquals(parameter, addition.destination)
        assertNotEquals(laterLocal, addition.destination)
        assertNotEquals(laterLocal, addition.arg2)
        assertTrue(instructions.filter { it.opcode != LLTACOperation.LLTAC_GET_PARAM }.none { it.destination == parameter })
    }

    @Test
    fun `TAC storage names do not use diagnostic toString or C escaping`() {
        val symbol = SymbolId.LocalVar(7, "\$_right_borderi")
        assertEquals("local_\$_right_borderi_7", symbol.toTacName())
        assertNotEquals(symbol.toString(), symbol.toTacName())
        val code = TACCompilerImpl().compile("fun f() { for (i in 0 to 2) { println(intToString(i)) } }")
        assertTrue(code.filterIsInstance<LLTACInstruction>().mapNotNull { it.destination as? Operand.Variable }
            .any { it.name.startsWith("local_\$_right_borderi_") })
    }

    @Test
    fun `global scalar definition and both reads refer to the same storage`() {
        val code = TACCompilerImpl().compile("val limit: Int = 7 fun first(): Int { return limit } fun second(): Int { return limit }")
        val global = code.filterIsInstance<LLTACGlobalScalar>().single()
        assertEquals(Operand.IntConst(7), global.initialValue)
        assertEquals(listOf(global.name to global.type, global.name to global.type),
            code.filterIsInstance<LLTACRetInstruction>().map { it.value })
    }

    @Test
    fun `unsupported global computation is reported instead of losing storage`() {
        val error = assertThrows(IllegalStateException::class.java) {
            TACCompilerImpl().compile("val limit: Int = 1 + 2 fun f(): Int { return limit }")
        }
        assertTrue(error.message!!.contains("global Int initializer"), error.message)
    }

    @Test
    fun `overflow in a negated global constant is rejected`() {
        val error = assertThrows(IllegalStateException::class.java) {
            TACCompilerImpl().compile("val limit: Int = --2147483648 fun f(): Int { return limit }")
        }
        assertTrue(error.message!!.contains("overflow"), error.message)
    }

    @Test
    fun `Unit return has exactly one effect and no Unit destination`() {
        val code = TACCompilerImpl().compile("fun g() {} fun f() { return g() }")
        val call = code.filterIsInstance<LLTACInstruction>().single { it.opcode == LLTACOperation.LLTAC_CALL }
        assertNull(call.destination)
        assertEquals("Unit", call.arg1!!.type!!.name)
        assertTrue(code.filterIsInstance<LLTACRetInstruction>().all { it.value == null })
    }

    @Test
    fun `generic comparison calls Boolean specialization`() {
        val code = TACCompilerImpl().compile("fun id<T>(x: T): T { return x } fun f(): Boolean { return id(1 < 2) }")
        val call = code.filterIsInstance<LLTACInstruction>().single { it.opcode == LLTACOperation.LLTAC_CALL }
        val target = call.arg1 as Operand.FunctionCall
        assertEquals("Boolean", target.type.name)
        assertTrue(code.filterIsInstance<LLTACFunc>().any { it.name == target.name && it.type.name == "Boolean" })
    }

    @Test
    fun `generic invalid binary operation is rejected during specialization`() {
        val error = assertThrows(IllegalStateException::class.java) {
            TACCompilerImpl().compile("fun id<T>(x: T): T { return x } fun f(): Int { return id(1 + true) }")
        }
        assertTrue(error.message!!.contains("binary operator '+'"), error.message)
    }
}
