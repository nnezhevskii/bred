package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.nnezh.bred.ast.FunctionArgument
import org.nnezh.bred.ast.ReturnFunctionStatementAstNode
import org.nnezh.bred.common.ExternalFunctionSpecs.ExternalFunctionSpec
import org.nnezh.bred.common.TypeNames
import org.nnezh.bred.common.TypeRef
import org.nnezh.lexer.readSource
import org.nnezh.typedast.*
import java.nio.file.Path
import java.util.IdentityHashMap

/** Every external and concrete function has a signature before any body is built. */
class FunctionDeclarationTest {
    private val int = TypeRef(TypeNames.INT)
    private val unit = TypeRef(TypeNames.UNIT)
    private val string = TypeRef(TypeNames.STRING)

    @Test
    fun twoSpecializationsHaveTheirOwnSignaturesAndParameters() {
        val text = """
            fun id<T>(x: T): T { return x }
            fun main() {
                val a: Int = id<Int>(42)
                val b: Double = id<Double>(3.14)
                val c: Int = id<Int>(100)
            }
        """.trimIndent()
        val functions = declarations(text).functions
        val main = functions.single { it.symbol.name == "main" }
        assertEquals(emptyList<ValueType>() to UnitType, main.signature())

        val ids = functions - main
        assertEquals(setOf(listOf(IntType) to IntType, listOf(DoubleType) to DoubleType), ids.map { it.signature() }.toSet())
        assertEquals(2, ids.size)
        assertEquals(2, ids.map { it.symbol }.toSet().size)
        assertEquals(2, ids.map { it.parameters.single() }.toSet().size)
        for (id in ids) {
            val x = id.parameters.single()
            assertEquals("x", x.name)
            assertEquals(id.symbol.parameterTypes.single(), x.type)
            assertEquals(VariableKind.PARAMETER to false, x.kind to x.isReassignable)
            // Both point to the template, which itself is not declared.
            text.assertSource("fun id<T>(x: T): T { return x }", id.origin)
            text.assertSource("id", id.symbol.origin)
            text.assertSource("x", x.origin, text.indexOf("x: T"))
        }
    }

    @Test
    fun recursionAndForwardReferencesNeedNoOrder() {
        val text = """
            fun even(n: Int): Boolean { if (n == 0) { return true } return odd(n - 1) }
            fun odd(n: Int): Boolean { if (n == 0) { return false } return even(n - 1) }
            fun fact(n: Int): Int { if (n < 2) { return 1 } return n * fact(n - 1) }
            fun unused(p: Late, all: Late[], grid: Array<Array<Int>>): Late { return p }
            type Late(x: Int)
        """.trimIndent()
        val declared = declarations(text)
        assertEquals(listOf("even", "odd", "fact", "unused"), declared.functions.map { it.symbol.name })
        val (even, odd, fact, unused) = declared.functions
        for (function in listOf(even, odd)) assertEquals(listOf(IntType) to BooleanType, function.signature())
        assertEquals(listOf(IntType) to IntType, fact.signature())
        val late = ProductType(declared.types.single().symbol)
        assertEquals(listOf(late, ArrayType(late), ArrayType(ArrayType(IntType))) to late, unused.signature())
        assertSame(late.symbol, (unused.symbol.returnType as ProductType).symbol)

        // Equal names in different functions are different variables.
        val parameters = declared.functions.flatMap { it.parameters }
        assertEquals((1..6).map(::VariableId), parameters.map { it.id })
        text.assertSource("n", odd.parameters.single().origin, text.indexOf("n: Int", text.indexOf("fun odd")))
        text.assertSource("odd", odd.symbol.origin, text.indexOf("odd(n: Int)"))
    }

    @Test
    fun onlyRequestedSpecializationsExist() {
        val template = "fun id<T>(x: T): T { return x }"
        assertTrue(declarations(template).functions.isEmpty())
        // The body of an unused concrete function is still a request.
        assertEquals(2, declarations("$template\nfun unused(): Int { return id(1) }").functions.size)
    }

    @Test
    fun instanceMethodsBecomeFunctions() {
        val text = """
            type P(x: Int)
            typeclass Show<T> { fun show(value: T): String }
            instance Show<Int> { fun show(value: Int): String { return intToString(value) } }
            instance Show<P> { fun show(p: P): String { return "p" } }
        """.trimIndent()
        val declared = declarations(text)
        val p = ProductType(declared.types.single().symbol)
        assertEquals(listOf(listOf(IntType) to StringType, listOf(p) to StringType), declared.functions.map { it.signature() })
        assertEquals(listOf("value", "p"), declared.functions.map { it.parameters.single().name })
        val (first, second) = declared.functions
        text.assertSource("show", first.symbol.origin, text.indexOf("show(value: Int)"))
        text.assertSource("fun show(p: P): String { return \"p\" }", second.origin)
    }

