package org.nnezh.frontend

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.bred.common.ExternalFunctionSpecs.ExternalFunctionSpec
import org.nnezh.bred.common.TypeRef
import org.nnezh.typedast.*

class ExternalProfileTest {
    @Test
    fun externalRequestsShareConcreteTypesWithSource() {
        val library = FrontendInput(LIBRARY_FILE, "type Maybe<T> = Nothing | Just<T>(value: T)")
        val maybe = ExternalType.Named("Maybe", listOf(ExternalType.Int))
        val profile = FrontendEnvironment(library, listOf(
            ExternalSignature("reader", "fetch", emptyList(), maybe),
            ExternalSignature("sink", "save", listOf(ExternalType.Array(maybe)), ExternalType.Unit),
        ))
        for (text in listOf("fun f() {}", "fun f(): Maybe<Int> { return fetch() }")) {
            val source = FrontendInput(USER_FILE, text)
            val result = assertInstanceOf(FrontendResult.Success::class.java, buildProgram(source, profile))
            assertSameResult(result, buildProgram(source, profile))
            val program = result.program
            val sum = program.types.single() as SumDefinition
            assertEquals("Maybe_Int", sum.symbol.name)
            assertEquals(IntType, sum.variants.last().fields.single().type)
            val (fetch, save) = program.externals.map { it.symbol }
            assertSame(sum.symbol, (fetch.returnType as SumType).symbol)
            assertEquals(listOf(ArrayType(SumType(sum.symbol))), save.parameterTypes)
            if ("fetch" in text) {
                assertSame(fetch, program.function("f").calls().single().target)
                assertSame(sum.symbol, (program.function("f").symbol.returnType as SumType).symbol)
            }
        }
    }

    private val int = TypeRef("Int")
    private val string = TypeRef("String")
    private val read = ExternalFunctionSpec("read", listOf(int), int)

    @Test
    fun environmentResolvesLibraryAndUserSymbolsInProfileOrder() {
        val source = FrontendInput(USER_FILE, "type Never() fun f(): Never { return read(1) }")
        val library = FrontendInput(LIBRARY_FILE, "type State = Open | Closed")
        val state = ExternalType.Named("State")
        val types = listOf(
            ExternalType.Long, ExternalType.Boolean, ExternalType.String, ExternalType.Double,
            ExternalType.Unit, ExternalType.Array(ExternalType.Unit), ExternalType.Array(state),
        )
        val profile = FrontendEnvironment(library, listOf(
            ExternalSignature("io", "write", types, state),
            ExternalSignature("device", "read", listOf(ExternalType.Int), ExternalType.Named("Never")),
        ))
        val result = assertInstanceOf(FrontendResult.Success::class.java, buildProgram(source, profile))
        assertSameResult(result, buildProgram(source, profile))
        val program = result.program
        val (write, read) = program.externals.map { it.symbol }
        assertEquals(NodeOrigin.External("io"), write.origin)
        assertEquals(NodeOrigin.External("device"), read.origin)
        val sum = SumType(program.types.first().symbol)
        assertEquals(listOf(LongType, BooleanType, StringType, DoubleType, UnitType, ArrayType(UnitType), ArrayType(sum)),
            write.parameterTypes)
        assertSame(sum.symbol, (write.returnType as SumType).symbol)
        assertSame(program.types.last().symbol, (read.returnType as ProductType).symbol)
        assertSame(read, program.function("f").calls().single().target)
    }

    @Test
    fun namedTypesCannotDisguiseBuiltInsOrHideBadArguments() {
        val input = FrontendInput(USER_FILE, "type Box<T>(x: T)")
        fun check(type: ExternalType, code: DiagnosticCode) {
            val signature = ExternalSignature("io", "make", emptyList(), ExternalType.Array(type))
            environmentError(buildProgram(input, FrontendEnvironment(null, listOf(signature))), code, "io")
        }
        check(ExternalType.Named("Int"), DiagnosticCode.INVALID_EXTERNAL_SIGNATURE)
        check(ExternalType.Named("Array", listOf(ExternalType.Int)), DiagnosticCode.INVALID_EXTERNAL_SIGNATURE)
        check(ExternalType.Named("Ghost"), DiagnosticCode.UNKNOWN_EXTERNAL_TYPE)
        check(ExternalType.Named("Box", listOf(ExternalType.Named("Box"))), DiagnosticCode.EXTERNAL_TYPE_ARITY_MISMATCH)
    }

