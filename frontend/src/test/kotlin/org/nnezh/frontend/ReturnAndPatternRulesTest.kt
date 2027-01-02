package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.nnezh.frontend.DiagnosticCode.*
import org.nnezh.typedast.*

/** C14 before normalization, C04 and C05 for source patterns, and the syntax around them. */
class ReturnAndPatternRulesTest {
    private fun success(source: String): FrontendResult.Success {
        val session = prepareSession(source).getOrElse { error("$source gave $it") }
        return when (val result = TypedASTBuilder(session).buildWithVariables()) {
            is FrontendResult.Success -> result
            is FrontendResult.Failure -> error("$source gave ${result.errors.joinToString()}")
            is FrontendResult.InternalError -> error("$source gave ${result.message}")
        }
    }

    private fun program(source: String) = success(source).program

    /** [part] is a piece of the message that tells this cause from others with the same code. */
    private fun rejected(code: DiagnosticCode, source: String, part: String = "") {
        val errors = checkNotNull(prepareSession(source).leftOrNull()) { "Accepted $source" }
        val error = errors.single()
        assertEquals(code.name, Regex("^Semantic error (\\w+)").find(error)?.groupValues?.get(1), "$source gave $error")
        assertTrue(part in error, "$source gave $error")
    }

    private fun TypedProgram.steps() = (function("f").body as BlockExpression).also { assertEquals(NeverType, it.type) }.expressions

    private fun TypedProgram.matches() = function("f").body.subtree().filterIsInstance<MatchExpression>().toList()

    // Returns

    private val sum = "type T = A | B(n: Int) fun make(): T { return A() } fun g(): Int { return 1 } "

    private fun result(body: String) = "${sum}fun f(c: Boolean, n: Int, s: String, t: T): Int { $body }"

    @ParameterizedTest
    @ValueSource(strings = [
        "return 1",
        "if (c) { return 1 } else { return 2 }",
        "if (c) { if (n == 1) { return 1 } else { return 2 } } else { g() return 3 }",
    ])
    fun writtenReturnsProveTheResult(body: String) {
        val steps = program(result(body)).steps()
        // Nothing is added after the proof, so the last step is the one that returns.
        assertEquals(NeverType, steps.last().type)
        assertEquals(1, steps.size)
    }

    private val returningMatches = listOf(
        "when (t) { A -> { return 1 } B(x) -> { return x } }",
        "when (t) { make() -> { return 1 } A -> { return 2 } B -> { return 3 } }",
        "when (n) { 1 -> { return 1 } else -> { return 2 } }",
        "when (s) { \"x\" -> { return 1 } else -> { return 2 } }",
        "when (c) { true -> { return 1 } false -> { return 2 } }",
    )

    @Test
    fun otherFormsNeedAReturnAfterThem() {
        for (body in listOf(
            "", "g()", "val x: Int = 1",
            "if (true) { return 1 }",
            "if (c) { return 1 } else { }",
            "if (c) { } else { return 1 }",
            "if (c) { return 1 } else { if (c) { return 2 } }",
            "if (c) { return 1 } else { when (n) { else -> { return 2 } } }",
            "while (c) { return 1 }",
            "while (true) { return 1 }",
            "while (true) { }",
            "for (i in 0 to 2) { return 1 }",
            "for (i in 0 to 2) { if (c) { return 1 } else { return 2 } }",
            "when (n) { else -> { return 1 } }",
        ) + returningMatches) {
            rejected(EXPLICIT_RETURN_IS_EXPECTED, result(body), "function 'f'")
            val last = program(result("$body return 7")).steps().last() as ReturnExpression
            assertEquals(7, (last.value as IntLiteral).value, body)
        }
    }

    /** The model computes the type of the finished tree. It must not replace the proof by F, and F must not limit it. */
    @Test
    fun exhaustiveMatchReturnsInTheModelOnly() {
        fun TypedProgram.withoutLastReturn(): TypedProgram {
            val body = function("f").body as BlockExpression
            return object : ProgramCopy(this) {
                override fun expression(old: TypedExpression): TypedExpression =
                    if (old === body) BlockExpression(body.expressions.dropLast(1).map(::expression), old.origin)
                    else super.expression(old)
            }.build()
        }
        for (body in returningMatches) {
            rejected(EXPLICIT_RETURN_IS_EXPECTED, result(body))
            val accepted = program(result("$body return 0"))
            assertEquals(NeverType, (accepted.steps().first() as MatchExpression).type, body)
            val match = accepted.withoutLastReturn().steps().single() as MatchExpression
            assertEquals(NeverType, match.type, body)
        }
        for (body in listOf(
            "if (true) { return 1 }",
            "when (n) { 1 -> { return 1 } else -> { } }",
            "while (true) { return 1 }",
        )) {
            val accepted = program(result("$body return 0"))
            val error = assertThrows(IllegalArgumentException::class.java, { accepted.withoutLastReturn() }, body)
            assertEquals("Function f can fall through", error.message)
        }
    }

