package dev.pott.kaputt.runtime

import org.junit.platform.engine.FilterResult
import org.junit.platform.engine.discovery.DiscoverySelectors
import org.junit.platform.engine.support.descriptor.MethodSource
import org.junit.platform.launcher.PostDiscoveryFilter
import org.junit.platform.launcher.TestExecutionListener
import org.junit.platform.launcher.TestIdentifier
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder
import org.junit.platform.launcher.core.LauncherFactory

/**
 * Drives JUnit Platform suites, which covers Jupiter and anything else with a
 * platform engine such as Kotest. The launcher API is the same on the 1.x
 * releases that ship with JUnit 5 and the 6.x ones.
 */
internal class PlatformDriver(
    private val loader: ClassLoader,
) : TestDriver {
    override fun runClasses(
        classNames: List<String>,
        failFast: Boolean,
    ): Int {
        val selectors = classNames.map(DiscoverySelectors::selectClass)
        return execute(if (failFast) selectors.map(::listOf) else listOf(selectors))
    }

    override fun runMethods(
        methods: List<String>,
        failFast: Boolean,
    ): Int {
        val groups = if (failFast) groupByClass(methods) else listOf(methods)
        return execute(
            groups.map { group -> group.flatMap(::methodSelectors) },
        )
    }

    /**
     * Selects a covering method by name whatever its parameters. A name alone makes the platform
     * look for a method with none, so `fun test(@TempDir dir: File)` would run nothing (#19).
     */
    private fun methodSelectors(method: String): List<org.junit.platform.engine.DiscoverySelector> {
        val className = method.substringBefore('#')
        val methodName = method.substringAfter('#')
        val type = runCatching { Class.forName(className, false, loader) }.getOrNull()
        val declared =
            type
                ?.let { (it.methods.asSequence() + it.declaredMethods.asSequence()).filter { m -> m.name == methodName } }
                ?.distinct()
                ?.toList()
                .orEmpty()
        if (type == null || declared.isEmpty()) return listOf(DiscoverySelectors.selectMethod(className, methodName))
        return declared.map { DiscoverySelectors.selectMethod(type, it) }
    }

    /** The platform decides what holds tests, so every candidate is offered. */
    override fun testClassNames(candidates: List<String>): List<String> = candidates

    /** Runs the groups in order, stopping after the first group with a failure. */
    private fun execute(groups: List<List<org.junit.platform.engine.DiscoverySelector>>): Int {
        if (groups.all { it.isEmpty() }) return MutationTestRunner.EXIT_NO_TESTS
        val listener = CountingListener()
        val launcher = LauncherFactory.create()
        Thread.currentThread().contextClassLoader = loader
        for (selectors in groups) {
            if (selectors.isEmpty()) continue
            launcher.execute(
                LauncherDiscoveryRequestBuilder
                    .request()
                    .selectors(selectors)
                    .filters(EXCLUDED_TESTS)
                    .build(),
                listener,
            )
            if (listener.failures > 0) break
        }
        println("Tests run: ${listener.run}, failures: ${listener.failures}")
        return when {
            listener.failures > 0 -> MutationTestRunner.EXIT_FAILURES
            listener.run == 0 -> MutationTestRunner.EXIT_NO_TESTS
            else -> MutationTestRunner.EXIT_SUCCESS
        }
    }

    private class CountingListener : TestExecutionListener {
        var run = 0
        var failures = 0

        override fun executionStarted(identifier: TestIdentifier) {
            if (identifier.isTest) mutationCurrentTest(identifier.testName())
        }

        override fun executionFinished(
            identifier: TestIdentifier,
            result: org.junit.platform.engine.TestExecutionResult,
        ) {
            if (!identifier.isTest) return
            run++
            // FAILED only. ABORTED is a failed assumption, which Gradle's test task reports as skipped:
            // counting it here failed the baseline of a suite that is green under `test` (#22).
            if (result.status == org.junit.platform.engine.TestExecutionResult.Status.FAILED) {
                failures++
                result.throwable.ifPresent {
                    println(
                        "${MutationTestRunner.FAILURE_PREFIX}" +
                            "${identifier.displayName}: ${it.message}",
                    )
                }
            }
            mutationCurrentTest(null)
            print('.')
            System.out.flush()
        }

        /** `Class#method`, matching the ids coverage records. */
        private fun TestIdentifier.testName(): String {
            val method =
                source
                    .filter { it is org.junit.platform.engine.support.descriptor.MethodSource }
                    .map { it as org.junit.platform.engine.support.descriptor.MethodSource }
            return if (method.isPresent) {
                "${method.get().className}#${method.get().methodName}"
            } else {
                legacyReportingName
            }
        }
    }

    private companion object {
        /** Leaves out the methods an exclude pattern names (#12). */
        val EXCLUDED_TESTS =
            PostDiscoveryFilter { descriptor ->
                val source = descriptor.source.orElse(null)
                if (source is MethodSource && MutationTestRunner.isExcludedTest(source.className, source.methodName)) {
                    FilterResult.excluded("excluded from the mutation run")
                } else {
                    FilterResult.included("not excluded")
                }
            }
    }
}
