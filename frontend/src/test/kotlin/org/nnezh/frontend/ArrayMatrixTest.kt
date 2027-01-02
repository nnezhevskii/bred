package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.nnezh.frontend.DiagnosticCode.*
import org.nnezh.typedast.*
import java.io.File

/**
 * E04 in F. Programs are only built and never run, since some of them read unset elements,
 * leave the bounds or keep a reference to dead storage.
 * In a rejected source `#` encloses the variable or expression that the error must name.
 */
class ArrayMatrixTest {
    private fun program(source: String, library: String? = null): TypedProgram {
        val session = prepareSession(source, library).getOrElse { error("$source gave $it") }
        return when (val result = TypedASTBuilder(session).buildWithVariables()) {
            is FrontendResult.Success -> result.program
            is FrontendResult.Failure -> error("$source gave ${result.errors.joinToString()}")
            is FrontendResult.InternalError -> error("$source gave ${result.message}")
        }
    }

    private fun rejected(code: DiagnosticCode, marked: String) {
        assertEquals(DiagnosticStage.SEMANTIC_ANALYSIS, code.stage)
        val subject = marked.split("#").also { check(it.size == 1 || it.size == 3) { marked } }.getOrNull(1)
        val source = marked.replace("#", "")
        val errors = checkNotNull(prepareSession(source).leftOrNull()) { "Accepted $source" }
        val error = errors.single()
        assertEquals(code.name, Regex("^Semantic error (\\w+)").find(error)?.groupValues?.get(1), "$source gave $error")
        // An initializer error writes the type after the name.
        if (subject != null) assertTrue(listOf("'$subject'", "'$subject:").any { it in error }, "$source gave $error")
    }

    private fun TypedProgram.accesses() =
        function("f").body.subtree().filterIsInstance<ArrayElementAccess>().toList()

    private fun TypedProgram.returned(): TypedExpression =
        function("f").body.subtree().filterIsInstance<ReturnExpression>().last().value

    // Declarations

    private class Form(val text: String, val size: Int, val type: (TypedProgram) -> ValueType, val elements: Int? = null)

    private val forms = listOf(
        Form("Int[0]", 0, { ArrayType(IntType) }),
        Form("Int[0] = []", 0, { ArrayType(IntType) }, 0),
        Form("Int[3]", 3, { ArrayType(IntType) }),
        Form("Int[3] = [1, 2, 3]", 3, { ArrayType(IntType) }, 3),
        Form("Int[1000]", 1000, { ArrayType(IntType) }),
        Form("Int[2147483647]", Int.MAX_VALUE, { ArrayType(IntType) }),
        Form("Unit[0]", 0, { ArrayType(UnitType) }),
        Form("Unit[0] = []", 0, { ArrayType(UnitType) }, 0),
        Form("Unit[5]", 5, { ArrayType(UnitType) }),
        Form("String[10]", 10, { ArrayType(StringType) }),
        Form("String[0]", 0, { ArrayType(StringType) }),
        Form("P[2]", 2, { ArrayType(ProductType(it.types.filterIsInstance<ProductDefinition>().single().symbol)) }),
        Form("Maybe<Int>[10]", 10, { ArrayType(SumType(it.types.filterIsInstance<SumDefinition>().single().symbol)) }),
        // The element type of a written array type stays the same.
        Form("Array<Int>[2] = [1, 2]", 2, { ArrayType(IntType) }, 2),
        Form("Array<Array<Int>>[2]", 2, { ArrayType(ArrayType(IntType)) }),
    )

    @Test
    fun acceptedDeclarationsKeepSizeTypeAndInitializer() {
        val library = File("stdlib.bred").readText()
        for (form in forms) for (global in listOf(true, false)) {
            val declaration = "val a: ${form.text}"
            val program = program("type P(x: Int) " + if (global) "$declaration fun f() { }" else "fun f() { $declaration }", library)
            val array = (if (global) program.globals.single() else program.function("f").declaration("a")) as StaticArrayDeclaration
            val case = "${form.text} global=$global"
            assertEquals(form.size, array.size, case)
            assertEquals(form.type(program), array.symbol.type, case)
            assertEquals(if (global) VariableKind.GLOBAL else VariableKind.LOCAL, array.symbol.kind, case)
            assertFalse(array.symbol.isReassignable, case)
            if (form.elements == null) assertInstanceOf(Uninitialized::class.java, array.initializer, case)
            else assertEquals(form.elements, (array.initializer as Explicit).elements.size, case)
        }
    }

