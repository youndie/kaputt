package dev.pott.kaputt.gradle

import org.gradle.testkit.runner.GradleRunner
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Drives a real Gradle build, which is the only place the target wiring is
 * exercised: manifests, per-target logs and the guard that stops a target from
 * silently verifying nothing.
 */
class MutationWiringTest {
    private val projectDir: File =
        File.createTempFile("mutation-wiring", "").let { file ->
            file.delete()
            file.mkdirs()
            file
        }

    @AfterTest
    fun cleanUp() {
        projectDir.deleteRecursively()
    }

    @Test
    fun `GIVEN a jvm module WHEN mutationTest runs THEN it reports per-mutant verdicts`() {
        writeProject(withTest = true)

        val output = run("mutationTest").output

        assertContains(output, "mutants:")
        val logs = File(projectDir, "build/reports/mutation-test/logs").listFiles().orEmpty()
        assertTrue(
            logs.any {
                it.name.startsWith("baseline-")
            },
            "no baseline log: ${logs.toList()}",
        )
        assertTrue(
            File(projectDir, "build/mutation/jvm/mutations.tsv").readLines().isNotEmpty(),
            "manifest is empty",
        )
    }

    @Test
    fun `GIVEN a jvm module WHEN mutationTest runs for the jvm target only THEN its mutants run`() {
        // A kotlin("jvm") target has an empty name; the run calls it `jvm`, and so must the
        // selection that decides what to instrument (#15).
        writeProject(withTest = true)

        val output = run("mutationTest", "-Pmutation.targets=jvm").output

        assertContains(output, "mutants:")
        assertTrue(
            File(projectDir, "build/mutation/jvm/mutations.tsv").readLines().isNotEmpty(),
            "manifest is empty",
        )
    }

    @Test
    fun `GIVEN an exclude is configured WHEN mutationTest runs THEN the compile still succeeds`() {
        writeProject(withTest = true, extraConfig = "mutation { excludes.add(\"*Generated*\") }")

        val output = run("mutationTest").output

        assertContains(output, "mutants:")
    }

    @Test
    fun `GIVEN two globs in mutation target WHEN mutationTest runs THEN it mutates both files and no other (#24)`() {
        writeProject(withTest = true)
        val main = File(projectDir, "src/main/kotlin")
        File(main, "Draw.kt").writeText("fun isDraw(a: Int, b: Int): Boolean = a == b\n")
        File(main, "Untouched.kt").writeText("fun isLosing(a: Int, b: Int): Boolean = a < b\n")

        val output = run("mutationTest", "-Pmutation.target=*Score.kt, *Draw.kt").output

        assertContains(output, "Score.kt:")
        assertContains(output, "Draw.kt:")
        assertTrue("Untouched.kt:" !in output, "a file neither glob names was mutated")
    }

    @Test
    fun `GIVEN an include glob with a comma WHEN mutationTest runs THEN the build names the glob (#24)`() {
        writeProject(withTest = true, extraConfig = "mutation { includes.add(\"*{Score,Draw}.kt\") }")

        val output = runAndFail("mutationTest").output

        assertContains(output, "*{Score,Draw}.kt")
    }

    @Test
    fun `GIVEN a JUnit Platform suite with junit 4 on its classpath WHEN mutationTest runs THEN the tests are found`() {
        // Compose ui-test and the vintage engine bring junit:junit into suites
        // that run on JUnit Platform; the driver must follow the test task.
        writeProject(
            withTest = true,
            testDependencies =
                """
                testImplementation(kotlin("test-junit5"))
                testRuntimeOnly("junit:junit:4.13.2")
                testRuntimeOnly("org.junit.platform:junit-platform-launcher")
                """.trimIndent(),
            extraConfig = "tasks.test { useJUnitPlatform() }",
        )

        val output = run("mutationTest").output

        assertTrue("has no tests" !in output, "the suite was not found:\n$output")
        assertContains(output, "KILLED ")
    }

