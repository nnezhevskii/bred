package org.nnezh.frontend

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource
import org.nnezh.typedast.*

/** E03. Only the owner of the last field must be mutable. Products are copied, so the root can be any variable. */
class ProductWriteTest {
    private fun mut(mutable: Boolean) = if (mutable) "mut " else ""

    private fun types(player: Boolean, position: Boolean) =
        "type ${mut(position)}Position(x: Int) type ${mut(player)}Player(position: Position, name: String) "

    private fun program(source: String): TypedProgram = when (val result = buildProgram(source)) {
        is FrontendResult.Success -> result.program
        is FrontendResult.Failure -> error(result.errors.joinToString())
        is FrontendResult.InternalError -> error(result.message)
    }

    /** The target of the only assignment in `f`, or null when analysis rejects exactly this write. */
    private fun target(source: String, left: String): TypedLValue? {
        val errors = prepareSession(source).leftOrNull() ?: return program(source).function("f").assignments().single().target
        val code = DiagnosticCode.VARIABLE_CHANGING_IMMUTABLE
        assertEquals(DiagnosticStage.SEMANTIC_ANALYSIS, code.stage)
        val error = errors.single()
        assertTrue(error.startsWith("Semantic error $code"), "$source gave $error")
        assertTrue("'$left'" in error, "$source gave $error")
        return null
    }

    private fun assertPath(root: String, path: List<String>, target: TypedLValue?, case: String) {
        val fields = assertInstanceOf(FieldTarget::class.java, target, case)
        assertEquals(root, fields.root.name)
        assertEquals(path, fields.path.map { it.name })
    }

    private fun TypedProgram.withMutable(names: List<String>): TypedProgram = object : ProgramCopy(this) {
        override fun mutable(definition: ProductDefinition) = definition.symbol.name in names
    }.build()

    @ParameterizedTest(name = "var={0} mut Player={1} mut Position={2}")
    @CsvSource(
        "false,false,false", "false,false,true", "false,true,false", "false,true,true",
        "true,false,false", "true,false,true", "true,true,false", "true,true,true",
    )
    fun eachWriteDependsOnItsOwnFlag(reassignable: Boolean, player: Boolean, position: Boolean) {
        val binding = if (reassignable) "var" else "val"
        fun write(left: String, right: String) = target(
            types(player, position) + "fun f() { $binding p: Player = Player(Position(0), \"A\") $left = $right }", left,
        )

        val case = "$binding $player $position"
        val coordinate = write("p.position.x", "5")
        if (position) assertPath("p", listOf("position", "x"), coordinate, case) else assertNull(coordinate, case)
        for ((field, value) in listOf("position" to "Position(3)", "name" to "\"B\"")) {
            val replaced = write("p.$field", value)
            if (player) assertPath("p", listOf(field), replaced, case) else assertNull(replaced, case)
        }
        val whole = write("p", "Player(Position(1), \"C\")")
        if (reassignable) assertEquals("p", (whole as VariableTarget).symbol.name) else assertNull(whole, case)
    }

    @ParameterizedTest(name = "mut A={0} B={1} C={2}")
    @CsvSource("false,true,false", "false,false,true")
    fun thirdLevelDependsOnlyOnTheLastOwner(a: Boolean, b: Boolean, c: Boolean) {
        val source = "type ${mut(c)}C(x: Int) type ${mut(b)}B(c: C) type ${mut(a)}A(b: B) fun f(a: A) { a.b.c.x = 1 }"
        val target = target(source, "a.b.c.x")
        if (c) assertPath("a", listOf("b", "c", "x"), target, source) else assertNull(target, source)
    }

    /** Analysis rejects these programs earlier, so the same flags are set in a finished tree. */
    @Test
    fun modelAlsoChecksOnlyTheLastOwner() {
        val two = program(types(player = false, position = true) + "fun f(p: Player) { p.position.x = 5 }")
        val three = program("type mut C(x: Int) type B(c: C) type A(b: B) fun f(a: A) { a.b.c.x = 1 }")
        for ((program, last, others) in listOf(
            Triple(two, "Position", listOf("Player")), Triple(three, "C", listOf("A", "B")),
        )) {
            for (mutable in listOf(emptyList(), others.take(1), others.takeLast(1), others)) {
                program.withMutable(mutable + last)
                val error = assertThrows(IllegalArgumentException::class.java) { program.withMutable(mutable) }
                assertEquals("Immutable product $last", error.message)
            }
        }
    }

