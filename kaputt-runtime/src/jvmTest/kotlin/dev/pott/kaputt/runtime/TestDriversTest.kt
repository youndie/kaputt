package dev.pott.kaputt.runtime

import kotlin.test.Test
import kotlin.test.assertIs

class TestDriversTest {
    private val loader = TestDriversTest::class.java.classLoader

    @Test
    fun `GIVEN both frameworks and a platform test task WHEN choosing THEN the platform driver runs`() {
        assertIs<PlatformDriver>(TestDrivers.forClasspath(loader, MutationTestRunner.FRAMEWORK_PLATFORM))
    }

    @Test
    fun `GIVEN both frameworks and a junit 4 test task WHEN choosing THEN the junit 4 driver runs`() {
        assertIs<JUnit4Driver>(TestDrivers.forClasspath(loader, MutationTestRunner.FRAMEWORK_JUNIT4))
    }

    @Test
    fun `GIVEN both frameworks and no known task WHEN choosing THEN junit 4 wins as before`() {
        assertIs<JUnit4Driver>(TestDrivers.forClasspath(loader, null))
    }

    @Test
    fun `GIVEN a platform task but no launcher WHEN choosing THEN the framework present runs`() {
        val junit4Only =
            object : ClassLoader(loader) {
                override fun loadClass(
                    name: String,
                    resolve: Boolean,
                ): Class<*> {
                    if (name.startsWith("org.junit.platform.")) throw ClassNotFoundException(name)
                    return super.loadClass(name, resolve)
                }
            }

        assertIs<JUnit4Driver>(TestDrivers.forClasspath(junit4Only, MutationTestRunner.FRAMEWORK_PLATFORM))
    }
}
