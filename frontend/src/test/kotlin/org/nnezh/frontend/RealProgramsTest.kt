package org.nnezh.frontend

import arrow.core.getOrElse
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.nnezh.bred.common.ExternalFunctionSpecs
import org.nnezh.bred.common.ExternalFunctionSpecs.ExternalFunctionSpec
import org.nnezh.bred.common.TypeNames
import org.nnezh.bred.common.TypeRef
import org.nnezh.lexer.readSource
import org.nnezh.typedast.*
import org.opentest4j.AssertionFailedError
import java.nio.file.Path

/**
 * Whole programs on the isolated route. A published [TypedProgram] has passed every check of the model,
 * so these tests look at the selected functions, targets and bindings.
 */
class RealProgramsTest {
    private val stdlib = read("stdlib.bred")
    private val standard = ExternalFunctionSpecs.specs

    private fun read(path: String) = readSource(Path.of(path)).getOrElse { error(it.message) }

    private fun build(
        source: String,
        library: String? = null,
        externals: List<ExternalFunctionSpec> = standard,
        providers: List<String> = externals.map { RUNTIME },
    ): FrontendResult.Success {
        return when (val result = buildProgram(source, library, externals, providers)) {
            is FrontendResult.Success -> result
            is FrontendResult.Failure -> error(result.errors.joinToString())
            is FrontendResult.InternalError -> error(result.message)
        }
    }

    private fun failure(source: String, library: String? = null): String =
        checkNotNull(prepareSession(source, library).leftOrNull()) { "Accepted $source" }.single()

    private val a = """
        fun id<T>(x: T): T { return x }

        fun main() {
            val a: Int = id<Int>(42)
            val b: Double = id<Double>(3.14)
            val c: Int = id<Int>(100)
        }
    """.trimIndent()

    private val b = """
        fun extract(m: Maybe<Int>): Int {
            var result: Int = 0
            when (m) {
                Just(x) -> { result = x }
                Nothing -> { result = -1 }
            }
            return result
        }
    """.trimIndent()

    private val shadowing = "fun f(x: Int): Int { if (true) { var x: Int = 1 x = x + 2 } return x }"
    private val flex = read("examples/type_system_flex.bred")
    private val radar = read("test-fixtures/deploymentHealthRadar.bred")
    private val sensor = "fun main(): Int { return sensor(7) }"
    private val withSensor = standard + ExternalFunctionSpec("sensor", listOf(TypeRef(TypeNames.INT)), TypeRef(TypeNames.INT))

    private fun TypedProgram.external(name: String, vararg parameters: ValueType): FunctionSymbol =
        externals.single { it.symbol.name == name && it.symbol.parameterTypes == parameters.toList() }.symbol

    /** The concrete function of a template or an instance. The suffix of its name is an internal detail. */
    private fun TypedProgram.concrete(name: String, vararg parameters: ValueType): FunctionDefinition =
        functions.single { it.symbol.name.startsWith("${name}_") && it.symbol.parameterTypes == parameters.toList() }

    private fun TypedProgram.sum(name: String) = types.single { it.symbol.name == name } as SumDefinition

    private fun FunctionDefinition.steps() = (body as BlockExpression).expressions

    private fun FunctionDefinition.matches() = body.subtree().filterIsInstance<MatchExpression>().toList()

    private fun MatchBranch.variant() = pattern as VariantPattern

    private fun symbol(value: TypedExpression) = (value as VariableReference).symbol

    /** Compares declarations in evaluation order. An equal name or signature is not enough. */
    private fun assertCalls(function: FunctionDefinition, vararg targets: FunctionSymbol) {
        val calls = function.calls()
        val names = "${function.symbol.name} calls ${calls.map { it.target.name }}"
        assertEquals(targets.size, calls.size, names)
        targets.zip(calls).forEach { (target, call) -> assertTarget(target, call) }
    }

    // A, B and shadowing