    @Test
    fun `GIVEN a test task that depends on a task WHEN mutationTest runs THEN that task runs first`() {
        // The test task's explicit dependsOn - a fixture, a publication the tests resolve - is not
        // reachable through its classpath, so mutationTest has to follow it itself (#11).
        writeProject(
            withTest = false,
            extraConfig =
                """
                val fixture = layout.buildDirectory.file("fixture/limit.txt")
                tasks.register("writeFixture") {
                    outputs.file(fixture)
                    doLast { fixture.get().asFile.apply { parentFile.mkdirs() }.writeText("1") }
                }
                tasks.test {
                    dependsOn("writeFixture")
                    systemProperty("fixture", fixture.get().asFile.path)
                }
                """.trimIndent(),
        )
        File(projectDir, "src/test/kotlin/ScoreTest.kt").apply { parentFile.mkdirs() }.writeText(
            """
            import java.io.File
            import kotlin.test.Test
            import kotlin.test.assertEquals

            class ScoreTest {
                @Test
                fun boundary() {
                    val limit = File(System.getProperty("fixture")).readText().trim().toInt()
                    assertEquals(false, isWinning(limit, limit))
                    assertEquals(true, isWinning(limit + 1, limit))
                }
            }
            """.trimIndent(),
        )

        val output = run("mutationTest").output

        assertContains(output, "Task :writeFixture")
        assertTrue("exited 1" !in output, "the baseline failed:\n$output")
        assertContains(output, "KILLED ")
    }

    @Test
    fun `GIVEN one excluded test method WHEN mutationTest runs on JUnit 4 THEN it alone is left out`() {
        writeProjectWithAnUnrunnableTest(extraConfig = "mutation { excludeTests.add(\"ScoreTest.needsAnotherProcess\") }")

        val output = run("mutationTest").output

        assertTrue("exited 1" !in output, "the excluded test ran:\n$output")
        assertContains(output, "KILLED ")
    }

    @Test
    fun `GIVEN one excluded test method WHEN mutationTest runs on JUnit Platform THEN it alone is left out`() {
        writeProjectWithAnUnrunnableTest(
            testDependencies =
                """
                testImplementation(kotlin("test-junit5"))
                testRuntimeOnly("org.junit.platform:junit-platform-launcher")
                """.trimIndent(),
            extraConfig = "tasks.test { useJUnitPlatform() }",
        )

        val output = run("mutationTest", "-Pmutation.excludeTests=ScoreTest.needsAnotherProcess").output

        assertTrue("exited 1" !in output, "the excluded test ran:\n$output")
        assertContains(output, "KILLED ")
    }

    @Test
    fun `GIVEN a top-level value read by a test that did not load its class WHEN mutationTest runs THEN its mutants die (#26)`() {
        writeProject(withTest = false)
        val main = File(projectDir, "src/main/kotlin")
        // A file whose only mutation points run at class load: nothing else in it records which tests reach it.
        File(main, "Limits.kt").writeText("val LIMIT: Int = 2 * 3\n\nfun touch() {}\n")
        File(main, "Gate.kt").writeText("fun isBig(x: Int): Boolean = x > LIMIT\n")
        File(projectDir, "src/test/kotlin/GateTest.kt").apply { parentFile.mkdirs() }.writeText(
            """
            import org.junit.FixMethodOrder
            import org.junit.runners.MethodSorters
            import kotlin.test.Test
            import kotlin.test.assertEquals

            @FixMethodOrder(MethodSorters.NAME_ASCENDING)
            class GateTest {
                @Test
                fun a_loads() = touch()

                @Test
                fun b_reads() {
                    assertEquals(false, isBig(6))
                    assertEquals(true, isBig(7))
                }
            }
            """.trimIndent(),
        )

        val output = run("mutationTest").output

        assertContains(output, "Limits.kt:1")
        assertTrue(
            output.lines().none { "SURVIVED Limits.kt" in it },
            "a mutant of LIMIT survived:\n$output",
        )
    }

