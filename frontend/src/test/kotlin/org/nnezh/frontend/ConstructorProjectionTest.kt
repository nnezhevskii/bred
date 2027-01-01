package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.typedast.*

class ConstructorProjectionTest {
    private fun program(source: String): TypedProgram {
        val session = prepareSession(source.trimIndent(), externals = emptyList()).getOrElse { error("$it") }
        return TypedASTBuilder(session).buildFirstFunction().getOrElse { error("$it") }
    }

    private fun TypedProgram.steps() = (functions.single { it.symbol.name == "main" }.body as BlockExpression).expressions

    @Test
    fun bareVariantAndFunctionShareSpelling() {
        val program = program("""
            type S = Foo | Bar
            fun Foo(): Int { return 7 }
            fun main() { val a: S = Foo val b: Int = Foo() }
        """)
        val steps = program.steps()
        val bare = (steps[0] as DeclarationExpression).initializer as SumConstruction
        val call = (steps[1] as DeclarationExpression).initializer as CallExpression
        val sum = program.types.single() as SumDefinition
        assertSame(sum.symbol, bare.sum.symbol)
        assertSame(sum.variants.single { it.name == "Foo" }, bare.variant)
        assertTrue(bare.initializers.isEmpty())
        assertSame(program.functions.single { it.symbol.name == "Foo" }.symbol, call.target)
        assertEquals(2, program.functions.size)
        assertTrue(program.externals.isEmpty())
    }

    @Test
    fun variableWinsOverBareVariantAndExpectedTypeCannotDisambiguate() {
        val program = program("""
            type S = Foo | Bar
            fun main(Foo: Int) { val a: Int = Foo val b: S = Foo() }
        """)
        val steps = program.steps()
        val read = (steps[0] as DeclarationExpression).initializer as VariableReference
        assertSame(program.functions.single().parameters.single(), read.symbol)
        val constructed = (steps[1] as DeclarationExpression).initializer as SumConstruction
        assertSame((program.types.single() as SumDefinition).variants.first(), constructed.variant)
        assertTrue(constructed.initializers.isEmpty())

        for ((value, code) in listOf("Foo" to "UNKNOWN_VARIABLE", "Foo()" to "CONSTRUCTOR_IS_FOUND_BUT_WRONG_ARGUMENTS")) {
            val source = "type A = Foo | X type B = Foo | Y fun main() { val a: A = $value }"
            val errors = checkNotNull(prepareSession(source).leftOrNull())
            assertTrue(errors.any { code in it }, errors.toString())
        }
    }

    @Test
    fun discardedConstructionsRetainArgumentsInFieldOrder() {
        val program = program("""
            type Empty()
            type Pair(z: Int, a: Int)
            type S = None | Both(z: Int, a: Int)
            fun Both(): Int { return 0 }
            fun left(): Int { return 1 }
            fun right(): Int { return 2 }
            fun main() { Empty() Pair(left(), right()) Both(right(), left()) }
        """)
        val steps = program.steps()
        assertEquals(4, steps.size)
        val empty = (steps[0] as DiscardExpression).value as ProductConstruction
        val pair = (steps[1] as DiscardExpression).value as ProductConstruction
        val both = (steps[2] as DiscardExpression).value as SumConstruction
        val types = program.types.associateBy { it.symbol.name }
        assertSame(types.getValue("Empty").symbol, empty.product.symbol)
        assertTrue(empty.initializers.isEmpty())
        val product = types.getValue("Pair") as ProductDefinition
        val sum = types.getValue("S") as SumDefinition
        assertSame(product.symbol, pair.product.symbol)
        assertSame(sum.symbol, both.sum.symbol)
        assertSame(sum.variants.single { it.name == "Both" }, both.variant)
        val functions = program.functions.associateBy { it.symbol.name }
        assertEquals(4, program.functions.size)
        assertTrue(program.externals.isEmpty())
        fun checkFields(fields: List<FieldSymbol>, values: List<FieldInitializer>, names: List<String>) {
            assertEquals(listOf("z", "a"), fields.map { it.name })
            assertEquals(2, values.size)
            values.forEachIndexed { index, init ->
                assertSame(fields[index], init.field)
                assertSame(functions.getValue(names[index]).symbol, (init.value as CallExpression).target)
                assertEquals(init.value.origin, init.origin)
            }
        }
        checkFields(product.fields, pair.initializers, listOf("left", "right"))
        checkFields(both.variant.fields, both.initializers, listOf("right", "left"))
    }
}
