package dev.pott.kaputt.runtime

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Coverage is recorded on every evaluation of every guard, so its cost lands inside the code under
 * test. A loop with a time budget of its own, kesh's expiry cycle at 25 ms of every 100, passed
 * instrumented and failed the coverage baseline when a hit cost a map update (#17).
 */
class CoverageRecordingTest {
    @Test
    fun `GIVEN a coverage run WHEN a guard is hit again and again THEN a hit costs a few plain reads (#17)`() {
        val ids = Array(POINTS) { "recording-cost-point-$it" }
        repeat(WARMUP_ROUNDS) {
            recordAll(ids)
            readAll(ids)
        }
        val recording = (1..ROUNDS).minOf { timed { recordAll(ids) } }
        val reading = (1..ROUNDS).minOf { timed { readAll(ids) } }

        val ratio = recording.toDouble() / reading
        assertTrue(
            ratio < MAX_RATIO,
            "a hit costs ${"%.1f".format(ratio)}x reading the id's hash, more than $MAX_RATIO " +
                "(${recording / (HITS.toLong() * POINTS)} ns a hit)",
        )
    }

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
                    "first only" to setOf("First#test"),
                    "both" to setOf("First#test", "Second#test"),
                    "after" to setOf("Second#test", ANY_TEST),
                ),
                coverage,
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    private var sink = 0

    private fun recordAll(ids: Array<String>) {
        repeat(HITS) { for (id in ids) recordReached(id) }
    }

    private fun readAll(ids: Array<String>) {
        var hash = 0
        repeat(HITS) { for (id in ids) hash = hash xor id.hashCode() }
        sink += hash
    }

    private inline fun timed(block: () -> Unit): Long {
        val start = System.nanoTime()
        block()
        return System.nanoTime() - start
    }

    private companion object {
        /** About as many guards as one pass of a loop body that carries mutants. */
        const val POINTS = 12
        const val HITS = 2_000_000
        const val WARMUP_ROUNDS = 3
        const val ROUNDS = 5

        /**
         * Measured on an M1: the concurrent map cost 25x the hash read (11 ns), the table 2.4x (1 ns).
         * Halfway on a log scale, so a slower machine moves both without crossing it.
         */
        const val MAX_RATIO = 6.0
    }
}

/** Hits before any test, in two tests, and after the last one. */
object CoverageAttributionMain {
    @JvmStatic
    fun main(args: Array<String>) {
        recordReached("loaded")
        mutationCurrentTest("First#test")
        recordReached("first only")
        recordReached("both")
        mutationCurrentTest(null)
        mutationCurrentTest("Second#test")
        recordReached("both")
        recordReached("after")
        mutationCurrentTest(null)
        recordReached("after")
        flushMutationCoverage()
    }
}
