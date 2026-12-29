package chat.keryx.app

import chat.keryx.app.transport.direct.SessionStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The seal a Stop schedules (~4 s later) may only fold the turn that was stopped. It used to
 * check "still streaming" alone, so a turn sent right after the Stop was sealed mid-stream: its
 * first words folded as the whole reply and the rest drawn again later. The store's turn number
 * is what tells the two turns apart.
 */
class StopSealTest {

    @Test
    fun everyTurnStartGetsANewNumber() {
        val st = SessionStore("s") { it }
        val before = st.turnNumber
        st.streamStart()
        val stopped = st.turnNumber
        assertNotEquals(before, stopped)
        st.streamDelta("partial")
        st.toolStart(chat.keryx.core.model.ToolCall(toolId = "c1", name = "terminal", context = "ls"))
        // Frames of the same turn never move it.
        assertEquals(stopped, st.turnNumber)
    }

    @Test
    fun aTurnStartedAfterTheStopIsNotTheStoppedOne() {
        val st = SessionStore("s") { it }
        st.streamStart()
        st.streamDelta("the stopped turn")
        val stopped = st.turnNumber
        // The stopped turn's own complete lands, then the next send's first delta starts a turn
        // lazily (no message.start): still streaming, but a different turn.
        st.streamComplete(finalText = "the stopped turn", error = false)
        assertFalse(st.isStreaming)
        st.streamDelta("a new")
        assertTrue(st.isStreaming)
        assertNotEquals(stopped, st.turnNumber)
    }

    @Test
    fun theStoppedTurnStillStreamingKeepsItsNumber() {
        val st = SessionStore("s") { it }
        st.streamReasoning("thinking…")
        val stopped = st.turnNumber
        st.streamReasoning(" still thinking")
        assertTrue(st.isStreaming)
        assertEquals(stopped, st.turnNumber)
    }
}
