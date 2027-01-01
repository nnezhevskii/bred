package org.nnezh.typedast

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ProgramScopeTest {
    private val source = NodeOrigin.Source(SourceSpan("f", Position(1, 1, 0), Position(1, 2, 1)))
    private val zero = IntLiteral(0, source)

    private fun variable(id: Int, kind: VariableKind, type: ValueType = IntType, writable: Boolean = false) =
        VariableSymbol(VariableId(id), "x$id", type, writable, kind, source)

    private fun read(symbol: VariableSymbol) = VariableReference(symbol, source)
    private fun block(vararg items: TypedExpression) = BlockExpression(items.toList(), source)
    private fun function(id: Int, value: TypedExpression, vararg parameters: VariableSymbol): FunctionDefinition {
        val symbol = FunctionSymbol(FunctionId(id), "f$id", parameters.map { it.type }, IntType, source)
        return FunctionDefinition(symbol, parameters.toList(), block(ReturnExpression(value, source)), source)
    }

    private fun program(vararg functions: FunctionDefinition, globals: List<VariableDeclaration> = emptyList(),
                        types: List<TypeDefinition> = emptyList()) =
        TypedProgram(types, globals, functions.toList(), emptyList())

    @Test
    fun localIsVisibleOnlyAfterItsInitializer() {
        val x = variable(1, VariableKind.LOCAL, writable = true)
        val local = DeclarationExpression(x, zero, source)
        val write = AssignmentExpression(VariableTarget(x, source), zero, source)
        program(function(1, block(local, write, read(x))))
        assertThrows<IllegalArgumentException> {
            program(function(1, block(DeclarationExpression(x, read(x), source), zero)))
        }
        assertThrows<IllegalArgumentException> { program(function(1, block(write, local, zero))) }
        assertThrows<IllegalArgumentException> { program(function(1, block(read(x), local, zero))) }
    }

    @Test
    fun nestedLocalAndParameterShareANameButNotScope() {
        val parameter = variable(1, VariableKind.PARAMETER)
        val x = VariableSymbol(VariableId(2), parameter.name, IntType, false, VariableKind.LOCAL, source)
        val inner = block(DeclarationExpression(x, read(parameter), source), read(x))
        val f = function(1, block(inner, read(parameter)), parameter)
        program(f)
        assertThrows<IllegalArgumentException> { program(function(1, block(inner, read(x)), parameter)) }
        assertThrows<IllegalArgumentException> { program(f, function(2, read(parameter))) }
    }

    @Test
    fun globalsAreSequentialButFunctionsSeeAllOfThem() {
        val first = variable(1, VariableKind.GLOBAL, writable = true)
        val second = variable(2, VariableKind.GLOBAL)
        val constant = function(1, zero)
        val a = DeclarationExpression(first, CallExpression(constant.symbol, emptyList(), source), source)
        val b = DeclarationExpression(second, read(first), source)
        program(constant, function(2, read(second)), globals = listOf(a, b))
        assertThrows<IllegalArgumentException> { program(constant, globals = listOf(b, a)) }
        assertThrows<IllegalArgumentException> {
            program(globals = listOf(DeclarationExpression(first, read(first), source)))
        }
    }

    @Test
    fun bothDeclarationFormsRequireDirectPlacement() {
        val unit = variable(3, VariableKind.PARAMETER, UnitType)
        val callee = function(2, zero, unit)
        fun declarations(kind: VariableKind) = listOf(
            DeclarationExpression(variable(1, kind), zero, source),
            StaticArrayDeclaration(variable(2, kind, ArrayType(IntType)), 0, Uninitialized(source), source)
        )
        for (global in declarations(VariableKind.GLOBAL)) {
            program(globals = listOf(global))
            assertThrows<IllegalArgumentException> { program(function(1, block(global, zero))) }
        }
        for (local in declarations(VariableKind.LOCAL)) {
            fun call(argument: TypedExpression) = CallExpression(callee.symbol, listOf(argument), source)
            program(callee, function(1, call(block(local))))
            assertThrows<IllegalArgumentException> { program(globals = listOf(local)) }
            assertThrows<IllegalArgumentException> { program(callee, function(1, call(local))) }
        }
    }

    @Test
    fun explicitArrayCannotReadItsOwnStorage() {
        val array = variable(1, VariableKind.LOCAL, ArrayType(IntType))
        val element = ArrayElementAccess(read(array), zero, source)
        fun build(value: TypedExpression) {
            val local = StaticArrayDeclaration(array, 1, Explicit(listOf(value), source), source)
            program(function(1, block(local, element)))
        }
        build(zero)
        assertThrows<IllegalArgumentException> { build(element) }
    }

    @Test
    fun neverInitializerIsLocalOnlyForBothForms() {
        val loop = LoopExpression(block(), source)
        fun ordinary(kind: VariableKind) = DeclarationExpression(variable(1, kind), loop, source)
        fun array(kind: VariableKind) = StaticArrayDeclaration(variable(2, kind, ArrayType(IntType)), 1,
            Explicit(listOf(loop), source), source)
        program(function(1, block(ordinary(VariableKind.LOCAL))), function(2, block(array(VariableKind.LOCAL))))
        assertThrows<IllegalArgumentException> { ordinary(VariableKind.GLOBAL) }
        assertThrows<IllegalArgumentException> { array(VariableKind.GLOBAL) }
    }

    @Test
    fun patternBindingIsConfinedToItsBranchBody() {
        val id = VariantId(1)
        val field = FieldSymbol(FieldId(1), "value", IntType, FieldOwner.Variant(id), source)
        val variant = VariantSymbol(id, "Some", listOf(field), source)
        val sum = SumDefinition(TypeSymbol(TypeId(1), "Option", source), NonEmpty(listOf(variant)), source)
        val bound = variable(1, VariableKind.PATTERN_BINDING)
        val pattern = VariantPattern(variant, listOf(PatternBinding(field, bound, source)), source)
        val subject = SumConstruction(sum, variant, listOf(FieldInitializer(field, zero, source)), source)
        fun match(other: TypedExpression) = MatchExpression(subject, NonEmpty(listOf(
            MatchBranch(pattern, block(read(bound)), source),
            MatchBranch(ElsePattern(source), other, source)
        )), source, sums = listOf(sum))
        fun build(value: TypedExpression) = program(function(1, value), types = listOf(sum))
        build(match(zero))
        assertThrows<IllegalArgumentException> { build(match(read(bound))) }
        assertThrows<IllegalArgumentException> { build(block(match(zero), read(bound))) }
    }
}