    /** A suite whose one test cannot pass under mutationTest, beside one that kills the mutants (#12). */
    private fun writeProjectWithAnUnrunnableTest(
        extraConfig: String = "",
        testDependencies: String = "testImplementation(kotlin(\"test-junit\"))",
    ) {
        writeProject(withTest = false, extraConfig = extraConfig, testDependencies = testDependencies)
        File(projectDir, "src/test/kotlin/ScoreTest.kt").apply { parentFile.mkdirs() }.writeText(
            """
            import kotlin.test.Test
            import kotlin.test.assertEquals
            import kotlin.test.fail

            class ScoreTest {
                @Test
                fun boundary() {
                    assertEquals(false, isWinning(1, 1))
                    assertEquals(true, isWinning(2, 1))
                }

                @Test
                fun needsAnotherProcess() {
                    // Under mutationTest kaputt's runner is on the stack; under the test task it is not.
                    if (Thread.currentThread().stackTrace.any { it.className.startsWith("dev.pott.kaputt") }) {
                        fail("runs only under the test task")
                    }
                }
            }
            """.trimIndent(),
        )
    }

    @Test
    fun `GIVEN tests that read files by relative path WHEN mutationTest runs THEN they run where the test task does`() {
        // A subproject, so the build's own directory is not the module's.
        File(projectDir, "settings.gradle.kts").writeText("rootProject.name = \"wiring\"\ninclude(\"app\")\n")
        File(projectDir, "build.gradle.kts").writeText("")
        val app = File(projectDir, "app")
        File(app, "build.gradle.kts").apply { parentFile.mkdirs() }.writeText(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "$KOTLIN_VERSION"
                id("dev.pott.kaputt")
            }
            repositories { mavenCentral(); mavenLocal() }
            dependencies { testImplementation(kotlin("test-junit")) }
            """.trimIndent(),
        )
        File(app, "data/limit.txt").apply { parentFile.mkdirs() }.writeText("1")
        File(app, "src/main/kotlin/Score.kt")
            .apply { parentFile.mkdirs() }
            .writeText("fun isWinning(a: Int, b: Int): Boolean = a > b\n")
        File(app, "src/test/kotlin/ScoreTest.kt").apply { parentFile.mkdirs() }.writeText(
            """
            import java.io.File
            import kotlin.test.Test
            import kotlin.test.assertEquals

            class ScoreTest {
                @Test
                fun boundary() {
                    val limit = File("data/limit.txt").readText().trim().toInt()
                    assertEquals(false, isWinning(limit, limit))
                    assertEquals(true, isWinning(limit + 1, limit))
                }
            }
            """.trimIndent(),
        )

        val output = run(":app:mutationTest").output

        assertTrue("exited 1" !in output, "the baseline failed:\n$output")
        assertContains(output, "KILLED ")
    }

    @Test
    fun `GIVEN a module tested only from another module WHEN mutationTest runs THEN those tests kill its mutants (#14)`() {
        writeModuleTestedFromAnother()

        val output = run(":lib:mutationTest").output

        assertContains(output, "app-test: 0 of")
        assertContains(output, "KILLED ")
        assertTrue("SURVIVED " !in output, "a mutant survived the tests of :app:\n$output")
    }

    @Test
    fun `GIVEN a test filter only another module's tests match WHEN mutationTest runs THEN they verify (#33)`() {
        writeModuleTestedFromAnother()

        val output = run(":lib:mutationTest", "-Pmutation.tests=ScoreTest").output

        assertContains(output, "Target 'jvm' has no tests")
        assertContains(output, "KILLED ")
    }

    private fun writeModuleTestedFromAnother() {
        File(projectDir, "settings.gradle.kts").writeText("rootProject.name = \"wiring\"\ninclude(\"lib\", \"app\")\n")
        File(projectDir, "build.gradle.kts").writeText("")
        val lib = File(projectDir, "lib")
        File(lib, "build.gradle.kts").apply { parentFile.mkdirs() }.writeText(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "$KOTLIN_VERSION"
                id("dev.pott.kaputt")
            }
            repositories { mavenCentral(); mavenLocal() }
            mutation { verifyingTestTasks.add(":app:test") }
            """.trimIndent(),
        )
        File(lib, "src/main/kotlin/Score.kt")
            .apply { parentFile.mkdirs() }
            .writeText("fun isWinning(a: Int, b: Int): Boolean = a > b\n")
        val app = File(projectDir, "app")
        File(app, "build.gradle.kts").apply { parentFile.mkdirs() }.writeText(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "$KOTLIN_VERSION"
                id("dev.pott.kaputt")
            }
            repositories { mavenCentral(); mavenLocal() }
            dependencies {
                implementation(project(":lib"))
                testImplementation(kotlin("test-junit"))
            }
            """.trimIndent(),
        )
        File(app, "src/test/kotlin/ScoreTest.kt").apply { parentFile.mkdirs() }.writeText(
            """
            import kotlin.test.Test
            import kotlin.test.assertEquals