    @Test
    fun invalidInitializersHaveTheirOwnCodes() {
        for (text in listOf("Int[0] = [1]", "Int[1] = []", "Int[3] = [1, 2]", "Int[2] = [1, 2, 3]")) {
            rejected(INVALID_AMOUNT_OF_ARGUMENTS_IN_ARRAYS_INITIALIZATION, "fun f() { val #a#: $text }")
            rejected(INVALID_AMOUNT_OF_ARGUMENTS_IN_ARRAYS_INITIALIZATION, "val #a#: $text fun f() { }")
        }
        rejected(TYPE_CHECKER_INCOMPATIBLE_TYPES, "fun f() { val #a#: Int[1] = [\"x\"] }")
        rejected(TYPE_CHECKER_INCONSISTENT_ARRAY_TYPE, "fun f() { val a: Int[2] = [1, \"x\"] }")
        rejected(TYPE_CHECKER_INCOMPATIBLE_TYPES, "fun f() { val a: Array<Int> = [] }")
        rejected(TYPE_CHECKER_INCOMPATIBLE_TYPES, "fun f(r1: Array<Int>, r2: Array<Int>) { val #a#: Array<Int>[2] = [r1, r2] }")
    }

    @ParameterizedTest
    @ValueSource(strings = ["a: Int[-1]", "a: Int[3000000000]", "a: Int[] = []", "a = []"])
    fun unwritableDeclarationsFailInTheParser(declaration: String) {
        for (source in listOf("fun f() { val $declaration }", "val $declaration fun f() { }")) {
            val error = assertThrows(IllegalStateException::class.java) { parseProgram(source) }
            assertTrue(error.message.orEmpty().startsWith("parser:"), "$source $error")
        }
    }

    // Index of a known empty array

    private val global = "val g: Int[0] val alias: Array<Int> = g "

    @ParameterizedTest
    @ValueSource(strings = [
        "val a: Int[0] val n: Int = #a#[0]",
        "val a: Int[0] = [] val n: Int = #a#[0]",
        "val a: Int[0] #a#[0] = 1",
        "val a: Int[0] val n: Int = #a#[7]",
        "val a: Int[0] #a#[i] = 1",
        "val a: Int[0] val b: Array<Int> = (a) #b#[0] = 1",
        "val a: Int[0] val b: Array<Int> = a val c: Array<Int> = b val n: Int = #c#[0]",
        "val a: Int[0] if (false) { val n: Int = #a#[0] }",
        "val a: Int[0] while (false) { #a#[0] = 1 }",
        "val n: Int = #g#[0]",
        "#g#[0] = 1",
        "val b: Array<Int> = g val c: Array<Int> = b #c#[0] = 1",
        // The name is bound where the alias is declared.
        "val a: Int[0] val b: Array<Int> = a if (true) { val a: Int[1] a[0] = 1 #b#[0] = 1 }",
    ])
    fun knownEmptyArrayHasNoElements(body: String) = rejected(EMPTY_ARRAY_ACCESS, "${global}fun f(i: Int) { $body }")

    @Test
    fun indexTypeIsCheckedFirst() {
        rejected(ARRAY_INDEX_IS_NOT_INTEGER, "fun f() { val a: Int[0] val n: Int = #a#[\"x\"] }")
        rejected(ARRAY_INDEX_IS_NOT_INTEGER, "fun f() { val a: Int[0] #a#[true] = 1 }")
    }

