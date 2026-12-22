package dev.pott.kaputt.gradle

import dev.pott.kaputt.runtime.MUTATION_ENV
import dev.pott.kaputt.runtime.MUTATION_PROPERTY
import dev.pott.kaputt.runtime.MutationTestRunner
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

data class ProcessOutcome(
    val exitCode: Int?,
    val timedOut: Boolean,
    val durationMs: Long,
    /** Ended by the parent once the log showed a failing test. */
    val stoppedOnFailure: Boolean = false,
)

/** Launches one process per mutant run and classifies by exit code. */
class MutantExecutor(
    private val logsDir: File,
) {
    init {
        logsDir.mkdirs()
    }

    fun execute(
        command: List<String>,
        environment: Map<String, String>,
        logName: String,
        timeoutSeconds: Long,
        stallSeconds: Long = 0,
        stopOnFailure: Boolean = false,
        workingDir: File? = null,
    ): ProcessOutcome {
        val logFile = logsDir.resolve("$logName.log")
        val start = System.nanoTime()
        val builder =
            ProcessBuilder(command)
                .directory(workingDir)
                .redirectErrorStream(true)
                .redirectOutput(logFile)
        builder.environment().putAll(environment)
        val process = builder.start()
        val end =
            try {
                process.awaitWhileProgressing(logFile, timeoutSeconds, stallSeconds, stopOnFailure)
            } finally {
                // Also when the wait is interrupted: a cancelled build interrupts it, and nobody else
                // knows the fork. One left behind keeps a core until its batch ends, or for good when
                // its mutant broke a loop (#30). Only the fork itself: a TestKit daemon it started may
                // be running a build for the fork next to it by now.
                if (process.isAlive) {
                    process.destroyForcibly()
                    process.waitFor(KILL_GRACE_SECONDS, TimeUnit.SECONDS)
                }
            }
        val durationMs = (System.nanoTime() - start) / NANOS_PER_MILLI
        return when (end) {
            End.FINISHED -> ProcessOutcome(process.exitValue(), timedOut = false, durationMs = durationMs)
            End.FAILED -> ProcessOutcome(MutationTestRunner.EXIT_FAILURES, false, durationMs, stoppedOnFailure = true)
            End.HUNG -> ProcessOutcome(exitCode = null, timedOut = true, durationMs = durationMs)
        }
    }

    private enum class End { FINISHED, FAILED, HUNG }

    /**
     * Waits for the run, treating a lack of progress as a hang. The fork emits
     * a byte per finished test, so a suite that is merely slow keeps the log
     * growing while a mutant that broke a loop-termination guard stops it
     * immediately. The absolute cap stays as a backstop for a fork that wedges
     * before it can report anything.
     */
    private fun Process.awaitWhileProgressing(
        logFile: File,
        timeoutSeconds: Long,
        stallSeconds: Long,
        stopOnFailure: Boolean,
    ): End {
        if (stallSeconds <= 0 && !stopOnFailure) {
            return if (waitFor(timeoutSeconds, TimeUnit.SECONDS)) End.FINISHED else End.HUNG
        }
        val startedAt = System.nanoTime()
        var lastSize = -1L
        var lastProgressAt = startedAt
        val failures = FailureWatch(logFile)
        while (true) {
            if (waitFor(POLL_MILLIS, TimeUnit.MILLISECONDS)) return End.FINISHED
            val now = System.nanoTime()
            val size = logFile.length()
            if (size != lastSize) {
                lastSize = size
                lastProgressAt = now
                // A failing test decides the verdict; whatever runs after it
                // only costs time, or never ends when the mutant broke cleanup.
                if (stopOnFailure && failures.seenIn(size)) return End.FAILED
            }
            val verdict =
                StallPolicy.evaluate(
                    elapsedNanos = now - startedAt,
                    sinceProgressNanos = now - lastProgressAt,
                    timeoutSeconds = timeoutSeconds,
                    stallSeconds = stallSeconds,
                )
            if (verdict != StallPolicy.Verdict.RUNNING) {
                // The fork may have printed its failure since the last look.
                return if (stopOnFailure && failures.seenIn(logFile.length())) End.FAILED else End.HUNG
            }
        }
    }

    companion object {
        private const val POLL_MILLIS = 250L

        /** How long a killed fork may take to be gone. */
        const val KILL_GRACE_SECONDS = 5L
        private const val NANOS_PER_MILLI = 1_000_000L
    }
}

/**
 * Reads a growing log only from where it last stopped, so watching a fork
 * costs the bytes it writes rather than the whole log on every poll.
 */
internal class FailureWatch(
    private val logFile: File,
) {
    private var offset = 0L
    private var carry = ""

    fun seenIn(size: Long): Boolean {
        if (size <= offset) return false
        val chunk =
            RandomAccessFile(logFile, "r").use { file ->
                file.seek(offset)
                ByteArray((size - offset).toInt()).also(file::readFully)
            }
        offset = size
        val text = carry + String(chunk, Charsets.UTF_8)
        if (MutationTestRunner.FAILURE_PREFIX in text) return true
        // The prefix may be split across two reads.
        carry = text.takeLast(MutationTestRunner.FAILURE_PREFIX.length - 1)
        return false
    }
}