    @Test
    fun preparationRunsOncePerProgram() {
        val phases = mutableListOf<FrontendPhase>()
        val expected = listOf(
            FrontendPhase.R0, FrontendPhase.TYPE_ARGUMENTS, FrontendPhase.C0, FrontendPhase.R1,
            FrontendPhase.C1, FrontendPhase.R2, FrontendPhase.C2, FrontendPhase.R3,
            FrontendPhase.ANALYSIS, FrontendPhase.BUILD,
        )
        for ((source, library) in listOf(a to null, b to stdlib)) {
            phases.clear()
            assertInstanceOf(FrontendResult.Success::class.java, buildProgram(source, library, onPhase = phases::add))
            assertEquals(expected, phases)
        }

        phases.clear()
        val bad = "type Box<T>(x: T) type Holder(b: Box)"
        assertInstanceOf(FrontendResult.Failure::class.java, buildProgram(bad, onPhase = phases::add))
        assertEquals(listOf(FrontendPhase.R0, FrontendPhase.TYPE_ARGUMENTS), phases)
    }

    @Test
    fun programAIsTheSameWithAndWithoutTheLibrary() {
        for (library in listOf(null, stdlib)) {
            val program = build(a, library).program
            // An unused Maybe of the library is a template and leaves no type.
            assertTrue(program.types.isEmpty())
            val own = program.functions.filter { (it.origin as NodeOrigin.Source).span.file == USER_FILE }
            assertEquals(3, own.size)
            val int = program.concrete("id", IntType)
            val double = program.concrete("id", DoubleType)
            assertEquals(setOf("main", int.symbol.name, double.symbol.name), own.map { it.symbol.name }.toSet())
            for (id in listOf(int, double)) {
                assertSame(id.parameter("x"), symbol((id.steps().single() as ReturnExpression).value))
            }
            val main = program.function("main")
            assertCalls(main, int.symbol, double.symbol, int.symbol)
            assertEquals(4, main.steps().size)
            val exit = main.steps().last() as ReturnExpression
            assertTrue(exit.value is UnitLiteral && exit.origin is NodeOrigin.Synthetic)
        }
    }

    @Test
    fun programBUsesMaybeOfTheLibrary() {
        val program = build(b, stdlib).program
        val sum = program.types.single() as SumDefinition
        assertEquals(LIBRARY_FILE, (sum.origin as NodeOrigin.Source).span.file)
        val extract = program.function("extract")
        assertEquals(listOf(SumType(sum.symbol)), extract.symbol.parameterTypes)
        assertEquals(NeverType, extract.body.type)
        val (declaration, match, returned) = extract.steps().also { assertEquals(3, it.size) }
        val result = (declaration as DeclarationExpression).symbol
        match as MatchExpression
        assertEquals(UnitType, match.type)
        assertSame(extract.parameter("m"), symbol(match.subject))
        val (just, nothing) = match.branches.also { assertEquals(2, it.size) }
        assertSame(sum.variants.single { it.name == "Just" }, just.variant().variant)
        assertSame(sum.variants.single { it.name == "Nothing" }, nothing.variant().variant)
        assertTrue(nothing.variant().bindings.isEmpty())
        val x = just.variant().bindings.single()
        assertEquals("value" to IntType, x.field.name to x.variable.type)
        val writes = extract.assignments()
        assertSame(x.variable, symbol(writes.first().value))
        assertEquals(listOf(result, result), writes.map { (it.target as VariableTarget).symbol })
        assertSame(result, symbol((returned as ReturnExpression).value))
        assertTrue(extract.calls().isEmpty())
    }

    @Test
    fun maybeIsNotImplicit() {
        assertEquals("Unknown type 'Maybe'", failure(b))
        assertEquals("Unknown type 'Maybe'", failure(radar))
        for (call in listOf("Nothing()", "Just<Int>(1)")) {
            assertTrue("FUNCTION_NOT_FOUND" in failure("fun f() { val x: Int = $call }"), call)
        }
        // The name is free, so a program may declare its own type.
        val own = build("type Maybe<T> = Nothing | Just<T>(value: T)\n$b").program
        assertEquals(USER_FILE, (own.types.single().origin as NodeOrigin.Source).span.file)
        assertEquals(SumType(own.types.single().symbol), own.function("extract").parameter("m").type)
    }

