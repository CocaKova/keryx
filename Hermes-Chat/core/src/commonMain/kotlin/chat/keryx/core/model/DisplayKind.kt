package chat.keryx.core.model

/**
 * `display_kind` — the gateway telling us, in a column, what a regex has been guessing.
 *
 * Three of Keryx's transcript surfaces exist because the gateway files machinery under
 * `role:"user"`: compaction carry-overs (0.6.2), delegation reports (0.6.9), inter-agent
 * deliveries (0.6.11), todo re-injections. Each one is a text sniff, and a text sniff is a
 * guess that a reworded upstream string silently breaks. `display_kind` is the same claim
 * made by the side that KNOWS, so where it is present it wins.
 *
 * ⚠️ It does not cover everything, and the gap is the point of keeping both: verified live
 * against a real 0.20.2 gateway on 2026-08-17, an inter-agent delivery lands with
 * `display_kind` NULL. The regexes stay load-bearing — this is a second, better gate for the
 * rows it does classify, not a replacement for the first.
 *
 * Pure Kotlin (KMP rule): no android.* here.
 */
object DisplayKind {

    /** Model-facing scaffolding — an empty placeholder the user was never meant to read. */
    const val HIDDEN = "hidden"

    /** `/model` took effect mid-conversation. */
    const val MODEL_SWITCH = "model_switch"

    /** The personality changed mid-conversation. */
    const val PERSONALITY_SWITCH = "personality_switch"

    /** An interrupted turn was picked back up on its own. */
    const val AUTO_CONTINUE = "auto_continue"

    /** A background fan-out reported its batch complete. */
    const val ASYNC_DELEGATION_COMPLETE = "async_delegation_complete"

    /**
     * A synthetic self-injected turn (background watch notice, resume wake-up) — gateway
     * `#82888`. ⚠️ Desktop does NOT render this one specially yet (zero matches in
     * `apps/desktop/src` on 0.20.2), so it still shows there as a user bubble. We class it
     * as machinery anyway: the commit that introduced it says outright that it exists "so
     * transcripts/UIs can render them as timeline notices instead of user bubbles", and a
     * machine turn wearing the user's face is the exact bug this whole family of rows is
     * about. Divergence is deliberate.
     */
    const val INTERNAL_NOTIFICATION = "internal_notification"

    /** A background process the agent started has exited (`[IMPORTANT: Background process …`);
     *  its `display_metadata.display_text` names the command and the outcome. */
    const val PROCESS_COMPLETE = "process_complete"

    /**
     * A mid-turn `/steer` (agent/prompt_builder.py `steer_user_row`). This one IS the user
     * speaking — but wrapped in the out-of-band marker the model is told to trust, so the
     * row's text is the marker, then the words, then the closing tag. [steerText] keeps the
     * words. Not machinery.
     */
    const val STEER = "steer"

    /**
     * Hermes 1.0: the assistant row a failed turn leaves behind (`agent/turn_failure_copy.py`
     * `FAILED_TURN_DISPLAY_KIND`). Its content is Hermes' boundary notice ("Your request was not
     * processed…"), its `display_metadata` carries `{error, error_surface}`. It is the failure
     * card again on reopen, never the agent speaking.
     */
    const val FAILED_TURN = "failed_turn"

    /**
     * Hermes 1.0: your message the model's safety filter refused, kept for display only. Its
     * `display_metadata.content_refused.notice` is the line to show under it, greyed.
     */
    const val CONTENT_REFUSED = "content_refused"

    /** The exact boundary notices Hermes writes on a failed turn (read-side typing for rows
     *  persisted before the kind existed, as `untyped_failed_turn_display_kind` does). */
    val FAILED_TURN_NOTICES = setOf(
        "Your request was not processed. Send it again if you still want me to carry it out.",
        "This turn did not complete. Some actions may already have run; verify their effects before resending.",
        "An automated delivery was interrupted and was not run again. Some actions may already have run; verify their effects.",
    )

    private const val STEER_OPEN = "[OUT-OF-BAND USER MESSAGE"
    private const val STEER_CLOSE = "[/OUT-OF-BAND USER MESSAGE]"

    /** The user's own words out of a steer row, or null when [content] is not one. Also
     *  recognised by its marker alone: rows written before the kind existed carry no kind. */
    fun steerText(kind: String?, content: String): String? {
        val text = content.trim()
        if (kind != STEER && !text.startsWith(STEER_OPEN)) return null
        if (!text.startsWith(STEER_OPEN)) return text
        val body = text.substringAfter('\n', "").substringBeforeLast(STEER_CLOSE).trim()
        return body.ifBlank { null }
    }

    /**
     * Kinds that mean "this row is not the user speaking". [HIDDEN] is absent on purpose —
     * it is not a quiet row, it is a row with nothing in it (see [hidesText]).
     */
    private val MACHINERY = setOf(
        MODEL_SWITCH,
        PERSONALITY_SWITCH,
        AUTO_CONTINUE,
        ASYNC_DELEGATION_COMPLETE,
        INTERNAL_NOTIFICATION,
        PROCESS_COMPLETE,
    )

    /** Does the gateway class this row as machinery rather than speech? */
    fun isMachinery(kind: String?): Boolean = kind != null && kind in MACHINERY

    /** [HIDDEN] rows carry no readable text. Tool calls on the same row still stand — the
     *  work happened, only the placeholder prose is scaffolding. */
    fun hidesText(kind: String?): Boolean = kind == HIDDEN

    /**
     * Desktop's `timelineDisplayContent` phrasing, ported verbatim so the two clients narrate
     * the same event with the same words. Null means "no canned phrase — show the row's own
     * text", which is what every unrecognised kind gets: a machine row we cannot name is
     * still better shown quietly than dressed up as the user.
     */
    fun timelineLabel(kind: String?): String? = when (kind) {
        MODEL_SWITCH -> "model changed"
        AUTO_CONTINUE -> "resumed interrupted turn"
        PERSONALITY_SWITCH -> "personality changed"
        ASYNC_DELEGATION_COMPLETE -> "background agent work finished"
        PROCESS_COMPLETE -> "background process finished"
        else -> null
    }
}
