package dev.pott.kaputt.gradle

import dev.pott.kaputt.compiler.MutationPoint
import kotlin.test.Test
import kotlin.test.assertEquals

class OncePerLoadTest {
    @Test
    fun `GIVEN a point run at class load WHEN widening THEN it is verified by every test of its file`() {
        val covering =
            mapOf(
                "init" to setOf("FirstLoaderTest#loads"),
                "reader" to setOf("ReaderTest#reads", "ReaderTest#readsAgain"),
                "elsewhere" to setOf("OtherTest#other"),
            )

        val widened = OncePerLoad.widen(covering, POINTS)

        assertEquals(
            setOf("FirstLoaderTest#loads", "ReaderTest#reads", "ReaderTest#readsAgain"),
            widened["init"],
        )
        assertEquals(covering["reader"], widened["reader"])
        assertEquals(covering["elsewhere"], widened["elsewhere"])
    }

    @Test
    fun `GIVEN no test reached the file WHEN widening THEN the point stays unreached`() {
        val covering = mapOf("elsewhere" to setOf("OtherTest#other"))

        assertEquals(covering, OncePerLoad.widen(covering, POINTS))
    }

    private companion object {
        fun point(
            id: String,
            file: String,
            once: Boolean = false,
        ) = MutationPoint(
            id = id,
            operator = "math",
            filePath = file,
            line = 1,
            function = id,
            description = "replaced '+' with '-'",
            runsOncePerLoad = once,
        )

        val POINTS =
            listOf(
                point("init", "/src/Values.kt", once = true),
                point("reader", "/src/Values.kt"),
                point("elsewhere", "/src/Other.kt"),
            )
    }
}