    @Test
    fun emptinessDoesNotPassThroughOtherBindings() {
        for ((name, body) in listOf(
            "b" to "var b: Array<Int> = g return b[0]",
            "c" to "var b: Array<Int> = g val c: Array<Int> = b return c[0]",
            "p" to "return p[0]",
            "b" to "val b: Array<Int> = p return b[0]",
            "b" to "val b: Array<Int> = id(g) return b[0]",
            "b" to "val a: Int[0] val b: Array<Int> = same(a) return b[0]",
            "alias" to "return alias[0]",
            "b" to "val b: Array<Int> = alias return b[0]",
            "b" to "val a: Int[1] val b: Array<Int> = a if (true) { val a: Int[0] return b[0] } return 0",
            // Only size zero is special. Other bounds are not checked.
            "a" to "val a: Int[3] return a[5]",
            "a" to "val a: Int[3] return a[-1]",
        )) {
            val program = program(
                "${global}fun id(a: Array<Int>): Array<Int> { return a } fun same<T>(a: T): T { return a } " +
                    "fun f(p: Array<Int>): Int { $body }",
            )
            val symbol = (program.accesses().single().array as VariableReference).symbol
            assertEquals(name, symbol.name, body)
            val f = program.function("f")
            val expected = when (name) {
                "alias" -> program.globals.single { it.symbol.name == name }.symbol
                "p" -> f.parameter(name)
                else -> f.declaration(name).symbol
            }
            assertSame(expected, symbol, body)
        }
    }

    @Test
    fun emptyArraysCanBeSharedPassedAndCompared() {
        val program = program(
            "${global}fun use(a: Array<Int>) { } " +
                "fun f() { val a: Int[0] val b: Int[0] = [] val c: Array<Int> = a use(a) use(g) " +
                "val x: Boolean = a == b val y: Boolean = a == c }",
        )
        val f = program.function("f")
        val (a, b, c) = listOf("a", "b", "c").map { f.declaration(it).symbol }
        assertEquals(3, setOf(a, b, c).size)
        fun symbol(value: TypedExpression) = (value as VariableReference).symbol
        assertSame(a, symbol((f.declaration("c") as DeclarationExpression).initializer))
        assertEquals(listOf(a, program.globals.first().symbol), f.calls().map { symbol(it.arguments.single()) })
        for ((name, right) in listOf("x" to b, "y" to c)) {
            val comparison = (f.declaration(name) as DeclarationExpression).initializer as BinaryExpression
            assertEquals(listOf(a, right), listOf(symbol(comparison.left), symbol(comparison.right)))
        }
        // No comparison or call reads an element.
        assertTrue(program.accesses().isEmpty())
    }

    // Storing a reference in an element

    @ParameterizedTest
    @ValueSource(strings = ["local", "p", "g", "id(p)", "outer[1]", "(alias)"])
    fun arrayReferenceCannotBeAssignedToAnElement(value: String) {
        fun source(statement: String) = "${global}fun id(a: Array<Int>): Array<Int> { return a } " +
            "fun f(p: Array<Int>, outer: Array<Array<Int>>) { val local: Int[1] $statement }"
        rejected(UNSAFE_ARRAY_STORE, source("#outer[0]# = $value"))
        rejected(UNSAFE_ARRAY_STORE, source("val own: Array<Array<Int>>[1] #own[0]# = $value"))

        // The same value is accepted in an initializer.
        val rows = program(source("val own: Array<Array<Int>>[2] = [$value, p]")).function("f")
            .declaration("own") as StaticArrayDeclaration
        assertEquals(ArrayType(IntType), (rows.initializer as Explicit).elements.first().type)
    }

    @Test
    fun otherElementWritesDependOnlyOnTypes() {
        rejected(TYPE_CHECKER_INCOMPATIBLE_TYPES, "fun f(outer: Array<Array<Int>>) { #outer[0]# = 1 }")
        rejected(TYPE_CHECKER_INCOMPATIBLE_TYPES, "fun f(a: Array<Int>, p: Array<Int>) { #a[0]# = p }")
        val f = program("fun use(a: Array<Int>) { } fun f(p: Array<Int>) { val local: Int[1] p[0] = 1 use(local) }").function("f")
        val target = f.assignments().single().target as ArrayElementTarget
        assertSame(f.parameter("p"), (target.array as VariableReference).symbol)
        assertSame(f.declaration("local").symbol, (f.calls().single().arguments.single() as VariableReference).symbol)
    }

