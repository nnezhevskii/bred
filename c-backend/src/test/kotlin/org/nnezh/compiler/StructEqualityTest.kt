package org.nnezh.org.nnezh.compiler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.nnezh.bred.common.CallTargetKind
import org.nnezh.bred.common.TypeNames
import org.nnezh.bred.common.TypeRegistry
import org.nnezh.bred.common.TypeSign
import org.nnezh.org.nnezh.ICGenerator.LLTACElement
import org.nnezh.org.nnezh.ICGenerator.LLTACOperation
import org.nnezh.org.nnezh.ICGenerator.Operand

class StructEqualityTest {
    private val types = TypeRegistry()
    private val int = types.declarePrimitive(TypeNames.INT)
    private val bool = types.declarePrimitive(TypeNames.BOOLEAN)
    private val item = types.declareUserType("Item")
    private val pair = types.declareUserType("Pair")
    private val itemLayout = listOf(
        LLTACElement.structDef(item), LLTACElement.field("n", int), LLTACElement.endStructDef(),
    )

    private fun compare(left: TypeSign, right: TypeSign = left) =
        LLTACElement.binOp(LLTACOperation.LLTAC_EQ, "result", bool, "x", left, "y", right)

    @Test
    fun `only reachable helpers are emitted once and helper names avoid collisions`() {
        val unused = types.declareUserType("bred_eq_0")
        val lines = CTranspile().compile(itemLayout + listOf(
            LLTACElement.structDef(unused), LLTACElement.endStructDef(),
            LLTACElement.structDef(pair),
            LLTACElement.field("first", item),
            LLTACElement.field("second", item),
            LLTACElement.endStructDef(),
            LLTACElement.function("same", bool),
            LLTACElement.getParam("x", pair),
            LLTACElement.getParam("y", pair),
            compare(pair),
            LLTACElement.binOp(LLTACOperation.LLTAC_NEQ, "different", bool, "x", pair, "y", pair),
            LLTACElement.ret("result", bool),
        ))
        assertEquals(2, lines.count { it.startsWith("static bool bred_eq_") })
        assertTrue(lines.any { "bred_eq_1(&a->first, &b->first)" in it && "bred_eq_1(&a->second, &b->second)" in it })
        assertTrue("result=bred_eq_2(&x,&y);" in lines)
        assertTrue("different=!bred_eq_2(&x,&y);" in lines)
    }

    @Test
    fun `sum equality consults only the active payload even for sparse tag numbers`() {
        val choice = types.declareUserType("Choice")
        val lines = CTranspile().compile(listOf(
            LLTACElement.structDef(choice),
            LLTACElement.field("tag", int),
            LLTACElement.field("A_n", int),
            LLTACElement.field("B_n", int),
            LLTACElement.endStructDef(),
            LLTACElement.sumVariant(choice, "A", 4),
            LLTACElement.sumVariantField(choice, "A", "A_n", int),
            LLTACElement.sumVariant(choice, "B", 8),
            LLTACElement.sumVariantField(choice, "B", "B_n", int),
            LLTACElement.function("same", bool),
            LLTACElement.getParam("x", choice),
            LLTACElement.getParam("y", choice),
            compare(choice),
            LLTACElement.ret("result", bool),
        ))
        assertTrue(lines.any { "if (a->tag != b->tag) return false;" in it })
        assertEquals("case 4: return a->A_n == b->A_n;", lines.single { "case 4:" in it }.trim())
        assertEquals("case 8: return a->B_n == b->B_n;", lines.single { "case 8:" in it }.trim())
    }

    @Test
    fun `sum equality rejects metadata that would silently skip a payload`() {
        val error = assertThrows(CTranspileException::class.java) {
            CTranspile().compile(listOf(
                LLTACElement.structDef(item),
                LLTACElement.field("tag", int),
                LLTACElement.field("Found_n", int),
                LLTACElement.endStructDef(),
                LLTACElement.sumVariant(item, "Found", 0),
                compare(item),
            ))
        }
        assertTrue("Inconsistent sum layout for equality: Item" in error.message.orEmpty())
    }

