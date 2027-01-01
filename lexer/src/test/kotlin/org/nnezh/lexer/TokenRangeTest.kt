package org.nnezh.lexer

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory

class TokenRangeTest {
    /** Expected ranges are written by hand as `line:column@offset`, in token order with EOF last. */
    private class Case(val name: String, val source: String, vararg val ranges: String)

    private val cases = listOf(
        Case("empty input", "", "1:1@0..1:1@0"),
        Case("LF", "a\nb", "1:1@0..1:2@1", "2:1@2..2:2@3", "2:2@3..2:2@3"),
        Case("lone CR is a space", "a\rb", "1:1@0..1:2@1", "1:3@2..1:4@3", "1:4@3..1:4@3"),
        Case("CRLF", "a\r\nb", "1:1@0..1:2@1", "2:1@3..2:2@4", "2:2@4..2:2@4"),
        Case("LF before EOF", "a\n", "1:1@0..1:2@1", "2:1@2..2:1@2"),
        Case("tab", "\ta\tb", "1:2@1..1:3@2", "1:4@3..1:5@4", "1:5@4..1:5@4"),
        Case("cyrillic identifier and string", "имя \"да\" b", "1:1@0..1:4@3", "1:5@4..1:9@8", "1:10@9..1:11@10", "1:11@10..1:11@10"),
        Case("non-BMP character in a string", "\"😀\" b", "1:1@0..1:5@4", "1:6@5..1:7@6", "1:7@6..1:7@6"),
        Case("non-BMP character in comments", "//😀\n/*😀*/b", "2:7@11..2:8@12", "2:8@12..2:8@12"),
        Case("lone CR does not end a line comment", "a//x\ry\nb", "1:1@0..1:2@1", "2:1@7..2:2@8", "2:2@8..2:2@8"),
        Case("comment up to EOF", "a // x", "1:1@0..1:2@1", "1:7@6..1:7@6"),
        Case("multiline block comment", "a/*\r\n*/b", "1:1@0..1:2@1", "2:3@7..2:4@8", "2:4@8..2:4@8"),
        Case("escapes in a string", "a \"\\n\\0\\\"\" b", "1:1@0..1:2@1", "1:3@2..1:11@10", "1:12@11..1:13@12", "1:13@12..1:13@12"),
        Case("raw NUL in a string", "a \"\u0000\" b", "1:1@0..1:2@1", "1:3@2..1:6@5", "1:7@6..1:8@7", "1:8@7..1:8@7"),
        Case("lone CR in a string", "\"\r\"b", "1:1@0..1:4@3", "1:4@3..1:5@4", "1:5@4..1:5@4"),
        Case("numbers", "1.5 42L 7", "1:1@0..1:4@3", "1:5@4..1:8@7", "1:9@8..1:10@9", "1:10@9..1:10@9"),
        Case(
            "adjacent one and two character tokens", "->=!==&&|",
            "1:1@0..1:3@2", "1:3@2..1:4@3", "1:4@3..1:6@5", "1:6@5..1:7@6", "1:7@6..1:9@8", "1:9@8..1:10@9", "1:10@9..1:10@9",
        ),
    )

    @TestFactory
    fun rangesMatchTheTable(): List<DynamicTest> = cases.map { case ->
        dynamicTest(case.name) {
            assertEquals(case.ranges.toList(), tokenize(case.source).map { it.range!!.render() })
        }
    }

    @Test
    fun rangeSelectsTheLexemeAndStartsAtTheOldPosition() {
        val source = cases.joinToString("\r\n") { it.source }
        val tokens = tokenize(source)

        assertTrue(tokens.size > cases.size)
        for (token in tokens) {
            val range = token.range!!
            assertEquals(token.lexeme, source.substring(range.start.offset, range.end.offset))
            assertEquals(token.position, Position(range.start.line, range.start.column))
        }
    }

    @Test
    fun equalLexemesHaveTheirOwnRanges() {
        val (first, second) = tokenize("x x")
        assertEquals(first.lexeme, second.lexeme)
        assertNotEquals(first.range, second.range)
    }

    @Test
    fun handBuiltTokenStaysEqualToAScannedOne() {
        val scanned = tokenize("x").first()
        val built = Token.Identifier("x", Position(1, 1))

        assertEquals(built, scanned)
        assertEquals(built.hashCode(), scanned.hashCode())
        assertEquals(built.toString(), scanned.toString())
        assertNull(built.range)
    }

    private fun tokenize(source: String): List<Token> =
        Lexer(source).tokenize().getOrElse { error("unexpected lexer error: $it") }

    private fun SourceRange.render() = "${start.render()}..${end.render()}"

    private fun SourcePoint.render() = "$line:$column@$offset"
}