    @Test
    fun shadowedParameterIsReadAgainAfterTheBlock() {
        val result = build(shadowing)
        val f = result.program.function("f")
        val parameter = f.parameter("x")
        val local = f.declaration("x").symbol
        assertNotEquals(parameter.id, local.id)
        val write = f.assignments().single()
        assertSame(local, (write.target as VariableTarget).symbol)
        assertSame(local, symbol((write.value as BinaryExpression).left))
        assertSame(parameter, symbol((f.steps().last() as ReturnExpression).value))
        val warning = result.warnings.single()
        assertEquals(DiagnosticCode.VARIABLE_OVERSHADOW, warning.category)
        assertEquals(place(shadowing, USER_FILE, "x", shadowing.indexOf("x: Int =")), warning.origin)
        assertEquals(local.origin, warning.origin)
    }

    // type_system_flex

    @Test
    fun instancesAndTemplatesOfTheTypeExampleHaveConcreteTargets() {
        val result = build(flex, stdlib)
        assertTrue(result.warnings.isEmpty())
        val program = result.program
        assertEquals(listOf("Signal", "Strategy", "Verdict"), program.types.map { it.symbol.name })
        val (signal, strategy, verdict) = program.types.map { ProductType(it.symbol) }
        val println = program.external("println", StringType)
        val intText = program.external("intToString", IntType)
        val longText = program.external("longToString", LongType)
        val doubleText = program.external("doubleToString", DoubleType)
        val time = program.external("currentTimeMillis")
        val random = program.external("random", IntType, IntType)
        fun plain(name: String) = program.function(name).symbol
        fun of(name: String, vararg types: ValueType) = program.concrete(name, *types).symbol

        // Methods of instances are functions with a signature for their own type.
        assertCalls(program.concrete("describe", IntType), intText)
        assertCalls(program.concrete("describe", signal), *Array(5) { intText }, plain("boolText"), longText)
        assertCalls(program.concrete("describe", strategy), intText, longText, doubleText)
        assertCalls(program.concrete("describe", verdict), intText, intText, longText)
        assertCalls(program.concrete("hashOf", IntType), time)
        assertCalls(program.concrete("evolve", signal, IntType), random, random, plain("clampInt"))
        for (type in listOf(signal, strategy, verdict)) assertCalls(program.concrete("hashOf", type))

        // Ordinary functions, including those of the library.
        assertCalls(program.function("printInt"), intText, println)
        assertCalls(program.function("printLong"), longText, println)
        assertCalls(program.function("printDouble"), doubleText, println)
        assertCalls(program.function("banner"), println, println)
        assertCalls(program.function("makeSignal"), random, time)
        assertCalls(program.function("recalibrate"), plain("clampInt"))
        assertCalls(program.function("maxRisk"), plain("riskOf"))
        assertCalls(program.function("makeStrategy"), plain("confidenceFrom"))
        for (name in listOf("boolText", "clampInt", "riskOf", "confidenceFrom")) assertCalls(program.function(name))

        // Every template calls the method and the template of its own type.
        for (type in listOf(signal, strategy, verdict, IntType)) {
            val items = ArrayType(type)
            val scoreOf = of("scoreOf", type)
            val hashOf = of("hashOf", type)
            val describe = of("describe", type)
            val outranks = of("outranks", type, type)
            assertCalls(program.function(scoreOf.name))
            assertCalls(program.function(outranks.name))
            assertCalls(program.concrete("swapIfOutranked", items, IntType, IntType), outranks)
            assertCalls(program.concrete("rankAll", items, IntType), of("swapIfOutranked", items, IntType, IntType))
            assertCalls(
                program.concrete("renderBoard", items, IntType), intText, scoreOf, intText, hashOf, longText, describe,
            )
            assertCalls(program.concrete("printAny", StringType, type), describe, println)
            assertCalls(program.concrete("fingerprint", StringType, type), hashOf, longText, println)
            assertCalls(
                program.concrete("auditChampion", StringType, items, IntType),
                of("rankAll", items, IntType), of("printAny", StringType, type), scoreOf, intText, println,
                of("fingerprint", StringType, type),
            )
        }
        val signals = ArrayType(signal)
        assertCalls(program.concrete("betterOf", signal, signal), of("outranks", signal, signal))
        assertCalls(program.concrete("evolveAll", signals, IntType, IntType), of("evolve", signal, IntType))
        assertCalls(program.concrete("totalScore", signals, IntType), of("scoreOf", signal))
        assertCalls(program.concrete("topScore", signals, IntType), of("rankAll", signals, IntType), of("scoreOf", signal))
        assertCalls(
            program.function("buildVerdict"),
            of("rankAll", signals, IntType), of("totalScore", signals, IntType), plain("maxRisk"), time, of("hashOf", strategy),
        )

        val library = 3
        val ordinary = 11
        val methods = 4 + 5 + 4 + 4
        val templates = 6 * 4 + 4
        assertEquals(library + ordinary + methods + templates, program.functions.size)
    }

