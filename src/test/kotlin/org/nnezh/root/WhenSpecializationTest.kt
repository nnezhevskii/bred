package org.nnezh.root

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.nnezh.BredToCCompilerFactory
import org.nnezh.org.nnezh.ICGenerator.*
import org.nnezh.org.nnezh.compiler.TACCompilerImpl
import java.nio.file.Path
import kotlin.io.path.writeText

class WhenSpecializationTest {
    @TempDir
    lateinit var dir: Path

    private val maybe = "type Maybe<T> = Nothing | Just<T>(value: T)\n"
    private val functions = """
        fun id<T>(v: T): T { return v }
        typeclass Echo<T> { fun echo(v: T): T }
        instance Echo<Int> { fun echo(arg: Int): Int { return arg } }
    """.trimIndent()

    private fun root(source: String) = BredToCCompilerFactory().create()
        .compile(dir.resolve("main.bred").apply { writeText(source) })

    @ParameterizedTest
    @ValueSource(strings = ["id(x)", "echo(x)", "x", "id(7)", "echo(7)", "collision"])
    fun specializesBothPaths(example: String) {
        val collision = example == "collision"
        val expression = if (collision) "x" else example
        val source = """
            $functions
            ${if (collision) "fun Just<T>(v: T): T { return v }" else ""}
            fun f(m: Maybe<Int>) {
                when (m) {
                    Just(x) -> { val y: Int = $expression }
                    Nothing -> {}
                }
            }
        """.trimIndent()
        val c = root(source).fold({ error(it.joinToString("\n")) }, { it })
        val code = TACCompilerImpl().compile(maybe + source)
        val binding = c.mapNotNull { Regex("""(local_x_\d+) = \w+\.Just_value;""").find(it) }.single().groupValues[1]
        if (expression == "x") {
            assertTrue(c.any { " = $binding;" in it })
            return
        }
        val name = expression.substringBefore("(")
        val target = code.filterIsInstance<LLTACFunc>().single { it.name.startsWith("${name}_") }
        assertEquals("Int", target.type.name)
        val instructions = code.filterIsInstance<LLTACInstruction>()
        val call = instructions.single { it.opcode == LLTACOperation.LLTAC_CALL }
        assertEquals(Operand.FunctionCall(target.name, target.type), call.arg1)
        val parameter = instructions.single { it.opcode == LLTACOperation.LLTAC_PARAM }.destination as Operand.Variable
        assertEquals(target.type, parameter.type)
        val argument = if (name == "id") "v" else "arg"
        val function = c.mapNotNull { Regex("""int (bred_fn_\d+)\(int param_${argument}_\d+\) \{""").matchEntire(it) }
            .single().groupValues[1]
        if ("(x)" in expression) {
            assertTrue(parameter.name.startsWith("local_x_"), parameter.name)
            assertTrue(c.any { " = $function($binding);" in it }, c.toString())
        } else {
            assertTrue(c.any { " = $function(" in it })
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun bindingDoesNotEscape(sibling: Boolean) {
        val read = "val y: Int = id(x)"
        val source = """
            $functions
            fun f(m: Maybe<Int>) {
                when (m) {
                    Just(x) -> {}
                    Nothing -> { ${if (sibling) read else ""} }
                }
                ${if (sibling) "" else read}
            }
        """.trimIndent()
        val expected = "Cannot infer type for variable x"
        val failure = assertThrows<IllegalStateException> { TACCompilerImpl().compile(maybe + source) }
        assertTrue(expected in failure.message.orEmpty(), failure.message)
        assertTrue(root(source).leftOrNull()?.single()?.contains(expected) == true)
    }
}
