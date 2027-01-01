package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.typedast.*

class WhenValueProjectionTest {
    private fun program(source: String): TypedProgram {
        val result = TypedASTBuilder(session(source)).buildWithVariables()
        if (result is FrontendResult.InternalError) error(result.message)
        return (result as FrontendResult.Success).program
    }

    private fun TypedProgram.symbol(name: String) = functions.single { it.symbol.name == name }.symbol

    private fun TypedProgram.body() =
        (functions.single { it.symbol.name == "f" }.body as BlockExpression).also { assertEquals(NeverType, it.type) }.expressions

    private fun TypedProgram.match() = body().first() as MatchExpression

    private fun MatchBranch.value() = (pattern as ValuePattern).value

    private fun MatchBranch.statements() = (body as BlockExpression).expressions

    private fun span(source: String, start: Int, end: Int) =
        SourceSpan(USER_FILE, Position(1, start + 1, start), Position(1, end + 1, end))

    private fun span(source: String, text: String): SourceSpan {
        val start = source.indexOf(text)
        assertEquals(start, source.lastIndexOf(text))
        return span(source, start, start + text.length)
    }

    @Test
    fun callsInPatternsKeepTheirOrderAndRepeats() {
        val program = program(
            "fun subject(): Int { return 1 } fun limit(): Int { return 2 } fun text(): String { return \"x\" } " +
                "fun f(n: Int) { when (subject()) { limit() -> { subject() } 7 -> { text() } n -> { } limit() -> { } else -> { } } }",
        )
        val match = program.match()
        assertEquals(UnitType, match.type)
        assertSame(program.symbol("subject"), (match.subject as CallExpression).target)
        val (first, second, third, fourth, last) = match.branches
        assertEquals(5, match.branches.size)
        assertSame(program.symbol("limit"), (first.value() as CallExpression).target)
        assertEquals(7, (second.value() as IntLiteral).value)
        assertSame(program.functions.last().parameters.single(), (third.value() as VariableReference).symbol)
        assertSame(program.symbol("limit"), (fourth.value() as CallExpression).target)
        assertNotSame(first.value(), fourth.value())
        assertTrue(last.pattern is ElsePattern)
        // Different body types meet only after each of them is discarded.
        val discarded = listOf(first, second).map { (it.statements().single() as DiscardExpression).value }
        assertEquals(listOf(IntType, StringType), discarded.map { it.type })
        assertEquals(2, program.body().size)
    }

    @Test
    fun writtenPartsKeepTheirPlaces() {
        val source = "fun f(n: Int) { when (n) { (1) -> { return } else -> { f(2) } } }"
        val program = program(source)
        val match = program.match()
        assertEquals(NodeOrigin.Source(span(source, "when (n) { (1) -> { return } else -> { f(2) } }")), match.origin)
        assertEquals(NodeOrigin.Source(span(source, "n) {").let { span(source, it.start.offset, it.start.offset + 1) }), match.subject.origin)
        val (one, other) = match.branches
        assertEquals(NodeOrigin.Source(span(source, "(1) -> { return }")), one.origin)
        assertEquals(NodeOrigin.Source(span(source, "1")), one.pattern.origin)
        assertEquals(one.pattern.origin, one.value().origin)
        assertEquals(NodeOrigin.Source(span(source, "{ return }")), one.body.origin)
        assertEquals(NodeOrigin.Source(span(source, "else -> { f(2) }")), other.origin)
        assertEquals(NodeOrigin.Source(span(source, "else")), other.pattern.origin)
        assertEquals(NodeOrigin.Source(span(source, "{ f(2) }")), other.body.origin)
    }

