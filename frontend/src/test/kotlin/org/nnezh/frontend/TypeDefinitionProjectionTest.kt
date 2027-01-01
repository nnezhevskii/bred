package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.nnezh.typedast.*
import java.util.Collections
import java.util.IdentityHashMap

class TypeDefinitionProjectionTest {
    private val maybe = "type Maybe<T> = Nothing | Just<T>(value: T)"

    @Test
    fun productKeepsFieldOrderTypesAndOwner() {
        val text = """
            type mut Line(from: Point, tags: Array<Array<String>>, l: Long, d: Double, b: Boolean, u: Unit)
            type Point(y: Int, x: Int)
            type Empty()
        """.trimIndent()
        val types = definitions(text)
        assertEquals(listOf("Line", "Point", "Empty"), types.map { it.symbol.name })
        val (line, point, empty) = types.map { it as ProductDefinition }

        assertEquals(listOf(true, false, false), listOf(line, point, empty).map { it.mutable })
        assertEquals(
            listOf(
                "from" to ProductType(point.symbol),
                "tags" to ArrayType(ArrayType(StringType)),
                "l" to LongType, "d" to DoubleType, "b" to BooleanType, "u" to UnitType,
            ),
            line.fields.map { it.name to it.type },
        )
        // The forward reference and the definition share one symbol.
        assertSame(point.symbol, (line.fields.first().type as ProductType).symbol)
        assertEquals(listOf("y" to IntType, "x" to IntType), point.fields.map { it.name to it.type })
        assertTrue(empty.fields.isEmpty())
        for (product in listOf(line, point)) for (field in product.fields) {
            assertSame(product.symbol, (field.owner as FieldOwner.Product).type)
        }

        text.assertSource(text.lines()[0], line.origin)
        text.assertSource("Line", line.symbol.origin)
        text.assertSource("from", line.fields[0].origin)
        assertEquals(listOf(TypeId(1), TypeId(2), TypeId(3)), types.map { it.symbol.id })
        assertEquals((1..8).map(::FieldId), (line.fields + point.fields).map { it.id })
    }

    @Test
    fun equalPayloadNamesBelongToTheirOwnVariants() {
        val text = "type S = None | A(value: Int) | B(value: Int, next: Array<S>)\ntype R = None | C(s: S)"
        val (s, r) = definitions(text).map { it as SumDefinition }
        assertEquals(listOf("None", "A", "B"), s.variants.map { it.name })
        assertEquals(listOf("None", "C"), r.variants.map { it.name })
        val (none, a, b) = s.variants
        assertTrue(none.fields.isEmpty())
        assertEquals(listOf("value" to IntType), a.fields.map { it.name to it.type })
        assertEquals(listOf("value" to IntType, "next" to ArrayType(SumType(s.symbol))), b.fields.map { it.name to it.type })
        assertEquals(SumType(s.symbol), r.variants[1].fields.single().type)

        val variants = s.variants + r.variants
        assertEquals((1..5).map(::VariantId), variants.map { it.id })
        for (variant in variants) for (field in variant.fields) assertEquals(FieldOwner.Variant(variant.id), field.owner)
        val fields = variants.flatMap { it.fields }
        assertEquals(fields.size, fields.map { it.id }.toSet().size)

        text.assertSource("None", none.origin)
        text.assertSource("A", a.origin, text.indexOf("A("))
        text.assertSource("value", b.fields[0].origin, text.indexOf("value", text.indexOf("B(")))
    }

    @Test
    fun specializedSumIsConcreteAndPointsToItsTemplate() {
        val user = "fun f(a: Maybe<Int>, b: Maybe<Double>, c: Maybe<Int>): Unit {}"
        val types = definitions(user, maybe).map { it as SumDefinition }
        assertEquals(2, types.size)
        assertEquals(listOf(IntType, DoubleType), types.map { it.variants[1].fields.single().type })
        assertEquals(2, types.map { it.symbol }.toSet().size)
        assertEquals(4, types.flatMap { it.variants }.toSet().size)
        for (type in types) {
            assertFalse(type.symbol.name == "Maybe")
            val (nothing, just) = type.variants
            assertEquals(listOf("Nothing", "Just"), listOf(nothing.name, just.name))
            assertTrue(nothing.fields.isEmpty())
            val value = just.fields.single()
            assertEquals("value", value.name)
            assertEquals(FieldOwner.Variant(just.id), value.owner)

            maybe.assertSource(maybe, type.origin, file = LIBRARY_FILE)
            maybe.assertSource("Maybe", type.symbol.origin, file = LIBRARY_FILE)
            maybe.assertSource("Nothing", nothing.origin, file = LIBRARY_FILE)
            maybe.assertSource("Just", just.origin, file = LIBRARY_FILE)
            maybe.assertSource("value", value.origin, file = LIBRARY_FILE)
        }
    }

