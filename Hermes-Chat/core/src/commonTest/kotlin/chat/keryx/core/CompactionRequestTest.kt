package chat.keryx.core

import chat.keryx.core.model.SenderType
import chat.keryx.core.protocol.CompactionCarryOver
import chat.keryx.core.protocol.MessageRow
import chat.keryx.core.protocol.TranscriptBuilder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A task compaction cut in half keeps its question at the top of the chat. */
class CompactionRequestTest {

    private val ask = "[From the user] Build a voxel village.\n\nThe camera pace should be fast."

    // The shape the gateway stores, end of summary and restated request verbatim.
    private val carryOver = "[CONTEXT COMPACTION — REFERENCE ONLY] Earlier turns were compacted into the summary below.\n\n" +
        "## Summary\nBuilt the terrain.\n\n" +
        "--- END OF CONTEXT SUMMARY — respond to the message below, not the summary above ---\n\n" +
        "[STILL IN PROGRESS — this is the active request, restated after the compaction boundary because it was not finished yet. Continue it; do not start over.]\n" +
        ask + "\n"

    private fun row(id: Long, role: String, content: String) =
        MessageRow(id = id, role = role, content = content, toolName = null, timestamp = id * 1000, reasoning = null)

    @Test
    fun the_restated_request_is_read_from_the_carry_over() {
        assertEquals(ask, CompactionCarryOver.restatedRequest(carryOver))
        val finished = carryOver.substringBefore("[STILL IN PROGRESS")
        assertNull(CompactionCarryOver.restatedRequest(finished))
        assertNull(CompactionCarryOver.restatedRequest("[CONTEXT COMPACTION — REFERENCE ONLY] no end marker"))
    }

    @Test
    fun a_dropped_request_comes_back_as_yours_under_the_divider() {
        val out = TranscriptBuilder.build("r", listOf(row(2, "user", carryOver), row(3, "assistant", "Continuing.")))
        assertEquals(SenderType.SYSTEM, out[0].sender)
        assertEquals(SenderType.ME, out[1].sender)
        assertEquals(ask, out[1].content)
    }

    private val summaryOnly = carryOver.substringBefore("--- END OF CONTEXT SUMMARY")

    @Test
    fun hermes_one_absorbed_request_is_drawn_from_display_content() {
        // Hermes 1.0: the request rides on the summary row as display_content; its own row is gone.
        val carry = row(2, "user", summaryOnly).copy(displayContent = ask)
        val out = TranscriptBuilder.build("r", listOf(carry, row(3, "assistant", "Continuing.")))
        assertEquals(SenderType.SYSTEM, out[0].sender)
        assertEquals(SenderType.ME, out[1].sender)
        assertEquals(ask, out[1].content)
        assertEquals(1, out.count { it.sender == SenderType.ME })
    }

    @Test
    fun absorbed_and_restated_request_shows_once() {
        val carry = row(2, "user", carryOver).copy(displayContent = ask)
        val out = TranscriptBuilder.build("r", listOf(carry))
        assertEquals(1, out.count { it.sender == SenderType.ME })
    }

    @Test
    fun a_request_still_in_the_history_is_not_shown_twice() {
        val out = TranscriptBuilder.build("r", listOf(row(1, "user", ask), row(2, "user", carryOver)))
        assertEquals(1, out.count { it.sender == SenderType.ME })
    }
}
