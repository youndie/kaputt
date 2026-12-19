package dev.pott.kaputt.runtime

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class FailFastDriverTest {
    private val driver = JUnit4Driver(FailFastDriverTest::class.java.classLoader)
    private val failing = FailingSample::class.java.name
    private val recording = RecordingSample::class.java.name

    @BeforeTest
    fun arm() {
        armed = true
        ran = 0
    }

    @AfterTest
    fun disarm() {
        armed = false
    }

    @Test
    fun `GIVEN fail fast WHEN the first class fails THEN later classes do not run`() {
        val code = driver.runClasses(listOf(failing, recording), failFast = true)

        assertEquals(MutationTestRunner.EXIT_FAILURES, code)
        assertEquals(0, ran)
    }

    @Test
    fun `GIVEN no fail fast WHEN the first class fails THEN every class runs`() {
        val code = driver.runClasses(listOf(failing, recording), failFast = false)

        assertEquals(MutationTestRunner.EXIT_FAILURES, code)
        assertEquals(1, ran)
    }

    @Test
    fun `GIVEN fail fast WHEN covering methods fail in the first class THEN later classes do not run`() {
        val code =
            driver.runMethods(listOf("$failing#fails", "$recording#records"), failFast = true)

        assertEquals(MutationTestRunner.EXIT_FAILURES, code)
        assertEquals(0, ran)
    }

    @Test
    fun `GIVEN fail fast WHEN nothing fails THEN every class runs`() {
        armed = false

        val code = driver.runClasses(listOf(failing, recording), failFast = true)

        assertEquals(MutationTestRunner.EXIT_SUCCESS, code)
        assertEquals(1, ran)
    }

    @Test
    fun `GIVEN methods of several classes WHEN grouped THEN classes keep their first order`() {
        assertEquals(
            listOf(listOf("B#x", "B#y"), listOf("A#z")),
            groupByClass(listOf("B#x", "A#z", "B#y")),
        )
    }

    /** Fails only while a test here drives it, so the module's own suite stays green. */
    class FailingSample {
        @org.junit.Test
        fun fails() {
            if (armed) throw AssertionError("armed")
        }
    }

    class RecordingSample {
        @org.junit.Test
        fun records() {
            ran++
        }
    }

    companion object {
        @Volatile
        var armed = false

        @Volatile
        var ran = 0
    }
}
