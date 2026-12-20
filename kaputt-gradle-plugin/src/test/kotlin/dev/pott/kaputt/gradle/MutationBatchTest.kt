package dev.pott.kaputt.gradle

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class MutationBatchTest {
    @Test
    fun `GIVEN entries WHEN writing the batch file THEN one mutant per line`() {
        val content =
            MutationBatch.fileContent(
                listOf(
                    MutationBatch.Entry("aaa", listOf("A#one", "B#two")),
                    MutationBatch.Entry("bbb", listOf("C#three")),
                ),
            )

        assertEquals("aaa\tA#one,B#two\nbbb\tC#three", content)
    }

    @Test
    fun `GIVEN fork output WHEN parsing THEN verdicts are read per mutant`() {
        val verdicts =
            MutationBatch.parseVerdicts(
                """
                ....
                MUTANT aaa 0
                some noise
                MUTANT bbb 1
                """.trimIndent(),
            )

        assertEquals(mapOf("aaa" to 0, "bbb" to 1), verdicts)
    }

    @Test
    fun `GIVEN a batch cut short WHEN parsing THEN only reported mutants appear`() {
        val verdicts = MutationBatch.parseVerdicts("MUTANT aaa 0\n")

        assertEquals(setOf("aaa"), verdicts.keys)
    }

    @Test
    fun `GIVEN tests in different order WHEN keyed THEN mutants needing the same classes match`() {
        val a =
            MutationBatch.groupKey(
                listOf("a.ScoreTest#one", "a.ScoreTest#two", "b.OtherTest#x"),
            )
        val b = MutationBatch.groupKey(listOf("b.OtherTest#y", "a.ScoreTest#three"))

        assertEquals(a, b)
    }

    @Test
    fun `GIVEN tests in different classes WHEN keyed THEN keys differ`() {
        assertNotEquals(
            MutationBatch.groupKey(listOf("a.ScoreTest#one")),
            MutationBatch.groupKey(listOf("b.OtherTest#one")),
        )
    }

    @Test
    fun `GIVEN a fork that died mid-batch WHEN reading THEN only a failure after the last verdict counts`() {
        val log =
            """
            .FAILED: closesInOrder(): expected:<1> but was:<2>
            MUTANT aaaa1111 1
            .FAILED: closesOnCancellation(): expected:<false> but was:<true>
            """.trimIndent()

        val report = MutationBatch.read(log.lineSequence())

        assertEquals(mapOf("aaaa1111" to 1), report.verdicts)
        assertTrue(report.failedAfterLastVerdict)
    }

    @Test
    fun `GIVEN a fork that died before failing WHEN reading THEN failures before the last verdict do not count`() {
        val log =
            """
            .FAILED: closesInOrder(): expected:<1> but was:<2>
            MUTANT aaaa1111 1
            ...
            """.trimIndent()

        assertFalse(MutationBatch.read(log.lineSequence()).failedAfterLastVerdict)
    }

    @Test
    fun `GIVEN a fork that reported nothing WHEN reading THEN a failure anywhere counts`() {
        val log = ".FAILED: closesInOrder(): expected:<1> but was:<2>"

        val report = MutationBatch.read(log.lineSequence())

        assertEquals(emptyMap(), report.verdicts)
        assertTrue(report.failedAfterLastVerdict)
    }

    @Test
    fun `GIVEN a log on disk WHEN reading THEN it is read without loading it whole`() {
        val file = File.createTempFile("batch", ".log")
        try {
            file.bufferedWriter().use { out ->
                repeat(50_000) { out.write("WARN pass failed, the next one tries again\n\tat Loop.run(Loop.kt:1)\n") }
                out.write("MUTANT bbbb2222 0\n")
            }

            val report = MutationBatch.read(file)

            assertEquals(mapOf("bbbb2222" to 0), report.verdicts)
            assertFalse(report.failedAfterLastVerdict)
        } finally {
            file.delete()
        }
    }

    @Test
    fun `GIVEN no log WHEN reading THEN nothing was reported`() {
        val report = MutationBatch.read(File("does-not-exist.log"))

        assertEquals(MutationBatch.Report(emptyMap(), failedAfterLastVerdict = false), report)
    }
}
