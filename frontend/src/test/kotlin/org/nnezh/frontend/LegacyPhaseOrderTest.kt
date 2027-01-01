package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import org.nnezh.BredToCCompilerFactory
import org.nnezh.StandardLibraryProvider
import org.nnezh.lexer.readSource
import org.nnezh.org.nnezh.ICGenerator.LLTACElement
import org.nnezh.org.nnezh.ICGenerator.LLTACGenerator
import org.nnezh.org.nnezh.compiler.CTranspile
import org.nnezh.org.nnezh.compiler.TACCompilerImpl
import java.nio.file.Path
import kotlin.io.path.writeText

/** Compares the test route with both working facades, which hide their intermediate trees. */
class LegacyPhaseOrderTest {
    @TempDir
    lateinit var dir: Path

    private val maybe = "type Maybe<T> = Nothing | Just<T>(value: T)\n"
    private val program = """
        type Box<T>(value: T)
        val start: Int = 40

        fun id<T>(x: T): T { return x }
        fun extract(m: Maybe<Int>): Int {
            var result: Int = 0
            when (m) {
                Just(x) -> { result = x }
                Nothing -> { result = -1 }
            }
            return result
        }
        fun main(): Int {
            val box: Box<Int> = Box<Int>(2)
            val ratio: Double = id<Double>(1.5)
            return id<Int>(start) + extract(Just<Int>(box.value))
        }
    """.trimIndent()

    private val unresolvedType = "fun a(x: Ghost): Unit {}"
    private val recursiveTemplate = "type Node<T>(next: Node<T>)\nfun b(n: Node<Int>): Unit {}"
    private val unknownVariable = "fun c(): Int { return missing }"

    @Test
    fun standaloneRouteProducesTheSameTac() {
        val source = maybe + program
        assertEquals(TACCompilerImpl().compile(source), lower(session(source)))
    }

    @Test
    fun rootRouteProducesTheSameC() {
        val prepared = prepareSession(program, library()).getOrElse { error("$it") }
        assertEquals(compileRoot(program).getOrElse { error("$it") }, CTranspile().compile(lower(prepared)))
    }

    @Test
    fun theEarliestFailingPhaseWinsOnEveryRoute() {
        val cases = listOf(
            listOf(unknownVariable, recursiveTemplate, unresolvedType) to "Ghost",
            listOf(unknownVariable, recursiveTemplate) to "Recursive type specialization",
            listOf(unknownVariable) to "missing",
        )
        for ((parts, expected) in cases) {
            val source = parts.joinToString("\n")
            val message = prepareSession(source).swap().getOrElse { error("expected a failure") }.single()
            assertTrue(expected in message, message)
            val standalone = assertThrows<IllegalStateException> { TACCompilerImpl().compile(source) }
            assertTrue(message in standalone.message!!, standalone.message)

            val withLibrary = prepareSession(source, library()).swap().getOrElse { error("expected a failure") }.single()
            val root = compileRoot(source).swap().getOrElse { error("expected a failure") }.single()
            assertTrue(expected in withLibrary, withLibrary)
            assertTrue(withLibrary in root, root)
        }
    }

    private fun library(): String =
        readSource(StandardLibraryProvider().stdlibPath).getOrElse { error(it.message) }

    private fun compileRoot(source: String) =
        BredToCCompilerFactory().create().compile(dir.resolve("program.bred").also { it.writeText(source) })

    private fun lower(session: FrontendSession): List<LLTACElement> = LLTACGenerator(
        typeTable = session.analysis.expressionTypes,
        resolvedSymbols = session.analysis.resolvedSymbols,
        resolvedCalls = session.analysis.resolvedCalls,
        globalContext = session.context,
    ).build(session.root)
}
