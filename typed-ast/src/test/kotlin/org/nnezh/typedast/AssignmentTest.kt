package org.nnezh.typedast

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class AssignmentTest {
    private val ids = SymbolIds()
    private val origin = NodeOrigin.Source(SourceSpan("write.bred", Position(1, 1, 0), Position(1, 2, 1)))
    private val zero = IntLiteral(0, origin)
    private val arrayType = ArrayType(IntType)
    private val a = TypeSymbol(ids.nextTypeId(), "A", origin)
    private val b = TypeSymbol(ids.nextTypeId(), "B", origin)
    private val c = TypeSymbol(ids.nextTypeId(), "C", origin)
    private val ab = field(a, "b", ProductType(b))
    private val bc = field(b, "c", ProductType(c))
    private val x = field(c, "x", IntType)

    private fun field(owner: TypeSymbol, name: String, type: ValueType) =
        FieldSymbol(ids.nextFieldId(), name, type, FieldOwner.Product(owner), origin)

    private fun variable(type: ValueType, writable: Boolean = false, kind: VariableKind = VariableKind.LOCAL) =
        VariableSymbol(ids.nextVariableId(), "v", type, writable, kind, origin)

    @Test
    fun valAllowsElementWriteButOnlyVarCanReplaceArray() {
        val symbol = variable(arrayType)
        val array = VariableReference(symbol, origin)
        assertThrows<IllegalArgumentException> { VariableTarget(symbol, origin) }
        val replacement = VariableTarget(variable(arrayType, true), origin)
        assertSame(arrayType, replacement.type)
        assertSame(UnitType, AssignmentExpression(replacement, array, origin).type)
        val target = ArrayElementTarget(array, zero, origin)
        assertSame(IntType, target.type)
        val read = ArrayElementAccess(array, zero, origin)
        assertSame(IntType, read.type)
        val write = AssignmentExpression(target, read, origin)
        assertSame(target, write.target)
        assertSame(read, write.value)
        assertSame(UnitType, write.type)
        assertThrows<IllegalArgumentException> { AssignmentExpression(target, array, origin) }
        assertThrows<IllegalArgumentException> { ArrayElementTarget(array, zero, NodeOrigin.External("lib")) }
    }

    @Test
    fun readAndWriteRequireArrayAndIntIndex() {
        val array = VariableReference(variable(arrayType), origin)
        val index = DoubleLiteral(0.0, origin)
        assertThrows<IllegalArgumentException> { ArrayElementAccess(array, index, origin) }
        assertThrows<IllegalArgumentException> { ArrayElementTarget(array, index, origin) }
        assertThrows<IllegalArgumentException> { ArrayElementAccess(zero, zero, origin) }
        assertThrows<IllegalArgumentException> { ArrayElementTarget(zero, zero, origin) }
        val matrix = VariableReference(variable(ArrayType(arrayType)), origin)
        val row = ArrayElementAccess(matrix, zero, origin)
        assertSame(arrayType, row.type)
        assertSame(IntType, ArrayElementTarget(row, zero, origin).type)
    }

    @Test
    fun neverDoesNotHideInvalidIndexOrValue() {
        val exit = ReturnExpression(IntLiteral(1, origin), origin)
        val text = StringLiteral("oops", origin)
        assertSame(NeverType, ArrayElementAccess(exit, zero, origin).type)
        assertThrows<IllegalArgumentException> { ArrayElementAccess(exit, text, origin) }
        assertThrows<IllegalArgumentException> { ArrayElementTarget(exit, zero, origin) }

        val array = VariableReference(variable(arrayType), origin)
        assertSame(NeverType, ArrayElementAccess(array, exit, origin).type)
        assertThrows<IllegalArgumentException> { ArrayElementAccess(zero, exit, origin) }
        val target = ArrayElementTarget(array, exit, origin)
        assertSame(IntType, target.type)
        assertSame(NeverType, AssignmentExpression(target, zero, origin).type)
        assertThrows<IllegalArgumentException> { AssignmentExpression(target, text, origin) }
    }

    @Test
    fun returnOnRightPreventsEveryKindOfWrite() {
        val exit = ReturnExpression(zero, origin)
        val array = VariableReference(variable(arrayType), origin)
        val targets = listOf(
            VariableTarget(variable(IntType, true), origin),
            FieldTarget(variable(ProductType(c)), NonEmpty(listOf(x)), origin),
            ArrayElementTarget(array, zero, origin)
        )
        for (target in targets) {
            assertSame(UnitType, AssignmentExpression(target, zero, origin).type)
            assertSame(NeverType, AssignmentExpression(target, exit, origin).type)
        }
    }

    @Test
    fun fieldPathsPreserveRootAndFinalTypeForAllVariableKinds() {
        for (kind in VariableKind.entries) {
            val root = variable(ProductType(a), kind = kind)
            assertSame(ab.type, FieldTarget(root, NonEmpty(listOf(ab)), origin).type)
            val fields = listOf(ab, bc, x)
            val target = FieldTarget(root, NonEmpty(fields), origin)
            assertSame(root, target.root)
            assertEquals(fields, target.path)
            assertSame(IntType, target.type)
            assertSame(UnitType, AssignmentExpression(target, zero, origin).type)
        }
        for (type in listOf(UnitType, arrayType, SumType(TypeSymbol(ids.nextTypeId(), "S", origin)))) {
            val path = NonEmpty(listOf(field(a, "last", type)))
            assertSame(type, FieldTarget(variable(ProductType(a)), path, origin).type)
        }
    }

    @Test
    fun rejectsEmptyPathWrongRootBrokenLinkAndVariantOwner() {
        val root = variable(ProductType(a))
        val payload = FieldSymbol(ids.nextFieldId(), "x", IntType, FieldOwner.Variant(ids.nextVariantId()), origin)
        val fakeB = TypeSymbol(b.id, b.name, NodeOrigin.Synthetic(origin.span))
        assertThrows<IllegalArgumentException> { FieldTarget(root, NonEmpty(emptyList()), origin) }
        assertThrows<IllegalArgumentException> { FieldTarget(root, NonEmpty(listOf(bc)), origin) }
        assertThrows<IllegalArgumentException> { FieldTarget(root, NonEmpty(listOf(ab, x)), origin) }
        assertThrows<IllegalArgumentException> { FieldTarget(root, NonEmpty(listOf(ab, payload)), origin) }
        assertThrows<IllegalArgumentException> {
            FieldTarget(root, NonEmpty(listOf(ab, field(fakeB, "x", IntType))), origin)
        }
    }
}
