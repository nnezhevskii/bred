package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.lexer.readSource
import org.nnezh.typedast.*
import java.nio.file.Path

class StaticArrayProjectionTest {
    private fun program(source: String): TypedProgram {
        val result = TypedASTBuilder(session(source)).buildWithVariables()
        check(result is FrontendResult.Success) { result.toString() }
        return result.program
    }

    private fun TypedProgram.steps() = (functions.single { it.symbol.name == "f" }.body as BlockExpression).expressions

    @Test
    fun zeroSizeRetainsInitializerFormAndLocationLocallyAndGlobally() {
        val source = "val a: Int[0] val b: Int[0] = [] fun f() { val c: Int[0] val d: Int[0] = [] }"
        val program = program(source)
        val declarations = (program.globals + program.steps().take(2)).map { it as StaticArrayDeclaration }
        assertEquals(4, declarations.map { it.symbol.id }.distinct().size)
        for ((i, declaration) in declarations.withIndex()) {
            assertEquals(0, declaration.size)
            assertFalse(declaration.symbol.isReassignable)
            assertEquals(ArrayType(IntType), declaration.symbol.type)
            assertEquals(if (i < 2) VariableKind.GLOBAL else VariableKind.LOCAL, declaration.symbol.kind)
            val start = source.indexOf("val ${declaration.symbol.name}:")
            val initializer = declaration.initializer
            if (i % 2 == 0) {
                val span = ((initializer as Uninitialized).origin as NodeOrigin.Synthetic).span
                assertEquals(source.indexOf(']', start) + 1, span.start.offset)
                assertEquals(span.start, span.end)
            } else {
                assertTrue((initializer as Explicit).elements.isEmpty())
                val span = (initializer.origin as NodeOrigin.Source).span
                assertEquals(source.indexOf("[]", start), span.start.offset)
                assertEquals(span.start.offset + 2, span.end.offset)
            }
        }
    }

    @Test
    fun uninitializedStorageAndMaximumSizeAreFrontendOnly() {
        val library = readSource(Path.of("stdlib.bred")).getOrElse { error(it.message) }
        val source = """
            fun f() {
                val huge: Int[2147483647]
                val strings: String[10]
                val empty: String[0]
                val options: Maybe<Int>[10]
                val units: Unit[0]
                val explicit: Unit[0] = []
            }
        """.trimIndent()
        val session = prepareSession(source, library).getOrElse { error("$it") }
        val program = TypedASTBuilder(session).buildFirstFunction().getOrElse { error("$it") }
        val arrays = program.steps().filterIsInstance<StaticArrayDeclaration>()
        assertEquals(listOf(Int.MAX_VALUE, 10, 0, 10, 0, 0), arrays.map { it.size })
        val maybe = program.types.single() as SumDefinition
        assertEquals(IntType, maybe.variants.single { it.name == "Just" }.fields.single().type)
        assertEquals(listOf(IntType, StringType, StringType, SumType(maybe.symbol), UnitType, UnitType),
            arrays.map { (it.symbol.type as ArrayType).elementType })
        assertTrue(arrays.take(5).all { it.initializer is Uninitialized })
        assertTrue((arrays.last().initializer as Explicit).elements.isEmpty())
    }

    private fun rejected(source: String, code: String) {
        val errors = checkNotNull(prepareSession(source).leftOrNull()) { source }
        assertTrue(errors.any { code in it }, "$source $errors")
    }

    @Test
    fun invalidSizesAndInitializersFailBeforeProjection() {
        for (declaration in listOf("a: Int[-1]", "a: Int[3000000000]", "a: Int[] = []", "a = []")) {
            val error = assertThrows(IllegalStateException::class.java) { parseProgram("fun f() { val $declaration }") }
            assertTrue(error.message.orEmpty().startsWith("parser:"), "$declaration $error")
        }
        for (declaration in listOf("Int[0] = [1]", "Int[1] = []")) {
            rejected("fun f() { val a: $declaration }", "INVALID_AMOUNT_OF_ARGUMENTS_IN_ARRAYS_INITIALIZATION")
        }
        rejected("fun f() { val a: Array<Int> = [] }", "TYPE_CHECKER_INCOMPATIBLE_TYPES")
        rejected("fun f() { val r1: Int[1] val r2: Int[1] val a: Array<Int>[2] = [r1, r2] }",
            "TYPE_CHECKER_INCOMPATIBLE_TYPES")
    }

