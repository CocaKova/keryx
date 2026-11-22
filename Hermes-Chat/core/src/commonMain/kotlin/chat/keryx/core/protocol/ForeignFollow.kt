package chat.keryx.core.protocol

import chat.keryx.core.model.ToolGrammar

/**
 * A session's pulse as the gateway's session row reports it — enough to tell whether someone
 * OTHER than this phone is advancing the conversation.
 *
 * One gateway serves many doors (this app, the browser extension, the terminal, cron). A turn
 * that came in through another door runs in the gateway process and lands its rows in the
 * session store, but nothing pushes those rows at a phone that has the room open: the phone's
 * live events come from the runtime it attached, which is idle for a turn it did not start.
 * The 2026-09-07 symptom was notifications arriving for a session whose open room never moved.
 */
data class SessionPulse(
    /** Rows persisted for the session, every role. Grows per row as a turn proceeds. */
    val messageCount: Long,
    /** Epoch millis of the newest activity the gateway recorded. */
    val lastActiveMs: Long,
    /** The gateway stamped an end reason — nothing more is coming until someone speaks. */
    val ended: Boolean,
    /**
     * The gateway's mid-turn activity label is set (`last_activity_description`, e.g.
     * "running tool terminal"). It is stamped while a turn runs, heartbeat-refreshed at least
     * every 60s, and cleared when the turn exits — so a silent tool call still reads as work.
     */
    val working: Boolean = false,
    /**
     * The label itself, as the gateway wrote it (3.1.0-beta.4): "executing tool: terminal",
     * "waiting for stream response (12s, thinking)". The pulse used to keep only whether it was
     * set, so a room following a turn from another door lit the banner but could only say
     * "Working" — the phone's own turns name the tool or say "Reasoning", a foreign one said
     * nothing about what it was doing. [ForeignFollow.activityLabel] turns it into the banner's
     * words. Null when unset, or from a gateway that does not write it.
     */
    val activity: String? = null,
)

/**
 * The follow decision, kept pure so it can be pinned by tests: given what the phone last saw
 * and what the gateway now reports, re-read the transcript or hold.
 *
 * Two rules matter more than the polling:
 *  - A turn THIS phone is running is not foreign. While the room is busy locally the count is
 *    ignored, and the first quiet pulse afterwards re-baselines instead of re-reading — the
 *    local runtime already rendered those rows, and a re-read would only churn the timeline.
 *  - A count that went DOWN (undo, in-place compaction) is a new baseline, never a re-read;
 *    the code paths that shrink a session re-read on their own.
 */
object ForeignFollow {
    /**
     * Someone is working the session right now ([isLive]) (3.1.0-beta.4): the banner's words
     * come from this pulse, so it is read about as often as a person glances at it. One small
     * row per tick, and only while the room is on screen — the loop parks off screen (2.13.10),
     * and a session that goes quiet drops back to [HOT_POLL_MS], then [COLD_POLL_MS].
     */
    const val LIVE_POLL_MS = 2_000L
    /** The session moved within the last few minutes, or just grew: poll like a tail. */
    const val HOT_POLL_MS = 3_000L
    /** The fetch failed: try again soon, not aggressively. The FIRST read no longer waits on
     *  this (3.1.0-beta.4) — it happens at once; see [firstDelayMs]. */
    const val WARM_POLL_MS = 8_000L
    /** Ended, or quiet for a while: a slow heartbeat so a revived session is still noticed. */
    const val COLD_POLL_MS = 20_000L
    /** How recent the gateway's last activity must be to count as "moving". */
    const val RECENT_MS = 5 * 60_000L

    data class State(
        /** The row count the phone's transcript reflects; negative = not yet baselined. */
        val seenCount: Long = -1L,
        /** The next quiet pulse must become the baseline rather than trigger a re-read. */
        val rebaseline: Boolean = true,
    )

    enum class Action { HOLD, REBASELINE, REHYDRATE }

    fun step(state: State, pulse: SessionPulse?, busyLocally: Boolean): Pair<State, Action> {
        if (busyLocally) return state.copy(rebaseline = true) to Action.HOLD
        if (pulse == null) return state to Action.HOLD
        if (state.rebaseline || state.seenCount < 0L || pulse.messageCount < state.seenCount) {
            return State(seenCount = pulse.messageCount, rebaseline = false) to Action.REBASELINE
        }
        if (pulse.messageCount > state.seenCount) {
            return State(seenCount = pulse.messageCount, rebaseline = false) to Action.REHYDRATE
        }
        return state to Action.HOLD
    }

