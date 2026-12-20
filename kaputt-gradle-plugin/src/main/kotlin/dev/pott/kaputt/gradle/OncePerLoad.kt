package dev.pott.kaputt.gradle

import dev.pott.kaputt.compiler.MutationPoint

/**
 * Mutation points that run once per loaded class ([MutationPoint.runsOncePerLoad]): a top-level or
 * `object` property's initializer, an `object`'s `init` block. Two things a batch and coverage take
 * for granted do not hold for them.
 *
 * - A fork that switches mutants never runs such a point again once its class is loaded, so a
 *   mutant there is verified only in a fork of its own, before anything loads the class.
 * - Coverage credits the point to the test that happened to load the class first, not to the tests
 *   that read the value. The tests that executed any point of the same file are the closest
 *   measured stand-in: a value is mostly read by the file's own code. One read only from another
 *   file is still missed, and its mutant can survive.
 */
object OncePerLoad {
    fun widen(
        covering: Map<String, Set<String>>,
        points: List<MutationPoint>,
    ): Map<String, Set<String>> {
        val onceIds = points.filter { it.runsOncePerLoad }.mapTo(HashSet()) { it.id }
        if (onceIds.isEmpty()) return covering
        val byFile =
            points
                .groupBy { it.filePath }
                .mapValues { (_, inFile) -> inFile.flatMapTo(LinkedHashSet()) { covering[it.id].orEmpty() } }
        return covering +
            points.filter { it.id in onceIds }.mapNotNull { point ->
                byFile[point.filePath]?.takeIf { it.isNotEmpty() }?.let { tests -> point.id to tests }
            }
    }
}
