package dev.pott.kaputt.runtime

import java.io.File
import java.util.concurrent.ConcurrentHashMap

internal actual fun readActiveMutation(): String? = System.getProperty(MUTATION_PROPERTY) ?: System.getenv(MUTATION_ENV)

internal actual fun readDeadlineMillis(): Long = System.getenv(MUTATION_DEADLINE_ENV)?.toLongOrNull() ?: 0L

/** Mutation id to the tests that executed it; [ANY_TEST] means "attribution unknown". */
private val reachedByTest = ConcurrentHashMap<String, MutableSet<String>>()

private val coverageFile: File? = System.getenv(MUTATION_COVERAGE_ENV)?.let(::File)

@Volatile
private var currentTest: String? = null

actual fun mutationCurrentTest(name: String?) {
    currentTest = name
}

internal actual fun isCoverageRun(): Boolean = coverageFile != null

internal actual fun recordReached(id: String) {
    // Code reached outside a test, such as class initialisers or a thread
    // outliving the test that started it, cannot be attributed, so the mutant
    // falls back to the whole suite rather than being written off as unreached.
    val test = currentTest ?: ANY_TEST
    reachedByTest.computeIfAbsent(id) { ConcurrentHashMap.newKeySet() }.add(test)
}

internal actual fun writeCoverage() {
    val file = coverageFile ?: return
    file.parentFile?.mkdirs()
    // Streamed, entry by entry. Built as one string, the file is every reaching test's name once per
    // mutation point: a suite run under a small heap on purpose filled it with tests and then died
    // with OutOfMemoryError while joining it, after every test had passed.
    file.bufferedWriter().use { out ->
        var first = true
        for ((id, tests) in reachedByTest) {
            if (!first) out.write("\n")
            first = false
            out.write(id)
            out.write("\t")
            var firstTest = true
            for (test in tests) {
                if (!firstTest) out.write(MutationTestRunner.TEST_SEPARATOR.code)
                firstTest = false
                out.write(test)
            }
        }
    }
}

const val ANY_TEST: String = "*"