    private val blocks = listOf(
        "%s", "if (c) { %s }", "if (c) { } else { %s }", "while (c) { %s }", "for (i in 0 to 2) { %s }",
        "when (n) { 1 -> { %s } else -> { } }", "when (t) { A -> { } B(x) -> { %s } }",
    )

    @Test
    fun sourceAfterAReturnIsRejectedInEveryBlock() {
        for (block in blocks) for (exit in listOf("return 1", "if (c) { return 1 } else { return 2 }")) {
            fun source(tail: String) = result(block.format("$exit $tail") + if (block == "%s") "" else " return 0")
            rejected(BLOCK_CONTAINS_MORE_THAN_ONE_RETURN, source("return 3"))
            rejected(BLOCK_CONTAINS_MORE_THAN_ONE_RETURN, source("if (c) { return 3 }"))
            rejected(BLOCK_CONTAINS_CODE_AFTER_RETURN, source("g()"))
            rejected(BLOCK_CONTAINS_CODE_AFTER_RETURN, source("val y: Int = 1"))
            // A return inside a `when` branch does not count as another return.
            rejected(BLOCK_CONTAINS_CODE_AFTER_RETURN, source("when (n) { else -> { return 3 } }"))
            rejected(BLOCK_CONTAINS_CODE_AFTER_RETURN, source("if (c) { when (n) { else -> { return 3 } } }"))
            program(source(""))
        }
    }

    /** The parser adds a return to every function and a step to every `for`. Neither is code of the user. */
    @Test
    fun generatedStatementsAreNotCodeAfterAReturn() {
        for ((type, value) in listOf("Unit" to "", "Unit" to "Unit", "Int" to "1")) {
            val exit = "return $value"
            for (body in listOf(exit, "if (c) { $exit } else { $exit }")) {
                val steps = program("fun f(c: Boolean): $type { $body }").steps()
                assertEquals(1, steps.size, body)
                val returns = steps.single().subtree().filterIsInstance<ReturnExpression>()
                assertTrue(returns.all { it.origin is NodeOrigin.Source }, body)
            }
            for (inner in listOf(exit, "if (c) { $exit } else { $exit }")) {
                val loop = "for (i in 0 to 2) { $inner }"
                val body = program("fun f(c: Boolean): $type { $loop $exit }").function("f").body
                val assignments = body.subtree().filterIsInstance<AssignmentExpression>().toList()
                assertEquals(listOf("i"), assignments.map { (it.target as VariableTarget).symbol.name }, loop)
            }
        }
        // The same assignment written by the user is rejected.
        rejected(BLOCK_CONTAINS_CODE_AFTER_RETURN, "fun f() { var i: Int = 0 while (true) { if (true) { return } else { return } i = i + 1 } }")
    }

    // Patterns

    private val maybe = "type M = Nothing | Just(value: Int) type T = P(a: Int, b: Int) | Q type O = Some(m: M) | No " +
        "fun id(x: Int): Int { return x } fun make(): M { return Nothing() } "

    private fun function(body: String, parameters: String = "m: M, t: T, o: O") = "${maybe}fun f($parameters) { $body }"

    private fun TypedProgram.bindings() =
        matches().flatMap { it.branches }.flatMap { (it.pattern as? VariantPattern)?.bindings.orEmpty() }.map { it.variable }

