package org.nnezh.frontend

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test
import org.nnezh.typedast.NodeOrigin
import org.nnezh.typedast.Position
import org.nnezh.typedast.SourceSpan

class SourceEncodingTest {
    @Test
    fun firstUnpairedUnitInEitherFile() {
        val header = "// я\r\n"
        for ((prefix, suffix) in listOf(
            "// 😀\t\r" to "comment",
            "val s: String = \"😀" to "x\"",
            "fun na" to "me() {}",
            "fun " to " f() {}",
        )) {
            for (unit in listOf('\uD800', '\uDFFF')) {
                val bad = header + prefix + unit + suffix + "\n//\uDC00"
                val offset = 6 + prefix.length
                val start = Position(2, 1 + prefix.length, offset)
                val end = Position(2, 2 + prefix.length, offset + 1)
                for (file in listOf(USER_FILE, LIBRARY_FILE)) {
                    val result = if (file == USER_FILE) buildProgram(bad) else buildProgram("@", bad)
                    val error = assertInstanceOf(FrontendResult.Failure::class.java, result).errors.single()
                    assertEquals(DiagnosticStage.LEXER, error.stage)
                    assertEquals(DiagnosticCode.UNPAIRED_SURROGATE, error.category)
                    assertEquals(NodeOrigin.Source(SourceSpan(file, start, end)), error.origin)
                }
            }
        }
    }

    @Test
    fun trailingHighSurrogateInComment() {
        val result = buildProgram("//\uD800")
        val error = assertInstanceOf(FrontendResult.Failure::class.java, result).errors.single()
        assertEquals(DiagnosticCode.UNPAIRED_SURROGATE, error.category)
        assertEquals(NodeOrigin.Source(SourceSpan(USER_FILE, Position(1, 3, 2), Position(1, 4, 3))), error.origin)
    }

    @Test
    fun keepsBothOriginalFileNames() {
        val user = FrontendInput("app.bred", "//\uDC00")
        val library = FrontendInput("core.bred", "//x\uD800")
        val errors = assertInstanceOf(FrontendResult.Failure::class.java, buildProgram(user, library)).errors
        assertEquals(2, errors.size)
        assertEquals(mapOf("app.bred" to 2, "core.bred" to 3), errors.associate {
            val span = (it.origin as NodeOrigin.Source).span
            span.file to span.start.offset
        })
    }

    @Test
    fun pairAndNulPassInBothFiles() {
        val text = "😀\u0000"
        assertInstanceOf(FrontendResult.Success::class.java, buildProgram("val s: String = \"$text\"", "// $text"))
    }
}
