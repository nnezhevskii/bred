package org.nnezh.root

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import org.nnezh.BredToCCompilerFactory
import org.nnezh.CExecutableBuilder
import org.nnezh.DEFAULT_VCVARS64_PATH
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.writeText

abstract class NativeProgramTestSupport {
    @TempDir
    lateinit var dir: Path

    protected fun assertOutput(program: String, expected: List<String>, expectedExit: Int = 0, input: String = "") {
        val output = dir.resolve("output.txt")
        val exit = runProgram(program, output, input)
        val lines = Files.readAllLines(output)
        assertEquals(expectedExit, exit, lines.joinToString("\n"))
        assertEquals(expected, lines)
    }

    protected fun runProgram(program: String, stdout: Path, input: String = "", stderr: Path? = null): Int {
        val vcvars = System.getenv("VCVARS64_PATH") ?: DEFAULT_VCVARS64_PATH
        assumeTrue(Files.isRegularFile(Path.of(vcvars)), "Native execution requires MSVC")
        val source = dir.resolve("program.bred")
        source.writeText(program.trimIndent())
        val cLines = BredToCCompilerFactory().create().compile(source).fold(
            ifLeft = { errors -> error(errors.joinToString("\n")) },
            ifRight = { it },
        )
        val exe = dir.resolve("program.exe")
        val build = CExecutableBuilder(vcvarsPath = vcvars).buildResult(cLines, exe)
        assertTrue(build.isSuccess, build.messages.joinToString("\n"))

        val builder = ProcessBuilder(exe.toString()).redirectOutput(stdout.toFile())
        if (stderr == null) builder.redirectErrorStream(true) else builder.redirectError(stderr.toFile())
        val process = builder.start()
        try {
            process.outputStream.bufferedWriter().use { it.write(input) }
            assertTrue(process.waitFor(10, TimeUnit.SECONDS), "Program timed out")
            return process.exitValue()
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor()
        }
    }
}
