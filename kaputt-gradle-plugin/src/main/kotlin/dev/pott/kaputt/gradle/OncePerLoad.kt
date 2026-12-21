package dev.pott.kaputt.gradle

import dev.pott.kaputt.compiler.MutationPoint
import dev.pott.kaputt.runtime.ANY_TEST

/**
 * Mutation points that run once per loaded class ([MutationPoint.runsOncePerLoad]): a top-level or
 * `object` property's initializer, an `object`'s `init` block. Two things a batch and coverage take
 * for granted do not hold for them.
 *
 * - A fork that switches mutants never runs such a point again once its class is loaded, so a
 *   mutant there is verified only in a fork of its own, before anything loads the class.
 * - Coverage credits the point to the test that happened to load the class first, not to the tests
 *   that read the value, and nothing measured names those: the value is read by code with no
 *   mutation point of its own (a `@Composable` body, a function kaputt skips, another file), or by
 *   a test that ran after the class was loaded (#26). So a point that any test reached is verified
 *   by the whole suite ([ANY_TEST]). One that no test reached stays unreached: nothing loaded its
 *   class, so nothing read the value.
 */
object OncePerLoad {
    fun widen(
        covering: Map<String, Set<String>>,
        points: List<MutationPoint>,
    ): Map<String, Set<String>> =
        covering +
            points
                .filter { it.runsOncePerLoad && !covering[it.id].isNullOrEmpty() }
                .associate { it.id to setOf(ANY_TEST) }
}
