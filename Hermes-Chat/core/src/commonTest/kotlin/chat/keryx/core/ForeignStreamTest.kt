package chat.keryx.core

import chat.keryx.core.model.TheaterEvent
import chat.keryx.core.model.ToolStatus
import chat.keryx.core.protocol.ForeignStream
import chat.keryx.core.protocol.ForeignToolPairing
import chat.keryx.core.protocol.MessageRow
import chat.keryx.core.protocol.SessionPulse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 3.1.0-beta.5: a turn another door runs streams live when the Link can follow it. These pin
 * when the stream opens and closes, which held rows step aside for it, and how its id-less
 * tool frames pair up.
 */
class ForeignStreamTest {
    private val now = 10_000_000L
    private val live = SessionPulse(messageCount = 5, lastActiveMs = now - 1_000, ended = false, working = true)
    private val idle = SessionPulse(messageCount = 5, lastActiveMs = now - 1_000, ended = false, working = false)

    @Test
    fun `only a Link that lists the feature is used`() {
        assertTrue(ForeignStream.supported(listOf("stream", "stream.follow")))
        assertFalse(ForeignStream.supported(listOf("stream", "tools")))
        assertFalse(ForeignStream.supported(null))
    }

    @Test
    fun `opens only on screen, for a foreign turn that is running`() {
        assertTrue(ForeignStream.wanted(true, foreground = true, busyLocally = false, pulse = live, nowMs = now))
        assertFalse(ForeignStream.wanted(false, foreground = true, busyLocally = false, pulse = live, nowMs = now))
        assertFalse(ForeignStream.wanted(true, foreground = false, busyLocally = false, pulse = live, nowMs = now))
        assertFalse(ForeignStream.wanted(true, foreground = true, busyLocally = true, pulse = live, nowMs = now))
        assertFalse(ForeignStream.wanted(true, foreground = true, busyLocally = false, pulse = idle, nowMs = now))
        assertFalse(ForeignStream.wanted(true, foreground = true, busyLocally = false, pulse = null, nowMs = now))
    }

    @Test
    fun `an empty stream closes when the work is over, a turn waits for its stop`() {
        assertTrue(ForeignStream.shouldClose(streamTurn = false, foreground = true, busyLocally = false, pulse = idle, nowMs = now))
        assertFalse(ForeignStream.shouldClose(streamTurn = true, foreground = true, busyLocally = false, pulse = idle, nowMs = now))
        assertFalse(ForeignStream.shouldClose(streamTurn = false, foreground = true, busyLocally = false, pulse = live, nowMs = now))
        assertFalse(ForeignStream.shouldClose(streamTurn = false, foreground = true, busyLocally = false, pulse = null, nowMs = now))
        assertTrue(ForeignStream.shouldClose(streamTurn = true, foreground = false, busyLocally = false, pulse = live, nowMs = now))
        assertTrue(ForeignStream.shouldClose(streamTurn = true, foreground = true, busyLocally = true, pulse = live, nowMs = now))
    }

    @Test
    fun `a drawn turn with a quiet pulse goes stale after the grace`() {
        assertFalse(ForeignStream.stale(true, quietSinceMs = null, nowMs = now))
        assertFalse(ForeignStream.stale(true, quietSinceMs = now - 1_000, nowMs = now))
        assertTrue(ForeignStream.stale(true, quietSinceMs = now - ForeignStream.STALE_TURN_MS, nowMs = now))
        assertFalse(ForeignStream.stale(false, quietSinceMs = now - 60_000, nowMs = now))
    }

    @Test
    fun `a stream that never carried a frame gives up after its grace`() {
        assertFalse(ForeignStream.silent(openedAtMs = now - 1_000, lastFrameAtMs = 0L, nowMs = now))
        assertTrue(ForeignStream.silent(openedAtMs = now - ForeignStream.NO_FRAME_GIVEUP_MS, lastFrameAtMs = 0L, nowMs = now))
        assertFalse(ForeignStream.silent(openedAtMs = now - 60_000, lastFrameAtMs = now - 50_000, nowMs = now))
        assertFalse(ForeignStream.silent(openedAtMs = 0L, lastFrameAtMs = 0L, nowMs = now))
    }