    @Test
    fun booleanCoverageNeedsBothLiterals() {
        // The added branch is present only when the written ones do not prove coverage.
        for ((branches, added) in listOf(
            "true -> { } false -> { }" to false,
            "false -> { } true -> { } true -> { }" to false,
            "true -> { } true -> { }" to true,
            "true -> { } !true -> { }" to true,
            "true -> { } no() -> { }" to true,
        )) {
            val text = "when (b) { $branches }"
            val source = "fun no(): Boolean { return false } fun f(b: Boolean) { $text }"
            val match = program(source).match()
            val written = Regex("->").findAll(branches).count()
            assertEquals(if (added) written + 1 else written, match.branches.size, branches)
            assertTrue(match.branches.take(written).all { it.pattern is ValuePattern })
            if (added) {
                val last = match.branches.last()
                assertTrue(last.pattern is ElsePattern)
                assertTrue(last.body is UnitLiteral)
                val end = source.indexOf(text) + text.length
                val place = NodeOrigin.Synthetic(span(source, end, end))
                assertEquals(listOf(place, place, place), listOf(last.origin, last.pattern.origin, last.body.origin))
            }
        }
    }

    @Test
    fun writtenElseStaysAfterFullCoverage() {
        val program = program("fun f(b: Boolean) { when (b) { true -> { } false -> { } else -> { f(b) } } }")
        val match = program.match()
        assertEquals(3, match.branches.size)
        assertSame(program.symbol("f"), (match.branches.last().statements().single() as CallExpression).target)
        assertTrue(match.branches.last().pattern.origin is NodeOrigin.Source)
    }

    @Test
    fun returningBranchesDecideTheFunctionEnd() {
        for ((branches, type, steps) in listOf(
            Triple("true -> { return } false -> { return Unit }", NeverType, 1),
            Triple("true -> { return } else -> { return }", NeverType, 1),
            Triple("true -> { return }", UnitType, 2),
            Triple("true -> { return } true -> { return }", UnitType, 2),
        )) {
            val program = program("fun f(b: Boolean) { when (b) { $branches } }")
            assertEquals(type, program.match().type, branches)
            assertEquals(steps, program.body().size, branches)
        }
    }

    @Test
    fun productsSumsAndUnitAreComparedAsValues() {
        val types = "type P(x: Int) type S = A | B fun p(): P { return P(1) } fun s(): S { return A() } fun u() { } "
        for ((name, type) in listOf("p" to "P", "s" to "S", "u" to "Unit")) {
            val program = program("$types fun f() { when ($name()) { $name() -> { } else -> { } } }")
            val match = program.match()
            val value = match.branches.first().value()
            assertSame(program.symbol(name), (value as CallExpression).target)
            assertEquals(match.subject.type, value.type)
            when (type) {
                "P" -> assertEquals("P", (value.type as ProductType).symbol.name)
                "S" -> assertEquals("S", (value.type as SumType).symbol.name)
                else -> assertEquals(UnitType, value.type)
            }
        }
        // A single value of Unit proves nothing about coverage.
        val unit = program("$types fun f() { when (u()) { u() -> { } } }").match()
        assertTrue(unit.branches.last().pattern is ElsePattern)
        assertEquals(2, unit.branches.size)
    }

    @Test
    fun invalidPatternsAreNotHiddenByTheAddedElse() {
        for (source in listOf(
            "fun f(n: Int) { when (n) { \"x\" -> { } } }",
            "fun f(b: Boolean) { when (b) { true -> { } 1 -> { } } }",
            "type S = A | B fun s(): S { return A() } fun f(x: S) { when (x) { s() -> { } } }",
        )) {
            val errors = prepareSession(source).swap().getOrElse { error("Accepted $source") }
            assertTrue(errors.single().contains("TYPE_CHECKER_INCOMPATIBLE_TYPES"), "$source produced $errors")
        }
        for (source in listOf(
            "fun g(): Int { return 1 } fun f(n: Int) { when (n) { 1 -> { g() + 1 } } }",
            "fun f() { when (when (1) { 1 -> { } }) { else -> { } } }",
        )) {
            val failure = TypedASTBuilder(session(source)).buildWithVariables() as FrontendResult.Failure
            assertEquals(DiagnosticCode.SYNTAX_ERROR, failure.errors.single().category)
        }
    }
}
