package dev.pott.kaputt.runtime

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The coverage file is written at the end of the baseline, inside the module's own test JVM and so
 * under its heap. A suite kept deliberately small filled the map, passed every test, and then died
 * joining the file into one string. The map is references to a handful of names; the joined file is
 * every name once per mutation point, which is what has to stay off the heap.
 */
class CoverageFlushTest {
    @Test
    fun `GIVEN a coverage map larger than the heap once joined WHEN flushing THEN the file is written`() {
        val dir = Files.createTempDirectory("kaputt-coverage").toFile()
        try {
            val file = File(dir, "coverage.tsv")
            val java = File(System.getProperty("java.home"), "bin/java").path
            val process =
                ProcessBuilder(
                    java,
                    "-Xmx48m",
                    "-cp",
                    System.getProperty("java.class.path"),
                    CoverageFlushMain::class.java.name,
                ).apply {
                    environment()[MUTATION_COVERAGE_ENV] = file.path
                    redirectErrorStream(true)
                }.start()
            val output = process.inputStream.bufferedReader().readText()

            assertEquals(0, process.waitFor(), output)
            val lines = file.readLines()
            assertEquals(CoverageFlushMain.POINTS, lines.size)
            assertEquals(
                CoverageFlushMain.TESTS,
                lines
                    .first()
                    .substringAfter('\t')
                    .split(';')
                    .size,
            )
        } finally {
            dir.deleteRecursively()
        }
    }
}

/** A suite of [TESTS] tests that each reach all [POINTS] points: about 60 MB of file, 20 MB of map. */
object CoverageFlushMain {
    const val POINTS = 2_000
    const val TESTS = 500

    @JvmStatic
    fun main(args: Array<String>) {
        val names = List(TESTS) { "com.example.some.pkg.SomeReasonablyNamedTest#test number $it" }
        val ids = List(POINTS) { "mutation-point-$it" }
        for (name in names) {
            mutationCurrentTest(name)
            for (id in ids) recordReached(id)
        }
        mutationCurrentTest(null)
        flushMutationCoverage()
    }
}
