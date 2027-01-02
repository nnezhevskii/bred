package org.nnezh.frontend

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.nnezh.typedast.*

/** V14 for two runs with equal inputs and profiles. An internal error is not comparable. */
internal fun assertSameResult(first: FrontendResult, second: FrontendResult) {
    when (first) {
        is FrontendResult.Success -> {
            val other = second as? FrontendResult.Success ?: fail("Expected success, got $second")
            assertSameProgram(first.program, other.program)
            assertSameWarnings(first.warnings, other.warnings)
        }
        is FrontendResult.Failure -> {
            val other = second as? FrontendResult.Failure ?: fail("Expected failure, got $second")
            // The category determines both the stage and the code.
            assertEquals(first.errors.toList(), other.errors.toList(), "errors")
            assertSameWarnings(first.warnings, other.warnings)
        }
        is FrontendResult.InternalError -> fail("Internal error: ${first.message}")
    }
}

/** Equal stage, code, message and origin in the same order, including repeats. */
internal fun assertSameWarnings(first: List<Warning>, second: List<Warning>) = assertEquals(first, second, "warnings")

/** Equal trees up to the numbers of symbols and the names of synthetic variables. TypedProgram has validated both. */
internal fun assertSameProgram(first: TypedProgram, second: TypedProgram) = ProgramComparison().compare(first, second)

/**
 * One synchronous walk pairs the declarations and compares everything except references.
 * References are checked after it, when forward targets have their pairs too.
 */
private class ProgramComparison {
    // The type of an ID is its category, so these two maps hold five separate bijections.
    private val pairs = hashMapOf<SymbolId, SymbolId>()
    private val reverse = hashMapOf<SymbolId, SymbolId>()
    private val references = mutableListOf<() -> Unit>()

    fun compare(a: TypedProgram, b: TypedProgram) {
        each(a.types, b.types, "types", ::definition)
        each(a.globals, b.globals, "globals", ::expression)
        each(a.functions, b.functions, "functions") { x, y ->
            function(x.symbol, y.symbol)
            same(x.origin, y.origin, "function origin")
            each(x.parameters, y.parameters, "parameters", ::variable)
            expression(x.body, y.body)
        }
        each(a.externals, b.externals, "externals") { x, y ->
            function(x.symbol, y.symbol)
            same(x.origin, y.origin, "external origin")
        }
        references.forEach { it() }
    }

    private fun same(a: Any?, b: Any?, what: String) = assertEquals(a, b, what)

    private fun <T> each(a: List<T>, b: List<T>, what: String, compare: (T, T) -> Unit) {
        same(a.size, b.size, "number of $what")
        a.zip(b).forEach { (x, y) -> compare(x, y) }
    }

    private fun declare(a: Symbol<*>, b: Symbol<*>) {
        same(a.id.javaClass, b.id.javaClass, "category")
        assertTrue(pairs.put(a.id, b.id) == null && reverse.put(b.id, a.id) == null) { "repeated declaration ${a.id}, ${b.id}" }
    }

    private fun reference(a: Symbol<*>, b: Symbol<*>, what: String) = reference(a.id, b.id, what)

    private fun reference(a: SymbolId, b: SymbolId, what: String) {
        references += { same(pairs[a] ?: fail<SymbolId>("$what has no declaration"), b, "$what target") }
    }

    private fun definition(a: TypeDefinition, b: TypeDefinition) {
        same(a.javaClass, b.javaClass, "definition")
        declare(a.symbol, b.symbol)
        same(a.symbol.name, b.symbol.name, "type name")
        same(a.symbol.origin, b.symbol.origin, "type symbol origin")
        same(a.origin, b.origin, "type origin")
        when (a) {
            is ProductDefinition -> {
                b as ProductDefinition
                same(a.mutable, b.mutable, "mutable")
                each(a.fields, b.fields, "fields", ::field)
            }
            is SumDefinition -> each(a.variants, (b as SumDefinition).variants, "variants") { x, y ->
                declare(x, y)
                same(x.name, y.name, "variant name")
                same(x.origin, y.origin, "variant origin")
                each(x.fields, y.fields, "payload", ::field)
            }
        }
    }

    private fun field(a: FieldSymbol, b: FieldSymbol) {
        declare(a, b)
        same(a.name, b.name, "field name")
        same(a.origin, b.origin, "field origin")
        type(a.type, b.type)
        val x = a.owner
        val y = b.owner
        same(x.javaClass, y.javaClass, "field owner")
        when (x) {
            is FieldOwner.Product -> reference(x.type, (y as FieldOwner.Product).type, "owner")
            is FieldOwner.Variant -> reference(x.variant, (y as FieldOwner.Variant).variant, "owner")
        }
    }

    private fun function(a: FunctionSymbol, b: FunctionSymbol) {
        declare(a, b)
        same(a.name, b.name, "function name")
        same(a.origin, b.origin, "function symbol origin")
        each(a.parameterTypes, b.parameterTypes, "parameter types", ::type)
        type(a.returnType, b.returnType)
    }

    private fun variable(a: VariableSymbol, b: VariableSymbol) {
        declare(a, b)
        val generated = a.origin is NodeOrigin.Synthetic && b.origin is NodeOrigin.Synthetic
        if (!generated) same(a.name, b.name, "variable name")
        same(a.origin, b.origin, "variable origin")
        same(a.kind, b.kind, "variable kind")
        same(a.isReassignable, b.isReassignable, "isReassignable")
        type(a.type, b.type)
    }

