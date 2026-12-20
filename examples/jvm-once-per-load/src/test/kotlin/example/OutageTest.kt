package example

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OutageTest {
    // One test reads every state, so every mutant of the file is covered by it alone and lands in
    // one batch. Each state is checked, so each string removed from the set has to fail it.
    @Test
    fun `a terminated connection is an outage and a refused statement is not`() {
        assertTrue(isOutage("57P01"))
        assertTrue(isOutage("57P02"))
        assertFalse(isOutage("23505"))
    }
}