            class ScoreTest {
                @Test
                fun boundary() {
                    assertEquals(false, isWinning(1, 1))
                    assertEquals(true, isWinning(2, 1))
                }
            }
            """.trimIndent(),
        )
    }

    @Test
    fun `GIVEN a Gradle plugin tested through TestKit WHEN mutationTest runs THEN the daemon's code is reached and killed (#13)`() {
        File(projectDir, "settings.gradle.kts").writeText("rootProject.name = \"wiring\"\n")
        File(projectDir, "build.gradle.kts").writeText(
            """
            plugins {
                `java-gradle-plugin`
                id("org.jetbrains.kotlin.jvm") version "$KOTLIN_VERSION"
                id("dev.pott.kaputt")
            }
            repositories { mavenCentral(); mavenLocal() }
            dependencies {
                testImplementation(gradleTestKit())
                testImplementation(kotlin("test-junit"))
            }
            gradlePlugin {
                plugins { create("score") { id = "score"; implementationClass = "ScorePlugin" } }
            }
            """.trimIndent(),
        )
        File(projectDir, "src/main/kotlin/Score.kt")
            .apply { parentFile.mkdirs() }
            .writeText("fun isWinning(a: Int, b: Int): Boolean = a > b\n")
        File(projectDir, "src/main/kotlin/ScorePlugin.kt").writeText(
            """
            import org.gradle.api.Plugin
            import org.gradle.api.Project

            class ScorePlugin : Plugin<Project> {
                override fun apply(project: Project) {
                    println("score: " + isWinning(1, 1) + " " + isWinning(2, 1))
                }
            }
            """.trimIndent(),
        )
        File(projectDir, "src/test/kotlin/ScorePluginTest.kt").apply { parentFile.mkdirs() }.writeText(
            """
            import org.gradle.testkit.runner.GradleRunner
            import java.io.File
            import kotlin.test.Test
            import kotlin.test.assertTrue

