package chat.keryx.core

import chat.keryx.core.protocol.ForeignFollow
import chat.keryx.core.protocol.ForeignFollow.Action
import chat.keryx.core.protocol.ForeignFollow.State
import chat.keryx.core.protocol.SessionPulse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A room open on the phone must follow a turn that another door started. These pin the
 * decision, not the timer: when the gateway's row count moves past what the phone rendered,
 * and no local turn explains it, the transcript is re-read.
 */
class ForeignFollowTest {

    private fun pulse(count: Long, ended: Boolean = false, lastActiveMs: Long = 1_000L, working: Boolean = false) =
        SessionPulse(messageCount = count, lastActiveMs = lastActiveMs, ended = ended, working = working)

    @Test
    fun `first pulse is a baseline, never a re-read`() {
        val (s, a) = ForeignFollow.step(State(), pulse(105), busyLocally = false)
        assertEquals(Action.REBASELINE, a)
        assertEquals(State(seenCount = 105, rebaseline = false), s)
    }

    @Test
    fun `a foreign turn growing the row count re-reads the transcript`() {
        val base = State(seenCount = 105, rebaseline = false)
        val (s, a) = ForeignFollow.step(base, pulse(108), busyLocally = false)
        assertEquals(Action.REHYDRATE, a)
        assertEquals(108, s.seenCount)
        // Same count again: nothing to do.
        assertEquals(Action.HOLD, ForeignFollow.step(s, pulse(108), busyLocally = false).second)
    }

    @Test
    fun `a local turn is not foreign - its rows re-baseline instead of re-reading`() {
        var state = State(seenCount = 10, rebaseline = false)
        // Busy: the count is ignored entirely, even though it grew.
        val busy = ForeignFollow.step(state, pulse(14), busyLocally = true)
        assertEquals(Action.HOLD, busy.second)
        state = busy.first
        // First quiet pulse after our own turn: baseline to what the local runtime rendered.
        val quiet = ForeignFollow.step(state, pulse(16), busyLocally = false)
        assertEquals(Action.REBASELINE, quiet.second)
        assertEquals(16, quiet.first.seenCount)
        // Only growth AFTER that is someone else's.
        assertEquals(Action.REHYDRATE, ForeignFollow.step(quiet.first, pulse(17), busyLocally = false).second)
    }

    @Test
    fun `a shrinking count is a new baseline, not a re-read`() {
        val (s, a) = ForeignFollow.step(State(seenCount = 40, rebaseline = false), pulse(30), busyLocally = false)
        assertEquals(Action.REBASELINE, a)
        assertEquals(30, s.seenCount)
    }

    @Test
    fun `a failed fetch holds without losing the baseline`() {
        val base = State(seenCount = 40, rebaseline = false)
        assertEquals(base to Action.HOLD, ForeignFollow.step(base, null, busyLocally = false))
    }

    @Test
    fun `polling follows the session's own tempo`() {
        val now = 10_000_000L
        assertEquals(ForeignFollow.HOT_POLL_MS, ForeignFollow.nextDelayMs(pulse(5, lastActiveMs = now - 1_000), now, Action.HOLD))
        assertEquals(ForeignFollow.HOT_POLL_MS, ForeignFollow.nextDelayMs(pulse(5, lastActiveMs = 0), now, Action.REHYDRATE))
        assertEquals(ForeignFollow.COLD_POLL_MS, ForeignFollow.nextDelayMs(pulse(5, lastActiveMs = 0), now, Action.HOLD))
        assertEquals(ForeignFollow.COLD_POLL_MS, ForeignFollow.nextDelayMs(pulse(5, ended = true, lastActiveMs = now), now, Action.HOLD))
        assertEquals(ForeignFollow.WARM_POLL_MS, ForeignFollow.nextDelayMs(null, now, Action.HOLD))
    }

