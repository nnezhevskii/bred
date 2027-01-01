package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.typedast.*

class LogicalProjectionTest {
    private val functions = listOf("a", "b", "c").joinToString("") { "fun $it(): Boolean { return true } " }

    private fun returned(source: String): TypedExpression {
        val result = TypedASTBuilder(session(source)).buildWithVariables()
        if (result is FrontendResult.InternalError) error(result.message)
        val body = (result as FrontendResult.Success).program.functions.single { it.symbol.name == "f" }.body
        return ((body as BlockExpression).expressions.single() as ReturnExpression).value
    }

    private fun project(text: String) = returned("${functions}fun f(): Boolean { return $text }")

    private fun span(source: String, text: String): SourceSpan {
        val start = source.indexOf(text)
        assertEquals(start, source.lastIndexOf(text))
        fun position(offset: Int): Position {
            val before = source.take(offset)
            return Position(before.count { it == '\n' } + 1, offset - before.lastIndexOf('\n'), offset)
        }
        return SourceSpan(USER_FILE, position(start), position(start + text.length))
    }

    /** Renders the whole tree, so a repeated or misplaced operand changes the result. */
    private fun render(node: TypedExpression): String = when (node) {
        is CallExpression -> node.target.name
        is BooleanLiteral -> "${node.value}"
        is ReturnExpression -> "return ${render(node.value)}"
        is MatchExpression -> node.branches.joinToString(", ", "[${render(node.subject)}: ", "]") {
            val pattern = when (val pattern = it.pattern) {
                is ValuePattern -> render(pattern.value)
                is ElsePattern -> "else"
                is VariantPattern -> error("Unexpected variant")
            }
            "$pattern -> ${render(it.body)}"
        }
        else -> error("Unexpected ${node::class.simpleName}")
    }

    @Test
    fun rightOperandIsOnlyInTheSelectedArm() {
        for ((text, tree) in listOf(
            "a() && b()" to "[a: true -> b, else -> false]",
            "a() || b()" to "[a: true -> true, else -> b]",
            "false && a()" to "[false: true -> a, else -> false]",
            "true || a()" to "[true: true -> true, else -> a]",
        )) {
            val match = project(text)
            assertEquals(tree, render(match))
            assertEquals(BooleanType, match.type)
        }
    }

    @Test
    fun nestedOperationsFollowPrecedenceAndGrouping() {
        for ((text, tree) in listOf(
            "a() && b() && c()" to "[[a: true -> b, else -> false]: true -> c, else -> false]",
            "a() || b() && c()" to "[a: true -> true, else -> [b: true -> c, else -> false]]",
            "(a() || b()) && c()" to "[[a: true -> true, else -> b]: true -> c, else -> false]",
            "a() && (b() || c())" to "[a: true -> [b: true -> true, else -> c], else -> false]",
        )) assertEquals(tree, render(project(text)))
    }

    @Test
    fun generatedPartsPointToTheOperator() {
        for ((operator, text) in listOf("&&" to "(x == y)\r\n && z", "||" to "(x == y)\r\n || z")) {
            val source = "fun f(x: Int, y: Int, z: Boolean): Boolean { return ($text) }"
            val match = returned(source) as MatchExpression
            assertEquals(NodeOrigin.Synthetic(span(source, text)), match.origin)
            val (first, second) = match.branches
            val pattern = first.pattern as ValuePattern
            val (constant, right) = if (operator == "&&") second.body to first.body else first.body to second.body
            val token = NodeOrigin.Synthetic(span(source, operator))
            for (origin in listOf(
                first.origin, pattern.origin, pattern.value.origin, second.origin, second.pattern.origin, constant.origin,
            )) assertEquals(token, origin)
            assertEquals(NodeOrigin.Source(span(source, "x == y")), match.subject.origin)
            assertEquals(NodeOrigin.Source(span(source, "z)").let {
                it.copy(end = it.end.copy(column = it.end.column - 1, offset = it.end.offset - 1))
            }), right.origin)
        }
    }

    @Test
    fun conditionsUseTheSameForm() {
        val source = "${functions}fun f() { while (a() && b()) { if (a() || b()) { } } }"
        val program = (TypedASTBuilder(session(source)).buildWithVariables() as FrontendResult.Success).program
        val body = program.functions.single { it.symbol.name == "f" }.body as BlockExpression
        val (check, block) = (body.expressions.first() as LoopExpression).body.expressions
        assertEquals("[a: true -> b, else -> false]", render((check as MatchExpression).subject))
        val inner = (block as BlockExpression).expressions.single() as MatchExpression
        assertEquals("[a: true -> true, else -> b]", render(inner.subject))
    }

    @Test
    fun outerDiscardWrapsTheWholeResult() {
        val place = NodeOrigin.Source(SourceSpan(USER_FILE, Position(1, 1, 0), Position(1, 7, 6)))
        val token = NodeOrigin.Synthetic(SourceSpan(USER_FILE, Position(1, 3, 2), Position(1, 5, 4)))
        val whole = NodeOrigin.Synthetic(place.span)
        fun value() = BooleanLiteral(true, place)
        fun exit() = ReturnExpression(BooleanLiteral(false, place), place)
        for (and in listOf(true, false)) {
            for ((left, right, type) in listOf(
                Triple(value(), value(), BooleanType), Triple(value(), exit(), BooleanType),
                Triple(exit(), value(), NeverType), Triple(exit(), exit(), NeverType),
            )) {
                val match = shortCircuit(and, left, right, whole, token)
                assertEquals(type, match.type)
                assertSame(left, match.subject)
                assertSame(right, match.branches[if (and) 0 else 1].body)
                val kept = BlockExpression(listOf(match), place, discardResult = true).expressions.single()
                if (type == NeverType) assertSame(match, kept)
                else {
                    assertSame(match, (kept as DiscardExpression).value)
                    assertEquals(whole, kept.origin)
                }
            }
            // The operands are checked even when control cannot reach the right one.
            val number = IntLiteral(1, place)
            for ((left, right) in listOf(number to value(), value() to number, exit() to number)) {
                assertThrows(IllegalArgumentException::class.java) { shortCircuit(and, left, right, whole, token) }
            }
        }
    }

    @Test
    fun wrongOperandsAreRejectedEvenWhenTheyNeverRun() {
        for (operator in listOf("&&", "||")) for (left in listOf("true", "false")) {
            for ((code, operands) in listOf(
                "TYPE_CHECKER_INCOMPATIBLE_TYPES" to "$left $operator 1",
                "TYPE_CHECKER_INCOMPATIBLE_TYPES" to "1 $operator $left",
                "UNKNOWN_VARIABLE" to "$left $operator missing",
            )) {
                val source = "fun f(): Boolean { return $operands }"
                val errors = prepareSession(source).swap().getOrElse { error("Accepted $source") }
                assertTrue(errors.single().contains(code), "$source produced $errors")
            }
        }
        // A value cannot be a statement, so an outer Discard never comes from the source.
        for (operator in listOf("&&", "||")) {
            val source = "${functions}fun f() { a() $operator b() }"
            val failure = TypedASTBuilder(session(source)).buildWithVariables() as FrontendResult.Failure
            assertEquals(DiagnosticCode.SYNTAX_ERROR, failure.errors.single().category)
        }
    }
}
