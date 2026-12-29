package chat.keryx.app

import chat.keryx.app.transport.direct.SessionStore
import chat.keryx.core.model.ToolCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Text the 100 ms publish gate holds shows when the gate opens, not when the next delta comes
 * (12-27: a brain sending every ~95 ms had its words land in ones and twos, 100 or 200 ms apart).
 * Time here is a counter and the queued flushes a list, so every case is exact.
 */
class StreamPublishGateTest {

    private companion object { const val GATE = 100L }

    private var now = 1_000_000L
    private val queued = mutableListOf<Pair<Long, () -> Unit>>()
    private val st = SessionStore("s", clock = { now }, later = { ms, block -> queued += (now + ms) to block }) { it }

    /** What the reader sees, and when it changed. */
    private val paints = mutableListOf<Pair<Long, String>>()
    private fun look() {
        val m = st.messages.value.lastOrNull() ?: return
        val shown = m.reasoning.orEmpty() + m.content
        if (paints.lastOrNull()?.second != shown) paints += now to shown
    }

    private fun advanceTo(t: Long) {
        while (true) {
            val next = queued.filter { it.first <= t }.minByOrNull { it.first } ?: break
            queued.remove(next)
            now = maxOf(now, next.first)
            next.second()
            look()
        }
        now = t
    }

    private fun everyDeltaShowsWithinOneWindow(send: (String) -> Unit) {
        st.streamStart()
        val t0 = now
        val sentAt = (0 until 60).map { i ->
            advanceTo(t0 + i * 95L)
            send("<$i>")
            look()
            now
        }
        advanceTo(now + 2 * GATE)
        // One paint per window: never faster than the gate, never a whole delta late.
        val gaps = paints.filter { it.second.isNotEmpty() }.zipWithNext { a, b -> b.first - a.first }
        assertEquals(List(gaps.size) { GATE }, gaps)
        sentAt.forEachIndexed { i, at ->
            val shownAt = paints.firstOrNull { "<$i>" in it.second }?.first
            assertTrue("delta $i sent at $at, shown at $shownAt", shownAt != null && shownAt - at <= GATE)
        }
    }

    @Test
    fun wordsJustInsideTheGateShowWhenItOpens() = everyDeltaShowsWithinOneWindow(st::streamDelta)

    @Test
    fun soDoesTheThinking() = everyDeltaShowsWithinOneWindow(st::streamReasoning)

    @Test
    fun aFastStreamQueuesOneFlushAtATime() {
        st.streamStart()
        repeat(100) { advanceTo(now + 5); st.streamDelta("x"); assertTrue(queued.size <= 1) }
    }

    @Test
    fun nothingIsPublishedAfterTheTurnEnds() {
        st.streamStart()
        st.streamDelta("one")
        advanceTo(now + 30)
        st.streamDelta(" two")
        st.streamComplete(finalText = "one two", error = false)
        val settled = st.messages.value
        advanceTo(now + 10 * GATE)
        assertTrue(st.messages.value === settled)
        assertEquals(listOf("one two"), settled.map { it.content })
    }

    @Test
    fun nothingIsPublishedForATurnThatWasAbandoned() {
        st.streamStart()
        st.streamDelta("one")
        advanceTo(now + 30)
        st.streamDelta(" two")
        st.abandonTurnQuietly()
        val before = st.messages.value
        advanceTo(now + 10 * GATE)
        assertTrue(st.messages.value === before)
    }

    @Test
    fun textAToolAlreadyShowedIsNotPublishedAgain() {
        st.streamStart()
        st.streamDelta("one")
        advanceTo(now + 30)
        st.streamDelta(" two")
        st.toolStart(ToolCall(toolId = "c1", name = "terminal", context = "ls"))
        val before = st.messages.value
        advanceTo(now + 10 * GATE)
        assertTrue(st.messages.value === before)
    }

    @Test
    fun aFlushLeftFromTheLastTurnDoesNotRushTheNextOne() {
        st.streamStart()
        st.streamDelta("old")
        advanceTo(now + 60)
        st.streamDelta(" tail") // its flush is due in 40 ms
        st.streamComplete(finalText = "old tail", error = false)
        st.streamStart()
        advanceTo(now + 40)
        st.streamDelta("new") // the gate is open: shown at once
        look()
        val opened = now
        advanceTo(now + 10)
        st.streamDelta(" words")
        advanceTo(now + 2 * GATE)
        assertEquals(opened + GATE, paints.first { it.second == "new words" }.first)
    }
}