    @Test
    fun sharedReferencesAndRebindingKeepTheirSymbols() {
        val f = program(
            "fun f(p: Array<Int>) { val a: Int[3] val rows: Array<Array<Int>>[3] = [a, a, p] " +
                "var b: Array<Int> = a b = p b[0] = 1 }",
        ).function("f")
        val a = f.declaration("a").symbol
        val p = f.parameter("p")
        val b = f.declaration("b").symbol
        val rows = (f.declaration("rows") as StaticArrayDeclaration).initializer as Explicit
        assertEquals(listOf(a, a, p), rows.elements.map { (it as VariableReference).symbol })
        val (rebinding, write) = f.assignments()
        assertSame(b, (rebinding.target as VariableTarget).symbol)
        assertSame(p, (rebinding.value as VariableReference).symbol)
        assertSame(b, ((write.target as ArrayElementTarget).array as VariableReference).symbol)
    }

    // The rules apply to the concrete types of a specialized function

    @Test
    fun specializedElementWriteIsCheckedForItsConcreteType() {
        fun source(call: String) = "fun put<T>(a: Array<T>, x: T) { #a[0]# = x } " +
            "fun f(p: Array<Int>, outer: Array<Array<Int>>) { $call }"
        rejected(UNSAFE_ARRAY_STORE, source("put(outer, p)"))
        // A valid specialization of the same template does not hide the invalid one.
        rejected(UNSAFE_ARRAY_STORE, source("put(p, 1) put(outer, p)"))

        val program = program(source("put(p, 1)").replace("#", ""))
        val put = program.functions.single { it.symbol !== program.function("f").symbol }
        assertTarget(put.symbol, program.function("f").calls().single())
        assertEquals(listOf(ArrayType(IntType), IntType), put.parameters.map { it.type })
        val write = put.assignments().single()
        assertSame(put.parameter("a"), ((write.target as ArrayElementTarget).array as VariableReference).symbol)
        assertSame(put.parameter("x"), (write.value as VariableReference).symbol)
    }

    @Test
    fun emptyArrayIsKnownInASpecializedFunction() {
        fun source(size: Int) = "fun fill<T>(x: T) { val a: T[$size] #a#[0] = x } fun f() { fill(1) }"
        rejected(EMPTY_ARRAY_ACCESS, source(0))

        val program = program(source(1).replace("#", ""))
        val fill = program.functions.single { it.symbol !== program.function("f").symbol }
        assertTarget(fill.symbol, program.function("f").calls().single())
        val array = fill.declaration("a") as StaticArrayDeclaration
        assertEquals(1, array.size)
        assertEquals(ArrayType(IntType), array.symbol.type)
        assertSame(array.symbol, ((fill.assignments().single().target as ArrayElementTarget).array as VariableReference).symbol)
    }

    // Returning a reference

    private val lifetimes = "$global type Box(arr: Array<Int>) type S = Some(value: Array<Int>) | No " +
        "fun id(a: Array<Int>): Array<Int> { return a } fun same<T>(a: T): T { return a } " +
        "fun pick(a: Array<Int>, b: Array<Int>, n: Int): Array<Int> { return a } " +
        "fun get(): Array<Int> { return g } fun nth(n: Int): Array<Int> { return g } "

    private fun returning(body: String) =
        "${lifetimes}fun f(p: Array<Int>, outer: Array<Array<Int>>, box: Box, s: S): Array<Int> { $body }"

    @ParameterizedTest
    @ValueSource(strings = [
        "val a: Int[1] return #a#",
        "val a: Int[0] return #a#",
        "var b: Array<Int> = p return #b#",
        "when (s) { Some(r) -> { return #r# } No -> { } } return p",
        "return #box.arr#",
        "return #outer[0]#",
        "val a: Int[1] val b: Array<Int> = a val c: Array<Int> = (b) return #c#",
        "var b: Array<Int> = p val c: Array<Int> = b return #c#",
        "val b: Array<Int> = box.arr return #b#",
        "val b: Array<Int> = outer[0] return #b#",
        "val a: Int[1] return #id(a)#",
        "val a: Int[1] return #id(id(a))#",
        "val a: Int[1] return same(a)",
        "val a: Int[1] val b: Array<Int> = id(a) return #b#",
        // Every array argument counts, even one that the callee does not return.
        "val a: Int[1] return #pick(p, a, 0)#",
        "val a: Int[1] return #pick(p, id(a), 0)#",
        "return #id(box.arr)#",
        "val a: Int[1] val b: Array<Int> = a if (true) { val a: Array<Int> = p return #b# } return p",
        // The check also covers unreachable code.
        "if (false) { val a: Int[1] return #a# } return p",
    ])
    fun referenceWithShortOrUnknownLifetimeIsNotReturned(body: String) = rejected(UNSAFE_ARRAY_RETURN, returning(body))

