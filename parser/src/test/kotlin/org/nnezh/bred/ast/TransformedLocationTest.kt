package org.nnezh.bred.ast

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.nnezh.bred.codegenerator.TemplateInstantiator
import org.nnezh.bred.context.ProgramContextCollector
import org.nnezh.bred.context.ProgramTypeResolver
import org.nnezh.lexer.SourceRange
import java.util.Collections
import java.util.IdentityHashMap

/** Places must survive cloning, type resolution, specialization and the second resolution. */
class TransformedLocationTest {
    @Test
    fun specializationsPointToTheTemplateAndCallsToTheirOwnPlaces() {
        val text = "fun id<T>(x: T): T { return x } fun f(): Int { val d: Double = id(2.0) return id(1) + id(3) }"
        val source = LocatedSource(text)
        val root = source.root.prepared()
        val f = root.functions.single { it.name == "f" }
        val ids = root.functions - f

        assertEquals(setOf("Int", "Double"), ids.map { it.result.name }.toSet())
        for (id in ids) {
            source.assertNamed(0, "fun id<T>(x: T): T { return x }", 4, "id", id)
            source.assertNamed(10, "x: T", 10, "x", id.arguments.single())
            val returned = id.body.statements.single() as ReturnFunctionStatementAstNode
            assertTrue(returned.explicit)
            source.assertNode(21, "return x", returned)
            source.assertNode(28, "x", returned.expression!!)
        }

        val calls = f.nodes().filterIsInstance<FunctionCallExpressionASTNode>()
        val places = listOf("id(2.0)", "id(1)", "id(3)").map { text.indexOf(it) to it }
        assertEquals(places.size, calls.size)
        places.zip(calls).forEach { (place, call) -> source.assertNamed(place.first, place.second, place.first, "id", call) }
        assertEquals(calls[1].name, calls[2].name)
    }

    @Test
    fun equalNamesOfTwoFilesKeepTheirFiles() {
        val body = "type Box<T>(value: T)\r\nfun same<T>(x: T): T { return x }\r\n"
        val library = LocatedSource("// Библиотека 😀\r\n${body}fun first(b: Box<Int>): Int { return same(b.value) }", "library.bred")
        val user = LocatedSource("type Pair(value: Int)\nfun second(p: Pair): String { return same(\"😀\") }", "user.bred")
        val root = merge(library.root, user.root).prepared()

        assertEquals("library.bred", root.functions.single { it.name == "first" }.location!!.file)
        val second = root.functions.single { it.name == "second" }
        assertEquals("user.bred", second.location!!.file)
        // The template lives in the library even when only the user calls it.
        val copies = root.functions.filter { it.name.startsWith("same") }
        assertEquals(2, copies.size)
        val declared = library.text.indexOf("fun same")
        for (copy in copies) {
            assertEquals("library.bred", copy.location!!.file)
            library.assertNode(declared, "fun same<T>(x: T): T { return x }", copy)
            assertEquals(setOf("library.bred"), copy.nodes().mapNotNull { it.location?.file }.toSet())
        }
        val call = second.nodes().filterIsInstance<FunctionCallExpressionASTNode>().single()
        assertEquals("user.bred", call.location!!.file)
        user.assertNode(user.text.indexOf("same("), "same(\"😀\")", call)

        val (box, pair) = listOf("Box", "Pair").map { name -> root.types.single { it.name.startsWith(name) } }
        assertEquals(listOf("library.bred", "user.bred"), listOf(box, pair).map { it.location!!.fields.getValue("value").file })
        library.assertAt(library.text.indexOf("value: T"), "value: T", box.location!!.fields.getValue("value").range)
        user.assertAt(10, "value: Int", pair.location!!.fields.getValue("value").range)
    }

    @Test
    fun equalNamesAtEqualPositionsStayApartThroughEveryPass() {
        // Parameter x and local y have the same names and the same ranges in both files.
        val one = LocatedSource("fun a(x: Int): Int { val y: Int = x return y }", "one.bred")
        val two = LocatedSource("fun b(x: Int): Int { val y: Int = x return y }", "two.bred")
        val functions = merge(one.root, two.root).prepared().functions
        assertEquals(listOf("a", "b"), functions.map { it.name })
        for ((source, function) in listOf(one, two).zip(functions)) {
            source.assertNamed(6, "x: Int", 6, "x", function.arguments.single())
            source.assertNamed(21, "val y: Int = x", 25, "y", function.body.statements.first())
        }
        assertEquals(listOf("one.bred", "two.bred"), functions.map { it.onlyFile() })
    }