    @ParameterizedTest
    @EnumSource(VariableKind::class)
    fun rootOfEveryKindFollowsTheSameRule(kind: VariableKind) {
        val value = "Player(Position(0), \"A\")"
        fun write(player: Boolean, position: Boolean, left: String, right: String): TypedLValue? {
            val statement = "$left = $right"
            return target(types(player, position) + when (kind) {
                VariableKind.GLOBAL -> "val r: Player = $value fun f() { $statement }"
                VariableKind.LOCAL -> "fun f() { val r: Player = $value $statement }"
                VariableKind.PARAMETER -> "fun f(r: Player) { $statement }"
                VariableKind.PATTERN_BINDING ->
                    "type S = Some(value: Player) | No fun f(s: S) { when (s) { Some(r) -> { $statement } No -> { } } }"
            }, left)
        }

        val written = write(player = false, position = true, "r.position.x", "5")
        assertPath("r", listOf("position", "x"), written, "$kind")
        val root = (written as FieldTarget).root
        assertEquals(kind to false, root.kind to root.isReassignable)
        assertNull(write(player = true, position = false, "r.position.x", "5"))
        assertPath("r", listOf("name"), write(player = true, position = false, "r.name", "\"B\""), "$kind")
        assertNull(write(player = false, position = true, "r.name", "\"B\""))
        assertNull(write(player = true, position = true, "r", value))
    }

    @Test
    fun writeToACopyHasAnotherRoot() {
        val program = program(
            types(player = false, position = true) +
                "fun f(p: Player) { val pos: Position = p.position pos.x = 5 p.position.x = 6 val q: Player = p q.position.x = 7 }",
        )
        val f = program.function("f")
        val p = f.parameter("p")
        val pos = f.declaration("pos") as DeclarationExpression
        val q = f.declaration("q") as DeclarationExpression
        // Both copies are made by reading p, and each has its own variable.
        val read = pos.initializer as FieldAccess
        assertEquals("position", read.field.name)
        assertSame(p, (read.receiver as VariableReference).symbol)
        assertSame(p, (q.initializer as VariableReference).symbol)
        assertEquals(3, setOf(p, pos.symbol, q.symbol).size)

        val writes = f.assignments()
        assertEquals(listOf(5, 6, 7), writes.map { (it.value as IntLiteral).value })
        val (local, parameter, copy) = writes.map { it.target as FieldTarget }
        assertSame(pos.symbol, local.root)
        assertSame(p, parameter.root)
        assertSame(q.symbol, copy.root)
        // The same field x is written every time. Only the root tells which storage changes.
        assertEquals("x", local.path.single().name)
        assertEquals(listOf(read.field) + local.path, parameter.path.toList())
        assertEquals(parameter.path.toList(), copy.path.toList())
    }

    private val forms = "type mut P(x: Int) type Box(arr: Array<P>) fun getP(): P { return P(0) } fun at(): Int { return 0 } "

    @Test
    fun writableFormsReachTheModel() {
        fun target(write: String) =
            program("${forms}fun f(arr: Array<P>, p: P) { $write }").function("f").assignments().single().target
        assertPath("p", listOf("x"), target("p.x = 1"), "p.x")
        assertTrue((target("arr[0] = p") as ArrayElementTarget).index is IntLiteral)
        assertTrue((target("arr[at()] = p") as ArrayElementTarget).index is CallExpression)
    }

    @Test
    fun otherLeftSidesAreRejectedByTheParser() {
        fun source(write: String) =
            "${forms}fun getArr(a: Array<P>): Array<P> { return a } fun f(arr: Array<P>, matrix: Array<Array<P>>, p: Box) { $write }"
        // Everything around the assignment is accepted, and so is a plain field on the left.
        parseProgram(source(""))
        parseProgram(source("p.arr = arr"))
        for (left in listOf(
            "p.arr[0]", "matrix[0][0]", "getArr(arr)[0]", "arr[0].x", "p.arr[0].x", "getP().x", "P(0).x",
        )) {
            val error = assertThrows(IllegalStateException::class.java) { parseProgram(source("$left = 1")) }
            // The prefix is the stage. The lexer has accepted the same text.
            assertTrue(error.message.orEmpty().startsWith("parser:"), "$left $error")
        }
    }
}
