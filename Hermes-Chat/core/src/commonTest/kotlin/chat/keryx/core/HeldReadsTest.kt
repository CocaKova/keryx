package chat.keryx.core

import chat.keryx.core.model.HeldReads
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Reads the gateway refused to record, kept on the phone until the chat moves on. */
class HeldReadsTest {

    @Test
    fun `a hold covers the chat until new activity lands`() {
        val holds = mapOf("20261207_115302_fada0b" to 1_000L)
        assertTrue(HeldReads.covers(holds, "20261207_115302_fada0b", 1_000L))
        assertFalse(HeldReads.covers(holds, "20261207_115302_fada0b", 1_001L))
        assertFalse(HeldReads.covers(holds, "other", 5L))
    }

    @Test
    fun `round trip keeps ids with separators in them intact and drops junk`() {
        val holds = mapOf("local-abc" to 42L, "a:b|c" to 7L)
        assertEquals(holds, HeldReads.decode(HeldReads.encode(holds)))
        assertEquals(emptyMap(), HeldReads.decode(setOf("no-separator", "\u001F12", "id\u001Fnot-a-number")))
    }

    @Test
    fun `past the cap the oldest activity goes first`() {
        val holds = (0 until HeldReads.CAP + 5).associate { "s$it" to it.toLong() }
        val kept = HeldReads.decode(HeldReads.encode(holds))
        assertEquals(HeldReads.CAP, kept.size)
        assertFalse("s0" in kept)
        assertTrue("s${HeldReads.CAP + 4}" in kept)
    }

    @Test
    fun `only a 4xx answer counts as a refusal`() {
        assertTrue(HeldReads.isRefusal("HTTP 409 for /api/sessions/x — {\"detail\":\"admission_conflict\"}"))
        assertTrue(HeldReads.isRefusal("HTTP 403 for /api/sessions/x"))
        assertFalse(HeldReads.isRefusal("HTTP 503 for /api/sessions/x"))
        assertFalse(HeldReads.isRefusal("timeout"))
        assertFalse(HeldReads.isRefusal(null))
    }
}
