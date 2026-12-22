package dev.pott.kaputt.runtime

import java.io.File
import java.util.concurrent.ConcurrentHashMap

internal actual fun readActiveMutation(): String? = System.getProperty(MUTATION_PROPERTY) ?: System.getenv(MUTATION_ENV)

internal actual fun readDeadlineMillis(): Long = System.getenv(MUTATION_DEADLINE_ENV)?.toLongOrNull() ?: 0L

private val coverageFile: File? = (System.getProperty(MUTATION_COVERAGE_PROPERTY) ?: System.getenv(MUTATION_COVERAGE_ENV))?.let(::File)

/**
 * The points of one source file, slot by slot. A guard only ever writes [reached]; which tests
 * reached a slot is settled at test boundaries, under [coverageLock], as indices into [testNames]:
 * four bytes a test rather than a set entry, because the map has to fit a heap the suite was given
 * for itself (see CoverageFlushTest).
 */
private class CoverageTable(
    val ids: List<String>,
    val reached: BooleanArray,
) {
    private val tests = arrayOfNulls<IntArray>(ids.size)
    private val counts = IntArray(ids.size)

    fun settle(test: () -> Int) {
        for (slot in reached.indices) {
            if (!reached[slot]) continue
            reached[slot] = false
            credit(slot, test())
        }
    }

    private fun credit(
        slot: Int,
        test: Int,
    ) {
        val count = counts[slot]
        val credited = tests[slot] ?: IntArray(2).also { tests[slot] = it }
        // A slot is settled once per test, so a repeat is the same test settling twice in a row.
        if (count > 0 && credited[count - 1] == test) return
        val room = if (count == credited.size) credited.copyOf(count * 2).also { tests[slot] = it } else credited
        room[count] = test
        counts[slot] = count + 1
    }

    fun forEachCredited(block: (id: String, tests: IntArray, count: Int) -> Unit) {
        for (slot in ids.indices) {
            val credited = tests[slot] ?: continue
            block(ids[slot], credited, counts[slot])
        }
    }
}

private val coverageLock = Any()
private val tables = ArrayList<CoverageTable>()
private val testNames = ArrayList<String>()
private val testIndices = HashMap<String, Int>()

/** The test the hits since the last boundary belong to; null between tests. */
private var currentTest: String? = null

/** Points reached through the guard that names only its id, one single-slot table each. */
private val looseTables = ConcurrentHashMap<String, BooleanArray>()

actual fun mutationCurrentTest(name: String?) {
    synchronized(coverageLock) {
        settle()
        currentTest = name
    }
}

internal actual fun isCoverageRun(): Boolean = coverageFile != null

internal actual fun registerCoverageTable(
    ids: List<String>,
    reached: BooleanArray,
) {
    synchronized(coverageLock) { tables.add(CoverageTable(ids, reached)) }
}

internal actual fun recordReached(id: String) {
    looseTables.computeIfAbsent(id) { BooleanArray(1).also { registerCoverageTable(listOf(id), it) } }[0] = true
}

/**
 * Credits every point reached since the last boundary to the test that was running. Code reached
 * outside a test, such as class initialisers or a thread outliving the test that started it,
 * cannot be attributed, so the mutant falls back to the whole suite rather than being written off
 * as unreached. Called under [coverageLock].
 */
private fun settle() {
    var test = -1
    val index = {
        if (test < 0) {
            val name = currentTest ?: ANY_TEST
            test = testIndices.getOrPut(name) { testNames.size.also { testNames.add(name) } }
        }
        test
    }
    for (table in tables) table.settle(index)
}

internal actual fun writeCoverage() {
    val file = coverageFile ?: return
    file.parentFile?.mkdirs()
    synchronized(coverageLock) {
        settle()
        // A test that ran twice, apart, is credited twice; [written] names each once per point.
        val written = IntArray(testNames.size)
        var stamp = 0
        // Streamed, entry by entry. Built as one string, the file is every reaching test's name once per
        // mutation point: a suite run under a small heap on purpose filled it with tests and then died
        // with OutOfMemoryError while joining it, after every test had passed.
        file.bufferedWriter().use { out ->
            var first = true
            for (table in tables) {
                table.forEachCredited { id, tests, count ->
                    stamp++
                    if (!first) out.write("\n")
                    first = false
                    out.write(id)
                    out.write("\t")
                    var firstTest = true
                    for (i in 0 until count) {
                        val test = tests[i]
                        if (written[test] == stamp) continue
                        written[test] = stamp
                        if (!firstTest) out.write(MutationTestRunner.TEST_SEPARATOR.code)
                        firstTest = false
                        out.write(testNames[test])
                    }
                }
            }
        }
    }
}

const val ANY_TEST: String = "*"
