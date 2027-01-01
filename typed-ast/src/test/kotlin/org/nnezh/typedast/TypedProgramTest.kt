package org.nnezh.typedast

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class TypedProgramTest {
    private val source = NodeOrigin.Source(SourceSpan("f.bred", Position(1, 1, 0), Position(1, 2, 1)))
    private val provider = NodeOrigin.External("test")
    private val zero = IntLiteral(0, source)
    private val node = TypeSymbol(TypeId(1), "Node", source)
    private val maybe = TypeSymbol(TypeId(2), "Maybe", source)
    private val payload = FieldSymbol(FieldId(1), "value", IntType, FieldOwner.Variant(VariantId(1)), source)
    private val some = VariantSymbol(VariantId(1), "Some", listOf(payload), source)
    private val sum = SumDefinition(maybe, NonEmpty(listOf(some)), source)

    @Test
    fun typeDeclarationsRejectExternalOriginsLocally() {
        val external = NodeOrigin.External("runtime")
        val product = product(IntType)
        val types = listOf(product, sum)
        assertEquals(types, program(types = types).types)

        assertThrows<IllegalArgumentException> { TypeSymbol(node.id, node.name, external) }
        assertThrows<IllegalArgumentException> {
            ProductDefinition(node, product.fields, product.mutable, external)
        }
        assertThrows<IllegalArgumentException> { SumDefinition(maybe, sum.variants, external) }
        assertThrows<IllegalArgumentException> { VariantSymbol(some.id, some.name, some.fields, external) }
        for (field in listOf(product.fields.single(), payload)) {
            assertThrows<IllegalArgumentException> {
                FieldSymbol(field.id, field.name, field.type, field.owner, external)
            }
        }
    }

    private fun product(type: ValueType, id: Int = 2) = ProductDefinition(node, listOf(
        FieldSymbol(FieldId(id), "next", type, FieldOwner.Product(node), source)
    ), false, source)

    private fun variable(kind: VariableKind, type: ValueType = IntType, id: Int = 1) =
        VariableSymbol(VariableId(id), "x", type, false, kind, source)

    private fun external(id: Int) =
        ExternalFunction(FunctionSymbol(FunctionId(id), "ext", emptyList(), IntType, provider), provider)

    private fun program(
        types: List<TypeDefinition> = emptyList(),
        globals: List<VariableDeclaration> = emptyList(),
        functions: List<FunctionDefinition> = emptyList(),
        externals: List<ExternalFunction> = emptyList()
    ) = TypedProgram(types, globals, functions, externals)

    private fun duplicate(id: SymbolId, build: () -> TypedProgram) {
        val error = assertThrows<IllegalArgumentException> { build() }
        assertTrue(error.message.orEmpty().contains(id.toString()), error.message)
    }

    @Test
    fun identityWithoutMainKeepsItsOwnParameterAcrossRenumbering() {
        fun identity(id: Int): List<Any> {
            val x = variable(VariableKind.PARAMETER, id = id)
            val symbol = FunctionSymbol(FunctionId(id), "f", listOf(IntType), IntType, source)
            val body = BlockExpression(listOf(ReturnExpression(VariableReference(x, source), source)), source)
            val f = program(functions = listOf(FunctionDefinition(symbol, listOf(x), body, source))).functions.single()
            val parameter = f.parameters.single()
            val result = (f.body as BlockExpression).expressions.single() as ReturnExpression
            val read = result.value as VariableReference
            assertSame(parameter, read.symbol)
            assertEquals("f", f.symbol.name)
            assertEquals("x", parameter.name)
            // The single function and parameter each have ordinal 1 in their category.
            return listOf(f.symbol.name, f.symbol.parameterTypes, f.symbol.returnType, f.symbol.origin, f.origin,
                parameter.name, parameter.type, parameter.kind, parameter.isReassignable, parameter.origin,
                f.body.origin, f.body.type, result.origin, result.type, read.origin, read.type)
        }
        assertEquals(identity(1), identity(7))
    }

    @Test
    fun snapshotsListsAndAllowsRepeatedReadsAndEqualNumbersAcrossCategories() {
        val x = variable(VariableKind.PARAMETER)
        val parameters = mutableListOf(x)
        val signature = mutableListOf(IntType)
        val read = VariableReference(x, source)
        val expressions = mutableListOf(read, ReturnExpression(read, source))
        val f = FunctionDefinition(FunctionSymbol(FunctionId(1), "f", signature, IntType, source),
            parameters, BlockExpression(expressions, source), source)
        val types = mutableListOf(sum, product(ArrayType(ProductType(node))))
        val globals = mutableListOf(DeclarationExpression(variable(VariableKind.GLOBAL, id = 2), zero, source))
        val functions = mutableListOf(f)
        val externals = mutableListOf(external(2))
        val tree = program(types, globals, functions, externals)
        listOf(types, globals, functions, externals, parameters, signature, expressions).forEach { it.clear() }
        assertEquals(listOf(maybe, node), tree.types.map { it.symbol })
        assertEquals(VariableId(2), tree.globals.single().symbol.id)
        assertEquals(FunctionId(2), tree.externals.single().symbol.id)
        assertSame(f, tree.functions.single())
        assertSame(x, f.parameters.single())
        assertEquals(listOf(IntType), f.symbol.parameterTypes)
        val body = (f.body as BlockExpression).expressions
        assertSame(read, (body.first() as DiscardExpression).value)
        assertSame(read, (body.last() as ReturnExpression).value)
        for (list in listOf(tree.types, tree.globals, tree.functions, tree.externals, f.parameters, body)) {
            assertThrows<UnsupportedOperationException> { (list as MutableList<*>).clear() }
        }
    }

    @Test
    fun checksParameterCountKindAndOrder() {
        val symbol = FunctionSymbol(FunctionId(1), "f", listOf(IntType, StringType), IntType, source)
        val x = variable(VariableKind.PARAMETER)
        val y = variable(VariableKind.PARAMETER, StringType, 2)
        fun define(vararg parameters: VariableSymbol) =
            FunctionDefinition(symbol, parameters.toList(), ReturnExpression(zero, source), source)
        assertEquals(listOf(x, y), define(x, y).parameters)
        assertThrows<IllegalArgumentException> { define(x) }
        assertThrows<IllegalArgumentException> { define(y, x) }
        assertThrows<IllegalArgumentException> { define(variable(VariableKind.LOCAL), y) }
    }

    @Test
    fun rejectsDuplicateTypeVariantAndFieldAcrossDefinitions() {
        duplicate(node.id) { program(listOf(product(IntType), ProductDefinition(node, emptyList(), false, source))) }
        val other = VariantSymbol(some.id, "Other", emptyList(), source)
        duplicate(some.id) { program(listOf(sum, SumDefinition(node, NonEmpty(listOf(other)), source))) }
        duplicate(payload.id) { program(listOf(sum, product(IntType, 1))) }
    }

    @Test
    fun rejectsFunctionAndExternCollisionBeforeLayoutCycle() {
        val f = FunctionDefinition(FunctionSymbol(FunctionId(1), "f", emptyList(), IntType, source),
            emptyList(), ReturnExpression(zero, source), source)
        val cycle = listOf(product(ProductType(node)))
        duplicate(f.symbol.id) { program(cycle, functions = listOf(f), externals = listOf(external(1))) }
        val error = assertThrows<IllegalArgumentException> { program(cycle) }
        assertEquals(listOf("Node", "Node"), Regex("Node").findAll(error.message.orEmpty()).map { it.value }.toList())
    }

    @Test
    fun checksBindingsAndUnreachableLocalsAgainstOtherScopes() {
        val x = variable(VariableKind.PARAMETER)
        val symbol = FunctionSymbol(FunctionId(1), "f", listOf(IntType), IntType, source)
        fun withBody(body: TypedExpression) = program(listOf(sum),
            functions = listOf(FunctionDefinition(symbol, listOf(x), body, source)))
        val local = StaticArrayDeclaration(variable(VariableKind.LOCAL, ArrayType(IntType)), 0,
            Uninitialized(source), source)
        duplicate(x.id) { withBody(BlockExpression(listOf(ReturnExpression(zero, source), local), source)) }
        val binding = PatternBinding(payload, variable(VariableKind.PATTERN_BINDING), source)
        val pattern = VariantPattern(some, listOf(binding), source)
        val subject = SumConstruction(sum, some, listOf(FieldInitializer(payload, zero, source)), source)
        val match = MatchExpression(subject, NonEmpty(listOf(MatchBranch(pattern, zero, source))),
            source, sums = listOf(sum))
        duplicate(x.id) { withBody(ReturnExpression(match, source)) }
        val global = DeclarationExpression(variable(VariableKind.GLOBAL), zero, source)
        val f = FunctionDefinition(symbol, listOf(x), ReturnExpression(zero, source), source)
        duplicate(x.id) { program(globals = listOf(global), functions = listOf(f)) }
    }
}
