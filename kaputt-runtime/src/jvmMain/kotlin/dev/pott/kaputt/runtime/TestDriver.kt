package dev.pott.kaputt.runtime

/**
 * Runs the tests of one process. Implementations reference their framework
 * directly, so the one that is missing from a consumer's classpath is never
 * loaded.
 */
internal interface TestDriver {
    /**
     * Runs whole test classes, returning an exit code. With [failFast] the
     * classes run one at a time and the run ends after the first class with a
     * failure: one failure decides the verdict, and the tests after it only
     * cost time, or never finish when the mutant broke their cleanup.
     */
    fun runClasses(
        classNames: List<String>,
        failFast: Boolean = false,
    ): Int

    /** Runs exactly the `Class#method` tests coverage attributed to a mutant, class by class with [failFast]. */
    fun runMethods(
        methods: List<String>,
        failFast: Boolean = false,
    ): Int

    /** Class names that hold tests this driver can run. */
    fun testClassNames(candidates: List<String>): List<String>
}

/** Groups `Class#method` names by class, keeping the order classes first appear in. */
internal fun groupByClass(methods: List<String>): List<List<String>> = methods.groupBy { it.substringBefore('#') }.values.toList()

internal object TestDrivers {
    fun forClasspath(loader: ClassLoader): TestDriver? =
        when {
            loader.canLoad("org.junit.runner.JUnitCore") -> JUnit4Driver(loader)
            loader.canLoad("org.junit.platform.launcher.core.LauncherFactory") -> PlatformDriver(loader)
            else -> null
        }

    private fun ClassLoader.canLoad(name: String): Boolean =
        try {
            Class.forName(name, false, this)
            true
        } catch (_: Throwable) {
            false
        }
}