    @Test
    fun externalsKeepTheProfileOrderNameTypesAndProvider() {
        val text = "fun println(n: Int): Unit {}"
        val externals = listOf(
            ExternalFunctionSpec("println", listOf(string), unit),
            ExternalFunctionSpec("sum", listOf(TypeRef(TypeNames.ARRAY, listOf(int)), int), int),
            ExternalFunctionSpec("sum", listOf(), int),
        )
        val declared = buildDeclarations(text, externals = externals, providers = listOf("io", "math", "math"))
            .getOrElse { error("${it.errors}") }
        assertEquals(
            listOf(
                Triple("println", listOf(StringType), UnitType),
                Triple("sum", listOf(ArrayType(IntType), IntType), IntType),
                Triple("sum", emptyList(), IntType),
            ),
            declared.externals.map { Triple(it.symbol.name, it.symbol.parameterTypes, it.symbol.returnType) },
        )
        assertEquals(listOf("io", "math", "math").map(NodeOrigin::External), declared.externals.map { it.origin })

        // The user function of the same name is another declaration, and only it has a parameter.
        val own = declared.functions.single()
        assertEquals("println", own.symbol.name)
        assertEquals(listOf(IntType) to UnitType, own.signature())
        text.assertSource("println", own.symbol.origin)
        val symbols = declared.externals.map { it.symbol } + own.symbol
        assertEquals(4, symbols.toSet().size)
        assertEquals(listOf(VariableId(1)), declared.functions.flatMap { it.parameters }.map { it.id })
    }

    @Test
    fun externalMayUseADeclaredType() {
        val externals = listOf(ExternalFunctionSpec("make", listOf(int), TypeRef("P")))
        val declared = buildDeclarations("type P(x: Int)", externals = externals).getOrElse { error("${it.errors}") }
        assertEquals(ProductType(declared.types.single().symbol), declared.externals.single().symbol.returnType)
        TypedProgram(declared.types, emptyList(), emptyList(), declared.externals)
    }

    @Test
    fun readsInABodyFindTheParameterOfTheirOwnFunction() {
        val session = session("fun id<T>(x: T): T { return x }\nfun f(x: Int): Double { id(x) return id(1.5) }")
        val builder = TypedASTBuilder(session)
        val functions = builder.buildDeclarations().getOrElse { error("$it") }.functions
        val nodes = session.root.functions
        assertEquals(nodes.map { it.name }, functions.map { it.symbol.name })
        val ids = nodes.zip(functions).filter { (node, _) -> node.name != "f" }
        assertEquals(2, ids.size)
        for ((node, function) in ids) {
            val read = (node.body.statements.single() as ReturnFunctionStatementAstNode).expression!!
            val parameter = builder.variable(read)
            assertSame(function.parameters.single(), parameter)
            // The signature, the parameter and a hand-made body form a valid definition.
            val body = ReturnExpression(VariableReference(parameter, parameter.origin), function.origin)
            TypedProgram(emptyList(), emptyList(), listOf(FunctionDefinition(function.symbol, function.parameters, body, function.origin)), emptyList())
        }
    }

    @Test
    fun missingFactOfAParameterIsACompilerDefect() {
        val session = session("fun f(x: Int): Int { return x }")
        val facts = IdentityHashMap(session.analysis.resolvedSymbols).apply { keys.removeIf { it is FunctionArgument } }
        val broken = FrontendSession(
            session.root, session.context, session.analysis.copy(resolvedSymbols = facts),
            session.externalProviders, session.explicitCalls,
        )
        assertThrows<IllegalStateException> { TypedASTBuilder(broken).buildDeclarations() }
    }

    @Test
    fun typeSystemExampleIsDeclaredCompletely() {
        val library = readSource(Path.of("stdlib.bred")).getOrElse { error(it.message) }
        val example = readSource(Path.of("examples/type_system_flex.bred")).getOrElse { error(it.message) }
        val declared = buildDeclarations(example, library).getOrElse { error("${it.errors}") }
        val r0 = parseProgram(example, library)
        val concrete = r0.functions.filter { it.genericParams.isEmpty() }.map { it.name }
        val names = declared.functions.map { it.symbol.name }
        assertEquals(concrete, names.take(concrete.size))
        val methods = r0.instances.flatMap { it.methods }.map { it.name }
        assertEquals(methods, names.drop(concrete.size).take(methods.size).map { it.substringBefore("_") })
        val templates = r0.functions.filter { it.genericParams.isNotEmpty() }.map { it.name }.toSet()
        assertTrue(names.none { it in templates })
        for (function in declared.functions) assertEquals(function.symbol.parameterTypes, function.parameters.map { it.type })
        TypedProgram(declared.types, emptyList(), emptyList(), declared.externals)
    }

    @Test
    fun runsShareNoSymbols() {
        val text = "fun f(x: Int): Int { return x }"
        val (first, second) = List(2) { declarations(text).functions.single() }
        assertEquals(first.symbol.id, second.symbol.id)
        assertNotSame(first.symbol, second.symbol)
        assertNotSame(first.parameters.single(), second.parameters.single())
    }

    private fun declarations(source: String): ConcreteDeclarations =
        buildDeclarations(source).getOrElse { error(it.errors.joinToString()) }

    private fun FunctionHeader.signature(): Pair<List<ValueType>, ValueType> = symbol.parameterTypes to symbol.returnType

    private fun String.assertSource(covered: String, origin: NodeOrigin, at: Int = indexOf(covered)) {
        val span = (origin as NodeOrigin.Source).span
        assertEquals(Triple(USER_FILE, at, covered), Triple(span.file, span.start.offset, substring(span.start.offset, span.end.offset)))
    }
}
