package org.nnezh.root

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.nnezh.BredToCCompilerFactory
import org.nnezh.StandardLibraryProvider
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