    /**
     * Someone is working the session RIGHT NOW, as far as the gateway's row can say: the
     * mid-turn label is set, the session has not ended, and the heartbeat is not stale. The
     * staleness bound is what stops a label left behind by a crashed run from lighting a
     * banner forever — the gateway clears the label on every turn exit it lives to see, but
     * a process that died mid-tool never gets to.
     */
    fun isLive(pulse: SessionPulse?, nowMs: Long): Boolean =
        pulse != null && pulse.working && !pulse.ended && nowMs - pulse.lastActiveMs < RECENT_MS

    fun nextDelayMs(pulse: SessionPulse?, nowMs: Long, action: Action): Long = when {
        isLive(pulse, nowMs) -> LIVE_POLL_MS
        action == Action.REHYDRATE -> HOT_POLL_MS
        pulse == null -> WARM_POLL_MS
        pulse.ended -> COLD_POLL_MS
        nowMs - pulse.lastActiveMs < RECENT_MS -> HOT_POLL_MS
        else -> COLD_POLL_MS
    }

    /**
     * How long the follower waits before its FIRST read: not at all (3.1.0-beta.4). It used to
     * sleep [WARM_POLL_MS] before the first pulse, so opening (or coming back to) a session
     * another door was driving showed nothing for eight seconds — no banner, no new rows — and
     * read as idle while the agent worked. A function so the rule is pinned by a test.
     */
    fun firstDelayMs(): Long = 0L

    /** The longest label the banner carries; the gateway allows more than a cloud can hold. */
    const val ACTIVITY_MAX_CHARS = 40

    /**
     * The banner's words for the gateway's mid-turn label (3.1.0-beta.4), in the vocabulary the
     * phone's own turns already use: a tool by the shared grammar ([ToolGrammar.title], the same
     * verb the theater uses), a model call as "Reasoning" — the gateway cannot tell thinking
     * from writing, so neither can its label — and anything else as the gateway put it,
     * capitalized and kept short. Null when there is no label: the caller keeps what the
     * transcript says. Without a Link that can follow the session (keryx-stream 0.9
     * `stream.follow`, 3.1.0-beta.5: see [ForeignStream]) no live frames exist for a turn another
     * door runs, so this label is all there is to read.
     */
    fun activityLabel(raw: String?): String? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val lower = text.lowercase()
        TOOL_ONE.find(text)?.let { m -> return toolWords(m.groupValues[1].trim()) }
        TOOL_MANY.find(text)?.let { m ->
            val names = m.groupValues[2].split(',').map { it.trim() }.filter { it.isNotEmpty() }
            return if (names.size == 1) toolWords(names[0]) else "Running ${m.groupValues[1]} tools"
        }
        return when {
            lower.contains("compress") || lower.contains("compact") -> "Compacting"
            lower.contains("model loading") -> "Loading the model"
            MODEL_WORDS.any { lower.contains(it) } -> "Reasoning"
            lower.startsWith("starting new turn") -> "Working"
            else -> {
                val cap = text.replaceFirstChar { it.uppercaseChar() }
                if (cap.length <= ACTIVITY_MAX_CHARS) cap
                else cap.take(ACTIVITY_MAX_CHARS - 1).trimEnd() + "…"
            }
        }
    }

    /** The label names the tool but never its target, so a bare one-word verb ("Running")
     *  says which tool: "Running terminal". A verb that already names it stays as it is. */
    private fun toolWords(name: String): String {
        val title = ToolGrammar.title(name, "", running = true)
        return if (' ' in title) title else "$title ${ToolGrammar.friendly(name)}"
    }

    private val TOOL_ONE = Regex("^executing tool:\\s*(\\S+)", RegexOption.IGNORE_CASE)
    private val TOOL_MANY = Regex("^executing (\\d+) tools concurrently:\\s*(.*)$", RegexOption.IGNORE_CASE)

    /** What the gateway writes around a model call: waiting on it, reading its stream, or the
     *  beat between a tool's result and the next call. All of it is the model's turn to think. */
    private val MODEL_WORDS = listOf(
        "stream response", "provider response", "api response", "reading the prompt",
        "api call #", "tool results posted", "tool completed", "continuing iteration",
    )
}
