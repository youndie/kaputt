package dev.pott.kaputt.compiler

import dev.pott.kaputt.compiler.MutationCompilerHarness.invokeStatic
import dev.pott.kaputt.compiler.MutationCompilerHarness.withMutant
import kotlin.test.Test
import kotlin.test.assertEquals

/** The deadline check a loop body gets must leave the shape the loop lowerings read intact (#18). */
class MutationLoopBodyTest {
    @Test
    fun `GIVEN a for loop that is the whole body of a while loop WHEN instrumenting THEN it compiles and runs`() {
        val total = withMutant(fixture, null) { loader -> invokeStatic(loader, CLASS, "sumUntil", 10, listOf(3, 4)) }

        assertEquals(14, total)
    }

    @Test
    fun `GIVEN a for loop that is the whole body of a do-while loop WHEN instrumenting THEN it compiles and runs`() {
        val total = withMutant(fixture, null) { loader -> invokeStatic(loader, CLASS, "sumAtLeastOnce", 0, listOf(3, 4)) }

        assertEquals(7, total)
    }

    companion object {
        private const val CLASS = "fixture.LoopsKt"

        private val SOURCE =
            """
            @file:JvmName("LoopsKt")

            package fixture

            fun sumUntil(limit: Int, steps: List<Int>): Int {
                var total = 0
                while (total < limit) {
                    for (step in steps) {
                        total += step
                    }
                }
                return total
            }

            fun sumAtLeastOnce(limit: Int, steps: List<Int>): Int {
                var total = 0
                do {
                    for (step in steps) {
                        total += step
                    }
                } while (total < limit)
                return total
            }
            """.trimIndent()

        private val fixture: MutationCompilerHarness.CompiledFixture by lazy { MutationCompilerHarness.compile(SOURCE) }
    }
}
