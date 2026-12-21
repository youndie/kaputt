package dev.pott.kaputt.compiler

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A return that already is `emptyList()`, `emptySet()` or `emptyMap()` gets no empty-return mutant: the mutant would be
 * the original, survive every run and count against the score (#10).
 */
class MutationEmptyCollectionReturnTest {
    @Test
    fun `GIVEN a return of an empty collection WHEN instrumenting THEN only the non-empty returns are mutated`() {
        val compiled = MutationCompilerHarness.compile(SOURCE)

        val emptyReturns =
            compiled.mutations
                .filter { it.description.startsWith("replaced return value with empty") }
                .map { "${it.line} ${it.description}" }
                .sorted()
        assertEquals(
            listOf(
                "2 replaced return value with emptyList()",
                "6 replaced return value with emptySet()",
                "10 replaced return value with emptyMap()",
            ).sorted(),
            emptyReturns,
        )
    }

    private companion object {
        val SOURCE =
            """
            fun list(flag: Boolean): List<Int> {
                if (flag) return listOf(1)
                return emptyList()
            }
            fun set(flag: Boolean): Set<Int> {
                if (flag) return setOf(1)
                return emptySet()
            }
            fun map(flag: Boolean): Map<Int, Int> {
                if (flag) return mapOf(1 to 1)
                return emptyMap()
            }
            """.trimIndent()
    }
}