    @Test
    fun underscoreIsAnOrdinaryBinding() {
        val program = program(function("when (m) { Just(_) -> { id(_) } Nothing -> { } } when (t) { P(a, _) -> { id(_) } Q -> { } }"))
        val (first, a, second) = program.bindings()
        assertEquals(listOf("_", "a", "_"), listOf(first, a, second).map { it.name })
        assertTrue(listOf(first, a, second).all { it.kind == VariableKind.PATTERN_BINDING })
        assertNotEquals(first.id, second.id)
        val reads = program.function("f").calls().map { (it.arguments.single() as VariableReference).symbol }
        assertSame(first, reads[0])
        assertSame(second, reads[1])

        rejected(VARIABLE_REDECLARATION, function("when (t) { P(_, _) -> { } Q -> { } }"), "'_'")
        rejected(VARIABLE_REDECLARATION, function("when (m) { Just(_) -> { } Nothing -> { } }", "m: M, _: Int"), "'_'")
        // It is neither a wildcard variant nor an else.
        rejected(TYPE_CHECKER_INCOMPATIBLE_TYPES, function("when (m) { Just(_) -> { } _ -> { } }"), "unknown sum variant '_'")
        rejected(TYPE_CHECKER_INCOMPATIBLE_TYPES, function("when (m) { Just(_) -> { } }"), "must cover variants")
        rejected(UNKNOWN_VARIABLE, "fun f(n: Int) { when (n) { _ -> { } } }", "'_'")
    }

    @ParameterizedTest
    @ValueSource(strings = ["x", "_"])
    fun bindingCannotHideAnyVisibleVariable(name: String) {
        val match = "when (m) { Just($name) -> { } Nothing -> { } }"
        for (source in listOf(
            "val $name: Int = 1 " + function(match),
            function(match, "m: M, $name: Int"),
            function("val $name: Int = 1 $match"),
            function("var $name: String = \"\" if (true) { $match }"),
            function("for ($name in 0 to 2) { $match }"),
            function("when (t) { P($name, b) -> { $match } Q -> { } }"),
        )) rejected(VARIABLE_REDECLARATION, source, "'$name'")

        // None of these variables is visible at the pattern.
        for (source in listOf(
            function("$match val $name: Int = 1"),
            function("if (true) { val $name: Int = 1 } $match"),
            function("$match $match"),
            function("when (t) { P($name, b) -> { } Q -> { $match } }"),
        )) {
            val result = success(source)
            assertTrue(result.warnings.isEmpty(), source)
            val symbols = result.program.bindings()
            assertEquals(symbols.size, symbols.map { it.id }.toSet().size, source)
        }
    }

    @Test
    fun declarationMayHideABindingInItsBody() {
        val result = success(function("when (m) { Just(x) -> { id(x) val x: Int = 2 id(x) } Nothing -> { } }"))
        assertEquals(listOf(VARIABLE_OVERSHADOW), result.warnings.map { it.category })
        val reads = result.program.function("f").calls().map { (it.arguments.single() as VariableReference).symbol }
        assertEquals(listOf(VariableKind.PATTERN_BINDING, VariableKind.LOCAL), reads.map { it.kind })
        // Functions live in another namespace, so their names stay free for bindings.
        val named = program(function("when (m) { Just(id) -> { id(id) } Nothing -> { } }"))
        val call = named.function("f").calls().single()
        assertTarget(named.function("id").symbol, call)
        assertSame(named.bindings().single(), (call.arguments.single() as VariableReference).symbol)
    }

    @ParameterizedTest
    @CsvSource(
        "Just,Just", "Just,Just(x)", "Just(x),Just", "Just(x),Just(y)", "Nothing,Nothing()", "Nothing(),Nothing",
    )
    fun variantCannotBeRepeated(first: String, second: String) {
        val other = if (first.startsWith("Just")) "Nothing" else "Just"
        for (rest in listOf("$other -> { }", "else -> { }", "$other -> { } else -> { }")) {
            rejected(TYPE_CHECKER_INCOMPATIBLE_TYPES, function("when (m) { $first -> { } $second -> { } $rest }"))
            rejected(TYPE_CHECKER_INCOMPATIBLE_TYPES, function("when (m) { $first -> { } make() -> { } $second -> { } $rest }"))
            program(function("when (m) { $first -> { when (m) { $second -> { } else -> { } } } $rest }"))
        }
    }

