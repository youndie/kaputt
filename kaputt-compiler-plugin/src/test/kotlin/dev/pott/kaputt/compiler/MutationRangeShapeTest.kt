package dev.pott.kaputt.compiler

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A range mutant must leave `x in a until b` and `for (i in a until b)` as the compiler lowers them: two comparisons
 * and a counted loop. Wrapping the whole range in the mutant's guard made it an ordinary `IntRange` object, built on
 * every call with no mutant active — 48 bytes per piece in kachok's picker (#9). The range classes appearing in the
 * compiled fixture is that object.
 */
class MutationRangeShapeTest {
    @Test
    fun `GIVEN ranges in checks and loops WHEN instrumenting THEN no range object is built`() {
        val compiled = MutationCompilerHarness.compile(SOURCE)

        val descriptions = compiled.mutations.map(MutationPoint::description).toSet()
        assertTrue("replaced 'until' with '..'" in descriptions, "the until mutants are still placed: $descriptions")
        assertTrue("replaced '..' with 'until'" in descriptions, "the rangeTo mutants are still placed: $descriptions")
        assertTrue(descriptions.any { it.startsWith("replaced range start") }, "the Char start mutant is still placed")

        val classFile =
            compiled.outputDir
                .resolve("FixtureKt.class")
                .readBytes()
                .toString(Charsets.ISO_8859_1)
        assertEquals(
            emptyList(),
            listOf("kotlin/ranges/IntRange", "kotlin/ranges/LongRange", "kotlin/ranges/CharRange")
                .filter { it in classFile },
            "range classes referred to by the instrumented fixture",
        )
    }

    private companion object {
        val SOURCE =
            """
            fun inUntil(i: Int, size: Int): Boolean = i in 0 until size
            fun inInclusive(i: Long, last: Long): Boolean = i in 0L..last
            fun isLower(c: Char): Boolean = c in 'a'..'z'
            fun sumUntil(n: Int): Int {
                var s = 0
                for (i in 0 until n) s += i
                return s
            }
            fun sumInclusive(n: Int): Int {
                var s = 0
                for (i in 1..n) s += i
                return s
            }
            """.trimIndent()
    }
}
