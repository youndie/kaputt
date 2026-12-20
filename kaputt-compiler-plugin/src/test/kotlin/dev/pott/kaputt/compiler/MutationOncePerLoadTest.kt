package dev.pott.kaputt.compiler

import kotlin.test.Test
import kotlin.test.assertEquals

class MutationOncePerLoadTest {
    @Test
    fun `GIVEN code run at class initialisation WHEN compiling THEN its points are marked once per load`() {
        assertEquals(
            mapOf(
                "top-level property" to true,
                "object property" to true,
                "object init block" to true,
                "companion property" to true,
                "class property" to false,
                "class init block" to false,
                "function" to false,
                "lambda in a top-level property" to false,
            ),
            MARKERS.associateWith(::marked),
        )
    }

    private fun marked(marker: String): Boolean {
        val line = SOURCE.lines().indexOfFirst { "// $marker" in it } + 1
        val points = fixture.mutations.filter { it.line == line }
        check(points.isNotEmpty()) { "no mutation point on line $line ($marker)" }
        return points.map { it.runsOncePerLoad }.distinct().single()
    }

    private companion object {
        val MARKERS =
            listOf(
                "top-level property",
                "object property",
                "object init block",
                "companion property",
                "class property",
                "class init block",
                "function",
                "lambda in a top-level property",
            )

        val SOURCE =
            """
            package fixture

            val topLevel = 1 + 2 // top-level property

            val computeLater: (Int) -> Int = { it + 1 } // lambda in a top-level property

            object Holder {
                val held = 3 + 4 // object property
                val fromInit: Int

                init {
                    fromInit = 5 + 6 // object init block
                }
            }

            class WithCompanion {
                companion object {
                    val inCompanion = 7 + 8 // companion property
                }
            }

            class Instance {
                val perInstance = 9 + 10 // class property
                val fromInit: Int

                init {
                    fromInit = 11 + 12 // class init block
                }
            }

            fun called() = 13 + 14 // function
            """.trimIndent()

        val fixture by lazy { MutationCompilerHarness.compile(SOURCE) }
    }
}
