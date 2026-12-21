package dev.pott.kaputt.runtime

import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.TestInfo
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Covering methods are selected by name; a Jupiter method that takes parameters is one of them (#19). */
class PlatformDriverTest {
    private val driver = PlatformDriver(PlatformDriverTest::class.java.classLoader)
    private val sample = ParameterSample::class.java.name

    @BeforeTest
    fun reset() {
        ran = 0
    }

    @Test
    fun `GIVEN a covering method that takes an injected parameter WHEN run by name THEN it runs`() {
        val code = driver.runMethods(listOf("$sample#writes into its own directory"), failFast = false)

        assertEquals(MutationTestRunner.EXIT_SUCCESS, code)
        assertEquals(1, ran)
    }

    @Test
    fun `GIVEN a covering method with no parameters WHEN run by name THEN it still runs`() {
        val code = driver.runMethods(listOf("$sample#takes nothing"), failFast = false)

        assertEquals(MutationTestRunner.EXIT_SUCCESS, code)
        assertEquals(1, ran)
    }

    @Test
    fun `GIVEN covering methods with and without parameters WHEN run with fail fast THEN both run`() {
        val code =
            driver.runMethods(
                listOf("$sample#writes into its own directory", "$sample#knows its own name", "$sample#takes nothing"),
                failFast = true,
            )

        assertEquals(MutationTestRunner.EXIT_SUCCESS, code)
        assertEquals(3, ran)
    }

    @Test
    fun `GIVEN a covering method whose assumption fails WHEN run THEN it is not a failure`() {
        val code = driver.runMethods(listOf("$sample#takes nothing", "$sample#needs what is not there"), failFast = false)

        // Aborted, as Gradle's own test task reports it, not failed: a baseline with an assumption
        // on a missing server is green (#22).
        assertEquals(MutationTestRunner.EXIT_SUCCESS, code)
        assertEquals(1, ran)
    }

    /** Jupiter tests; this module's suite runs on JUnit 4, so only the driver above runs them. */
    class ParameterSample {
        @org.junit.jupiter.api.Test
        fun `writes into its own directory`(
            @TempDir dir: File,
        ) {
            File(dir, "x").writeText("x")
            ran++
        }

        @org.junit.jupiter.api.Test
        fun `knows its own name`(info: TestInfo) {
            check(info.displayName.isNotEmpty())
            ran++
        }

        @org.junit.jupiter.api.Test
        fun `takes nothing`() {
            ran++
        }

        @org.junit.jupiter.api.Test
        fun `needs what is not there`() {
            Assumptions.assumeTrue(false, "no server for this test")
            ran++
        }
    }

    companion object {
        @JvmStatic
        var ran = 0
    }
}
