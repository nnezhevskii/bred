package org.nnezh.root

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.nnezh.BredToCCompilerFactory
import org.nnezh.StandardLibraryProvider
import org.nnezh.bred.common.ExternalFunctionSpecs.ExternalFunctionSpec
import org.nnezh.bred.common.TypeNames
import org.nnezh.bred.common.TypeRef
import org.nnezh.org.nnezh.compiler.TACCompilerImpl
import kotlin.io.path.writeText

class BredRootSmokeTest : NativeProgramTestSupport() {
    private val programB = """
        fun extract(m: Maybe<Int>): Int {
            var result: Int = 0
            when (m) {
                Just(x) -> { result = x }
                Nothing -> { result = -1 }
            }
            return result
        }

        fun main(): Unit {
            val absent: Maybe<Int> = Nothing
            printInt(extract(Just<Int>(7)))
            printInt(extract(absent))
        }
    """.trimIndent()

    @Test
    fun programBDefinesMaybeAndCallsExtractFromMain() {
        val c = compile(programB)
        assertTrue(c.any { it.startsWith("typedef struct Maybe_Int {") && "int Just_value;" in it }, c.toString())
        assertCalledFromMain(c, Regex("""int (bred_fn_\d+)\(Maybe_Int param_m_\d+\) \{"""))
    }

    @Test
    fun programBExecutesBothBranches() {
        assertOutput(programB, listOf("7", "-1"))
    }

    @Test
    fun mainCallsStandardLibraryPrintInt() {
        val c = compile("fun main(): Unit { printInt(42) }")
        assertCalledFromMain(c, Regex("""void (bred_fn_\d+)\(int param_value_\d+\) \{"""))
    }

    @Test
    fun customProviderSuppliesUserVisibleFunction() {
        val library = dir.resolve("custom.bred")
        library.writeText("fun answer(): Int { return 42 }")
        val c = compile("fun main(): Int { return answer() }", StandardLibraryProvider(stdlibPath = library))
        assertCalledFromMain(c, Regex("""int (bred_fn_\d+)\(\w*\) \{"""))
    }

    @Test
    fun customExternalProfileControlsSensorCall() {
        val source = "fun main(): Int { return sensor(7) }"
        val standard = StandardLibraryProvider()
        val int = TypeRef(TypeNames.INT)
        val sensor = ExternalFunctionSpec("sensor", listOf(int), int)
        val custom = standard.copy(externFunctions = standard.externFunctions + sensor)
        val main = compile(source, custom).dropWhile { it != "int main(int size, char** arg) {" }
            .takeWhile { it != "}" }
        val body = main.joinToString("\n")
        val call = Regex("""(?m)^\s*(?:(\w+) = 7;\s+)?(\w+) = sensor\((?:\1|7)\);\s+return \2;""")
        assertTrue(call.containsMatchIn(body), body)

        compilerResult(source, standard).fold(
            ifLeft = { errors ->
                assertTrue(errors.any { "FUNCTION_NOT_FOUND" in it && "function 'sensor'" in it }, errors.toString())
            },
            ifRight = { error("Expected an unknown sensor function, got C code: $it") },
        )
    }

    @Test
    fun unknownVariableReturnsDiagnosticWithoutC() {
        compilerResult("fun main(): Int { return missing }").fold(
            ifLeft = { errors ->
                assertTrue(errors.any { "UNKNOWN_VARIABLE" in it && "unknown variable 'missing'" in it }, errors.toString())
            },
            ifRight = { error("Expected a source error, got C code: $it") },
        )
    }

    @Test
    fun missingLibraryReportsConfiguredPathWithoutC() {
        val missing = dir.resolve("absent.bred")
        compilerResult("fun main(): Unit {}", StandardLibraryProvider(stdlibPath = missing)).fold(
            ifLeft = { errors ->
                assertTrue(errors.any { it.startsWith("Standard library error:") && missing.toString() in it }, errors.toString())
            },
            ifRight = { error("Expected a library error, got C code: $it") },
        )
    }

    @Test
    fun explicitTypeMustAgreeWithInferenceOnBothPaths() {
        val compiler = TACCompilerImpl()
        fun source(call: String) = """
            fun id<T>(v: T): T { return v }
            fun main(): Int { val a: Int = id<Int>(42) return $call }
        """.trimIndent()
        val ok = source("id(a)")
        assertTrue(compiler.compile(ok).isNotEmpty())
        assertTrue(compile(ok).any { it.startsWith("int main(") })

        val bad = source("id<Double>(42)")
        val message = "id: explicit T is Double, inferred Int"
        val errors = compilerResult(bad).leftOrNull()
        assertTrue(errors?.single()?.contains(message) == true, errors.toString())
        val error = assertThrows<IllegalStateException> { compiler.compile(bad) }
        assertTrue(message in error.message.orEmpty(), error.message)
    }

    private fun compilerResult(source: String, provider: StandardLibraryProvider = StandardLibraryProvider()) =
        BredToCCompilerFactory(standardLibraryProvider = provider).create()
            .compile(dir.resolve("main.bred").apply { writeText(source) })

    private fun compile(source: String, provider: StandardLibraryProvider = StandardLibraryProvider()) =
        compilerResult(source, provider).fold(
            ifLeft = { error(it.joinToString("\n")) },
            ifRight = { it },
        )

    private fun assertCalledFromMain(c: List<String>, definition: Regex) {
        val target = c.mapNotNull { definition.matchEntire(it) }.single().groupValues[1]
        val main = c.dropWhile { it != "int main(int size, char** arg) {" }.takeWhile { it != "}" }
        assertTrue(main.any { "$target(" in it }, "Expected main to call $target in $c")
    }
}