            class ScorePluginTest {
                @Test
                fun boundary() {
                    val dir = File.createTempFile("score", "").apply { delete(); mkdirs() }
                    File(dir, "settings.gradle.kts").writeText("")
                    File(dir, "build.gradle.kts").writeText("plugins { id(\"score\") }")
                    val output = GradleRunner.create().withProjectDir(dir).withPluginClasspath().withArguments("help").build().output
                    dir.deleteRecursively()
                    assertTrue("score: false true" in output, output)
                }
            }
            """.trimIndent(),
        )

        val output = run("mutationTest").output

        assertTrue("SURVIVED Score.kt" !in output, "a mutant the daemon runs survived:\n$output")
        assertEquals(4, Regex("KILLED Score\\.kt").findAll(output).count(), output)
    }

    @Test
    fun `GIVEN a test name with a comma WHEN mutationTest batches mutants THEN the test is found`() {
        // JUnit Platform: it refuses a method it cannot find, where JUnit 4
        // reports a failure and the mutant would pass for killed.
        writeProject(withTest = false)
        File(projectDir, "build.gradle.kts").writeText(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "$KOTLIN_VERSION"
                id("dev.pott.kaputt")
            }
            repositories { mavenCentral(); mavenLocal() }
            dependencies {
                testImplementation(kotlin("test-junit5"))
                testRuntimeOnly("org.junit.platform:junit-platform-launcher")
            }
            tasks.test { useJUnitPlatform() }
            """.trimIndent(),
        )
        File(projectDir, "src/test/kotlin/ScoreTest.kt").apply { parentFile.mkdirs() }.writeText(
            """
            import kotlin.test.Test
            import kotlin.test.assertEquals

            class ScoreTest {
                @Test
                fun `a tie is not a win, and one point more is`() {
                    assertEquals(false, isWinning(1, 1))
                    assertEquals(true, isWinning(2, 1))
                }
            }
            """.trimIndent(),
        )

        val output = run("mutationTest").output

        assertTrue("] ERROR " !in output, "a mutant could not run its tests:\n$output")
        assertContains(output, "KILLED ")
    }

    @Test
    fun `GIVEN a test filter that matches nothing WHEN mutationTest runs THEN the build fails and names it (#33)`() {
        writeProject(withTest = true)

        val output = runAndFail("mutationTest", "-Pmutation.tests=ScoreTset").output

        assertContains(output, "-Pmutation.tests=ScoreTset")
        val report = File(projectDir, "build/reports/mutation-test/mutation-report.json").readText()
        assertContains(report, "\"score\": null")
    }

    @Test
    fun `GIVEN a module without tests WHEN mutationTest runs THEN it says so instead of scoring zero`() {
        writeProject(withTest = false)

        val output = run("mutationTest").output

        assertContains(output, "has tests")
        assertTrue("survived" !in output, "a module with no tests must not report survivors")
    }

    private fun run(vararg args: String) =
        GradleRunner
            .create()
            .withProjectDir(projectDir)
            .withPluginClasspath()
            .withArguments(*args, "--stacktrace")
            .forwardOutput()
            .build()

    private fun runAndFail(vararg args: String) =
        GradleRunner
            .create()
            .withProjectDir(projectDir)
            .withPluginClasspath()
            .withArguments(*args, "--stacktrace")
            .forwardOutput()
            .buildAndFail()

    private fun writeProject(
        withTest: Boolean,
        extraConfig: String = "",
        testDependencies: String = "testImplementation(kotlin(\"test-junit\"))",
    ) {
        File(projectDir, "settings.gradle.kts").writeText("rootProject.name = \"wiring\"\n")
        File(projectDir, "build.gradle.kts").writeText(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "$KOTLIN_VERSION"
                id("dev.pott.kaputt")
            }
            repositories { mavenCentral(); mavenLocal() }
            dependencies {
            $testDependencies
            }
            $extraConfig
            """.trimIndent(),
        )
        val main = File(projectDir, "src/main/kotlin").apply { mkdirs() }
        File(main, "Score.kt").writeText("fun isWinning(a: Int, b: Int): Boolean = a > b\n")
        if (withTest) {
            val test = File(projectDir, "src/test/kotlin").apply { mkdirs() }
            File(test, "ScoreTest.kt").writeText(
                """
                import kotlin.test.Test
                import kotlin.test.assertEquals

                class ScoreTest {
                    @Test
                    fun boundary() {
                        assertEquals(false, isWinning(1, 1))
                        assertEquals(true, isWinning(2, 1))
                    }
                }
                """.trimIndent(),
            )
        }
    }

    private companion object {
        val KOTLIN_VERSION: String = System.getProperty("mutation.test.kotlinVersion")
    }
}
