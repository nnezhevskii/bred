package org.nnezh.bred.ast

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.nnezh.bred.common.TypeRef
import org.nnezh.lexer.SourcePoint
import org.nnezh.lexer.SourceRange

class DeclarationLocationTest {
    @Test
    fun equalDeclarationsInDifferentBlocksHaveTheirOwnPlaces() {
        val source = LocatedSource("fun f(): Int { if (a) { val x: Int = 1 } else { val x: Int = 1 } return x }")
        val (branch, result) = source.root.functions.single().body.statements
        val first = (branch as IfStatementAstNode).thenBlock.statements.single()
        val second = branch.elseBlock!!.statements.single()

        assertEquals(first, second)
        assertNotEquals(first.location, second.location)
        source.assertNamed(24, "val x: Int = 1", 28, "x", first)
        source.assertNamed(48, "val x: Int = 1", 52, "x", second)
        source.assertNamed(72, "x", 72, "x", (result as ReturnFunctionStatementAstNode).expression!!)
    }

    @Test
    fun functionsAndParameters() {
        val source = LocatedSource(" fun one<T>(a: T, bs: Int[]): T { return a }\nfun two() { }")
        val (one, two) = source.root.functions
        source.assertNamed(1, "fun one<T>(a: T, bs: Int[]): T { return a }", 5, "one", one)
        source.assertNamed(12, "a: T", 12, "a", one.arguments[0])
        source.assertNamed(18, "bs: Int[]", 18, "bs", one.arguments[1])
        source.assertNamed(45, "fun two() { }", 49, "two", two)
        assertEquals(SourcePoint(2, 1, 45), two.location!!.range.start)
        assertEquals(SourcePoint(2, 14, 58), two.location!!.range.end)
    }

    @Test
    fun instanceMethodsAreFunctions() {
        val source = LocatedSource("instance Show<Int> { fun show(x: Int): Int { return x } }")
        val method = source.root.instances.single().methods.single()
        source.assertNamed(21, "fun show(x: Int): Int { return x }", 25, "show", method)
        source.assertNamed(30, "x: Int", 30, "x", method.arguments.single())
    }

    @Test
    fun resultTypesAndInstanceHeaders() {
        val text = "typeclass C<T> { fun m(x: T): Array<T> fun n(x: T) } " +
            "instance C< Array<Int> > { fun m(x: Array<Int>): Array<Array<Int>> { return x } } fun f() { }"
        val source = LocatedSource(text)
        val (m, n) = source.root.typeClasses.single().methods
        source.assertNamed(17, "fun m(x: T): Array<T>", 21, "m", m)
        source.assertAt(30, "Array<T>", m.location!!.writtenType)
        source.assertNamed(39, "fun n(x: T)", 43, "n", n)
        assertNull(n.location!!.writtenType)

        val instance = source.root.instances.single()
        source.assertNode(53, text.substring(53, text.indexOf(" fun f()")), instance)
        source.assertAt(62, "C< Array<Int> >", instance.location!!.writtenType)
        val method = instance.methods.single()
        source.assertAt(text.indexOf("Array<Array<Int>>"), "Array<Array<Int>>", method.location!!.writtenType)
        assertNull(source.root.functions.single().location!!.writtenType)
    }

    @Test
    fun productTypesAndFields() {
        val source = LocatedSource("type mut Pair<T>(left: T, right: Array<Int>) type Empty()")
        val (pair, empty) = source.root.types
        source.assertNamed(0, "type mut Pair<T>(left: T, right: Array<Int>)", 9, "Pair", pair)
        val fields = pair.location!!.fields
        assertEquals(listOf("left", "right"), fields.keys.toList())
        source.assertAt(17, "left: T", fields.getValue("left").range)
        source.assertAt(17, "left", fields.getValue("left").nameRange)
        source.assertAt(26, "right: Array<Int>", fields.getValue("right").range)
        source.assertAt(26, "right", fields.getValue("right").nameRange)
        source.assertNamed(45, "type Empty()", 50, "Empty", empty)
        assertTrue(empty.location!!.fields.isEmpty())
    }

    @Test
    fun sumTypesVariantsAndFields() {
        val source = LocatedSource("type Res<T> = Ok<T>(value: T, code: Int) | Pos<T, Int> | Nope\nval z: Int = 0")
        val type = source.root.types.single() as DeclareSumTypeASTNode
        source.assertNamed(0, "type Res<T> = Ok<T>(value: T, code: Int) | Pos<T, Int> | Nope", 5, "Res", type)
        val (ok, positional, nope) = type.variants
        source.assertNamed(14, "Ok<T>(value: T, code: Int)", 14, "Ok", ok)
        source.assertNamed(20, "value: T", 20, "value", ok.fields[0])
        source.assertNamed(30, "code: Int", 30, "code", ok.fields[1])
        // The parser creates no field nodes for a positional payload. Only its variant has a place.
        source.assertNamed(43, "Pos<T, Int>", 43, "Pos", positional)
        assertTrue(positional.fields.isEmpty())
        source.assertNamed(57, "Nope", 57, "Nope", nope)
    }

