package org.nnezh.frontend

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.parallel.Isolated
import org.nnezh.typedast.NonEmpty
import org.nnezh.typedast.TypedProgram
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.util.concurrent.CancellationException

@Isolated
class FrontendBoundaryTest {
    @Test
    @Suppress("DEPRECATION")
    fun propagatesJvmAndOtherErrorsUnchanged() = withoutOutput {
        val errors = listOf(
            object : VirtualMachineError() {},
            OutOfMemoryError("stub"),
            StackOverflowError("stub"),
            ThreadDeath(),
            LinkageError("stub"),
            object : Error() {},
        )
        for (error in errors) {
            val thrown = assertThrows<Error> { frontendBoundary { throw error } }
            assertSame(error, thrown)
        }
    }

    @Test
    fun propagatesCancellationUnchanged() = withoutOutput {
        val cancelled = CancellationException("cancelled")
        val thrown = assertThrows<CancellationException> { frontendBoundary { throw cancelled } }
        assertSame(cancelled, thrown)
    }

    @Test
    fun restoresInterruptBeforeRethrowingTheSameException() = withoutOutput {
        val thread = Thread.currentThread()
        val previouslyInterrupted = Thread.interrupted()
        try {
            val interruption = InterruptedException("interrupted")
            val thrown = assertThrows<InterruptedException> { frontendBoundary { throw interruption } }
            assertTrue(thread.isInterrupted)
            assertSame(interruption, thrown)
        } finally {
            Thread.interrupted()
            if (previouslyInterrupted) thread.interrupt()
        }
        assertEquals(previouslyInterrupted, thread.isInterrupted)
    }

    @Test
    fun retainsAssertionAndUnexpectedExceptionCauses() = withoutOutput {
        for (cause in listOf(AssertionError("broken invariant"), Exception(), IllegalStateException("missing fact"))) {
            val result = frontendBoundary { throw cause }
            val failure = assertInstanceOf(FrontendResult.InternalError::class.java, result)
            assertSame(cause, failure.cause)
            assertTrue(failure.message.isNotEmpty())
        }
    }

    @Test
    fun returnsExplicitOutcomesOnceWithoutTranslation() = withoutOutput {
        val program = TypedProgram(emptyList(), emptyList(), emptyList(), emptyList())
        val error = Diagnostic(DiagnosticCode.SYNTAX_ERROR, "missing expression", null)
        val outcomes = listOf(
            FrontendResult.Success(program, emptyList()),
            FrontendResult.Failure(NonEmpty(listOf(error)), emptyList()),
            FrontendResult.InternalError("missing binding"),
        )
        for (outcome in outcomes) {
            var calls = 0
            val result = frontendBoundary {
                calls++
                outcome
            }
            assertSame(outcome, result)
            assertEquals(1, calls)
        }
    }

    private fun withoutOutput(check: () -> Unit) {
        val originalOut = System.out
        val originalErr = System.err
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        try {
            System.setOut(PrintStream(stdout))
            System.setErr(PrintStream(stderr))
            check()
        } finally {
            System.setOut(originalOut)
            System.setErr(originalErr)
        }
        assertEquals(0, stdout.size(), "stdout")
        assertEquals(0, stderr.size(), "stderr")
    }
}
