package dev.pott.kaputt.runtime

import org.junit.runner.Description
import org.junit.runner.JUnitCore
import org.junit.runner.Request
import org.junit.runner.manipulation.Filter
import org.junit.runner.notification.Failure
import org.junit.runner.notification.RunListener
import java.lang.reflect.Modifier

/** Drives JUnit 4 suites, which is what kotlin-test maps to on the jvm. */
internal class JUnit4Driver(
    private val loader: ClassLoader,
) : TestDriver {
    override fun runClasses(
        classNames: List<String>,
        failFast: Boolean,
    ): Int {
        val classes = load(classNames)
        if (classes.isEmpty()) return MutationTestRunner.EXIT_NO_TESTS
        reportOpaqueRunners(classes)
        val groups = if (failFast) classes.map(::listOf) else listOf(classes)
        return runGroups(
            groups.map { group ->
                Request.classes(*group.toTypedArray()).let { request ->
                    if (group.any(::hasExcludedTest)) request.filterWith(EXCLUDED_TESTS) else request
                }
            },
        )
    }

    private fun hasExcludedTest(type: Class<*>): Boolean =
        generateSequence(type) { it.superclass }
            .flatMap { it.declaredMethods.asSequence() }
            .any { MutationTestRunner.isExcludedTest(type.name, it.name) }

    override fun runMethods(
        methods: List<String>,
        failFast: Boolean,
    ): Int {
        val wanted = methods.toSet()
        val classes = load(methods.map { it.substringBefore('#') }.distinct())
        if (classes.isEmpty()) return MutationTestRunner.EXIT_NO_TESTS
        val filter =
            object : Filter() {
                override fun shouldRun(description: Description): Boolean =
                    coverageSelects(description, wanted) && EXCLUDED_TESTS.shouldRun(description)

                override fun describe(): String = "mutation coverage selection"
            }
        val groups = if (failFast) classes.map(::listOf) else listOf(classes)
        return runGroups(groups.map { group -> Request.classes(*group.toTypedArray()).filterWith(filter) })
    }

    /** Runs the requests in order, stopping after the first one with a failure. */
    private fun runGroups(requests: List<Request>): Int {
        val core = newCore()
        printedFailures = 0
        var runCount = 0
        var failureCount = 0
        for (request in requests) {
            val result = core.run(request)
            runCount += result.runCount
            failureCount += result.failureCount
            if (failureCount > 0) break
        }
        println("Tests run: $runCount, failures: $failureCount")
        return if (failureCount == 0) MutationTestRunner.EXIT_SUCCESS else MutationTestRunner.EXIT_FAILURES
    }

    override fun testClassNames(candidates: List<String>): List<String> = load(candidates).map { it.name }

    private fun load(names: List<String>): List<Class<*>> =
        names
            .mapNotNull { name ->
                try {
                    Class.forName(name, false, loader)
                } catch (_: Throwable) {
                    null
                }
            }.filter(::isRunnableTestClass)

    private var printedFailures = 0

    private fun newCore(): JUnitCore =
        JUnitCore().apply {
            addListener(
                object : RunListener() {
                    override fun testStarted(description: Description) {
                        mutationCurrentTest("${description.className}#${description.methodName}")
                    }

                    // Printed as it happens, like the platform driver does, so the
                    // parent can stop a fork whose verdict is already decided.
                    override fun testFailure(failure: Failure) {
                        if (printedFailures++ >= MAX_PRINTED_FAILURES) return
                        println("${MutationTestRunner.FAILURE_PREFIX}${failure.testHeader}: ${failure.message}")
                        System.out.flush()
                    }

                    override fun testFinished(description: Description) {
                        mutationCurrentTest(null)
                        print('.')
                        System.out.flush()
                    }
                },
            )
        }

    /**
     * Runners that load the code under test in their own classloader, such as
     * Robolectric, keep their execution out of the coverage this process
     * records, so the run says so rather than filtering their mutants away.
     */
    private fun reportOpaqueRunners(classes: List<Class<*>>) {
        val runners =
            classes
                .mapNotNull { it.getAnnotation(org.junit.runner.RunWith::class.java)?.value?.qualifiedName }
                .filter { name -> OPAQUE_RUNNERS.any(name::contains) }
                .distinct()
        if (runners.isEmpty()) return
        println("${MutationTestRunner.OPAQUE_RUNNER_PREFIX}${runners.joinToString()}")
        System.out.flush()
    }

    private fun isRunnableTestClass(candidate: Class<*>): Boolean = Companion.isRunnableTestClass(candidate)

    internal companion object {
        fun isRunnableTestClass(candidate: Class<*>): Boolean {
            if (candidate.isInterface || candidate.isAnnotation || candidate.isEnum) return false
            if (Modifier.isAbstract(candidate.modifiers)) return false
            if (candidate.enclosingClass != null && !Modifier.isStatic(candidate.modifiers)) return false
            if (candidate.getAnnotation(org.junit.runner.RunWith::class.java) != null) return true
            return generateSequence<Class<*>>(candidate) { it.superclass }
                .takeWhile { it != Any::class.java }
                .flatMap { it.declaredMethods.asSequence() }
                .any { it.getAnnotation(org.junit.Test::class.java) != null }
        }

        private val OPAQUE_RUNNERS = listOf("Robolectric", "AndroidJUnit4")
        private const val MAX_PRINTED_FAILURES = 10

        // Leaves out the methods an exclude pattern names (#12); classes stay, so a request never ends up empty.
        val EXCLUDED_TESTS: Filter =
            object : Filter() {
                override fun shouldRun(description: Description): Boolean =
                    !description.isTest || !MutationTestRunner.isExcludedTest(description.className, description.methodName)

                override fun describe(): String = "mutation test excludes"
            }

        /** Visible for tests: whether coverage attributed this description. */
        fun coverageSelects(
            description: Description,
            wanted: Set<String>,
        ): Boolean =
            if (description.isTest) {
                "${description.className}#${description.methodName}" in wanted
            } else {
                description.children.any { child -> coverageSelects(child, wanted) }
            }
    }
}
