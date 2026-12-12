package org.nnezh.root

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.nnezh.CCompilerInvocationResult
import org.nnezh.CExecutableBuilder
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.io.path.writeText

class BuildSafetyTest {
    @TempDir
    lateinit var dir: Path

    private fun builder(invocation: (Path, Path) -> CCompilerInvocationResult): CExecutableBuilder {
        val runtime = dir.resolve("runtime.c").also { it.writeText("/* runtime */") }
        val vcvars = dir.resolve("vcvars64.bat").also { it.writeText("@echo off") }
        return CExecutableBuilder(runtime, vcvars.toString()) { _, c, exe -> invocation(c, exe) }
    }

    @Test
    fun `early failure preserves an existing intermediate file`() {
        val c = dir.resolve("demo.c").also { it.writeText("user source") }
        val result = CExecutableBuilder(vcvarsPath = dir.resolve("missing.bat").toString())
            .buildResult(emptyList(), dir.resolve("demo.exe"))
        assertFalse(result.isSuccess)
        assertEquals("user source", c.readText())
    }

    @Test
    fun `implicit C name collision uses owned storage and preserves existing file`() {
        val c = dir.resolve("demo.c").also { it.writeText("user source") }
        var compiledC: Path? = null
        val result = builder { source, exe ->
            compiledC = source
            assertNotEquals(c, source)
            exe.writeText("new executable")
            CCompilerInvocationResult(0, listOf("no errors"))
        }.buildResult(listOf("int main(void) { return 0; }"), dir.resolve("demo.exe"))
        assertTrue(result.isSuccess, result.messages.toString())
        assertEquals("user source", c.readText())
        assertEquals("new executable", result.executable!!.readText())
        assertFalse(Files.exists(compiledC!!))
    }

    @Test
    fun `explicit existing intermediate path is never overwritten`() {
        val c = dir.resolve("chosen.c").also { it.writeText("user source") }
        val result = builder { _, _ -> error("must not invoke compiler") }
            .buildResult(emptyList(), dir.resolve("demo.exe"), intermediateCFile = c)
        assertFalse(result.isSuccess)
        assertEquals("user source", c.readText())
    }

    @Test
    fun `zero exit without new output does not mistake an old executable for success`() {
        val exe = dir.resolve("demo.exe").also { it.writeText("old executable") }
        val result = builder { _, _ -> CCompilerInvocationResult(0, emptyList()) }
            .buildResult(emptyList(), exe)
        assertFalse(result.isSuccess)
        assertEquals("old executable", exe.readText())
        assertTrue(result.messages.any { it.contains("executable was not found") })
    }

    @Test
    fun `compiler failure preserves old executable and cleans partial output`() {
        val exe = dir.resolve("demo.exe").also { it.writeText("old executable") }
        var staged: Path? = null
        val result = builder { _, output ->
            staged = output
            output.writeText("partial output")
            CCompilerInvocationResult(1, listOf("compile failed"))
        }.buildResult(emptyList(), exe)
        assertFalse(result.isSuccess)
        assertEquals("old executable", exe.readText())
        assertFalse(Files.exists(staged!!.parent))
        assertFalse(Files.exists(dir.resolve("demo.c")))
    }

    @Test
    fun `invocation exception still removes owned intermediate`() {
        val result = builder { _, _ -> throw IOException("compiler unavailable") }
            .buildResult(emptyList(), dir.resolve("demo.exe"))
        assertFalse(result.isSuccess)
        assertFalse(Files.exists(dir.resolve("demo.c")))
        assertTrue(result.messages.any { it.contains("compiler unavailable") })
    }

    @Test
    fun `missing runtime is a structured failure`() {
        val vcvars = dir.resolve("vcvars64.bat").also { it.writeText("@echo off") }
        val result = CExecutableBuilder(dir.resolve("missing.c"), vcvars.toString())
            .buildResult(emptyList(), dir.resolve("demo.exe"))
        assertNull(result.executable)
        assertTrue(result.messages.any { it.startsWith("Runtime C file does not exist") })
    }

    @Test
    fun `success is independent of error words in output path and compiler log`() {
        val result = builder { _, exe ->
            exe.writeText("executable")
            CCompilerInvocationResult(0, listOf("0 errors"))
        }.buildResult(emptyList(), dir.resolve("errors/program"))
        assertTrue(result.isSuccess, result.messages.toString())
        assertEquals(dir.resolve("errors/program.exe"), result.executable)
    }
}
