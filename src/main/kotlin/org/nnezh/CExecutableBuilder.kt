package org.nnezh

import java.io.IOException
import java.nio.file.Files
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.extension
import kotlin.io.path.nameWithoutExtension

const val DEFAULT_VCVARS64_PATH: String =
    "C:\\Program Files\\Microsoft Visual Studio\\18\\Community\\VC\\Auxiliary\\Build\\vcvars64.bat"

data class CCompilerInvocationResult(
    val exitCode: Int,
    val messages: List<String>,
)

data class CBuildResult(
    val executable: Path?,
    val messages: List<String>,
) {
    val isSuccess: Boolean get() = executable != null
}

fun interface CCompilerInvoker {
    fun invoke(
        vcvarsPath: String,
        cFile: Path,
        exeFile: Path,
    ): CCompilerInvocationResult
}

class MsvcCCompilerInvoker : CCompilerInvoker {
    override fun invoke(
        vcvarsPath: String,
        cFile: Path,
        exeFile: Path,
    ): CCompilerInvocationResult {
        val command = listOf(
            "cmd.exe",
            "/c",
            "\"\"$vcvarsPath\" && cl.exe /nologo /Od /utf-8 /Fo:\"${exeFile.resolveSibling("program.obj").toAbsolutePath()}\" /Fe:\"${exeFile.toAbsolutePath()}\" \"${cFile.toAbsolutePath()}\"\"",
        )

        val process = ProcessBuilder(command)
            .directory(cFile.parent.toFile())
            .redirectErrorStream(true)
            .start()

        val messages = process.inputStream.bufferedReader().use { it.readLines() }
        val exitCode = process.waitFor()
        return CCompilerInvocationResult(exitCode, messages)
    }
}

class CExecutableBuilder(
    private val runtimePath: Path = Path.of("runtime.c"),
    private val vcvarsPath: String = System.getenv("VCVARS64_PATH") ?: DEFAULT_VCVARS64_PATH,
    private val compilerInvoker: CCompilerInvoker = MsvcCCompilerInvoker(),
) {
    fun build(
        cLines: List<String>,
        outputExe: String,
        keepIntermediateC: Boolean = false,
        intermediateCFile: Path? = null,
    ): List<String> =
        build(cLines, Path.of(outputExe), keepIntermediateC, intermediateCFile)

    fun build(
        cLines: List<String>,
        outputExe: Path,
        keepIntermediateC: Boolean = false,
        intermediateCFile: Path? = null,
    ): List<String> = buildResult(cLines, outputExe, keepIntermediateC, intermediateCFile).messages

    fun buildResult(
        cLines: List<String>,
        outputExe: Path,
        keepIntermediateC: Boolean = false,
        intermediateCFile: Path? = null,
    ): CBuildResult {
        val messages = mutableListOf<String>()
        val exeFile = normalizeExePath(outputExe).toAbsolutePath().normalize()
        var ownedCFile: Path? = null
        var buildDirectory: Path? = null

        fun compile(): Path? {
            val vcvarsFile = Path.of(vcvarsPath)
            if (!Files.isRegularFile(vcvarsFile)) {
                messages.add("MSVC vcvars64.bat not found: $vcvarsPath")
                return null
            }
            if (!Files.isRegularFile(runtimePath)) {
                messages.add("Runtime C file does not exist: ${runtimePath.toAbsolutePath()}")
                return null
            }

            val runtimeLines = Files.readAllLines(runtimePath)
            val requestedCFile = (intermediateCFile ?: exeFile.resolveSibling("${exeFile.nameWithoutExtension}.c"))
                .toAbsolutePath().normalize()
            require(requestedCFile != exeFile) { "Intermediate C file and executable must have different paths" }
            Files.createDirectories(requestedCFile.parent)
            Files.createDirectories(exeFile.parent)
            val cFile = try {
                Files.createFile(requestedCFile)
            } catch (error: FileAlreadyExistsException) {
                // Explicit paths are exclusive; implicit names may use a unique sibling.
                if (intermediateCFile != null) throw error
                Files.createTempFile(exeFile.parent, "${exeFile.nameWithoutExtension}-", ".c")
            }
            ownedCFile = cFile
            Files.write(cFile, runtimeLines + cLines)
            messages.add("Generated intermediate C file: $cFile")

            val staging = Files.createTempDirectory(exeFile.parent, ".bred-build-")
            buildDirectory = staging
            val stagedExe = staging.resolve(exeFile.fileName)
            val invocation = compilerInvoker.invoke(vcvarsPath, cFile, stagedExe)
            messages.addAll(invocation.messages)

            if (invocation.exitCode != 0) {
                messages.add("MSVC cl.exe failed with exit code ${invocation.exitCode}")
                return null
            }

            if (!Files.isRegularFile(stagedExe)) {
                messages.add("MSVC cl.exe finished successfully but executable was not found: $exeFile")
                return null
            }

            Files.move(stagedExe, exeFile, StandardCopyOption.REPLACE_EXISTING)
            messages.add("Generated executable: $exeFile")
            return exeFile
        }

        val executable = try {
            compile()
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            messages.add("C compiler invocation was interrupted: ${error.message ?: error::class.qualifiedName}")
            null
        } catch (error: IOException) {
            messages.add("I/O error while building executable: ${error.message ?: error::class.qualifiedName}")
            null
        } catch (error: Exception) {
            messages.add("Unexpected error while building executable: ${error.message ?: error::class.qualifiedName}")
            null
        } finally {
            val cleanup = buildList {
                if (!keepIntermediateC) ownedCFile?.let { add(it) }
                buildDirectory?.let {
                    add(it.resolve(exeFile.fileName))
                    add(it.resolve("program.obj"))
                    add(it)
                }
            }
            cleanup.forEach { path ->
                try {
                    Files.deleteIfExists(path)
                } catch (error: IOException) {
                    messages.add("Failed to delete build artifact $path: ${error.message}")
                }
            }
        }
        return CBuildResult(executable, messages.toList())
    }

    private fun normalizeExePath(outputExe: Path): Path =
        if (outputExe.extension.equals("exe", ignoreCase = true)) {
            outputExe
        } else {
            outputExe.resolveSibling("${outputExe.fileName}.exe")
        }
}
