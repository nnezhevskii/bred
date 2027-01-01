package org.nnezh.typedast

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ProgramReferencesTest {
    private val source = NodeOrigin.Source(SourceSpan("f", Position(1, 1, 0), Position(1, 2, 1)))
    private val other = NodeOrigin.Synthetic(source.span)
    private val zero = IntLiteral(0, source)
    private val a = TypeSymbol(TypeId(1), "A", source)
    private val b = TypeSymbol(TypeId(2), "B", source)
    private val c = TypeSymbol(TypeId(3), "C", source)
    private val ab = FieldSymbol(FieldId(1), "b", ProductType(b), FieldOwner.Product(a), source)
    private val bc = FieldSymbol(FieldId(2), "c", ProductType(c), FieldOwner.Product(b), source)
    private val x = FieldSymbol(FieldId(3), "x", IntType, FieldOwner.Product(c), source)
    private val root = VariableSymbol(VariableId(1), "a", ProductType(a), false, VariableKind.PARAMETER, source)

    private fun program(
        expression: TypedExpression,
        types: List<TypeDefinition> = emptyList(),
        parameters: List<VariableSymbol> = emptyList(),
        externals: List<ExternalFunction> = emptyList()
    ): TypedProgram {
        val f = FunctionSymbol(FunctionId(1), "f", parameters.map { it.type }, IntType, source)
        val body = BlockExpression(listOf(expression, ReturnExpression(zero, source)), source)
        return TypedProgram(types, emptyList(), listOf(FunctionDefinition(f, parameters, body, source)), externals)
    }

    private fun pathTypes(mid: Boolean, last: Boolean) = listOf(
        ProductDefinition(a, listOf(ab), false, source),
        ProductDefinition(b, listOf(bc), mid, source),
        ProductDefinition(c, listOf(x), last, source)
    )

    @Test
    fun onlyFinalOwnerControlsWrite() {
        val write = AssignmentExpression(FieldTarget(root, NonEmpty(listOf(ab, bc, x)), source), zero, source)
        program(write, pathTypes(false, true), listOf(root))
        assertThrows<IllegalArgumentException> { program(write, pathTypes(true, false), listOf(root)) }
    }

    @Test
    fun replacementAndNestedWritesUseIndependentFlags() {
        val name = FieldSymbol(FieldId(4), "name", StringType, FieldOwner.Product(b), source)
        val flags = listOf(false, true)
        for (writable in flags) for (outer in flags) for (inner in flags) {
            val position = ProductDefinition(c, listOf(x), inner, source)
            val player = ProductDefinition(b, listOf(bc, name), outer, source)
            val types = listOf(player, position)
            val p = VariableSymbol(root.id, "p", ProductType(b), writable, VariableKind.LOCAL, source)
            val pos = ProductConstruction(position, listOf(FieldInitializer(x, zero, source)), source)
            val text = StringLiteral("p", source)
            val value = ProductConstruction(player, listOf(FieldInitializer(bc, pos, source),
                FieldInitializer(name, text, source)), source)
            val local = DeclarationExpression(p, value, source)
            fun verify(allowed: Boolean, rhs: TypedExpression, target: () -> TypedLValue) {
                fun build() = program(BlockExpression(listOf(local, AssignmentExpression(target(), rhs, source)),
                    source), types)
                if (allowed) build() else assertThrows<IllegalArgumentException> { build() }
            }
            verify(writable, value) { VariableTarget(p, source) }
            verify(outer, text) { FieldTarget(p, NonEmpty(listOf(name)), source) }
            verify(outer, pos) { FieldTarget(p, NonEmpty(listOf(bc)), source) }
            verify(inner, zero) { FieldTarget(p, NonEmpty(listOf(bc, x)), source) }
        }
    }

    @Test
    fun globalsAndPatternBindingsUseTheSameOwnerRule() {
        val value = ProductConstruction(ProductDefinition(c, listOf(x), true, source),
            listOf(FieldInitializer(x, zero, source)), source)
        val global = VariableSymbol(VariableId(1), "g", ProductType(c), false, VariableKind.GLOBAL, source)
        val bound = VariableSymbol(VariableId(2), "p", ProductType(c), false, VariableKind.PATTERN_BINDING, source)
        val id = VariantId(1)
        val field = FieldSymbol(FieldId(4), "p", ProductType(c), FieldOwner.Variant(id), source)
        val variant = VariantSymbol(id, "Some", listOf(field), source)
        val sum = SumDefinition(a, NonEmpty(listOf(variant)), source)
        val subject = SumConstruction(sum, variant, listOf(FieldInitializer(field, value, source)), source)
        val pattern = VariantPattern(variant, listOf(PatternBinding(field, bound, source)), source)
        for (variable in listOf(global, bound)) {
            val write = AssignmentExpression(FieldTarget(variable, NonEmpty(listOf(x)), source), zero, source)
            val match = MatchExpression(subject, NonEmpty(listOf(MatchBranch(pattern, write, source))),
                source, sums = listOf(sum))
            val f = FunctionSymbol(FunctionId(1), "f", emptyList(), UnitType, source)
            val function = FunctionDefinition(f, emptyList(), ReturnExpression(match, source), source)
            fun build(mutable: Boolean) = TypedProgram(listOf(sum, ProductDefinition(c, listOf(x), mutable, source)),
                listOf(DeclarationExpression(global, value, source)), listOf(function), emptyList())
            build(true)
            assertThrows<IllegalArgumentException> { build(false) }
        }
    }

    @Test
    fun checksEveryPathComponentAndRoot() {
        val types = pathTypes(false, true)
        val fakeRoot = VariableSymbol(root.id, "a", root.type, false, root.kind, other)
        val fakeMiddle = FieldSymbol(bc.id, "c", bc.type, bc.owner, other)
        val fakeLast = FieldSymbol(x.id, "x", x.type, x.owner, other)
        for (target in listOf(
            FieldTarget(fakeRoot, NonEmpty(listOf(ab, bc, x)), source),
            FieldTarget(root, NonEmpty(listOf(ab, fakeMiddle, x)), source),
            FieldTarget(root, NonEmpty(listOf(ab, bc, fakeLast)), source)
        )) {
            val write = AssignmentExpression(target, zero, source)
            assertThrows<IllegalArgumentException> { program(write, types, listOf(root)) }
        }
    }

    @Test
    fun emptyProductAndNestedTypesRequireTheirOwnDefinition() {
        val empty = ProductDefinition(a, emptyList(), false, source)
        fun construct(symbol: TypeSymbol) =
            ProductConstruction(ProductDefinition(symbol, emptyList(), false, source), emptyList(), other)
        program(construct(TypeSymbol(a.id, a.name, source)), listOf(empty))
        assertThrows<IllegalArgumentException> { program(construct(a)) }
        assertThrows<IllegalArgumentException> { program(construct(a), pathTypes(false, true)) }
        for (fake in listOf(TypeSymbol(a.id, "Other", source), TypeSymbol(a.id, a.name, other))) {
            assertEquals(a, fake)
            assertEquals(a.hashCode(), fake.hashCode())
            val type = ArrayType(ArrayType(ProductType(fake)))
            val p = VariableSymbol(root.id, "p", type, false, root.kind, source)
            assertThrows<IllegalArgumentException> { program(construct(fake), listOf(empty)) }
            assertThrows<IllegalArgumentException> { program(zero, listOf(empty), listOf(p)) }
        }
        val wrongKind = VariableSymbol(root.id, "p", SumType(a), false, root.kind, source)
        assertThrows<IllegalArgumentException> { program(zero, listOf(empty), listOf(wrongKind)) }
    }

    @Test
    fun writableTargetCannotOverrideAValWithTheSameId() {
        fun local(writable: Boolean) =
            VariableSymbol(VariableId(1), "x", IntType, writable, VariableKind.LOCAL, source)
        val target = VariableTarget(local(true), source)
        val write = AssignmentExpression(target, zero, source)
        assertSame(UnitType, write.type)
        fun body(writable: Boolean) = BlockExpression(listOf(
            DeclarationExpression(local(writable), zero, source), write
        ), source)

        program(body(true))
        val invalid = body(false)
        val error = assertThrows<IllegalArgumentException> { program(invalid) }
        assertEquals("Unknown or inconsistent variable x", error.message)
    }

    @Test
    fun unitArraysAndUnusedVariantFieldSurvivePublication() {
        val id = VariantId(1)
        val field = FieldSymbol(FieldId(1), "u", UnitType, FieldOwner.Variant(id), source)
        val variant = VariantSymbol(id, "Unused", listOf(field), source)
        val sum = SumDefinition(a, NonEmpty(listOf(variant)), source)
        fun array(size: Int, initializer: ArrayInitializer): StaticArrayDeclaration {
            val symbol = VariableSymbol(VariableId(size + 1), "a$size", ArrayType(UnitType), false,
                VariableKind.LOCAL, source)
            return StaticArrayDeclaration(symbol, size, initializer, source)
        }
        val arrays = listOf(array(0, Explicit(emptyList(), source)), array(5, Uninitialized(source)))
        val published = program(BlockExpression(arrays, source), listOf(sum))
        val body = published.functions.single().body as BlockExpression
        val declarations = (body.expressions.first() as BlockExpression).expressions
        assertEquals(arrays, declarations)
        assertEquals(listOf(0, 5), declarations.map { (it as StaticArrayDeclaration).size })
        val unused = (published.types.single() as SumDefinition).variants.single()
        assertSame(UnitType, unused.fields.single().type)
    }

    @Test
    fun nominalIntAndNeverRemainConcreteParameterTypes() {
        val definitions = listOf("Int", "Never").mapIndexed { index, name ->
            ProductDefinition(TypeSymbol(TypeId(index + 1), name, source), emptyList(), false, source)
        }
        val parameters = definitions.mapIndexed { index, definition ->
            VariableSymbol(VariableId(index + 1), "p$index", ProductType(definition.symbol), false,
                VariableKind.PARAMETER, source)
        }
        val published = program(zero, definitions, parameters)
        val function = published.functions.single().symbol
        assertSame(IntType, function.returnType)
        assertEquals(2, published.types.size)
        for ((index, definition) in published.types.withIndex()) {
            assertSame(definition.symbol, (function.parameterTypes[index] as ProductType).symbol)
        }
    }

    @Test
    fun nanValuePatternRetainsBothBranches() {
        val pattern = DoubleLiteral(Double.NaN, source)
        val selection = MatchExpression(DoubleLiteral(Double.NaN, source), NonEmpty(listOf(
            MatchBranch(ValuePattern(pattern, source), IntLiteral(1, source), source),
            MatchBranch(ElsePattern(source), zero, source)
        )), source)
        program(selection)
        assertSame(IntType, selection.type)
        assertTrue((selection.subject as DoubleLiteral).value.isNaN())
        assertSame(pattern, (selection.branches.first().pattern as ValuePattern).value)
        assertTrue(selection.branches.last().pattern is ElsePattern)
    }

    @Test
    fun discardedProductKeepsBothExternalCallsInFieldOrder() {
        val provider = NodeOrigin.External("runtime")
        val externals = listOf("first", "second").mapIndexed { index, name ->
            ExternalFunction(FunctionSymbol(FunctionId(index + 2), name, emptyList(), IntType, provider), provider)
        }
        val calls = externals.map { CallExpression(it.symbol, emptyList(), source) }
        val fields = calls.indices.map { FieldSymbol(FieldId(it + 1), "x$it", IntType, FieldOwner.Product(a), source) }
        val product = ProductDefinition(a, fields, false, source)
        val values = fields.zip(calls) { field, call -> FieldInitializer(field, call, source) }
        val constructor = ProductConstruction(product, values, source)
        val published = program(constructor, listOf(product), externals = externals)
        val body = published.functions.single().body as BlockExpression
        val discarded = body.expressions.first() as DiscardExpression
        assertSame(constructor, discarded.value)
        assertEquals(calls, constructor.initializers.map { it.value })
        val visited = mutableListOf<TypedExpression>()
        body.walk(inspect = visited::add)
        assertEquals(calls, visited.filterIsInstance<CallExpression>())
    }

    @Test
    fun variableReadsAndWritesCheckDeclarationData() {
        fun local(name: String = "n", type: ValueType = IntType, writable: Boolean = true,
                  kind: VariableKind = VariableKind.LOCAL, origin: NodeOrigin = source) =
            VariableSymbol(VariableId(1), name, type, writable, kind, origin)
        val declare = DeclarationExpression(local(), zero, source)
        fun read(v: VariableSymbol) = BlockExpression(listOf(declare, VariableReference(v, other)), source)
        program(read(local()))
        assertThrows<IllegalArgumentException> { program(VariableReference(local(), source)) }
        for (fake in listOf(local("m"), local(type = LongType), local(writable = false),
            local(kind = VariableKind.GLOBAL), local(origin = other))) {
            assertThrows<IllegalArgumentException> { program(read(fake)) }
        }
        val write = AssignmentExpression(VariableTarget(local(origin = other), source), zero, source)
        assertThrows<IllegalArgumentException> { program(BlockExpression(listOf(declare, write), source)) }
    }

    @Test
    fun callsCheckOrderedSignatureAndProvider() {
        val provider = NodeOrigin.External("p")
        fun function(name: String = "g", args: List<ValueType> = listOf(IntType, LongType),
                     result: ValueType = IntType, origin: NodeOrigin = provider) =
            FunctionSymbol(FunctionId(2), name, args, result, origin)
        val externals = listOf(ExternalFunction(function(), provider))
        fun call(f: FunctionSymbol) = CallExpression(f, f.parameterTypes.map { ReturnExpression(zero, source) }, other)
        program(call(function()), externals = externals)
        assertThrows<IllegalArgumentException> { program(call(function())) }
        for (fake in listOf(function("h"), function(args = listOf(LongType, IntType)), function(args = emptyList()),
            function(result = LongType), function(origin = NodeOrigin.External("q")))) {
            assertThrows<IllegalArgumentException> { program(call(fake), externals = externals) }
        }
        val recursive = FunctionSymbol(FunctionId(1), "f", emptyList(), IntType, source)
        program(call(recursive))
        val bad = FunctionSymbol(recursive.id, "f", emptyList(), IntType, other)
        assertThrows<IllegalArgumentException> { program(call(bad)) }
    }

    @Test
    fun neverReceiverStillRequiresRealFieldAndOwner() {
        fun access(field: FieldSymbol, owner: TypeSymbol = c) = FieldAccess(ReturnExpression(zero, source),
            field, ProductDefinition(owner, listOf(field), false, source), source)
        val types = listOf(ProductDefinition(c, listOf(x), false, source), ProductDefinition(a, emptyList(), false, source))
        program(access(x), types)
        for (fake in listOf(FieldSymbol(x.id, "y", x.type, x.owner, source),
            FieldSymbol(x.id, "x", LongType, x.owner, source), FieldSymbol(x.id, "x", x.type, x.owner, other))) {
            val read = access(fake)
            assertThrows<IllegalArgumentException> { program(read, types) }
        }
        val moved = access(FieldSymbol(x.id, "x", x.type, FieldOwner.Product(a), source), a)
        assertThrows<IllegalArgumentException> { program(moved, types) }
        val fakeOwner = TypeSymbol(c.id, c.name, other)
        val field = FieldSymbol(x.id, "x", IntType, FieldOwner.Product(fakeOwner), source)
        assertThrows<IllegalArgumentException> { program(zero, listOf(ProductDefinition(c, listOf(field), false, source))) }
    }

    @Test
    fun variantAndPatternMustMatchActualSumAndOrderedPayload() {
        val id = VariantId(1)
        val owner = FieldOwner.Variant(id)
        val first = FieldSymbol(FieldId(1), "first", IntType, owner, source)
        val second = FieldSymbol(FieldId(2), "second", IntType, owner, source)
        fun variant(name: String = "Some", fields: List<FieldSymbol> = listOf(first, second),
                    origin: NodeOrigin = source) = VariantSymbol(id, name, fields, origin)
        fun sum(v: VariantSymbol) = SumDefinition(a, NonEmpty(listOf(v)), source)
        fun construct(v: VariantSymbol) = SumConstruction(sum(v), v,
            v.fields.map { FieldInitializer(it, zero, source) }, other)
        val types = listOf(sum(variant()))
        val subject = construct(variant())
        program(subject, types)
        val changed = FieldSymbol(first.id, first.name, first.type, owner, other)
        for (fake in listOf(variant("Other"), variant(origin = other), variant(fields = listOf(second, first)),
            variant(fields = listOf(first)), variant(fields = listOf(changed, second)))) {
            val value = construct(fake)
            assertThrows<IllegalArgumentException> { program(value, types) }
        }
        fun match(v: VariantSymbol): MatchExpression {
            val bindings = v.fields.mapIndexed { i, field ->
                val variable = VariableSymbol(VariableId(i + 1), field.name, IntType, false,
                    VariableKind.PATTERN_BINDING, source)
                PatternBinding(field, variable, source)
            }
            val branch = MatchBranch(VariantPattern(v, bindings, source), zero, source)
            return MatchExpression(subject, NonEmpty(listOf(branch)), source, sums = listOf(sum(v)))
        }
        program(match(variant()), types)
        val forged = match(variant(origin = other))
        assertThrows<IllegalArgumentException> { program(forged, types) }
        val wrong = FieldSymbol(first.id, first.name, IntType, FieldOwner.Variant(VariantId(2)), source)
        assertThrows<IllegalArgumentException> { program(zero, listOf(sum(variant(fields = listOf(wrong))))) }
    }
}
