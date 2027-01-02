package org.nnezh.frontend

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.typedast.NodeOrigin

class SpecializationNameTest {
    private val id = "fun id<T>(x: T): T { return x }"

    @Test
    fun namesAndTargetsRepeatAcrossBuilds() {
        val source = """
            type Box<T>(x: T)
            type id_Int_Int()
            $id
            fun pick<T>(n: Int, x: T): T { return x }
            fun f(b: Box<Box<Int>>) {
                val a: Int = id<Int>(1)
                val c: Int = id<Int>(2)
                val d: Double = pick(1, 2.0)
            }
        """.trimIndent()
        val result = assertInstanceOf(FrontendResult.Success::class.java, buildProgram(source))
        assertSameResult(result, buildProgram(source))
        val program = result.program
        assertEquals(listOf("id_Int_Int", "Box_Int", "Box_Box_Int"), program.types.map { it.symbol.name })
        assertEquals(listOf("f", "id_Int_Int", "pick_Int_Double_Double"), program.functions.map { it.symbol.name })
        val calls = program.function("f").calls()
        assertEquals(3, calls.size)
        assertSame(program.function("id_Int_Int").symbol, calls[0].target)
        assertSame(calls[0].target, calls[1].target)
        assertSame(program.function("pick_Int_Double_Double").symbol, calls[2].target)
    }

    @Test
    fun concreteFunctionOccupiesNameEvenWithIdenticalSignature() {
        for (type in listOf("Int", "Double")) {
            collision("id_Int_Int", "$id fun f(): Int { return id(1) } fun id_Int_Int(x: $type): $type { return x }")
        }
    }

    @Test
    fun instanceMethodCannotReplaceSourceFunction() {
        collision("get_Int_Int", """
            typeclass C<T> { fun get(x: T): Int }
            instance C<Int> { fun get(x: Int): Int { return x } }
            fun get_Int_Int(x: Int): Int { return 0 }
        """.trimIndent())
    }

    @Test
    fun distinctFunctionKeysCanProduceOneName() {
        collision("f_Int_Int_Int", """
            fun f<T>(n: Int, x: T): T { return x }
            fun f_Int<T>(x: T): T { return x }
            fun main() { val a: Int = f(1, 2) val b: Int = f_Int(3) }
        """.trimIndent())
    }

    @Test
    fun generatedTypesCannotReplaceSourceOrEachOther() {
        collision("Box_Int", "type Box<T>(x: T) type Box_Int() fun f(b: Box<Int>) {}")
        collision("A_B_Int", """
            type B_Int()
            type A<T>(x: T)
            type A_B<T>(x: T)
            fun f(a: A<B_Int>, b: A_B<Int>) {}
        """.trimIndent())
    }

    private fun collision(name: String, source: String) {
        val result = assertInstanceOf(FrontendResult.Failure::class.java, buildProgram(source), source)
        val error = result.errors.single()
        assertEquals(DiagnosticCode.SPECIALIZATION_NAME_COLLISION, error.category)
        assertEquals(DiagnosticStage.MONOMORPHIZATION, error.stage)
        assertTrue(name in error.message)
        assertEquals(USER_FILE, (error.origin as NodeOrigin.Source).span.file)
    }
}