    @Test
    fun typeNeededOnlyByAnUnusedFieldIsDefined() {
        val (holder, sum) = definitions("type Holder(m: Maybe<Int>)", maybe)
        assertEquals(SumType(sum.symbol), (holder as ProductDefinition).fields.single().type)
        assertInstanceOf(SumDefinition::class.java, sum)
    }

    @Test
    fun positionalPayloadTakesItsPlaceFromTheVariant() {
        val text = "type Pair = Nope | Both<Int, String>"
        val both = (definitions(text).single() as SumDefinition).variants[1]
        assertEquals(listOf("value0" to IntType, "value1" to StringType), both.fields.map { it.name to it.type })
        text.assertSource("Both", both.origin)
        for (field in both.fields) {
            val origin = assertInstanceOf(NodeOrigin.Synthetic::class.java, field.origin)
            text.assertSpan("Both<Int, String>", origin.span)
        }
    }

    @Test
    fun builtInAndArrayTypesHaveNoDefinition() {
        assertTrue(definitions("fun f(a: Int, b: Array<Long>): String { return \"\" }").isEmpty())
        assertTrue(definitions("fun f(a: Int): Int { return a }", maybe).isEmpty())
    }

    @Test
    fun userTypeNamedNeverIsNominal() {
        val (never, holder) = definitions("type Never()\ntype Holder(n: Never)").map { it as ProductDefinition }
        assertEquals(ProductType(never.symbol), holder.fields.single().type)
    }

    @Test
    fun definitionsKeepNoLegacyDataAndShareNothingBetweenRuns() {
        val source = "type Box<T>(value: T)\ntype mut P(m: Maybe<Box<Int>>, all: Array<Box<Int>>)"
        val first = definitions(source, maybe)
        val packages = reachable(first).map { it.javaClass.packageName }.toSet()
        assertEquals(setOf("org.nnezh.typedast"), packages.filter { it.startsWith("org.nnezh") }.toSet())

        val second = definitions(source, maybe)
        assertEquals(first.map { it.symbol.id }, second.map { it.symbol.id })
        assertEquals(first.map { it.symbol.name }, second.map { it.symbol.name })
        assertTrue(first.zip(second).none { (a, b) -> a === b || a.symbol === b.symbol })
    }

    /** The model validator also checks owners, unique IDs and that each reference has a definition. */
    private fun definitions(source: String, library: String? = null): List<TypeDefinition> =
        buildTypes(source, library).getOrElse { error(it.errors.joinToString()) }
            .also { assertEquals(it, TypedProgram(it, emptyList(), emptyList(), emptyList()).types) }

    private fun String.assertSource(covered: String, origin: NodeOrigin, at: Int = indexOf(covered), file: String = USER_FILE) =
        assertSpan(covered, assertInstanceOf(NodeOrigin.Source::class.java, origin).span, at, file)

    private fun String.assertSpan(covered: String, span: SourceSpan, at: Int = indexOf(covered), file: String = USER_FILE) {
        assertEquals(Triple(file, at, covered), Triple(span.file, span.start.offset, substring(span.start.offset, span.end.offset)))
        val line = take(at).count { it == '\n' } + 1
        val column = at - (lastIndexOf('\n', at - 1).takeIf { at > 0 } ?: -1)
        assertEquals(line to column, span.start.line to span.start.column)
    }

    /** Follows fields of Bred classes and elements of collections. */
    private fun reachable(root: Any): Set<Any> {
        val seen = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
        fun visit(value: Any?) {
            if (value == null || !seen.add(value)) return
            if (value is Iterable<*>) value.forEach(::visit)
            if (!value.javaClass.name.startsWith("org.nnezh")) return
            generateSequence<Class<*>>(value.javaClass) { it.superclass }.takeWhile { it.name.startsWith("org.nnezh") }
                .flatMap { it.declaredFields.asSequence() }
                .filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }
                .forEach { it.isAccessible = true; visit(it.get(value)) }
        }
        visit(root)
        return seen
    }
}
