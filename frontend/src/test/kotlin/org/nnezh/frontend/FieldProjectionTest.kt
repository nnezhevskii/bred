package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.typedast.*

class FieldProjectionTest {
    private fun program(source: String) = TypedASTBuilder(session(source)).buildFirstFunction().getOrElse { error("$it") }
    private fun FunctionDefinition.steps() = (body as BlockExpression).expressions

    @Test
    fun readPrefixesAndWritePathShareTheDeclaredFields() {
        val source = "type mut Position(x: Int) type Player(position: Position) " +
            "fun f(p: Player): Int { p.position.x = 5 return p . position . x }"
        val program = program(source)
        val f = program.functions.single()
        val p = f.parameters.single()
        val types = program.types.associateBy { it.symbol.name }
        val position = (types.getValue("Player") as ProductDefinition).fields.single()
        val x = (types.getValue("Position") as ProductDefinition).fields.single()
        val (write, exit) = f.steps()
        val target = (write as AssignmentExpression).target as FieldTarget
        assertSame(p, target.root)
        assertEquals(2, target.path.size)
        assertSame(position, target.path[0])
        assertSame(x, target.path[1])
        assertEquals(IntType, target.type)
        val outer = (exit as ReturnExpression).value as FieldAccess
        val inner = outer.receiver as FieldAccess
        assertSame(x, outer.field)
        assertSame(position, inner.field)
        assertSame(p, (inner.receiver as VariableReference).symbol)
        fun checkSpan(origin: NodeOrigin, start: Int, text: String) {
            val span = (origin as NodeOrigin.Source).span
            assertEquals(USER_FILE, span.file)
            assertEquals(start, span.start.offset)
            assertEquals(start + text.length, span.end.offset)
        }
        checkSpan(target.origin, source.indexOf("p.position"), "p.position.x")
        val start = source.indexOf("p .")
        checkSpan(inner.receiver.origin, start, "p")
        checkSpan(inner.origin, start, "p . position")
        checkSpan(outer.origin, start, "p . position . x")
    }

    @Test
    fun arrayTargetsAcceptComputedArraysInTheModel() {
        val program = program("type Box(arr: Array<Int>) fun f(p: Box) { val a: Array<Int> = p.arr }")
        val f = program.functions.single()
        val field = (f.steps().first() as DeclarationExpression).initializer as FieldAccess
        val origin = field.origin
        val index = IntLiteral(0, origin)
        val getArr = FunctionSymbol(FunctionId(100), "getArr", emptyList(), ArrayType(IntType), origin)
        val call = CallExpression(getArr, emptyList(), origin)
        val matrix = VariableSymbol(VariableId(100), "matrix", ArrayType(ArrayType(IntType)), false, VariableKind.LOCAL, origin)
        val row = ArrayElementAccess(VariableReference(matrix, origin), index, origin)
        for (array in listOf(field, call, row)) {
            assertEquals(IntType, ArrayElementTarget(array, index, origin).type)
        }
    }

    @Test
    fun specializedReadsKeepTheirOwnParameter() {
        val program = program("""
            type P(x: Int)
            fun read<T>(p: P, t: T): Int { return p.x }
            fun f(p: P): Int { return read(p, 1) + read(p, 2.0) }
        """.trimIndent())
        val reads = program.functions.filter { it.parameters.size == 2 }
        assertEquals(2, reads.size)
        assertNotSame(reads[0].parameters.first(), reads[1].parameters.first())
        for (read in reads) {
            val access = (read.steps().single() as ReturnExpression).value as FieldAccess
            assertSame(read.parameters.first(), (access.receiver as VariableReference).symbol)
        }
    }
}