    @Test
    fun `duplicate flattened fields fail even without comparison`() {
        val error = assertThrows(CTranspileException::class.java) {
            CTranspile().compile(listOf(
                LLTACElement.structDef(item),
                LLTACElement.field("tag", int),
                LLTACElement.field("A_b_c", int),
                LLTACElement.field("A_b_c", int),
                LLTACElement.endStructDef(),
            ))
        }
        assertTrue("Duplicate C field: Item.A_b_c" in error.message.orEmpty())
    }

    @Test
    fun `product construction cannot initialize a sum tag`() {
        val error = assertThrows(CTranspileException::class.java) {
            CTranspile().compile(listOf(
                LLTACElement.structDef(item),
                LLTACElement.field("tag", int),
                LLTACElement.endStructDef(),
                LLTACElement.sumVariant(item, "No", 0),
                LLTACElement.param("n", int),
                LLTACElement.call("Item", "x", item, 1, CallTargetKind.PRODUCT_CONSTRUCTOR),
            ))
        }
        assertTrue("Expected product constructor, got sum type: Item" in error.message.orEmpty())
    }

    @ParameterizedTest
    @ValueSource(longs = [2147483648L, -2147483649L, 4294967296L, -4294967296L])
    fun `variant tags are checked before narrowing even without a switch`(raw: Long) {
        val variant = LLTACElement.sumVariant(item, "Yes", 0).copy(arg2 = Operand.IntConst(raw))
        val error = assertThrows(CTranspileException::class.java) {
            CTranspile().compile(listOf(
                LLTACElement.structDef(item), LLTACElement.field("tag", int), LLTACElement.endStructDef(), variant,
            ))
        }
        assertTrue("Invalid sum tag $raw for Item.Yes" in error.message.orEmpty())
    }

    @Test
    fun `both Int tag boundaries reach the equality switch unchanged`() {
        val lines = CTranspile().compile(listOf(
            LLTACElement.structDef(item),
            LLTACElement.field("tag", int),
            LLTACElement.endStructDef(),
            LLTACElement.sumVariant(item, "Low", Int.MIN_VALUE),
            LLTACElement.sumVariant(item, "High", Int.MAX_VALUE),
            LLTACElement.function("same", bool),
            LLTACElement.getParam("x", item),
            LLTACElement.getParam("y", item),
            compare(item),
            LLTACElement.ret("result", bool),
        ))
        assertTrue(lines.any { "case -2147483648:" in it })
        assertTrue(lines.any { "case 2147483647:" in it })
    }

    @Test
    fun `comparison requires compatible operands and a complete layout`() {
        val missing = assertThrows(CTranspileException::class.java) {
            CTranspile().compile(listOf(compare(item)))
        }
        assertTrue("Missing equality layout: Item" in missing.message.orEmpty())
        val mismatch = assertThrows(CTranspileException::class.java) {
            CTranspile().compile(itemLayout + compare(item, pair))
        }
        assertTrue("matching types" in mismatch.message.orEmpty())
    }

    @Test
    fun `a missing by-value definition names both field and dependency`() {
        val error = assertThrows(CTranspileException::class.java) {
            CTranspile().compile(listOf(
                LLTACElement.structDef(pair), LLTACElement.field("first", item), LLTACElement.endStructDef(),
            ))
        }
        assertTrue("Pair.first -> Item" in error.message.orEmpty())
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 2])
    fun `constructor arity is determined by the product layout`(arity: Int) {
        val error = assertThrows(CTranspileException::class.java) {
            CTranspile().compile(itemLayout + List(arity) { LLTACElement.param("arg", int) } +
                LLTACElement.call("Item", "item", item, arity, CallTargetKind.PRODUCT_CONSTRUCTOR))
        }
        assertTrue("Constructor Item argument count: expected 1, got $arity" in error.message.orEmpty())
    }
}
