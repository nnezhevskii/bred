package org.nnezh.frontend

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class FrontendInputTest {
    @Test
    fun keepsUserSourceAndOptionalLibrarySeparate() {
        val user = FrontendInput("user.bred", "fun main(): Unit {}")
        val library = FrontendInput("stdlib.bred", "type Maybe<T> = Just<T>(value: T) | Nothing")
        val read = ExternalSignature("sensor", "read", emptyList(), ExternalType.Double)
        val standalone = FrontendEnvironment(null, listOf(read))
        val root = FrontendEnvironment(library, listOf(read))

        assertNull(standalone.standardLibrary)
        assertEquals(listOf(read), standalone.externals)
        assertEquals("stdlib.bred", root.standardLibrary?.sourceId)
        assertEquals(library.text, root.standardLibrary?.text)
        assertEquals("user.bred", user.sourceId)
        assertEquals("fun main(): Unit {}", user.text)
        assertSame(read, root.externals.single())
    }

    @Test
    fun snapshotsEveryListAndPreservesProfileOrderAndDuplicates() {
        val arguments = arrayOf<ExternalType>(ExternalType.Int, ExternalType.Long)
        val pair = ExternalType.Named("Pair", arguments.asList())
        val parameters = mutableListOf(ExternalType.Unit, ExternalType.Array(ExternalType.Unit), pair)
        val first = ExternalSignature("runtime", "emit", parameters, ExternalType.String)
        val second = ExternalSignature("custom", "emit", listOf(ExternalType.Boolean), ExternalType.Unit)
        val profile = mutableListOf(first, second, first)
        val environment = FrontendEnvironment(null, profile)

        arguments.reverse()
        parameters.clear()
        profile.clear()

        assertEquals(listOf(first, second, first), environment.externals)
        assertEquals("runtime", first.providerId)
        assertEquals("emit", first.name)
        assertEquals(ExternalType.String, first.returnType)
        val expectedPair = ExternalType.Named("Pair", listOf(ExternalType.Int, ExternalType.Long))
        assertEquals(listOf(ExternalType.Unit, ExternalType.Array(ExternalType.Unit), expectedPair), first.parameterTypes)
        assertThrows<UnsupportedOperationException> { (environment.externals as MutableList).clear() }
        assertThrows<UnsupportedOperationException> { (first.parameterTypes as MutableList).clear() }
        assertThrows<UnsupportedOperationException> { (pair.typeArguments as MutableList).clear() }
    }

    @Test
    fun permitsUserNamedNeverAndRequiresProviderId() {
        val type = ExternalType.Named("Never")
        assertEquals("Never", type.name)
        assertEquals(emptyList<ExternalType>(), type.typeArguments)
        assertThrows<IllegalArgumentException> { ExternalSignature("", "read", emptyList(), type) }
    }
}