    @Test
    fun emptyAccessFollowsLocalValsButNotGlobalAliasesOrMutableReferences() {
        val global = "val a: Int[0] "
        for (body in listOf("val x: Int = a[0]", "a[0] = 1", "if (false) { val x: Int = a[0] }",
            "val b: Array<Int> = (a) val c: Array<Int> = b c[0] = 1")) {
            rejected(global + "fun f() { $body }", "EMPTY_ARRAY_ACCESS")
        }
        // Frontend facts only. None of these out-of-bounds accesses may be executed.
        val program = program(global + "val b: Array<Int> = a fun f(): Int { return b[0] }")
        val alias = program.globals[1] as DeclarationExpression
        assertSame(program.globals.first().symbol, (alias.initializer as VariableReference).symbol)
        val read = (program.steps().first() as ReturnExpression).value as ArrayElementAccess
        assertSame(alias.symbol, (read.array as VariableReference).symbol)
        program(global + "fun f(): Int { var b: Array<Int> = a return b[0] }")
        program("fun f() { val a: Int[3] a[5] = 1 a[-1] = 2 }")
    }

    @Test
    fun arrayLifetimeChecksPrecedeConstruction() {
        val id = "fun id(a: Array<Int>): Array<Int> { return a } "
        rejected(id + "fun f(): Array<Int> { val a: Int[1] return id(id(a)) }", "UNSAFE_ARRAY_RETURN")
        rejected("fun f(a: Array<Int>): Array<Int> { var b: Array<Int> = a val c: Array<Int> = b return c }",
            "UNSAFE_ARRAY_RETURN")
        rejected("fun f(a: Array<Array<Int>>, b: Array<Int>) { a[0] = b }", "UNSAFE_ARRAY_STORE")
        program(id + "fun f(a: Array<Int>): Array<Int> { a[0] = 1 val b: Array<Int> = id(id(a)) return b }")
        program("val a: Int[0] fun get(): Array<Int> { return a } fun f(): Array<Int> { return get() }")
    }

    @Test
    fun globalArrayAndComputedIndexUseResolvedSymbols() {
        val source = "val a: Int[3] = [1, 2, 3] fun index(): Int { return 1 } fun f() { a[index()] = a[0] }"
        val program = program(source)
        val global = program.globals.single() as StaticArrayDeclaration
        assertEquals(3, global.size)
        assertEquals(listOf(1, 2, 3), (global.initializer as Explicit).elements.map { (it as IntLiteral).value })
        val write = program.steps().first() as AssignmentExpression
        val target = write.target as ArrayElementTarget
        assertSame(global.symbol, (target.array as VariableReference).symbol)
        assertSame(global.symbol, ((write.value as ArrayElementAccess).array as VariableReference).symbol)
        assertSame(program.functions.single { it.symbol.name == "index" }.symbol, (target.index as CallExpression).target)
        val span = (target.origin as NodeOrigin.Source).span
        assertEquals("a[index()]", source.substring(span.start.offset, span.end.offset))
    }

    @Test
    fun nestedArraysKeepTheirActualSymbolTypeAndAlias() {
        val steps = program("""
            fun f(): Int {
                val r1: Array<Int>[2] = [1, 2]
                val r2: Int[2] = [3, 4]
                val rows: Array<Array<Int>>[2] = [r1, r2]
                val alias: Array<Int> = r1
                alias[1] = 9
                return r1[1]
            }
        """.trimIndent()).steps()
        val (r1, r2, rows) = steps.take(3).map { it as StaticArrayDeclaration }
        assertEquals(ArrayType(IntType), r1.symbol.type)
        assertEquals(r1.symbol.type, r2.symbol.type)
        assertEquals(ArrayType(ArrayType(IntType)), rows.symbol.type)
        assertEquals(listOf(1, 2), (r1.initializer as Explicit).elements.map { (it as IntLiteral).value })
        val values = (rows.initializer as Explicit).elements
        assertSame(r1.symbol, (values[0] as VariableReference).symbol)
        assertSame(r2.symbol, (values[1] as VariableReference).symbol)
        val alias = steps[3] as DeclarationExpression
        assertSame(r1.symbol, (alias.initializer as VariableReference).symbol)
        assertFalse(alias.symbol.isReassignable)
        val write = steps[4] as AssignmentExpression
        val target = write.target as ArrayElementTarget
        assertSame(alias.symbol, (target.array as VariableReference).symbol)
        assertEquals(1, (target.index as IntLiteral).value)
        assertEquals(9, (write.value as IntLiteral).value)
        val read = (steps[5] as ReturnExpression).value as ArrayElementAccess
        assertSame(r1.symbol, (read.array as VariableReference).symbol)
        assertEquals(1, (read.index as IntLiteral).value)
        assertEquals(IntType, read.type)
    }
}