    @Test
    fun profileErrorsIdentifyTheProviderBeforeBodyAnalysis() {
        fun error(code: DiagnosticCode, spec: ExternalFunctionSpec) {
            val result = buildProgram(
                "type Box<T>(x: T) fun f() { missing() }",
                externals = listOf(spec), providers = listOf("device"),
            )
            environmentError(result, code, "device")
        }
        error(DiagnosticCode.UNKNOWN_EXTERNAL_TYPE, read.copy(result = TypeRef("Array", listOf(TypeRef("Ghost")))))
        error(DiagnosticCode.EXTERNAL_TYPE_ARITY_MISMATCH, read.copy(args = listOf(TypeRef("Box"))))
        error(DiagnosticCode.EXTERNAL_TYPE_ARITY_MISMATCH, read.copy(result = TypeRef("Array")))
        error(DiagnosticCode.INVALID_EXTERNAL_SIGNATURE, read.copy(name = "bad-name"))
    }

    @Test
    fun resultAndProviderDoNotDistinguishExternalKeys() {
        val pair = listOf(int, string)
        val first = read.copy(args = pair)
        val second = read.copy(args = pair.reversed())
        val result = buildProgram("fun f() {}", externals = listOf(first, second, first.copy(result = string)),
            providers = listOf("a", "b", "c"))
        environmentError(result, DiagnosticCode.DUPLICATE_EXTERN_SIGNATURE, "c")
        val valid = buildProgram("fun f() {}", externals = listOf(first, second))
        val functions = assertInstanceOf(FrontendResult.Success::class.java, valid).program.externals
        assertEquals(listOf(listOf(IntType, StringType), listOf(StringType, IntType)), functions.map { it.symbol.parameterTypes })
    }

    @Test
    fun userCollisionIgnoresResultAndResolvesArrayParameters() {
        val result = buildProgram("type Item() fun read(x: Item[]): String { return \"ok\" }",
            externals = listOf(read.copy(args = listOf(TypeRef("Array", listOf(TypeRef("Item")))))))
        val error = assertInstanceOf(FrontendResult.Failure::class.java, result).errors.single()
        assertEquals(DiagnosticCode.REDEFINE_FUNCTION, error.category)
        assertEquals(DiagnosticStage.SEMANTIC_ANALYSIS, error.stage)
        assertEquals(USER_FILE, (error.origin as NodeOrigin.Source).span.file)
    }

    @Test
    fun standardOverloadsKeepTheirOrderAndTargets() {
        val source = """
            fun main() {
                doubleToString(1.0, "x", 1)
                val s: String = doubleToString(1.0)
            }
        """.trimIndent()
        val program = assertInstanceOf(FrontendResult.Success::class.java, buildProgram(source)).program
        val targets = program.externals.map { it.symbol }.filter { it.name == "doubleToString" }
        assertEquals(listOf(listOf(DoubleType, StringType, IntType), listOf(DoubleType)), targets.map { it.parameterTypes })
        val calls = program.function("main").calls()
        assertEquals(2, calls.size)
        targets.indices.forEach { assertSame(targets[it], calls[it].target) }
    }

    private fun environmentError(result: FrontendResult, code: DiagnosticCode, provider: String) {
        val error = assertInstanceOf(FrontendResult.Failure::class.java, result).errors.single()
        assertEquals(DiagnosticStage.ENVIRONMENT, error.stage)
        assertEquals(code, error.category)
        assertEquals(NodeOrigin.External(provider), error.origin)
        assertTrue(error.message.isNotBlank())
    }
}