/**
 * Command line for the jvm target: a forked JVM over the regular test
 * classpath running the kotlin-test suite (via its JUnit mapping on this
 * target). The classpath lives in an `@argfile` to stay clear of OS limits.
 */
object JvmTestCommand {
    val RUNNER_MAIN_CLASS: String = MutationTestRunner::class.java.name

    fun writeArgFile(
        argFile: File,
        classpath: List<File>,
        testClassesDirs: List<File>,
        jvmArgs: List<String> = emptyList(),
        includePatterns: List<String> = emptyList(),
        excludePatterns: List<String> = emptyList(),
        testFramework: String? = null,
    ): File {
        argFile.parentFile.mkdirs()
        argFile.writeText(
            buildString {
                jvmArgs.forEach { arg -> appendLine(quoteArg(arg)) }
                appendLine("-cp")
                appendLine(quoteArg(classpath.joinToString(File.pathSeparator) { it.absolutePath }))
                appendLine(RUNNER_MAIN_CLASS)
                testClassesDirs.forEach { dir ->
                    appendLine(quoteArg(dir.absolutePath))
                }
                includePatterns.forEach { p ->
                    appendLine(quoteArg("${MutationTestRunner.INCLUDE_ARG_PREFIX}$p"))
                }
                if (testFramework != null) {
                    appendLine(quoteArg("${MutationTestRunner.FRAMEWORK_ARG_PREFIX}$testFramework"))
                }
                excludePatterns.forEach { p ->
                    appendLine(quoteArg("${MutationTestRunner.EXCLUDE_ARG_PREFIX}$p"))
                }
            },
        )
        return argFile
    }

    fun command(
        javaExecutable: String,
        argFile: File,
        mutationId: String?,
        testFilter: String? = null,
        includePatterns: List<String> = emptyList(),
        batchFile: File? = null,
        errorFileDir: File? = null,
        failFast: Boolean = false,
    ): List<String> =
        buildList {
            add(javaExecutable)
            addAll(FAST_FORK_ARGS)
            // A mutant can abort the JVM outright, which still counts as
            // detected. Keep the crash log out of the consumer's project root.
            if (errorFileDir != null) {
                add("-XX:ErrorFile=${errorFileDir.absolutePath}/hs_err_%p.log")
            }
            if (mutationId != null) add("-D$MUTATION_PROPERTY=$mutationId")
            add("@${argFile.absolutePath}")
            if (batchFile !=
                null
            ) {
                add("${MutationTestRunner.BATCH_ARG_PREFIX}${batchFile.absolutePath}")
            }
            if (failFast) add(MutationTestRunner.FAIL_FAST_ARG)
            if (testFilter != null) add("$FILTER_ARG_PREFIX$testFilter")
            includePatterns.forEach { pattern ->
                val prefix =
                    if ('#' in pattern) {
                        MutationTestRunner.METHOD_ARG_PREFIX
                    } else {
                        MutationTestRunner.INCLUDE_ARG_PREFIX
                    }
                add("$prefix$pattern")
            }
        }

    /**
     * Mutant forks are short-lived, so paying for C2 compilation and a
     * concurrent collector rarely pays off before the process exits.
     */
    private val FAST_FORK_ARGS =
        listOf(
            "-XX:TieredStopAtLevel=1",
            "-XX:+UseSerialGC",
            "-Xshare:auto",
            // Without this a fork touching AWT/Skiko registers as a macOS GUI app
            // and steals focus. The module's own jvmArgs still win.
            "-Dapple.awt.UIElement=true",
        )

    const val FILTER_ARG_PREFIX = MutationTestRunner.FILTER_ARG_PREFIX

    fun quoteArg(value: String): String = "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""
}

/**
 * Command line for native targets: kotlin-test's runner is compiled into the
 * test executable, so the binary is launched directly with no test framework or
 * JVM involved. Simulator targets go through `xcrun simctl spawn`, which only
 * forwards environment variables prefixed with `SIMCTL_CHILD_`.
 */
object NativeTestCommand {
    /**
     * [classPatterns] are [TestSelection]'s class patterns (`Name`, `*.Name`). The
     * Kotlin/Native runner matches `package.Class.method`, so each takes `.*` for
     * any method of the class; without one the binary runs every test it has.
     */
    fun command(
        binary: File,
        simulatorDevice: String?,
        classPatterns: List<String> = emptyList(),
    ): List<String> {
        val filter = filterArgument(classPatterns)
        return if (simulatorDevice == null) {
            listOfNotNull(binary.absolutePath, filter)
        } else {
            listOfNotNull(
                "/usr/bin/xcrun",
                "simctl",
                "spawn",
                "--standalone",
                simulatorDevice,
                binary.absolutePath,
                filter,
            )
        }
    }

    fun filterArgument(classPatterns: List<String>): String? =
        classPatterns
            .takeIf { it.isNotEmpty() }
            ?.joinToString(separator = ":", prefix = "--ktest_filter=") { pattern -> "$pattern.*" }

    fun environment(
        mutationId: String?,
        simulator: Boolean,
    ): Map<String, String> {
        if (mutationId == null) return emptyMap()
        val variable = if (simulator) "SIMCTL_CHILD_$MUTATION_ENV" else MUTATION_ENV
        return mapOf(variable to mutationId)
    }
}
