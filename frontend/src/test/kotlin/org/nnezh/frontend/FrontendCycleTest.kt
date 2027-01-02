package org.nnezh.frontend

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.typedast.*

class FrontendCycleTest {
    @Test
    fun unusedNodeRequiresTheConcreteMaybePayload() {
        assertCycle("type Maybe<T> = Nothing | Just<T>(value: T)\ntype Node(next: Maybe<Node>)", "Node", "Maybe_Node")
    }

    @Test
    fun pathsCloseInEdgeOrderWithoutThePrefix() {
        assertCycle("type A(a: A)", "A")
        assertCycle("type Root(a: A) type A(c: C) type B(a: A) type C = Empty | More(b: B)", "A", "C", "B")
    }

    private fun assertCycle(source: String, vararg names: String) {
        val result = buildProgram(source)
        val error = assertInstanceOf(FrontendResult.Failure::class.java, result).errors.single()
        assertEquals(DiagnosticCode.CYCLIC_VALUE_LAYOUT, error.category)
        assertEquals(DiagnosticStage.TYPE_RESOLUTION, error.stage)
        assertEquals(USER_FILE, (error.origin as NodeOrigin.Source).span.file)
        val path = Regex("[A-Za-z_][A-Za-z_0-9]*").findAll(error.message).map { it.value }
            .filter { it in names || it == "Root" }.toList()
        assertTrue(names.indices.any { start ->
            val rotated = names.drop(start) + names.take(start)
            path == rotated + rotated.first()
        }, error.message)
    }

    @Test
    fun arrayBreaksTheLayoutCycle() {
        val result = buildProgram("type Node(kids: Array<Node>)")
        val node = assertInstanceOf(FrontendResult.Success::class.java, result).program.types.single() as ProductDefinition
        assertEquals(ArrayType(ProductType(node.symbol)), node.fields.single().type)
    }

    @Test
    fun duplicateIdBeforeACyclicDefinitionIsABuilderDefect() {
        val origin = NodeOrigin.Source(SourceSpan(USER_FILE, Position(1, 1, 0), Position(1, 2, 1)))
        val first = TypeSymbol(TypeId(1), "First", origin)
        val second = TypeSymbol(first.id, "Second", origin)
        val field = FieldSymbol(FieldId(1), "self", ProductType(second), FieldOwner.Product(second), origin)
        val definitions = listOf(
            ProductDefinition(first, emptyList(), false, origin),
            ProductDefinition(second, listOf(field), false, origin),
        )
        val result = frontendBoundary {
            val error = checkNotNull(valueLayoutError(definitions))
            FrontendResult.Failure(NonEmpty(listOf(error)), emptyList())
        }
        val defect = assertInstanceOf(FrontendResult.InternalError::class.java, result)
        assertTrue("Duplicate TypeId" in defect.message)
    }

    @Test
    fun templateRecursionStillStopsAtSpecialization() {
        for (next in listOf("Node<T>", "Node<Array<T>>", "Array<Node<T>>")) {
            val phases = mutableListOf<FrontendPhase>()
            val result = buildProgram("type Node<T>(next: $next) fun f(n: Node<Int>) {}", onPhase = phases::add)
            val error = assertInstanceOf(FrontendResult.Failure::class.java, result).errors.single()
            assertEquals(DiagnosticCode.RECURSIVE_TYPE_SPECIALIZATION, error.category)
            assertEquals(DiagnosticStage.MONOMORPHIZATION, error.stage)
            assertEquals(FrontendPhase.R2, phases.last())
        }
    }
}