    /**
     * A foreign turn's long silent tool call writes no rows, so row growth alone would let
     * the working banner settle. The gateway's own mid-turn label carries it — bounded by
     * the heartbeat, so a label a crashed run left behind ages out instead of lighting forever.
     */
    @Test
    fun `the gateway's mid-turn label means live, until it goes stale or the session ends`() {
        val now = 10_000_000L
        assertTrue(ForeignFollow.isLive(pulse(5, working = true, lastActiveMs = now - 30_000), now))
        assertFalse(ForeignFollow.isLive(pulse(5, working = false, lastActiveMs = now - 30_000), now))
        assertFalse(ForeignFollow.isLive(pulse(5, working = true, ended = true, lastActiveMs = now), now))
        assertFalse(ForeignFollow.isLive(pulse(5, working = true, lastActiveMs = now - ForeignFollow.RECENT_MS - 1), now))
        assertFalse(ForeignFollow.isLive(null, now))
        // Live = tail it like a stream.
        assertEquals(ForeignFollow.LIVE_POLL_MS, ForeignFollow.nextDelayMs(pulse(5, working = true, lastActiveMs = now - 30_000), now, Action.HOLD))
    }

    /** Opening a room another door is driving read as idle for eight seconds (3.1.0-beta.4). */
    @Test
    fun `the first read happens at once, and live work is read faster than quiet`() {
        assertEquals(0L, ForeignFollow.firstDelayMs())
        val now = 10_000_000L
        // Live outranks a re-read's tempo: the banner's words come from this pulse.
        assertEquals(ForeignFollow.LIVE_POLL_MS, ForeignFollow.nextDelayMs(pulse(5, working = true, lastActiveMs = now), now, Action.REHYDRATE))
        assertTrue(ForeignFollow.LIVE_POLL_MS < ForeignFollow.HOT_POLL_MS)
        // A label left by a crashed run is not live: it does not hold the fast tempo.
        assertEquals(ForeignFollow.COLD_POLL_MS, ForeignFollow.nextDelayMs(pulse(5, working = true, lastActiveMs = 0), now, Action.HOLD))
    }

    @Test
    fun `the gateway's label becomes the banner's words`() {
        assertEquals("Running terminal", ForeignFollow.activityLabel("executing tool: terminal"))
        // A verb that already names its tool stays as the theater says it.
        assertEquals(
            chat.keryx.core.model.ToolGrammar.title("web_search", "", running = true),
            ForeignFollow.activityLabel("executing tool: web_search"),
        )
        assertEquals("Running 3 tools", ForeignFollow.activityLabel("executing 3 tools concurrently: terminal, read_file, web_search"))
        assertEquals("Running terminal", ForeignFollow.activityLabel("executing 1 tools concurrently: terminal"))
        // Everything around a model call is the model thinking.
        assertEquals("Reasoning", ForeignFollow.activityLabel("waiting for stream response (12s, thinking)"))
        assertEquals("Reasoning", ForeignFollow.activityLabel("receiving stream response"))
        assertEquals("Reasoning", ForeignFollow.activityLabel("API call #4 completed"))
        assertEquals("Reasoning", ForeignFollow.activityLabel("tool completed: terminal (2.1s)"))
        assertEquals("Reasoning", ForeignFollow.activityLabel("model reading the prompt"))
        assertEquals("Compacting", ForeignFollow.activityLabel("compression blocked (cooldown)"))
        assertEquals("Working", ForeignFollow.activityLabel("starting new turn"))
        // Anything else as the gateway put it, capitalized, kept to the cloud's width.
        assertEquals("Waiting out a Nous 401 on a valid key", ForeignFollow.activityLabel("waiting out a Nous 401 on a valid key"))
        val long = ForeignFollow.activityLabel("stale stream detected after 120s, reconnecting to the provider now")!!
        assertTrue(long.length <= ForeignFollow.ACTIVITY_MAX_CHARS)
        assertTrue(long.endsWith("…"))
        // No label: the caller keeps what the transcript says.
        assertEquals(null, ForeignFollow.activityLabel(null))
        assertEquals(null, ForeignFollow.activityLabel("   "))
    }
}
