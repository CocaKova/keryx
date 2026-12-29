package chat.keryx.core.protocol

import chat.keryx.core.model.TheaterEvent
import chat.keryx.core.model.ToolCall
import chat.keryx.core.model.ToolStatus

/**
 * Live frames for a turn ANOTHER door runs (3.1.0-beta.5).
 *
 * Until beta.4 a session driven from the terminal, cron or another client could only be
 * polled ([ForeignFollow]): the banner said what the gateway's row said, and new rows appeared
 * as they were saved. keryx-stream 0.9 can follow such a session itself — a read-only viewer
 * on the gateway's own socket — and serve its frames on the same side-channel the Matrix door
 * reads: `GET /keryx/stream?platform=local&chat_id=<stored id>`. The phone then draws the
 * thinking, the words and the tool rows as they happen, through the same live-turn overlay its
 * own turns use. Polling stays as it was for everything else, and is the whole story on a Link
 * that does not list [FEATURE].
 *
 * The decisions are kept here, pure, so tests can pin them.
 */
object ForeignStream {
    /** The Link's /keryx/health feature that says it can follow a session (keryx-stream 0.9). */
    const val FEATURE = "stream.follow"

    /** The `start` frame text a follower sends when it opens a turn: start the view over. */
    const val START_MARKER = "follow"

    /** A turn the stream drew, while the gateway's pulse has said "not working" this long, is
     *  over without a stop we saw (the follower died, the link dropped): settle it from rows. */
    const val STALE_TURN_MS = 15_000L

    /** An open stream that has carried nothing this long while the turn runs is not working
     *  (the Link cannot reach the gateway, say): close it and poll for [SILENT_COOLDOWN_MS]. */
    const val NO_FRAME_GIVEUP_MS = 20_000L
    const val SILENT_COOLDOWN_MS = 5 * 60_000L

    /** How long a Link's feature list is trusted before it is asked again. */
    const val FEATURES_TTL_MS = 10 * 60_000L

    /** A failed feature probe is retried this soon. */
    const val FEATURES_RETRY_MS = 60_000L

    /** A user row older than this is not taken for the running turn's prompt (see [liveTurnStart]). */
    const val TURN_PROMPT_MAX_AGE_MS = 6 * 60 * 60_000L

    fun supported(features: Collection<String>?): Boolean = features?.contains(FEATURE) == true

    /**
     * Open the side-channel for this room now? Only while it is on screen (a stream nobody
     * watches is battery for nothing), only for a turn that is not this phone's own (that one
     * already streams over the gateway socket), and only while the gateway says someone is
     * working: an idle room is left to the poll.
     */
    fun wanted(supported: Boolean, foreground: Boolean, busyLocally: Boolean,
               pulse: SessionPulse?, nowMs: Long): Boolean =
        supported && foreground && !busyLocally && ForeignFollow.isLive(pulse, nowMs)

    /**
     * Close an open stream that carries no turn yet once the gateway says the work is over;
     * one that is mid-turn waits for its stop, or for [STALE_TURN_MS] of quiet ([stale]).
     */
    fun shouldClose(streamTurn: Boolean, foreground: Boolean, busyLocally: Boolean,
                    pulse: SessionPulse?, nowMs: Long): Boolean =
        !foreground || busyLocally || (!streamTurn && pulse != null && !ForeignFollow.isLive(pulse, nowMs))

    /**
     * Whether a gateway-socket frame of [type] repeats what the open stream is already drawing.
     * Hermes 1.0 sends a turn's frames to every viewer of the session, so a room following
     * someone else's turn gets them on both roads. The stream replays the turn from its start and
     * the socket only from when the room opened, so while the stream draws, it alone draws. A turn
     * this phone counts as its own ([busyLocally]) stays the socket's, as does everything that is
     * not turn content (questions, status, session.info).
     */
    fun linkDraws(streamTurn: Boolean, streamOpen: Boolean, busyLocally: Boolean, type: String): Boolean =
        streamTurn && streamOpen && !busyLocally &&
            (type.startsWith("message.") || type.startsWith("tool.") || type.startsWith("reasoning."))

    /** Opened at [openedAtMs] and not one frame since: the follow is not working here. While a
     *  stream is open the poll holds its re-reads, so a silent stream must not hold them long. */
    fun silent(openedAtMs: Long, lastFrameAtMs: Long, nowMs: Long): Boolean =
        openedAtMs > 0L && lastFrameAtMs == 0L && nowMs - openedAtMs >= NO_FRAME_GIVEUP_MS

    fun stale(streamTurn: Boolean, quietSinceMs: Long?, nowMs: Long): Boolean =
        streamTurn && quietSinceMs != null && nowMs - quietSinceMs >= STALE_TURN_MS

    /**
     * Where the running turn begins in the held rows: the index just past the newest user row,
     * when that row is recent enough to be this turn's prompt; null when no such row is held.
     *
     * Why: the stream replays the running turn from its start, so whatever the turn already
     * saved (its tool calls and results) is about to be drawn live. Rows of it already held
     * would show twice until the turn ends and the page is re-read. The rows after the prompt
     * are set aside while the stream draws the turn; the re-read at its end puts the saved
     * copies back in their place.
     */
    fun liveTurnStart(rows: List<MessageRow>, nowMs: Long): Int? {
        val i = rows.indexOfLast { it.role == "user" && it.displayKind == null }
        if (i < 0) return null
        if (nowMs - rows[i].timestamp > TURN_PROMPT_MAX_AGE_MS) return null
        return i + 1
    }
}

/**
 * The side-channel's tool frames as [ToolCall]s. Those frames carry no call id (they were made
 * for the theater, which pairs by order), but the live overlay pairs a completion with its start
 * by id — so each start gets one here, and an end takes the oldest open call of the same name
 * (any open call when the name is unknown). A `diff` frame re-completes the call that just ended
 * with its edit.
 */
class ForeignToolPairing {
    private var next = 0
    private val open = ArrayDeque<ToolCall>()
    private var lastEnded: ToolCall? = null

    fun reset() { next = 0; open.clear(); lastEnded = null }

    fun start(ev: TheaterEvent): ToolCall {
        val call = ToolCall(toolId = "fx-${++next}", name = ev.name.ifBlank { "tool" },
                            context = preview(ev.preview))
        open.addLast(call)
        return call
    }

    fun end(ev: TheaterEvent): ToolCall {
        val name = ev.name.ifBlank { "tool" }
        val i = open.indexOfFirst { it.name == name }.takeIf { it >= 0 } ?: if (open.isEmpty()) -1 else 0
        val started = if (i >= 0) open.removeAt(i) else null
        val done = (started ?: ToolCall(toolId = "fx-${++next}", name = name)).copy(
            status = if (ev.ok == false) ToolStatus.FAILED else ToolStatus.COMPLETED,
            result = ev.result,
            durationS = if (ev.ms > 0) ev.ms / 1000.0 else null,
        )
        lastEnded = done
        return done
    }

    fun diff(ev: TheaterEvent): ToolCall? {
        val prev = lastEnded ?: return null
        if (ev.diff.isBlank()) return null
        return prev.copy(inlineDiff = ev.diff, added = ev.added, removed = ev.removed,
                         diffTruncated = ev.truncated).also { lastEnded = it }
    }

    private fun preview(text: String): String {
        val line = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return if (line.length <= 80) line else line.take(79).trimEnd() + "…"
    }
}