    private fun type(a: ExpressionType, b: ExpressionType) {
        same(a.javaClass, b.javaClass, "type")
        when (a) {
            is ArrayType -> type(a.elementType, (b as ArrayType).elementType)
            is ProductType -> reference(a.symbol, (b as ProductType).symbol, "type")
            is SumType -> reference(a.symbol, (b as SumType).symbol, "type")
            IntType, LongType, DoubleType, BooleanType, StringType, UnitType, NeverType -> Unit
        }
    }

    private fun initializers(a: List<FieldInitializer>, b: List<FieldInitializer>) = each(a, b, "initializers") { x, y ->
        reference(x.field, y.field, "field")
        same(x.origin, y.origin, "initializer origin")
        expression(x.value, y.value)
    }

    private fun target(a: TypedLValue, b: TypedLValue) {
        same(a.javaClass, b.javaClass, "assignment target")
        same(a.origin, b.origin, "assignment target origin")
        type(a.type, b.type)
        when (a) {
            is VariableTarget -> reference(a.symbol, (b as VariableTarget).symbol, "variable")
            is FieldTarget -> {
                b as FieldTarget
                reference(a.root, b.root, "variable")
                each(a.path, b.path, "path") { x, y -> reference(x, y, "field") }
            }
            is ArrayElementTarget -> {
                b as ArrayElementTarget
                expression(a.array, b.array)
                expression(a.index, b.index)
            }
        }
    }

    private fun pattern(a: TypedPattern, b: TypedPattern) {
        same(a.javaClass, b.javaClass, "pattern")
        same(a.origin, b.origin, "pattern origin")
        when (a) {
            is ValuePattern -> expression(a.value, (b as ValuePattern).value)
            is VariantPattern -> {
                b as VariantPattern
                reference(a.variant, b.variant, "variant")
                each(a.bindings, b.bindings, "bindings") { x, y ->
                    reference(x.field, y.field, "field")
                    same(x.origin, y.origin, "binding origin")
                    variable(x.variable, y.variable)
                }
            }
            is ElsePattern -> Unit
        }
    }

    private fun expression(a: TypedExpression, b: TypedExpression) {
        same(a.javaClass, b.javaClass, "node")
        same(a.origin, b.origin, "${a.javaClass.simpleName} origin")
        type(a.type, b.type)
        when (a) {
            is IntLiteral -> same(a.value, (b as IntLiteral).value, "Int value")
            is LongLiteral -> same(a.value, (b as LongLiteral).value, "Long value")
            is DoubleLiteral -> {
                b as DoubleLiteral
                // All NaN are equal here, and the zeros differ.
                assertTrue(java.lang.Double.compare(a.value, b.value) == 0) { "Double value: ${a.value}, ${b.value}" }
            }
            is BooleanLiteral -> same(a.value, (b as BooleanLiteral).value, "Boolean value")
            is StringLiteral -> same(a.value, (b as StringLiteral).value, "String value")
            is UnitLiteral -> Unit
            is VariableReference -> reference(a.symbol, (b as VariableReference).symbol, "variable")
            is DeclarationExpression -> {
                b as DeclarationExpression
                expression(a.initializer, b.initializer)
                variable(a.symbol, b.symbol)
            }
            is StaticArrayDeclaration -> {
                b as StaticArrayDeclaration
                same(a.size, b.size, "array size")
                val x = a.initializer
                val y = b.initializer
                same(x.javaClass, y.javaClass, "array initializer")
                same(x.origin, y.origin, "array initializer origin")
                if (x is Explicit) each(x.elements, (y as Explicit).elements, "elements", ::expression)
                variable(a.symbol, b.symbol)
            }
            is AssignmentExpression -> {
                b as AssignmentExpression
                target(a.target, b.target)
                expression(a.value, b.value)
            }
            is BlockExpression -> each(a.expressions, (b as BlockExpression).expressions, "expressions", ::expression)
            is LoopExpression -> expression(a.body, (b as LoopExpression).body)
            is MatchExpression -> {
                b as MatchExpression
                expression(a.subject, b.subject)
                each(a.branches, b.branches, "branches") { x, y ->
                    same(x.origin, y.origin, "branch origin")
                    pattern(x.pattern, y.pattern)
                    expression(x.body, y.body)
                }
            }
            is ReturnExpression -> expression(a.value, (b as ReturnExpression).value)
            is BreakExpression -> expression(a.value, (b as BreakExpression).value)
            is DiscardExpression -> expression(a.value, (b as DiscardExpression).value)
            is CallExpression -> {
                b as CallExpression
                reference(a.target, b.target, "function")
                each(a.arguments, b.arguments, "arguments", ::expression)
            }
            is ProductConstruction -> {
                b as ProductConstruction
                reference(a.product.symbol, b.product.symbol, "type")
                initializers(a.initializers, b.initializers)
            }
            is SumConstruction -> {
                b as SumConstruction
                reference(a.sum.symbol, b.sum.symbol, "type")
                reference(a.variant, b.variant, "variant")
                initializers(a.initializers, b.initializers)
            }
            is UnaryExpression -> {
                b as UnaryExpression
                same(a.operation, b.operation, "operation")
                expression(a.operand, b.operand)
            }
            is BinaryExpression -> {
                b as BinaryExpression
                same(a.operation, b.operation, "operation")
                expression(a.left, b.left)
                expression(a.right, b.right)
            }
            is FieldAccess -> {
                b as FieldAccess
                expression(a.receiver, b.receiver)
                reference(a.field, b.field, "field")
            }
            is ArrayElementAccess -> {
                b as ArrayElementAccess
                expression(a.array, b.array)
                expression(a.index, b.index)
            }
        }
    }
}