    @Test
    fun emptyAndMissingInitializersDiffer() {
        val source = LocatedSource("fun f() { val a: Int[0] = [] val b: Int[ 0 ] val c: Int[1] = ([7]) }")
        val (empty, missing, filled) = source.root.functions.single().body.statements.filterIsInstance<ArrayDeclarationASTNode>()

        source.assertNamed(10, "val a: Int[0] = []", 14, "a", empty)
        source.assertAt(26, "[]", empty.location!!.initializer)
        source.assertNode(26, "[]", empty.expression!!)

        source.assertNamed(29, "val b: Int[ 0 ]", 33, "b", missing)
        assertNull(missing.expression)
        source.assertAt(44, "", missing.location!!.initializer)
        assertEquals(SourceRange(SourcePoint(1, 45, 44), SourcePoint(1, 45, 44)), missing.location!!.initializer)

        // Parentheses around the list are part of the declaration only.
        source.assertNamed(45, "val c: Int[1] = ([7])", 49, "c", filled)
        source.assertAt(62, "[7]", filled.location!!.initializer)
        source.assertNode(63, "7", (filled.expression as ArrayInitializationExpressionASTNode).args.single())
    }

    @Test
    fun globalsKeepTheirPlaces() {
        val source = LocatedSource("val n: Int = 1 + 2\r\nval a: Int[0] = []\r\nval b: Int[0]")
        val (scalar, empty, missing) = source.root.globalVariables
        source.assertNamed(0, "val n: Int = 1 + 2", 4, "n", scalar)
        assertNull(scalar.location!!.initializer)
        source.assertNode(13, "1 + 2", scalar.expression!!)
        source.assertNamed(20, "val a: Int[0] = []", 24, "a", empty)
        source.assertAt(36, "[]", empty.location!!.initializer)
        source.assertNamed(40, "val b: Int[0]", 44, "b", missing)
        source.assertAt(53, "", missing.location!!.initializer)
        assertEquals(SourcePoint(3, 14, 53), missing.location!!.initializer!!.start)
    }

    @Test
    fun declarationWriteAndReadOfOneNameDiffer() {
        val source = LocatedSource("fun f(): Int { var x: Int = 1 x = x + 2 return x }")
        val (declaration, write, read) = source.root.functions.single().body.statements
        source.assertNamed(15, "var x: Int = 1", 19, "x", declaration)
        source.assertNode(30, "x = x + 2", write)
        write as AssignmentStatementAstNode
        source.assertNamed(30, "x", 30, "x", write.lValue)
        source.assertNode(34, "x", (write.rValue as BinaryExpressionASTNode).left)
        source.assertNode(47, "x", (read as ReturnFunctionStatementAstNode).expression!!)
    }

    @Test
    fun everyWriteTargetIsLocated() {
        val source = LocatedSource("fun f() { a[i + 1] = 2 p.q.r = (3) }")
        val (element, field) = source.root.functions.single().body.statements.filterIsInstance<AssignmentStatementAstNode>()
        source.assertNode(10, "a[i + 1] = 2", element)
        source.assertNamed(10, "a[i + 1]", 10, "a", element.lValue)
        source.assertNode(12, "i + 1", (element.lValue as ArrayElementAccessASTNode).index)
        source.assertNode(23, "p.q.r = (3)", field)
        source.assertNamed(23, "p.q.r", 23, "p", field.lValue)
        source.assertNode(32, "3", field.rValue)
    }

    @Test
    fun locationIsNotPartOfTheTree() {
        val parsed = LocatedSource("type P(x: Int)\nval b: Int[2]").root
        val type = DeclareProductTypeASTNode("P", isMutable = false, fields = mapOf("x" to TypeRef("Int")))
        val array = DeclareGlobalVariableASTNode("b", TypeRef("Int"), size = 2)
        assertEquals(type, parsed.types.single())
        assertEquals(type.hashCode(), parsed.types.single().hashCode())
        assertEquals(array, parsed.globalVariables.single())
        assertEquals(array.toString(), parsed.globalVariables.single().toString())
        assertNull(array.location)
    }
}
