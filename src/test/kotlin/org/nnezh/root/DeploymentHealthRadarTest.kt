package org.nnezh.root

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.nnezh.BredToCCompilerFactory
import java.nio.file.Path
import kotlin.io.path.readText

class DeploymentHealthRadarTest : NativeProgramTestSupport() {
    private val source = Path.of("test-fixtures/deploymentHealthRadar.bred")

    @Test
    fun radarPreservesCallsAndTaggedPayloads() {
        val c = BredToCCompilerFactory().create().compile(source).fold(
            ifLeft = { error(it.joinToString("\n")) },
            ifRight = { lines -> lines.map { it.trim() } },
        )
        val main = c.dropWhile { it != "int main(int size, char** arg) {" }.takeWhile { it != "}" }.joinToString("\n")

        // Resolve generated names by unique C signatures, independent of function numbering.
        fun function(result: String, input: String): String {
            val signature = Regex("""$result (bred_fn_\d+)\($input \w+\) \{""")
            return c.mapNotNull { signature.matchEntire(it) }.single().groupValues[1]
        }
        fun body(name: String) = c.dropWhile { " $name(" !in it || !it.endsWith("{") }
            .drop(1).takeWhile { it != "}" }.joinToString("\n")

        val box = function("ScoreBox_Int", "int")
        val remember = function("Maybe_Int", "int")
        assertEquals(1, main.lines().count { "$box(" in it })
        assertEquals(1, main.lines().count { "$remember(" in it })
        val chain = Regex(
            """(\w+) = \w+\.bestScore;\n(\w+) = $box\(\1\);\n(\w+) = \2\.value;\n(\w+) = $remember\(\3\);"""
        ).find(main) ?: error("Missing bestScore -> ScoreBox<Int> -> Maybe<Int> in main")
        assertTrue("(ScoreBox_Int){param_" in body(box))
        assertTrue("(Maybe_Int){.tag = 1, .Just_value = param_" in body(remember))
        val checkpoint = chain.groupValues[4]
        val just = branch(main, checkpoint, 1, "Just_value")
        val best = just.substringBefore(" = ")
        assertTrue("intToString($best)" in just, just)
        assertTrue("no score checkpoint" in branch(main, checkpoint, 0))

        val explain = function("String", "ServiceSnapshot")
        val label = function("String", "Health")
        assertEquals(4, main.lines().count { "$explain(" in it })
        assertTrue(Regex("""(\w+) = \w+\.health;\n\w+ = $label\(\1\);""").containsMatchIn(body(explain)))
        val classify = body(function("Health", "Metrics"))
        val labels = body(label)
        val health = Regex("""(\w+)\.tag;""").find(labels)!!.groupValues[1]
        assertTrue("(Health){.tag = 0}" in classify && "HEALTHY" in branch(labels, health, 0))
        assertTrue("(Health){.tag = 3}" in classify && "OFFLINE" in branch(labels, health, 3))
        for ((tag, field) in listOf(1 to "Degraded_value0", 2 to "Critical_score")) {
            assertTrue("(Health){.tag = $tag, .$field = " in classify)
            val arm = branch(labels, health, tag, field)
            val score = arm.substringBefore(" = ")
            assertTrue("intToString($score)" in arm, arm)
        }

        val choose = function("Alert", "FleetAudit")
        val alert = Regex("""(\w+) = $choose\(\w+\);""").find(main)!!.groupValues[1]
        assertTrue("(Alert){.tag = 1, .Notify_level = " in body(choose))
        assertTrue("ship it" in branch(main, alert, 0))
        assertTrue("$alert.Notify_message;" in branch(main, alert, 1, "Notify_level"))
    }

    // Follow the tag comparison to its conditional jump and stop at the next arm.
    private fun branch(body: String, subject: String, tag: Int, field: String? = null): String {
        val guard = Regex("""(\w+) = $subject\.tag;\n(\w+) = $tag;\n(\w+)=\1==\2;\nif \(!\3\)goto (\w+);\n""")
        val match = guard.find(body) ?: error("Missing guard for $subject tag $tag")
        val arm = body.substring(match.range.last + 1).substringBefore("\n${match.groupValues[4]}:")
        if (field != null) assertTrue(arm.lineSequence().first().endsWith(" = $subject.$field;"), arm)
        return arm
    }

    // Hand-derived from the fixed main inputs at 8c903bb, no stdin. Subtract 18 per error,
    // staleMinutes / 5 and cumulative latency penalties (15, 35), then clamp to [0,100].
    // Search: 100-18-3-15=64. Billing: 100-54-7-50<0. Legacy's 10 errors override
    // its zero score and select Offline, which takes precedence over Critical in chooseAlert.
    // Notify ends with println("reason: " + message). runtime.c adds LF to every println.
    private val report = listOf(
        "=== Deployment Health Radar ===",
        "edge-api | status=HEALTHY | score=100 | latency=120ms | errors=0",
        "search-index | status=DEGRADED(64) | score=64 | latency=460ms | errors=1",
        "billing-core | status=CRITICAL(0) | score=0 | latency=930ms | errors=3",
        "legacy-sync | status=OFFLINE | score=0 | latency=1000ms | errors=10",
        "--- audit ---",
        "fleet total=4",
        "healthy=1 degraded=1",
        "critical=1 offline=1",
        "best score=100 worst score=0",
        "boxed best score=100",
        "checkpoint captured for best score=100",
        "decision: hold deploy and page the owner",
        "alert level=3",
        "reason: offline service blocks deploy",
    ).joinToString("\n", postfix = "\n")

    private fun assertReport(stdout: String, stderr: String, exitCode: Int) {
        assertEquals(0, exitCode, stderr)
        assertEquals("", stderr, "Unexpected radar stderr")
        assertEquals(report, stdout.replace("\r\n", "\n"))
    }

    @Test
    fun reportRequiresStdoutAndExactlyOneFinalNewline() {
        assertReport(report, "", 0)
        assertReport(report.replace("\n", "\r\n"), "", 0)
        assertThrows<AssertionError> { assertReport("", report, 0) }
        assertThrows<AssertionError> { assertReport(report, "warning", 0) }
        assertThrows<AssertionError> { assertReport(report.dropLast(1), "", 0) }
        assertThrows<AssertionError> { assertReport(report + "\n", "", 0) }
        assertThrows<AssertionError> { assertReport(report.replaceFirst("\n", "\n\n"), "", 0) }
        assertThrows<AssertionError> { assertReport(report.replaceFirst("\n", "\r"), "", 0) }
        assertThrows<AssertionError> { assertReport(report + "extra", "", 0) }
        assertThrows<AssertionError> { assertReport(report, "", 1) }
    }

    @Test
    fun radarPrintsFullReport() {
        val output = dir.resolve("stdout.txt")
        val errors = dir.resolve("stderr.txt")
        val exit = runProgram(source.readText(), output, stderr = errors)
        assertReport(output.readText(), errors.readText(), exit)
    }
}