    @Test
    fun longLivedReferencesCanBeReturned() {
        for ((name, body) in listOf(
            "p" to "return p",
            "g" to "return g",
            "alias" to "return alias",
            "b" to "val b: Array<Int> = p return b",
            "c" to "val b: Array<Int> = g val c: Array<Int> = (b) return c",
            "b" to "val b: Array<Int> = id(p) return b",
            "b" to "val b: Array<Int> = p if (true) { val p: Int[1] return b } return b",
        )) {
            val program = program(returning(body))
            val f = program.function("f")
            val expected = when (name) {
                "p" -> f.parameter(name)
                "g", "alias" -> program.globals.single { it.symbol.name == name }.symbol
                else -> f.declaration(name).symbol
            }
            assertSame(expected, (program.returned() as VariableReference).symbol, body)
        }
        for ((target, body) in listOf(
            "get" to "return get()",
            "nth" to "return nth(1)",
            "id" to "return id(id(p))",
            "pick" to "return pick(p, id(g), 0)",
        )) {
            val program = program(returning(body))
            assertTarget(program.function(target).symbol, program.returned() as CallExpression)
        }
        // A result of a call with local storage is usable while the storage lives.
        program(returning("val a: Int[1] val b: Array<Int> = id(a) b[0] = 1 return p"))
    }

    @Test
    fun resultTypeIsCheckedBeforeLifetime() {
        rejected(METHOD_HAS_WRONG_RETURN, "fun f(): Array<Long> { val a: Int[1] return a }")
        rejected(METHOD_HAS_WRONG_RETURN, "fun f(): Int { val a: Int[1] return a }")
    }

    /**
     * Known defects of F, listed in E04. Only an immediate array is checked, so these references outlive
     * their storage. A full lifetime analysis is postponed. Running these programs is undefined behavior.
     */
    @Test
    fun documentedLeaksAreStillAccepted() {
        val types = "type mut Box(arr: Array<Int>) type Rows(arr: Array<Array<Int>>) type S = Some(value: Array<Int>) | No "
        fun f(source: String) = program(types + source).function("f")
        fun FunctionDefinition.exit() = body.subtree().filterIsInstance<ReturnExpression>().last().value
        fun assertLocal(f: FunctionDefinition, value: TypedExpression) =
            assertSame(f.declaration("local").symbol, (value as VariableReference).symbol)

        val product = f("fun f(): Box { val local: Int[1] return Box(local) }")
        assertLocal(product, (product.exit() as ProductConstruction).initializers.single().value)
        val sum = f("fun f(): S { val local: Int[1] return Some(local) }")
        assertLocal(sum, (sum.exit() as SumConstruction).initializers.single().value)
        val field = f("val g: Int[1] val globalMut: Box = Box(g) fun f() { val local: Int[1] globalMut.arr = local }")
        val write = field.assignments().single()
        assertEquals(VariableKind.GLOBAL, (write.target as FieldTarget).root.kind)
        assertLocal(field, write.value)
        // Three local arrays are lost at once.
        val rows = f(
            "fun f(): Rows { val r1: Int[1] val r2: Int[1] val local: Array<Array<Int>>[2] = [r1, r2] return Rows(local) }",
        )
        assertLocal(rows, (rows.exit() as ProductConstruction).initializers.single().value)
        val elements = ((rows.declaration("local") as StaticArrayDeclaration).initializer as Explicit).elements
        assertEquals(listOf("r1", "r2").map { rows.declaration(it).symbol }, elements.map { (it as VariableReference).symbol })
    }
}
