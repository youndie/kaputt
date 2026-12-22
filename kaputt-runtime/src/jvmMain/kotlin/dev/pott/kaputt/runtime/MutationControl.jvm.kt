package dev.pott.kaputt.runtime

import java.io.File

internal actual fun readActiveMutation(): String? = System.getProperty(MUTATION_PROPERTY) ?: System.getenv(MUTATION_ENV)

internal actual fun readDeadlineMillis(): Long = System.getenv(MUTATION_DEADLINE_ENV)?.toLongOrNull() ?: 0L

private val coverageFile: File? = System.getenv(MUTATION_COVERAGE_ENV)?.let(::File)

/**
 * One executed mutation point. [reached] is the only thing a guard writes, so recording a hit is a
 * probe and a plain store. Which tests reached the point is settled at test boundaries, under
 * [coverageLock], as indices into [testNames]: four bytes a test rather than a set entry, because
 * the map has to fit a heap the suite was given for itself (see CoverageFlushTest).
 */
private class ReachedPoint(
    val id: String,
) {
    @JvmField var reached: Boolean = false
    var tests = IntArray(2)
    var count = 0

    fun credit(test: Int) {
        // A point is settled once per test, so a repeat is the same test settling twice in a row.
        if (count > 0 && tests[count - 1] == test) return
        if (count == tests.size) tests = tests.copyOf(count * 2)
        tests[count++] = test
    }
}

private val testNames = ArrayList<String>()
private val testIndices = HashMap<String, Int>()

private fun testIndex(name: String): Int = testIndices.getOrPut(name) { testNames.size.also { testNames.add(name) } }

/**
 * Open-addressed by the id's hash, probed by reference first: a guard passes its id as a string
 * literal, which the JVM interns, so the same point always arrives as the same instance. Replaced
 * whole, never resized in place, so a guard reading the old table still finds a slot.
 *
 * It used to be a concurrent map from id to a concurrent set of test names, updated on every
 * evaluation of every guard. That cost 12 ns a hit, and a loop with a time budget of its own
 * (kesh's expiry cycle, 25 ms of every 100) got through a fifth of its work in a coverage
 * baseline that passed without coverage (#17).
 */
@Volatile
private var table: Array<ReachedPoint?> = arrayOfNulls(INITIAL_CAPACITY)
private var size = 0
private val coverageLock = Any()

/** The test the hits since the last boundary belong to; null between tests. */
private var currentTest: String? = null

actual fun mutationCurrentTest(name: String?) {
    synchronized(coverageLock) {
        settle()
        currentTest = name
    }
}

internal actual fun isCoverageRun(): Boolean = coverageFile != null

internal actual fun recordReached(id: String) {
    val slots = table
    val mask = slots.size - 1
    var index = id.hashCode() and mask
    while (true) {
        val point = slots[index] ?: break
        if (point.id === id || point.id == id) {
            if (!point.reached) point.reached = true
            return
        }
        index = (index + 1) and mask
    }
    insert(id).reached = true
}

private fun insert(id: String): ReachedPoint =
    synchronized(coverageLock) {
        find(table, id) ?: ReachedPoint(id).also { point ->
            if ((size + 1) * 2 > table.size) table = rehashed(table.size * 2)
            place(table, point)
            size++
        }
    }

private fun find(
    slots: Array<ReachedPoint?>,
    id: String,
): ReachedPoint? {
    val mask = slots.size - 1
    var index = id.hashCode() and mask
    while (true) {
        val point = slots[index] ?: return null
        if (point.id == id) return point
        index = (index + 1) and mask
    }
}

private fun place(
    slots: Array<ReachedPoint?>,
    point: ReachedPoint,
) {
    val mask = slots.size - 1
    var index = point.id.hashCode() and mask
    while (slots[index] != null) index = (index + 1) and mask
    slots[index] = point
}

private fun rehashed(capacity: Int): Array<ReachedPoint?> {
    val next = arrayOfNulls<ReachedPoint>(capacity)
    for (point in table) if (point != null) place(next, point)
    return next
}

/**
 * Credits every point reached since the last boundary to the test that was running. Code reached
 * outside a test, such as class initialisers or a thread outliving the test that started it,
 * cannot be attributed, so the mutant falls back to the whole suite rather than being written off
 * as unreached. Called under [coverageLock].
 */
private fun settle() {
    var test = -1
    for (point in table) {
        if (point != null && point.reached) {
            point.reached = false
            if (test < 0) test = testIndex(currentTest ?: ANY_TEST)
            point.credit(test)
        }
    }
}

internal actual fun writeCoverage() {
    val file = coverageFile ?: return
    file.parentFile?.mkdirs()
    synchronized(coverageLock) {
        settle()
        // Streamed, entry by entry. Built as one string, the file is every reaching test's name once per
        // mutation point: a suite run under a small heap on purpose filled it with tests and then died
        // with OutOfMemoryError while joining it, after every test had passed.
        // A test that ran twice, apart, is credited twice; [written] names each once per point.
        val written = IntArray(testNames.size)
        var stamp = 0
        file.bufferedWriter().use { out ->
            var first = true
            for (point in table) {
                if (point == null || point.count == 0) continue
                stamp++
                if (!first) out.write("\n")
                first = false
                out.write(point.id)
                out.write("\t")
                var firstTest = true
                for (i in 0 until point.count) {
                    val test = point.tests[i]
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

private const val INITIAL_CAPACITY = 1 shl 12

const val ANY_TEST: String = "*"