    @Test
    fun valuesMixWithVariantsButProveNothing() {
        val program = program(function(
            "when (m) { make() -> { } Just(x) -> { id(x) } make() -> { } Nothing -> { } make() -> { } }",
        ))
        val match = program.matches().single()
        assertEquals(
            listOf("make", "Just", "make", "Nothing", "make"),
            match.branches.map {
                when (val pattern = it.pattern) {
                    is ValuePattern -> (pattern.value as CallExpression).target.name
                    is VariantPattern -> pattern.variant.name
                    is ElsePattern -> "else"
                }
            },
        )
        val calls = match.branches.mapNotNull { (it.pattern as? ValuePattern)?.value as? CallExpression }
        for (call in calls) assertTarget(program.function("make").symbol, call)
        assertEquals(3, program.function("f").calls().count { it.target.name == "make" })

        val withElse = program(function("when (m) { make() -> { } Just -> { } else -> { } }")).matches().single()
        assertEquals(3, withElse.branches.size)
        for (branches in listOf(
            "make() -> { }", "make() -> { } Just -> { }", "Nothing -> { } make() -> { } make() -> { }",
        )) rejected(TYPE_CHECKER_INCOMPATIBLE_TYPES, function("when (m) { $branches }"), "must cover variants Just, Nothing")
    }

    @Test
    fun valuePatternsHaveTheSubjectType() {
        for (pattern in listOf("1", "true", "id(1)", "\"Nothing\"")) {
            rejected(TYPE_CHECKER_INCOMPATIBLE_TYPES, function("when (m) { $pattern -> { } else -> { } }"), "match when branch")
        }
        // Over a sum a single name is always a variant, even if a suitable variable exists.
        for (pattern in listOf("other", "(other)", "Q")) {
            rejected(
                TYPE_CHECKER_INCOMPATIBLE_TYPES,
                function("when (m) { $pattern -> { } else -> { } }", "m: M, other: M"), "unknown sum variant",
            )
        }
        val product = program("type R(x: Int) fun f(r: R, other: R) { when (r) { other -> { } R(1) -> { } other -> { } else -> { } } }")
        val patterns = product.matches().single().branches.mapNotNull { (it.pattern as? ValuePattern)?.value }
        val other = product.function("f").parameter("other")
        assertSame(other, (patterns[0] as VariableReference).symbol)
        assertInstanceOf(ProductConstruction::class.java, patterns[1])
        assertSame(other, (patterns[2] as VariableReference).symbol)
    }

    // Limits of the syntax

    @Test
    fun payloadPatternsAreOnlyNames() {
        for (pattern in listOf("Some(Just(x))", "Some(make())", "Some(1)", "Some((-1))")) {
            rejected(TYPE_CHECKER_INCOMPATIBLE_TYPES, function("when (o) { $pattern -> { } No -> { } }"), "must be a variable name")
        }
        // A variant name inside the payload is a new binding and not a nested pattern.
        val program = program(function("when (o) { Some(Nothing) -> { } No -> { } }"))
        assertEquals(listOf("Nothing" to VariableKind.PATTERN_BINDING), program.bindings().map { it.name to it.kind })
        // Nested sums need a nested when.
        program(function("when (o) { Some(m2) -> { when (m2) { Just(x) -> { id(x) } Nothing -> { } } } No -> { } }"))
    }

    @ParameterizedTest
    @ValueSource(strings = [
        "when (n) { }",
        "when (n) { else -> { } 1 -> { } }",
        "when (n) { 1 -> { } else -> { } else -> { } }",
        "when (n) { 1 -> f(n) else -> { } }",
        "when (n) { 1, 2 -> { } else -> { } }",
        "when { else -> { } }",
        "if (true) { } else if (false) { }",
        "{ return }",
    ])
    fun unsupportedFormsFailInTheParser(statement: String) {
        val error = assertThrows(IllegalStateException::class.java) { parseProgram("fun f(n: Int) { $statement }") }
        assertTrue(error.message.orEmpty().startsWith("parser:"), "$statement $error")
    }

    @Test
    fun whenHasNoValueInTheSource() {
        val match = "when (n) { 1 -> { } else -> { } }"
        for (body in listOf("val u: Unit = $match", "return $match", "use($match)", "when ($match) { else -> { } }")) {
            val source = "fun use(u: Unit) { } fun f(n: Int) { $body }"
            val failure = TypedASTBuilder(session(source)).buildWithVariables() as FrontendResult.Failure
            val error = failure.errors.single()
            assertEquals(SYNTAX_ERROR, error.category, body)
            val span = (error.origin as NodeOrigin.Source).span
            assertEquals(match, source.substring(span.start.offset, span.end.offset), body)
        }
        rejected(TYPE_CHECKER_INCOMPATIBLE_TYPES, "fun f(n: Int) { val x: Int = $match }")
        program("fun f(n: Int) { $match }")
    }
}
