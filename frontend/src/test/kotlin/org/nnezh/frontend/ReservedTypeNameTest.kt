package org.nnezh.frontend

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.nnezh.typedast.IntType
import org.nnezh.typedast.NodeOrigin
import org.nnezh.typedast.ProductDefinition
import org.nnezh.typedast.ProductType

class ReservedTypeNameTest {
    private val names = listOf("Int", "Long", "Double", "Boolean", "String", "Unit", "Array")

    @Test
    fun builtInsCannotBeDeclaredAsTypesOrTypeParameters() {
        for (template in listOf(
            "type #()",
            "type mut #<T>(x: T)",
            "type # = Yes | No",
            "type Box<T, #>(x: T)",
            "type Choice<#> = Yes | No",
            "fun f<T: C + D, #>() {}",
            "typeclass C<#> {}",
            "typeclass C<T> {} instance C<Int> { fun f<#>() {} }",
        )) for (name in names) {
            val source = template.replace("#", name)
            val failure = assertInstanceOf(FrontendResult.Failure::class.java, buildProgram(source), source)
            checkError(failure, USER_FILE, name, template.indexOf('#'))
        }
    }

    @Test
    fun libraryIsCheckedBeforeTypeResolution() {
        val library = "typeclass C</* comment */ Array> {}"
        val result = buildProgram("type Holder(b: Ghost)", library)
        checkError(assertInstanceOf(FrontendResult.Failure::class.java, result), LIBRARY_FILE, "Array", library.indexOf("Array"))
    }

    private fun checkError(failure: FrontendResult.Failure, file: String, name: String, offset: Int) {
        val error = failure.errors.single()
        assertEquals(DiagnosticStage.TYPE_RESOLUTION, error.stage)
        assertEquals(DiagnosticCode.RESERVED_TYPE_NAME, error.category)
        assertTrue(name in error.message)
        val span = (error.origin as NodeOrigin.Source).span
        assertEquals(file, span.file)
        assertEquals(offset, span.start.offset)
        assertEquals(offset + name.length, span.end.offset)
    }

    @Test
    fun declarationChecksStopBeforeRegistration() {
        val source = "type Int()"
        val phases = mutableListOf<FrontendPhase>()
        val result = buildProgram(source, onPhase = phases::add)
        val failure = assertInstanceOf(FrontendResult.Failure::class.java, result)
        assertEquals(listOf(FrontendPhase.R0), phases)
        assertEquals(failure.errors.single(), buildTypes(source).leftOrNull()!!.errors.single())
        assertEquals(failure.errors.single().message, prepareSession(source).leftOrNull()!!.single())
    }

    @Test
    fun caseAndValueNamesStayFree() {
        for (name in names) {
            val lower = name.lowercase()
            val source = "type $lower() fun $name<$lower>(x: $lower): $lower { return x } " +
                "fun f(): Int { val $name: Int = $name<Int>(1) return ($name) }"
            assertInstanceOf(FrontendResult.Success::class.java, buildProgram(source), source)
        }
    }

    @Test
    fun neverCanBeATypeAndATypeParameter() {
        val source = "type Never() type Holder(n: Never) fun id<Never>(v: Never): Never { return v } " +
            "fun f(): Int { return id<Int>(1) }"
        val program = assertInstanceOf(FrontendResult.Success::class.java, buildProgram(source)).program
        val holder = program.types.last() as ProductDefinition
        assertSame(program.types.first().symbol, (holder.fields.single().type as ProductType).symbol)
        assertEquals(listOf(IntType), program.functions.single { it.parameters.isNotEmpty() }.symbol.parameterTypes)
    }
}