    @Test
    fun mainOfTheTypeExampleSelectsEachSpecialization() {
        val program = build(flex, stdlib).program
        val (signal, strategy, verdict) = program.types.map { ProductType(it.symbol) }
        val println = program.external("println", StringType)
        val intText = program.external("intToString", IntType)
        fun plain(name: String) = program.function(name).symbol
        fun items(name: String, type: ValueType) = program.concrete(name, ArrayType(type), IntType).symbol
        fun board(type: ValueType) = arrayOf(items("renderBoard", type), println)
        fun audit(type: ValueType) = program.concrete("auditChampion", StringType, ArrayType(type), IntType).symbol
        val banner = plain("banner")
        val main = program.function("main")
        assertCalls(
            main,
            *Array(6) { plain("makeSignal") },
            banner, *board(signal),
            program.concrete("evolveAll", ArrayType(signal), IntType, IntType).symbol,
            plain("recalibrate"), plain("recalibrate"), items("rankAll", signal),
            banner, *board(signal), audit(signal),
            program.concrete("betterOf", signal, signal).symbol, items("totalScore", signal), plain("maxRisk"),
            *Array(3) { plain("makeStrategy") },
            banner, items("rankAll", strategy), *board(strategy), audit(strategy),
            plain("buildVerdict"), plain("buildVerdict"),
            banner, items("rankAll", verdict), *board(verdict), audit(verdict),
            banner, items("rankAll", IntType), *board(IntType), audit(IntType),
            println, items("topScore", signal), intText, println, intText, println, println,
        )
        val arrays = main.steps().filterIsInstance<StaticArrayDeclaration>()
        assertEquals(
            listOf("signals" to signal, "strategies" to strategy, "verdicts" to verdict, "rawNumbers" to IntType),
            arrays.map { it.symbol.name to (it.symbol.type as ArrayType).elementType },
        )
        assertEquals(listOf(6, 3, 2, 5), arrays.map { it.size })
    }

    @Test
    fun bindingsOfTheTypeExampleBelongToTheirSpecialization() {
        val program = build(flex, stdlib).program
        val (signal, strategy, verdict) = program.types.map { ProductType(it.symbol) }
        val swaps = listOf(signal, strategy, verdict, IntType).map { type ->
            val swap = program.concrete("swapIfOutranked", ArrayType(type), IntType, IntType)
            val (items, left, right) = swap.parameters
            val temp = swap.declaration("temp") as DeclarationExpression
            assertEquals(type, temp.symbol.type)
            val read = temp.initializer as ArrayElementAccess
            assertEquals(listOf(items, left), listOf(symbol(read.array), symbol(read.index)))
            val (first, second) = swap.assignments()
            assertEquals(listOf(left, right), listOf(first, second).map { symbol((it.target as ArrayElementTarget).index) })
            val moved = first.value as ArrayElementAccess
            assertEquals(listOf(items, right), listOf(symbol(moved.array), symbol(moved.index)))
            assertSame(temp.symbol, symbol(second.value))
            temp.symbol.id
        }
        assertEquals(4, swaps.toSet().size)

        val evolve = program.concrete("evolve", signal, IntType)
        val weights = evolve.body.subtree().filterIsInstance<ArrayElementAccess>().single()
        assertSame(program.globals.single().symbol, symbol(weights.array))
        val targets = evolve.assignments().map { it.target as FieldTarget }
        assertEquals(listOf("trend", "volatility", "trust", "score", "online"), targets.map { it.path.single().name })
        assertTrue(targets.all { it.root === evolve.parameter("value") })
        val fields = (program.types.first() as ProductDefinition).fields
        assertTrue(targets.all { target -> fields.any { it === target.path.single() } })
    }

    // Radar

