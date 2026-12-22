package dev.pott.kaputt.gradle

import dev.pott.kaputt.runtime.MutationTestRunner
import java.io.File
import java.nio.file.Files
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MutantExecutorTest {
    private val logs: File = Files.createTempDirectory("executor-test").toFile().apply { deleteOnExit() }

    /** A fork that reports a failing test and then hangs, like a mutant that broke cleanup. */
    private val failsThenHangs = listOf("/bin/sh", "-c", "printf '..FAILED: a test(): boom\\n'; sleep 60")

    @Test
    fun `GIVEN stop on failure WHEN the fork reports a failure and hangs THEN it is ended as killed`() {
        val outcome =
            MutantExecutor(logs).execute(failsThenHangs, emptyMap(), "fails", timeoutSeconds = 60, stopOnFailure = true)

        assertTrue(outcome.stoppedOnFailure)
        assertFalse(outcome.timedOut)
        assertEquals(MutationTestRunner.EXIT_FAILURES, outcome.exitCode)
        assertTrue(outcome.durationMs < 20_000, "took ${outcome.durationMs} ms")
    }

    @Test
    fun `GIVEN no stop on failure WHEN the fork reports a failure and hangs THEN it runs to the cap`() {
        val outcome =
            MutantExecutor(logs).execute(failsThenHangs, emptyMap(), "waits", timeoutSeconds = 2, stopOnFailure = false)

        assertFalse(outcome.stoppedOnFailure)
        assertTrue(outcome.timedOut)
    }

    @Test
    fun `GIVEN stop on failure WHEN the fork passes THEN its own exit code stands`() {
        val outcome =
            MutantExecutor(logs).execute(listOf("/bin/sh", "-c", "printf '...'"), emptyMap(), "passes", 30, stopOnFailure = true)

        assertFalse(outcome.stoppedOnFailure)
        assertEquals(0, outcome.exitCode)
    }

    @Test
    fun `GIVEN a running fork WHEN the waiting thread is interrupted THEN the fork is ended too (#30)`() {
        // Both ways of waiting: polling for progress, and one wait for the exit.
        listOf(30L, 0L).forEach { stallSeconds ->
            val pidFile = File(logs, "pid-$stallSeconds")
            var thrown: Throwable? = null
            val worker =
                thread {
                    thrown =
                        runCatching {
                            MutantExecutor(logs).execute(
                                listOf("/bin/sh", "-c", "echo $$ > '$pidFile'; exec sleep 60"),
                                emptyMap(),
                                "interrupted-$stallSeconds",
                                timeoutSeconds = 60,
                                stallSeconds = stallSeconds,
                            )
                        }.exceptionOrNull()
                }
            val fork = awaitProcess(pidFile)
            try {
                worker.interrupt()
                worker.join(20_000)

                assertFalse(fork.isAlive, "the fork outlived its cancelled run, stallSeconds = $stallSeconds")
                assertIs<InterruptedException>(thrown)
            } finally {
                fork.destroyForcibly()
            }
        }
    }

    @Test
    fun `GIVEN a failure prefix split across two reads WHEN watching THEN it is seen`() {
        val log = File(logs, "split.log")
        log.writeText("..FAI")
        val watch = FailureWatch(log)

        assertFalse(watch.seenIn(log.length()))
        log.appendText("LED: x")
        assertTrue(watch.seenIn(log.length()))
    }

    @Test
    fun `GIVEN fail fast WHEN building a jvm command THEN the runner is told`() {
        val argFile = File(logs, "args")
        val with = JvmTestCommand.command("java", argFile, mutationId = "m1", failFast = true)
        val without = JvmTestCommand.command("java", argFile, mutationId = "m1")

        assertTrue(MutationTestRunner.FAIL_FAST_ARG in with)
        assertFalse(MutationTestRunner.FAIL_FAST_ARG in without)
    }
}
