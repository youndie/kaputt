package dev.pott.kaputt.gradle

import org.gradle.tooling.BuildCancelledException
import org.gradle.tooling.GradleConnector
import org.gradle.tooling.ResultHandler
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Properties
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertIs

/**
 * Cancels a real build, as Ctrl-C or an IDE does. TestKit cannot, so this goes through the Tooling
 * API, with the plugin under test on the build script's classpath.
 */
class CancellationTest {
    private val projectDir: File = Files.createTempDirectory("mutation-cancel").toFile()

    @AfterTest
    fun cleanUp() {
        projectDir.deleteRecursively()
    }

    @Test
    fun `GIVEN a running baseline WHEN the build is cancelled THEN its fork is ended (#30)`() {
        assertForkEndsWithTheBuild(hangWhen = "true")
    }

    @Test
    fun `GIVEN a running mutant WHEN the build is cancelled THEN its fork is ended (#30)`() {
        assertForkEndsWithTheBuild(hangWhen = "System.getProperty(\"kotlin.mutation\") != null")
    }

    private fun assertForkEndsWithTheBuild(hangWhen: String) {
        val pidFile = File(projectDir, "fork.pid")
        writeProject(hangWhen, pidFile)
        val output = ByteArrayOutputStream()
        val connector =
            GradleConnector
                .newConnector()
                .forProjectDirectory(projectDir)
                .useInstallation(File(System.getProperty("mutation.test.gradleHome")))
        val cancellation = GradleConnector.newCancellationTokenSource()
        val ended = CompletableFuture<Throwable?>()
        connector.connect().use { connection ->
            connection
                .newBuild()
                .forTasks("mutationTest")
                .withCancellationToken(cancellation.token())
                .setStandardOutput(output)
                .setStandardError(output)
                .run(
                    object : ResultHandler<Void> {
                        override fun onComplete(result: Void?) {
                            ended.complete(null)
                        }

                        override fun onFailure(failure: org.gradle.tooling.GradleConnectionException) {
                            ended.complete(failure)
                        }
                    },
                )
            val fork = awaitProcess(pidFile) { "$output" }
            try {
                cancellation.cancel()
                val end = ended.get(60, TimeUnit.SECONDS)

                assertIs<BuildCancelledException>(end, "$output")
                assertFalse(fork.isAlive, "the fork outlived the cancelled build:\n$output")
            } finally {
                fork.destroyForcibly()
            }
        }
        connector.disconnect()
    }

    private fun writeProject(
        hangWhen: String,
        pidFile: File,
    ) {
        val classpath =
            Properties()
                .apply { CancellationTest::class.java.getResourceAsStream("/plugin-under-test-metadata.properties")!!.use(::load) }
                .getProperty("implementation-classpath")
                .split(File.pathSeparator)
                .joinToString { "\"$it\"" }
        File(projectDir, "settings.gradle.kts").writeText("rootProject.name = \"cancel\"\n")
        File(projectDir, "build.gradle.kts").writeText(
            """
            buildscript { dependencies { classpath(files($classpath)) } }
            apply(plugin = "org.jetbrains.kotlin.jvm")
            apply(plugin = "dev.pott.kaputt")
            repositories { mavenCentral(); mavenLocal() }
            dependencies { "testImplementation"("org.jetbrains.kotlin:kotlin-test-junit:${System.getProperty(
                "mutation.test.kotlinVersion",
            )}") }
            """.trimIndent(),
        )
        File(projectDir, "src/main/kotlin/Score.kt")
            .apply { parentFile.mkdirs() }
            .writeText("fun isWinning(a: Int, b: Int): Boolean = a > b\n")
        File(projectDir, "src/test/kotlin/ScoreTest.kt").apply { parentFile.mkdirs() }.writeText(
            """
            import java.io.File
            import kotlin.test.Test
            import kotlin.test.assertEquals

            class ScoreTest {
                @Test
                fun boundary() {
                    if ($hangWhen) {
                        File("$pidFile").writeText(ProcessHandle.current().pid().toString() + "\n")
                        Thread.sleep(120_000)
                    }
                    assertEquals(false, isWinning(1, 1))
                    assertEquals(true, isWinning(2, 1))
                }
            }
            """.trimIndent(),
        )
    }
}

/** The process whose pid, once it runs, is the line in [pidFile]. */
internal fun awaitProcess(
    pidFile: File,
    context: () -> String = { "" },
): ProcessHandle {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120)
    while (System.nanoTime() < deadline) {
        val line = if (pidFile.isFile) pidFile.readText() else ""
        if (line.endsWith("\n")) return ProcessHandle.of(line.trim().toLong()).orElseThrow()
        Thread.sleep(50)
    }
    error("nothing wrote $pidFile: ${context()}")
}