    @Test
    fun radarBuildsTheRequestedSpecializations() {
        val result = build(radar, stdlib)
        assertTrue(result.warnings.isEmpty())
        val program = result.program
        assertEquals(7, program.types.size)
        val maybe = program.types.single { (it.origin as NodeOrigin.Source).span.file == LIBRARY_FILE } as SumDefinition

        val remember = program.concrete("remember", IntType)
        assertEquals(SumType(maybe.symbol), remember.symbol.returnType)
        val just = (remember.steps().single() as ReturnExpression).value as SumConstruction
        assertSame(maybe.variants.single { it.name == "Just" }, just.variant)
        assertSame(just.variant.fields.single(), just.initializers.single().field)
        assertSame(remember.parameter("value"), symbol(just.initializers.single().value))

        val boxScore = program.concrete("boxScore", IntType)
        val box = (boxScore.steps().single() as ReturnExpression).value as ProductConstruction
        assertEquals(box.product, boxScore.symbol.returnType)
        val scoreBox = program.types.single { it.symbol == box.product.symbol } as ProductDefinition
        assertEquals(listOf("value" to IntType), scoreBox.fields.map { it.name to it.type })
        assertSame(boxScore.parameter("value"), symbol(box.initializers.single().value))

        // audit.bestScore -> boxScore -> bestBox.value -> remember -> checkpoint
        val main = program.function("main")
        val bestBox = main.declaration("bestBox") as DeclarationExpression
        val boxed = bestBox.initializer as CallExpression
        assertTarget(boxScore.symbol, boxed)
        val best = boxed.arguments.single() as FieldAccess
        assertEquals("bestScore", best.field.name)
        assertSame(main.declaration("audit").symbol, symbol(best.receiver))
        val checkpoint = main.declaration("checkpoint") as DeclarationExpression
        val remembered = checkpoint.initializer as CallExpression
        assertTarget(remember.symbol, remembered)
        val unboxed = remembered.arguments.single() as FieldAccess
        assertSame(scoreBox.fields.single(), unboxed.field)
        assertSame(bestBox.symbol, symbol(unboxed.receiver))

        val (first, second) = main.matches()
        assertSame(checkpoint.symbol, symbol(first.subject))
        assertEquals(listOf("Just", "Nothing"), first.branches.map { it.variant().variant.name })
        val score = first.branches.first().variant().bindings.single()
        assertSame(just.variant.fields.single(), score.field)
        val intText = program.external("intToString", IntType)
        assertArgument(score.variable, intText, first.branches.first())
        assertSame(main.declaration("alert").symbol, symbol(second.subject))
        val (level, message) = second.branches.last().variant().bindings
        assertEquals(listOf("level" to IntType, "message" to StringType), listOf(level, message).map { it.field.name to it.field.type })
        assertArgument(level.variable, intText, second.branches.last())
        val reason = second.branches.last().body.subtree().filterIsInstance<BinaryExpression>().last()
        assertSame(message.variable, symbol(reason.right))
    }

    private fun assertArgument(variable: VariableSymbol, target: FunctionSymbol, branch: MatchBranch) {
        val call = branch.body.subtree().filterIsInstance<CallExpression>().single { it.target.name == target.name }
        assertTarget(target, call)
        assertSame(variable, symbol(call.arguments.single()))
    }

    @Test
    fun radarLabelsReadThePayloadOfTheirOwnVariant() {
        val program = build(radar, stdlib).program
        val health = program.sum("Health")
        // The position of a variant is its tag.
        assertEquals(listOf("Healthy", "Degraded", "Critical", "Offline"), health.variants.map { it.name })
        assertEquals(
            listOf(emptyList(), listOf("value0" to IntType), listOf("score" to IntType), emptyList()),
            health.variants.map { variant -> variant.fields.map { it.name to it.type } },
        )
        val healthLabel = program.function("healthLabel")
        val match = healthLabel.matches().single()
        assertSame(healthLabel.parameter("health"), symbol(match.subject))
        assertEquals(health.variants.toList(), match.branches.map { it.variant().variant })
        val bindings = match.branches.map { it.variant().bindings }
        assertEquals(listOf(0, 1, 1, 0), bindings.map { it.size })
        val (degraded, critical) = bindings.flatten()
        assertSame(health.variants[1].fields.single(), degraded.field)
        assertSame(health.variants[2].fields.single(), critical.field)
        assertEquals(listOf("score", "score"), listOf(degraded, critical).map { it.variable.name })
        assertNotEquals(degraded.variable.id, critical.variable.id)
        val intText = program.external("intToString", IntType)
        assertCalls(healthLabel, intText, intText)
        assertArgument(degraded.variable, intText, match.branches[1])
        assertArgument(critical.variable, intText, match.branches[2])

        val label = healthLabel.declaration("label").symbol
        assertEquals(List(4) { label }, healthLabel.assignments().map { (it.target as VariableTarget).symbol })
        assertSame(label, symbol((healthLabel.steps().last() as ReturnExpression).value))
        val texts = match.branches.map { branch -> branch.body.subtree().filterIsInstance<StringLiteral>().first().value }
        assertEquals(listOf("HEALTHY", "DEGRADED(", "CRITICAL(", "OFFLINE"), texts)

        // The same variants are built by classify, two of them by a bare name.
        val built = program.function("classify").body.subtree().filterIsInstance<SumConstruction>().toList()
        assertEquals(listOf(3, 0, 1, 2).map { health.variants[it] }, built.map { it.variant })
    }