    @Test
    fun sameFunctionInTwoFilesDiffersOnlyByFile() {
        // Only the analyzer rejects the duplicate. The passes before it must still tell the declarations apart.
        val text = "fun f(): Int { return 1 }"
        val (one, two) = listOf("one.bred", "two.bred").map { LocatedSource(text, it).root }
        assertEquals(one, two)
        val functions = merge(one, two).prepared().functions
        assertEquals(listOf("f", "f"), functions.map { it.name })
        assertEquals(listOf("one.bred", "two.bred"), functions.map { it.onlyFile() })
        assertEquals(functions[0].location!!.range, functions[1].location!!.range)
    }

    @Test
    fun instanceMethodsAndRewrittenCallsKeepTheirPlaces() {
        val method = "fun show(a: Int): Int { return a }"
        val text = """
            type Box<T>(value: T)
            type Maybe<T> = Just<T>(value: T) | Nope<T>
            typeclass Show<A> { fun show(a: A): Int }
            instance Show<Int> { $method }
            fun f(): Int {
                val b: Box<Int> = Box<Int>(1)
                val m: Maybe<Int> = Just<Int>(2)
                return show(3)
            }
        """.trimIndent()
        val source = LocatedSource(text)
        val root = source.root.prepared()
        val f = root.functions.single { it.name == "f" }

        val instanceMethod = (root.functions - f).single()
        source.assertNamed(text.indexOf(method), method, text.indexOf(method) + 4, "show", instanceMethod)

        val calls = f.nodes().filterIsInstance<FunctionCallExpressionASTNode>()
        val places = listOf("Box<Int>(1)" to "Box", "Just<Int>(2)" to "Just", "show(3)" to "show")
        assertEquals(places.size, calls.size)
        places.zip(calls).forEach { (place, call) ->
            val (covered, name) = place
            source.assertNamed(text.indexOf(covered), covered, text.indexOf(covered), name, call)
        }
        assertEquals(instanceMethod.name, calls.last().name)
    }

    @Test
    fun everyPassKeepsEveryPlace() {
        val source = LocatedSource(everything, "all.bred")
        val r0 = source.root
        val expected = r0.places()
        // Without a place are only the nodes listed here, and all others know their file.
        val placeless = r0.nodes().filter { it.location == null }
        assertEquals(
            setOf(ProgramRoot::class, CallFunctionStatementAstNode::class, ReturnFunctionStatementAstNode::class),
            placeless.map { it::class }.toSet(),
        )
        assertTrue(placeless.filterIsInstance<ReturnFunctionStatementAstNode>().none { it.explicit })
        assertEquals(setOf("all.bred"), r0.nodes().mapNotNull { it.location?.file }.toSet())
        assertTrue(r0.nodes().filterIsInstance<LocatedASTNode>().all { it.location == null || it.location?.file != null })

        assertEquals(expected, cloneSubtree(r0).places())
        val r1 = r0.resolved()
        assertEquals(expected, r1.places())
        val r2 = r1.instantiated()
        assertEquals(expected, r2.places())
        assertEquals(expected, r2.resolved().places())
    }

    @Test
    fun typeclassesAndInstancesKeepTheirPlacesUntilSpecialization() {
        val root = LocatedSource(
            "typeclass C<T> { fun m(x: T): Int fun n(x: T) } instance C<Int> { fun m(x: Int): Int { return x } fun n(x: Int) { } }",
            "all.bred",
        ).root
        val placed = root.nodes().filter { it is TypeClassMethodDeclAstNode || it is InstanceDeclAstNode }
        assertEquals(3, placed.size)
        assertEquals(setOf("all.bred"), placed.map { it.location?.file }.toSet())
        assertEquals(root.places(), cloneSubtree(root).places())
        assertEquals(root.places(), root.resolved().places())
    }

    @Test
    fun operatorTokensSurviveInFunctionsAndInstanceMethods() {
        val text = """
            typeclass Same<A> { fun same(a: A, b: A): Boolean }
            instance Same<Boolean> { fun same(a: Boolean, b: Boolean): Boolean { return a && !b } }
            fun both(a: Boolean, b: Boolean): Boolean { return a || !b }
            fun sum<T>(t: T): Int { return 1 + 2 }
            fun f(): Int { return sum(1) }
        """.trimIndent()
        val source = LocatedSource(text)
        val root = source.root.prepared()
        val binary = root.functions.flatMap { it.nodes() }.filterIsInstance<BinaryExpressionASTNode>().associateBy { it.operator.kind }
        assertEquals(setOf(BinaryOperator.And, BinaryOperator.Or, BinaryOperator.Plus), binary.keys)
        for ((kind, node) in binary) source.assertAt(text.indexOf(kind.lexeme), kind.lexeme, node.operator.range)
        for (kind in listOf(BinaryOperator.And, BinaryOperator.Or)) {
            val not = binary.getValue(kind).right as UnaryExpressionASTNode
            source.assertAt(text.indexOf("!b", text.indexOf(kind.lexeme)), "!", not.operator.range)
        }
    }

