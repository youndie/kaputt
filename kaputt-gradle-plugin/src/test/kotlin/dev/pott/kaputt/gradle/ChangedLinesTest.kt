package dev.pott.kaputt.gradle

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChangedLinesTest {
    private val diff =
        """
        diff --git a/src/main/kotlin/Totals.kt b/src/main/kotlin/Totals.kt
        index 1111111..2222222 100644
        --- a/src/main/kotlin/Totals.kt
        +++ b/src/main/kotlin/Totals.kt
        @@ -10 +10 @@ fun total()
        -    return a + b
        +    return a - b
        @@ -20,0 +21,3 @@ fun discount()
        +    val x = 1
        +    val y = 2
        +    return x + y
        @@ -40,2 +43,0 @@ fun gone()
        -    removed()
        -    removed()
        diff --git a/src/main/kotlin/Old.kt b/src/main/kotlin/Old.kt
        deleted file mode 100644
        --- a/src/main/kotlin/Old.kt
        +++ /dev/null
        @@ -1,3 +0,0 @@
        -fun old() = 1
        """.trimIndent()

    @Test
    fun `GIVEN a changed line WHEN touches THEN only that line is changed`() {
        val changed = ChangedLines.parse(diff)

        assertTrue(changed.touches("src/main/kotlin/Totals.kt", 10))
        assertFalse(changed.touches("src/main/kotlin/Totals.kt", 9))
        assertFalse(changed.touches("src/main/kotlin/Totals.kt", 11))
    }

    @Test
    fun `GIVEN added lines WHEN touches THEN the whole added range counts`() {
        val changed = ChangedLines.parse(diff)

        assertTrue(changed.touches("src/main/kotlin/Totals.kt", 21))
        assertTrue(changed.touches("src/main/kotlin/Totals.kt", 23))
        assertFalse(changed.touches("src/main/kotlin/Totals.kt", 24))
    }

    @Test
    fun `GIVEN a mutation spanning lines WHEN one of them changed THEN it is touched`() {
        val changed = ChangedLines.parse(diff)

        assertTrue(changed.touches("src/main/kotlin/Totals.kt", startLine = 5, endLine = 10))
        assertFalse(changed.touches("src/main/kotlin/Totals.kt", startLine = 11, endLine = 20))
    }

    @Test
    fun `GIVEN a pure removal or a deleted file WHEN parse THEN nothing is left to mutate`() {
        val changed = ChangedLines.parse(diff)

        assertFalse(changed.touches("src/main/kotlin/Totals.kt", 43))
        assertEquals(setOf("src/main/kotlin/Totals.kt"), changed.files)
    }

    @Test
    fun `GIVEN an untracked file WHEN touches THEN every line counts`() {
        val changed = ChangedLines.parse("", untracked = listOf("src/main/kotlin/New.kt"))

        assertTrue(changed.touches("src/main/kotlin/New.kt", 1))
        assertTrue(changed.touches("src/main/kotlin/New.kt", 500))
        assertFalse(changed.touches("src/main/kotlin/Other.kt", 1))
    }

    @Test
    fun `GIVEN a quoted path WHEN parse THEN it is unquoted`() {
        val quoted =
            """
            +++ "b/src/S\303\266me File.kt"
            @@ -1 +1 @@
            """.trimIndent()

        assertTrue(ChangedLines.parse(quoted).touches("src/Söme File.kt", 1))
    }

    @Test
    fun `GIVEN a bare class name WHEN testClassPatterns THEN it also matches in any package`() {
        assertEquals(listOf("CartTest", "*.CartTest"), TestSelection.classPatterns("CartTest"))
        assertEquals(listOf("a.b.CartTest"), TestSelection.classPatterns("a.b.CartTest"))
        assertEquals(listOf("*Cart*"), TestSelection.classPatterns("*Cart*"))
    }
}