    @Test
    fun radarExplainReadsNestedFields() {
        val program = build(radar, stdlib).program
        fun fields(type: String) = (program.types.single { it.symbol.name == type } as ProductDefinition).fields
        val explain = program.function("explain")
        val intText = program.external("intToString", IntType)
        assertCalls(explain, program.function("healthLabel").symbol, intText, intText, intText)
        val nested = explain.calls().takeLast(2).map { it.arguments.single() as FieldAccess }
        val metrics = fields("ServiceSnapshot").single { it.name == "metrics" }
        for ((access, name) in nested.zip(listOf("latencyMs", "errors"))) {
            assertSame(fields((metrics.type as ProductType).symbol.name).single { it.name == name }, access.field)
            val outer = access.receiver as FieldAccess
            assertSame(metrics, outer.field)
            assertSame(explain.parameter("service"), symbol(outer.receiver))
        }
    }

    @Test
    fun radarAuditWritesOnlyItsCopy() {
        val program = build(radar, stdlib).program
        val absorb = program.function("absorb")
        val next = absorb.declaration("next") as DeclarationExpression
        val copy = next.initializer as ProductConstruction
        val fields = (program.types.single { it.symbol.name == "FleetAudit" } as ProductDefinition).fields
        assertEquals(fields, copy.initializers.map { it.field })
        assertEquals(fields, copy.initializers.map { (it.value as FieldAccess).field })
        assertTrue(copy.initializers.all { symbol((it.value as FieldAccess).receiver) === absorb.parameter("audit") })
        val targets = absorb.assignments().map { it.target as FieldTarget }
        assertTrue(targets.all { it.root === next.symbol })
        assertEquals(
            listOf("total", "bestScore", "worstScore", "healthy", "degraded", "critical", "offline"),
            targets.map { it.path.single().name },
        )
        val subject = absorb.matches().last().subject as FieldAccess
        assertEquals("health", subject.field.name)
        assertSame(absorb.parameter("service"), symbol(subject.receiver))
        val calls = program.function("main").calls().map { it.target }
        for ((name, count) in listOf("snapshot" to 4, "absorb" to 4, "explain" to 4, "chooseAlert" to 1, "printAudit" to 1)) {
            assertEquals(count, calls.count { it === program.function(name).symbol }, name)
        }
    }

    // External profile

    @Test
    fun customExternalIsTheTargetOnlyInItsProfile() {
        val providers = standard.map { RUNTIME } + "device"
        for (library in listOf(null, stdlib)) {
            val program = build(sensor, library, withSensor, providers).program
            val call = (program.function("main").steps().single() as ReturnExpression).value as CallExpression
            val external = program.externals.last()
            assertTarget(external.symbol, call)
            assertEquals("sensor", external.symbol.name)
            assertEquals(NodeOrigin.External("device"), external.symbol.origin)
            assertEquals(7, (call.arguments.single() as IntLiteral).value)
            assertEquals(standard.map { it.name }, program.externals.dropLast(1).map { it.symbol.name })
            assertTrue("FUNCTION_NOT_FOUND: function 'sensor'" in failure(sensor, library))
        }
    }

    // Equal input and environment

