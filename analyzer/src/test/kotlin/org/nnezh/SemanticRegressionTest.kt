package org.nnezh

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.nnezh.bred.ast.FunctionCallExpressionASTNode
import org.nnezh.bred.ast.VariableExpressionASTNode
import org.nnezh.bred.common.CallTargetKind
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class SemanticRegressionTest {
    @ParameterizedTest
    @ValueSource(strings = [
        "fun f() { val a: Int[0] = [] val n: Int = a[0] }",
        "fun f(i: Int) { val a: Int[0] a[i] = 3 }",
        "val a: Int[0] = [] fun f() { val b: Array<Int> = a val c: Array<Int> = b c[0] = 37 }",
        "val a: Int[0] fun f(): Int { return a[0] }",
    ])
    fun `known empty arrays have no readable or writable index`(source: String) {
        assertSemanticError(source, SemanticErrorType.EMPTY_ARRAY_ACCESS)
    }

    @ParameterizedTest
    @ValueSource(strings = [
        "fun f(xs: Array<Array<Int>>) { val local: Int[1] xs[0] = local }",
        "fun f(xs: Array<Array<Int>>) { val view: Array<Array<Int>> = xs val local: Int[1] view[0] = local }",
        "fun put(xs: Array<Array<Int>>, src: Int[]) { xs[0] = src }",
    ])
    fun `array references cannot escape through a nested array slot`(source: String) {
        assertSemanticError(source, SemanticErrorType.UNSAFE_ARRAY_STORE)
    }

    @Test
    fun `empty initializer does not permanently mark a rebindable array empty`() {
        assertNoSemanticDiagnostics("""
            fun f() {
                val empty: Int[0] = []
                val one: Int[1] = [1]
                var ref: Array<Int> = empty
                ref = one
                ref[0] = 42
            }
        """.trimIndent())
    }

    @ParameterizedTest
    @ValueSource(strings = [
        "fun f(): Array<Int> { val a: Int[0] = [] return a }",
        "fun f(): Array<Int> { val a: Int[1] val b: Array<Int> = a val c: Array<Int> = b return c }",
        "fun f(a: Int[]): Array<Int> { if (true) { val a: Int[1] return a } return a }",
        "fun f(a: Int[]): Array<Int> { var b: Array<Int> = a val local: Int[1] b = local return b }",
        "fun pass(a: Int[]): Array<Int> { return a } fun f(): Array<Int> { val x: Int[1] return pass(pass(x)) }",
        "fun pick(a: Int[], b: Int[]): Array<Int> { return b } fun f(xs: Int[]): Array<Int> { val x: Int[1] return pick(xs, x) }",
    ])
    fun `return refuses an array that may refer to local storage`(source: String) {
        assertSemanticError(source, SemanticErrorType.UNSAFE_ARRAY_RETURN)
    }

    @Test
    fun `return through specialized identity cannot hide local array storage`() {
        val source = "fun identity<T>(a: T): T { return a } fun f(): Array<Int> { val x: Int[1] return identity(x) }"
        analyzeAfterTemplateInstantiation(source).fold(
            ifLeft = { errors ->
                val error = assertInstanceOf(SemanticError.TypeSemanticError::class.java, errors.single())
                assertEquals(SemanticErrorType.UNSAFE_ARRAY_RETURN, error.errorType)
            },
            ifRight = { error("Expected unsafe return after specialization") },
        )
    }

    @Test
    fun `array views from parameters and globals can leave the function`() {
        assertNoSemanticDiagnostics("""
            val shared: Int[2] = [1,2]
            fun pass(xs: Int[]): Array<Int> { return xs }
            fun choose(xs: Array<Int>, flag: Boolean): Array<Int> {
                val a: Array<Int> = pass(xs)
                if (flag) { return pass(a) }
                return shared
            }
        """.trimIndent())
    }

    @Test
    fun `array lifetime does not mask an incorrect return type`() {
        assertSemanticError("fun f(): Array<Long> { val a: Int[1] return a }",
            SemanticErrorType.METHOD_HAS_WRONG_RETURN)
    }

    @Test
    fun `analysis records function selection separately from bare variant selection`() {
        val result = analyzeAfterTemplateInstantiation("type Flag = Off | On fun Off(): Flag { return On } fun f() { Off() }")
            .fold(ifLeft = { error(it.toString()) }, ifRight = { it })
        val targets = result.resolvedCalls.values.associateBy { it.signature.name }
        assertEquals(CallTargetKind.FUNCTION, targets.getValue("Off").kind)
        assertEquals(CallTargetKind.SUM_CONSTRUCTOR, targets.getValue("On").kind)
        assertEquals("Flag", targets.getValue("Off").signature.resultType.name)
    }

    @Test
    fun `analysis records the variant and bindings selected by each pattern`() {
        val result = analyzeAfterTemplateInstantiation("""
            type A = Foo(x: Int) | Other
            type B = First | Foo(y: String, z: Int)
            fun Foo(x: Int): Int { return x }
            fun make(): B { return First }
            fun f(a: A, b: B) {
                when (a) { Foo -> { } Other -> { } }
                when (b) { make() -> { } Foo(s, n) -> { Foo(n) } First -> { } }
            }
        """.trimIndent()).fold(ifLeft = { error(it.toString()) }, ifRight = { it })
        val patterns = result.resolvedVariants.entries.associate { (pattern, variant) ->
            (variant.ownerTypeName to variant.name) to pattern
        }
        assertEquals(mapOf(("A" to "Foo") to 0, ("A" to "Other") to 1, ("B" to "Foo") to 1, ("B" to "First") to 0),
            result.resolvedVariants.values.associate { (it.ownerTypeName to it.name) to it.tag })
        assertInstanceOf(VariableExpressionASTNode::class.java, patterns.getValue("A" to "Foo"))
        assertTrue(result.resolvedVariants.keys.none { it in result.resolvedCalls })
        val (_, number) = (patterns.getValue("B" to "Foo") as FunctionCallExpressionASTNode).arguments
        // The only read of n is the argument of the ordinary call Foo(n).
        val call = result.resolvedCalls.keys.single { it is FunctionCallExpressionASTNode && it.name == "Foo" }
        val read = (call as FunctionCallExpressionASTNode).arguments.single()
        assertNotSame(number, read)
        assertEquals(result.resolvedSymbols.getValue(number), result.resolvedSymbols[read])
    }

    @Test
    fun `variant written as a call needs every payload binding`() {
        for (pattern in listOf("Just()", "Just(a, b)")) {
            assertSingleSemanticError("type M = Nothing | Just(v: Int) fun f(m: M) { when (m) { $pattern -> { } else -> { } } }",
                SemanticErrorType.TYPE_CHECKER_INCOMPATIBLE_TYPES, FunctionCallExpressionASTNode::class.java)
        }
        assertNoSemanticDiagnostics("type M = Nothing | Just(v: Int) fun f(m: M) { when (m) { Just -> { } Nothing() -> { } } }")
    }

    @Test
    fun `nested returning branches in for do not make its synthetic step an error`() {
        assertNoSemanticDiagnostics("fun f() { for (i in 0 to 2) { if (true) { return println(\"a\") } else { return println(\"b\") } } }")
    }

    @Test
    fun `source assignment after returning for body branches is still an error`() {
        assertSemanticError("fun f() { var n: Int = 0 for (i in 0 to 2) { if (true) { return println(\"a\") } else { return println(\"b\") } n = 1 } }",
            SemanticErrorType.BLOCK_CONTAINS_CODE_AFTER_RETURN)
    }

    @ParameterizedTest
    @ValueSource(strings = [
        "fun f(): Int { return [] }",
        "fun f() { val x: Boolean = [] == [] }",
        "fun f() { val x: Int = [1] }",
        "fun f() { val x: Int[1] = [[]] }",
        "fun f() { println([]) }",
    ])
    fun `array initializer outside a typed array declaration is a diagnostic`(source: String) {
        assertSemanticError(source, SemanticErrorType.TYPE_CHECKER_INCOMPATIBLE_TYPES)
    }

    @Test
    fun `global field initializer cannot refer to its own declaration`() {
        assertSemanticError("type P(n: Int) val p: P = P(p.n) fun f() {}", SemanticErrorType.UNKNOWN_VARIABLE)
    }

    @Test
    fun `for checks unreachable statements in the user body`() {
        assertSemanticError("fun f() { for (i in 0 to 2) { return println(\"first\") println(\"dead\") } }",
            SemanticErrorType.BLOCK_CONTAINS_CODE_AFTER_RETURN)
    }

    @Test
    fun `for allows return before the synthetic increment`() {
        assertNoSemanticDiagnostics("fun f() { for (i in 0 to 2) { return println(\"first\") } }")
    }

    @Test
    fun `empty explicitly sized array remains valid`() {
        assertNoSemanticDiagnostics("fun f() { val x: Int[0] = [] }")
    }
}
