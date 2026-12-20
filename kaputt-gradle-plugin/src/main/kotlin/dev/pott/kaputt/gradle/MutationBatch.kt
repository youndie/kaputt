package dev.pott.kaputt.gradle

import dev.pott.kaputt.runtime.MutationTestRunner
import java.io.File

/**
 * Groups mutants so that one JVM verifies many of them. Starting a fork and
 * loading the test classpath costs far more than running the few tests that
 * cover a mutation point, so batching is what makes per-mutant cost approach
 * the cost of the tests themselves.
 */
object MutationBatch {
    data class Entry(
        val id: String,
        val tests: List<String>,
    )

    /**
     * Mutants sharing this key need the same test classes, so putting them in
     * one fork pays the per-class setup once instead of once per fork.
     */
    fun groupKey(tests: Collection<String>): String =
        tests
            .map { it.substringBefore('#') }
            .distinct()
            .sorted()
            .joinToString(separator = ",")

    fun fileContent(entries: List<Entry>): String =
        entries.joinToString(separator = "\n") { entry ->
            "${entry.id}\t${entry.tests.joinToString(separator = MutationTestRunner.TEST_SEPARATOR.toString())}"
        }

    /**
     * What a batch's log says: the verdicts the fork reported, by mutation id (a
     * missing id never ran), and whether a test failed after the last of them —
     * which is what the mutant the fork died on had to say for itself.
     */
    data class Report(
        val verdicts: Map<String, Int>,
        val failedAfterLastVerdict: Boolean,
    )

    /**
     * Reads [log] a line at a time. A log is as long as the tests make it: a test
     * that leaves a background loop logging after it failed fills gigabytes in a
     * batch that runs every covering test, past what one String can hold, and
     * reading it whole lost the verdicts of every mutant in the run.
     */
    fun read(log: File): Report = if (log.isFile) log.useLines(block = ::read) else Report(emptyMap(), failedAfterLastVerdict = false)

    fun read(lines: Sequence<String>): Report {
        val verdicts = LinkedHashMap<String, Int>()
        var failed = false
        for (line in lines) {
            if (line.startsWith(MutationTestRunner.VERDICT_PREFIX)) {
                failed = false
                val rest = line.removePrefix(MutationTestRunner.VERDICT_PREFIX).trim()
                val id = rest.substringBefore(' ')
                val code = rest.substringAfter(' ', "").trim().toIntOrNull()
                if (id.isNotEmpty() && code != null) verdicts[id] = code
            } else if (MutationTestRunner.FAILURE_PREFIX in line) {
                failed = true
            }
        }
        return Report(verdicts, failed)
    }

    /** Verdicts the fork reported, by mutation id; a missing id never ran. */
    fun parseVerdicts(output: String): Map<String, Int> = read(output.lineSequence()).verdicts
}