    @Test
    fun everyProgramIsReproducible() {
        for ((source, library) in listOf(
            a to null, a to stdlib, b to stdlib, shadowing to null, flex to null, flex to stdlib, radar to stdlib,
        )) {
            val first = build(source, library)
            val second = build(source, library)
            assertNotSame(first.program.functions.first().symbol, second.program.functions.first().symbol)
            assertSameResult(first, second)
        }
        assertSameResult(build(sensor, externals = withSensor), build(sensor, externals = withSensor))
    }

    @Test
    fun anotherProfileIsDetected() {
        val expected = build(a)
        for ((what, other) in listOf(
            "added" to build(a, externals = withSensor),
            "removed" to build(a, externals = standard.dropLast(1)),
            "reordered" to build(a, externals = standard.reversed()),
            "provider" to build(a, providers = standard.map { "other" }),
        )) {
            assertThrows(AssertionFailedError::class.java, { assertSameResult(expected, other) }, what)
        }
    }

    // Places in two files

    private fun place(source: String, file: String, text: String, start: Int = source.indexOf(text)): NodeOrigin.Source {
        fun position(offset: Int): Position {
            val before = source.take(offset)
            return Position(before.count { it == '\n' } + 1, offset - before.lastIndexOf('\n'), offset)
        }
        assertEquals(text, source.substring(start, start + text.length))
        return NodeOrigin.Source(SourceSpan(file, position(start), position(start + text.length)))
    }

    @Test
    fun twoFilesKeepTheirPlaces() {
        val library = "// Библиотека 😀\r\nval name: Int = 1\r\nfun show(x: Int): Int {\r\n\treturn x + name\r\n}"
        val user = "// Привет\r\nfun twice(x: Int) {\r\n\tval s: String = \"ключ 😀\" for (i in 0 to 2) { show(i) }\r\n" +
            "\tfor (i in 0 to x) { val name: Int = i show(name) }\r\n}"
        val result = build(user, library)
        val program = result.program
        val show = program.function("show")
        val twice = program.function("twice")

        val global = program.globals.single().symbol
        assertEquals(place(library, LIBRARY_FILE, "name"), global.origin)
        assertEquals(place(library, LIBRARY_FILE, "x"), show.parameter("x").origin)
        val sum = (show.steps().single() as ReturnExpression).value as BinaryExpression
        assertEquals(place(library, LIBRARY_FILE, "x + name"), sum.origin)
        assertSame(global, symbol(sum.right))

        // The same names in the other file are other variables.
        assertEquals(place(user, USER_FILE, "x"), twice.parameter("x").origin)
        val name = twice.declaration("name").symbol
        assertEquals(place(user, USER_FILE, "name"), name.origin)
        assertEquals(listOf(name.origin), result.warnings.map { it.origin })
        val text = twice.declaration("s") as DeclarationExpression
        assertEquals("ключ 😀", (text.initializer as StringLiteral).value)
        assertEquals(place(user, USER_FILE, "\"ключ 😀\""), text.initializer.origin)

        val counters = twice.body.subtree().filterIsInstance<DeclarationExpression>().map { it.symbol }.filter { it.name == "i" }.toList()
        val loops = listOf(user.indexOf("i in"), user.lastIndexOf("i in"))
        assertEquals(loops.map { place(user, USER_FILE, "i", it) }, counters.map { it.origin })
        assertNotEquals(counters[0].id, counters[1].id)
        val (first, second) = twice.calls()
        assertEquals(place(user, USER_FILE, "show(i)"), first.origin)
        assertEquals(place(user, USER_FILE, "show(name)"), second.origin)
        for (call in listOf(first, second)) assertTarget(show.symbol, call)
        assertSame(counters[0], symbol(first.arguments.single()))
        assertSame(name, symbol(second.arguments.single()))
        assertSame(counters[1], symbol((twice.declaration("name") as DeclarationExpression).initializer))

        // The function ends at its brace, which is the last character of the file.
        val exit = twice.steps().last() as ReturnExpression
        val brace = place(user, USER_FILE, "}", user.lastIndex).span.start
        assertEquals(NodeOrigin.Synthetic(SourceSpan(USER_FILE, brace, brace)), exit.origin)
        assertEquals(1, twice.body.subtree().filterIsInstance<ReturnExpression>().count())
    }
}
