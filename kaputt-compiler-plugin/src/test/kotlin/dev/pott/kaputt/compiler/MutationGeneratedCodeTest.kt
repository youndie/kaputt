package dev.pott.kaputt.compiler

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Code a compiler plugin generated is nobody's to test: a survivor there is not a missing test, and a kill only
 * says the plugin's output is wired (#8). kotlinx.serialization is the plugin consumers meet: its `$serializer`
 * object builds the descriptor — the serial name, the element count, `addElement(name, isOptional)` — in an
 * `init` block, and with a map property the class gets a generated `$childSerializers` field as well.
 */
class MutationGeneratedCodeTest {
    @Test
    fun `GIVEN a serializable class WHEN instrumenting THEN only the code written in the file is mutated`() {
        val compiled = MutationCompilerHarness.compile(SOURCE, withSerialization = true)

        val placed = compiled.mutations.map { "${it.function}:${it.line} ${it.description}" }
        assertTrue(compiled.mutations.isNotEmpty(), "the fixture's own function must still be mutated")
        // The default value is the fixture's own code; everything else outside `doubled` would be the plugin's.
        assertEquals(
            listOf("<init>:7 replaced \"none\" with \"\""),
            compiled.mutations.filter { it.function != "doubled" }.map { "${it.function}:${it.line} ${it.description}" },
            "mutants outside the code the fixture wrote, of $placed",
        )
    }

    private companion object {
        val SOURCE =
            """
            import kotlinx.serialization.Serializable

            @Serializable
            data class Reading(
                val label: String,
                val values: Map<String, Int>,
                val note: String = "none",
            )

            fun doubled(reading: Reading): Int = reading.values.size * 2
            """.trimIndent()
    }
}
