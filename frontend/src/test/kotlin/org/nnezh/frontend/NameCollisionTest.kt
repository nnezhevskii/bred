package org.nnezh.frontend

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.typedast.*

class NameCollisionTest {
    private val a = "type A<T> = Foo(x: T) | X"
    private val b = "type B<T> = Foo(y: T) | Y"

    @Test
    fun explicitVariantNeedsOneOwnerInEitherOrder() {
        for (types in listOf("$a $b", "$b $a")) {
            val source = "$types fun f(): B<Int> { return Foo<Int>(1) }"
            val result = assertInstanceOf(FrontendResult.Failure::class.java, buildProgram(source))
            val error = result.errors.single()
            assertEquals(DiagnosticCode.AMBIGUOUS_TEMPLATE_VARIANT, error.category)
            assertEquals(DiagnosticStage.MONOMORPHIZATION, error.stage)
            assertTrue("Foo" in error.message)
            assertEquals(source.indexOf("Foo<Int>"), (error.origin as NodeOrigin.Source).span.start.offset)
        }
    }

    @Test
    fun explicitArityAndFunctionTemplateCanSelectOneTarget() {
        val types = "$a type B<T, U> = Foo(y: T) | Y(z: U)"
        val source = "$types fun f(): A<Int> { return Foo<Int>(1) }"
        assertInstanceOf(FrontendResult.Success::class.java, buildProgram(source))
        val function = "$a $b fun Foo<T>(x: T): T { return x } fun f(): Int { return Foo<Int>(1) }"
        val program = assertInstanceOf(FrontendResult.Success::class.java, buildProgram(function)).program
        assertSame(program.functions.single { it.parameters.isNotEmpty() }.symbol, program.function("f").calls().single().target)
    }

    @Test
    fun subjectSelectsPatternDespiteGlobalAndFunction() {
        val source = """
            type A = Foo | X
            type B = Foo | Y
            val Foo: Int = 1
            fun Foo(): Int { return 2 }
            fun f(a: A, b: B) {
                val x: Int = Foo
                val y: Int = Foo()
                when (a) { Foo -> {} else -> {} }
                when (b) { Foo() -> {} else -> {} }
            }
        """.trimIndent()
        val result = assertInstanceOf(FrontendResult.Success::class.java, buildProgram(source))
        assertTrue(result.warnings.isEmpty())
        val program = result.program
        val steps = (program.function("f").body as BlockExpression).expressions
        val read = (steps[0] as DeclarationExpression).initializer as VariableReference
        assertSame(program.globals.single().symbol, read.symbol)
        val call = (steps[1] as DeclarationExpression).initializer as CallExpression
        assertSame(program.function("Foo").symbol, call.target)
        for ((index, name) in listOf("A", "B").withIndex()) {
            val sum = program.types.single { it.symbol.name == name } as SumDefinition
            val pattern = (steps[index + 2] as MatchExpression).branches.first().pattern as VariantPattern
            assertSame(sum.variants.first(), pattern.variant)
        }
    }

    @Test
    fun parameterShadowsGlobalAndWrongFunctionSignatureLeavesProduct() {
        val source = """
            type Foo(x: Int)
            val Foo: Int = 1
            fun Foo(x: Double): Int { return 2 }
            fun f(Foo: Int): Foo { return Foo(Foo) }
        """.trimIndent()
        val result = assertInstanceOf(FrontendResult.Success::class.java, buildProgram(source))
        val f = result.program.function("f")
        val parameter = f.parameters.single()
        val warning = result.warnings.single()
        assertEquals(DiagnosticCode.VARIABLE_OVERSHADOW, warning.category)
        assertEquals(parameter.origin, warning.origin)
        val construct = ((f.body as BlockExpression).expressions.single() as ReturnExpression).value as ProductConstruction
        assertSame(result.program.types.single().symbol, construct.product.symbol)
        assertSame(parameter, (construct.initializers.single().value as VariableReference).symbol)
    }
}
