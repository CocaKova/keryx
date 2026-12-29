package chat.keryx.app

import chat.keryx.app.presentation.OwedRead
import chat.keryx.app.presentation.deleteSaysGone
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DelegateGuardsTest {

    @Test
    fun `a read asked for mid-flight runs once more instead of being dropped`() = runTest {
        var reads = 0
        val gate = CompletableDeferred<Unit>()
        val r = OwedRead(backgroundScope)
        r.launch { reads++; if (reads == 1) gate.await() }
        runCurrent()
        assertEquals(1, reads)
        // Three asks while the first is in flight owe ONE more read, not three.
        repeat(3) { r.launch { reads++ } }
        runCurrent()
        assertEquals(1, reads)
        gate.complete(Unit)
        runCurrent()
        // The owed pass re-runs the first block (the read in flight), once.
        assertEquals(2, reads)
    }

    @Test
    fun `a read with nothing in flight starts at once and owes nothing`() = runTest {
        var reads = 0
        val r = OwedRead(backgroundScope)
        r.launch { reads++ }
        runCurrent()
        r.launch { reads++ }
        runCurrent()
        assertEquals(2, reads)
    }

    @Test
    fun `cancel drops the debt with the read`() = runTest {
        var reads = 0
        val gate = CompletableDeferred<Unit>()
        val r = OwedRead(backgroundScope)
        r.launch { reads++; gate.await() }
        runCurrent()
        r.launch { reads++ }
        r.cancel()
        runCurrent()
        assertEquals(1, reads)
    }

    @Test
    fun `only a gone session comes off the temporary ledger`() {
        assertTrue(deleteSaysGone(IllegalStateException("session not found: /api/sessions/abc")))
        assertTrue(deleteSaysGone(IllegalStateException("HTTP 404 for /api/sessions/abc")))
        assertTrue(deleteSaysGone(IllegalStateException("HTTP 410 for /api/sessions/abc")))
        assertFalse(deleteSaysGone(IllegalStateException("HTTP 500 for /api/sessions/abc")))
        assertFalse(deleteSaysGone(IllegalStateException("gateway not connected")))
        assertFalse(deleteSaysGone(java.io.IOException("timeout")))
        assertFalse(deleteSaysGone(null))
    }
}