    @Test
    fun forAndReturnKeepTheirOrigin() {
        val whole = "for (i in (1) to (n)) { g(i) }"
        val text = "fun g(x: Int) { } fun f<T>(n: Int, t: T) { $whole } fun h() { f(1, 2) f(1, 2.0) }"
        val source = LocatedSource(text)
        val root = source.root.prepared()
        val copies = root.functions.filter { it.name.startsWith("f") }
        assertEquals(2, copies.size)
        val start = text.indexOf(whole)
        for (f in copies) {
            val (loop, end) = f.body.statements
            source.assertForPlaces(
                loop as ForStatementAstNode, start, whole, start + 5, "i", "i in (1)", start + 10, "(1) to (n)", start + 18, "n",
            )
            end as ReturnFunctionStatementAstNode
            assertFalse(end.explicit)
            assertEquals(null, end.location)
        }
    }

    @Test
    fun specializationsShareNoNodes() {
        val root = LocatedSource(
            """
            type P(x: Int)
            fun read<T>(p: P, t: T): Int {
                for (i in 0 to 3) { println("a") }
                val d: Double = 2.5
                val l: Long = 7L
                val b: Boolean = true
                return p.x
            }
            fun f(p: P): Int { return read(p, 1) + read(p, 2.0) + read(p, 3) }
            """.trimIndent(),
        ).root.prepared()
        val seen = Collections.newSetFromMap(IdentityHashMap<ASTNode, Boolean>())
        root.nodes().forEach { assertTrue(seen.add(it), "shared node $it") }

        val reads = root.functions.filter { it.name != "f" }
        assertEquals(2, reads.size)
        val (first, second) = reads.map { (it.body.statements.last() as ReturnFunctionStatementAstNode).expression!! }
        assertEquals(first, second)
        assertNotSame(first, second)
        assertNotNull(first.location)
        assertEquals(first.location, second.location)
    }

    private val everything = """
        type P(x: Int, tail: String)
        type S = Some(value: Int) | Nope
        val limit: Int = 3
        val table: Int[2] = [1, -2]
        fun g(n: Int): Int { return n }
        fun all(p: P, s: S, xs: Int[]): Int {
            var a: Int = g(limit) + xs[0] * 2
            val l: Long = 5L
            val d: Double = 1.5
            val t: String = "s"
            val local: Int[2] = [1, 2]
            val empty: Int[2]
            a = p.x
            local[1] = a
            g(a)
            for (i in 0 to (a)) { a = a + i }
            while (!(a < 1) && true) { a = a - 1 }
            when (s) { Some(v) -> { g(v) } else -> { return 0 } }
            if (a == 1) { return a } else { return -a }
        }
        fun unit() { return Unit }
        fun implicit() { g(1) }
    """.trimIndent()

    private fun merge(first: ProgramRoot, second: ProgramRoot) = ProgramRoot(
        functions = (first.functions + second.functions).toMutableList(),
        globalVariables = first.globalVariables + second.globalVariables,
        types = first.types + second.types,
    )

    private fun ProgramRoot.resolved(): ProgramRoot =
        ProgramTypeResolver(ProgramContextCollector().collect(this)).resolve(this).getOrElse { error("resolve: $it") }

    private fun ProgramRoot.instantiated(): ProgramRoot =
        TemplateInstantiator(ProgramContextCollector().collect(this)).instantiate(this).getOrElse { error("instantiate: $it") }

    private fun ProgramRoot.prepared(): ProgramRoot = resolved().instantiated().resolved()

    private fun ASTNode.onlyFile(): String? = nodes().filterIsInstance<LocatedASTNode>().map { it.location?.file }.distinct().single()

    private fun ASTNode.places(): List<Triple<String, NodeLocation?, SourceRange?>> = nodes().map { node ->
        val operator = when (node) {
            is BinaryExpressionASTNode -> node.operator.range
            is UnaryExpressionASTNode -> node.operator.range
            else -> null
        }
        Triple(node::class.simpleName!!, node.location, operator)
    }

    /** All nodes in source order, found through the constructor properties instead of the production traversal. */
    private fun ASTNode.nodes(): List<ASTNode> = listOf(this) + this::class.java.declaredFields
        .filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }
        .onEach { it.isAccessible = true }
        .flatMap { field ->
            when (val value = field.get(this)) {
                is ASTNode -> listOf(value)
                is List<*> -> value.filterIsInstance<ASTNode>()
                else -> emptyList()
            }
        }
        .flatMap { it.nodes() }
}
