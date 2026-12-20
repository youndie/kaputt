package example

import kotlin.test.Test
import kotlin.test.assertEquals

/** A class of its own, so that `-Pmutation.tests=DelayTest` has something to narrow to. */
class DelayTest {

    @Test
    fun `backs off further on each attempt`() {
        assertEquals(100, Retry.delayFor(attempt = 0))
        assertEquals(300, Retry.delayFor(attempt = 2))
    }
}