    private fun row(id: Long, role: String, ts: Long = now - 5_000, kind: String? = null) =
        MessageRow(id = id, role = role, content = "x", toolName = null, timestamp = ts, reasoning = null, displayKind = kind)

    @Test
    fun `the running turn starts after the newest prompt`() {
        val rows = listOf(row(1, "user"), row(2, "assistant"), row(3, "user"), row(4, "assistant"), row(5, "tool"))
        assertEquals(3, ForeignStream.liveTurnStart(rows, now))
    }

    @Test
    fun `a machine row in the user role is not the prompt`() {
        val rows = listOf(row(1, "user"), row(2, "assistant"), row(3, "user", kind = "background_process"))
        assertEquals(1, ForeignStream.liveTurnStart(rows, now))
    }

    @Test
    fun `an old prompt or none at all sets nothing aside`() {
        assertNull(ForeignStream.liveTurnStart(listOf(row(1, "assistant")), now))
        assertNull(ForeignStream.liveTurnStart(
            listOf(row(1, "user", ts = now - ForeignStream.TURN_PROMPT_MAX_AGE_MS - 1)), now))
    }

    private fun ev(phase: String, name: String = "terminal", ok: Boolean? = null, result: String = "",
                   preview: String = "", diff: String = "") =
        TheaterEvent(phase = phase, name = name, ok = ok, result = result, preview = preview, ms = 1500, diff = diff,
                     added = if (diff.isBlank()) 0 else 2, removed = if (diff.isBlank()) 0 else 1)

    @Test
    fun `tool frames pair by name, oldest first`() {
        val p = ForeignToolPairing()
        val a = p.start(ev("start", preview = "ls -la\nmore"))
        val b = p.start(ev("start", name = "read_file"))
        val c = p.start(ev("start"))
        assertEquals("ls -la", a.context)
        assertEquals(ToolStatus.EXECUTING, a.status)
        val endA = p.end(ev("end", ok = true, result = "ok"))
        assertEquals(a.toolId, endA.toolId)
        assertEquals(ToolStatus.COMPLETED, endA.status)
        assertEquals(1.5, endA.durationS)
        assertEquals("ls -la", endA.context)
        val endB = p.end(ev("end", name = "read_file", ok = false, result = "boom"))
        assertEquals(b.toolId, endB.toolId)
        assertEquals(ToolStatus.FAILED, endB.status)
        assertEquals(c.toolId, p.end(ev("end")).toolId)
    }

    @Test
    fun `an end with no start still shows, and a diff lands on the call that just ended`() {
        val p = ForeignToolPairing()
        val orphan = p.end(ev("end", name = "patch", ok = true))
        assertTrue(orphan.toolId.startsWith("fx-"))
        val withDiff = p.diff(ev("diff", name = "patch", diff = "+a\n-b\n+c"))!!
        assertEquals(orphan.toolId, withDiff.toolId)
        assertEquals(2, withDiff.added)
        assertEquals(1, withDiff.removed)
        p.reset()
        assertNull(p.diff(ev("diff", diff = "+x")))
    }

    @Test
    fun `a long preview is cut to a row title`() {
        val call = ForeignToolPairing().start(ev("start", preview = "x".repeat(200)))
        assertEquals(80, call.context.length)
        assertTrue(call.context.endsWith("…"))
    }

    @Test
    fun `while the link draws a turn the socket's copy of it is not drawn too`() {
        for (t in listOf("reasoning.delta", "message.start", "message.delta", "tool.start", "message.complete"))
            assertTrue(ForeignStream.linkDraws(streamTurn = true, streamOpen = true, busyLocally = false, type = t), t)
        // Questions and session news only come over the socket.
        for (t in listOf("session.info", "request.cancel", "status.update"))
            assertFalse(ForeignStream.linkDraws(streamTurn = true, streamOpen = true, busyLocally = false, type = t), t)
        // No link turn, a dropped link, or this phone's own turn: the socket draws.
        assertFalse(ForeignStream.linkDraws(false, true, false, "reasoning.delta"))
        assertFalse(ForeignStream.linkDraws(true, false, false, "reasoning.delta"))
        assertFalse(ForeignStream.linkDraws(true, true, true, "reasoning.delta"))
    }
}
