package chat.keryx.core.protocol

/** One row of `GET /api/sessions/{id}/messages` — the transport-neutral shape
 *  TranscriptBuilder consumes. Extracted from the Android REST client so the
 *  transcript pipeline lives in :shared (docs/MULTIPLATFORM.md); an iOS client
 *  maps its own HTTP layer onto these same rows. */
data class MessageRow(
    val id: Long,
    val role: String,
    val content: String,
    val toolName: String?,
    val timestamp: Long,      // epoch millis
    val reasoning: String?,
    /** role:"tool" rows: which assistant tool_call this row is the result of. */
    val toolCallId: String? = null,
    /** role:"assistant" rows: the calls this turn made (OpenAI wire shape). */
    val toolCalls: List<RestToolCall> = emptyList(),
    /**
     * The gateway's own classification of a row that is machinery rather than speech
     * (`display_kind` — see [chat.keryx.core.model.DisplayKind]). A
     * DB-only sidecar: it is stripped from every provider-bound payload, so it exists
     * purely to tell a UI "this wore the user's role but is not the user". Null on
     * ordinary rows and on gateways predating the column.
     */
    val displayKind: String? = null,
    /** The gateway's one-line summary of a machine row (`display_metadata.display_text`, set on
     *  background-process and delegation rows) — the label its divider wears (2.16). */
    val displayText: String? = null,
    /** Per-author reactions on this row (`display_metadata.reactions`); empty when nobody has. */
    val reactions: List<chat.keryx.core.model.RawReaction> = emptyList(),
    /** `display_metadata.interrupted`: the partial reply of a turn that was stopped (2.19). */
    val interrupted: Boolean = false,
    /**
     * Hermes 1.0 `display_content`: what the transcript should SHOW for this row when it differs
     * from what the model was sent — a steer's own words, the prompt a plugin withheld, the ask a
     * compaction restated. Null on older gateways and on rows where the two agree.
     */
    val displayContent: String? = null,
    /** A `failed_turn` row's failure, rebuilt from `display_metadata.{error, error_surface}`. */
    val failure: chat.keryx.core.model.TurnFailure? = null,
    /** A `content_refused` row's notice (`display_metadata.content_refused.notice`). */
    val refusedNotice: String? = null,
)

/**
 * One `/messages` page with its paging facts. [nextCursor] is Hermes 1.0's `before_cursor` for the
 * page older than this one; [cursorPaging] is whether the server speaks cursors at all (the
 * `next_cursor` key is present, even when null). [hasMore] is the server's own word, null when it
 * sent none (older gateways: the caller falls back to "a full page means more").
 */
data class MessagePage(
    val rows: List<MessageRow>,
    val hasMore: Boolean?,
    val nextCursor: String?,
    val cursorPaging: Boolean,
)

/** One entry of an assistant row's `tool_calls[]`: `{id, function: {name, arguments}}`. */
data class RestToolCall(
    val id: String,
    val name: String,
    /** Raw JSON-object string, exactly as the model emitted it. */
    val argumentsJson: String,
)
