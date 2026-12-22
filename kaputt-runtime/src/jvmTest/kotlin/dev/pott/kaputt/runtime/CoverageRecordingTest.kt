package dev.pott.kaputt.runtime

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/** Which tests a point is credited to, through the file tables a JVM compilation creates. */
class CoverageRecordingTest {
    @Test
    fun `GIVEN hits in two tests and outside them WHEN flushing THEN each point names the tests that reached it`() {
        val dir = Files.createTempDirectory("kaputt-coverage").toFile()
        try {
            val file = File(dir, "coverage.tsv")
            val java = File(System.getProperty("java.home"), "bin/java").path
            val process =
                ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), CoverageAttributionMain::class.java.name)
                    .apply {
                        environment()[MUTATION_COVERAGE_ENV] = file.path
                        redirectErrorStream(true)
                    }.start()
            val output = process.inputStream.bufferedReader().readText()

            assertEquals(0, process.waitFor(), output)
            val coverage =
                file.readLines().associate { line ->
                    line.substringBefore('\t') to line.substringAfter('\t').split(MutationTestRunner.TEST_SEPARATOR).toSet()
                }
            assertEquals(
                mapOf(
                    "loaded" to setOf(ANY_TEST),
                    "first-only" to setOf("First#test"),
                    "both" to setOf("First#test", "Second#test"),
                    "after" to setOf("Second#test", ANY_TEST),
                    "twice-apart" to setOf("First#test"),
                    "by-id" to setOf("Second#test"),
                ),
                coverage,
            )
        } finally {
            dir.deleteRecursively()
        }
    }
}

/** Hits before any test, in two tests, and after the last one; "never" is in the table and not reached. */
object CoverageAttributionMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val table = mutationCoverageTable("loaded,first-only,both", "after,never,twice-apart")

        fun hit(id: String) =
            isMutationActive(id, table, listOf("loaded", "first-only", "both", "after", "never", "twice-apart").indexOf(id))

        hit("loaded")
        mutationCurrentTest("First#test")
        hit("first-only")
        hit("both")
        hit("twice-apart")
        mutationCurrentTest(null)
        mutationCurrentTest("Second#test")
        hit("both")
        hit("after")
        recordReached("by-id")
        mutationCurrentTest(null)
        mutationCurrentTest("First#test")
        hit("twice-apart")
        mutationCurrentTest(null)
        hit("after")
        flushMutationCoverage()
    }
}
