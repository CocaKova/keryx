package chat.keryx.app.transport.direct

import chat.keryx.core.protocol.MessageRow
import chat.keryx.core.model.MediaTags
import chat.keryx.core.model.Message
import chat.keryx.core.model.MessageReaction
import chat.keryx.core.model.RoomInvite
import chat.keryx.core.model.SenderType
import chat.keryx.core.model.ToolCall
import chat.keryx.core.model.ToolStatus
import chat.keryx.core.model.TypingState
import chat.keryx.core.protocol.ToolText
import chat.keryx.core.model.MessageReactions
import chat.keryx.core.model.RawReaction
import chat.keryx.core.transport.ChatTransport
import chat.keryx.core.transport.GatewayCapabilities
import chat.keryx.core.transport.MatrixCapabilities
import chat.keryx.core.transport.SessionSearchHit
import chat.keryx.app.domain.repository.SettingsRepository
import chat.keryx.core.model.RoomProfile
import chat.keryx.core.model.RosterOrder
import chat.keryx.core.model.RoomType
import chat.keryx.core.protocol.ForeignFollow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.net.URI

/** Placeholder id for a tool.generating card, replaced by the real tool.start. */
private const val GHOST_TOOL_ID = "generating"
/** How often a streaming turn repaints the transcript; see [SessionStore.publishThrottled]. */
private const val STREAM_PUBLISH_MS = 100L

/**
 * Live transcript state for one stored session: REST hydration + a structured streaming
 * overlay. A running turn is an ORDERED list of items — text segments and tool calls — so
 * the theater shows text → tools → text in the order it actually happened:
 *
 *   - `message.delta` accumulates in [buffer] (the segment currently being spoken);
 *   - `message.interim` seals the buffer as its own segment (the gateway emits it exactly
 *     so commentary next to tool calls isn't lost when complete replaces the buffer);
 *   - `tool.start` seals any un-interim'd buffer provisionally, then appends the call
 *     (a later already_streamed interim replaces that provisional text with the
 *     authoritative version instead of duplicating it);
 *   - `tool.generating` shows a ghost card while the model is still typing the args;
 *   - `message.complete` folds the whole turn into [base] and clears the overlay.
 *
 * Not thread-safe: the event pump writes it under DirectTransport's pump lock, so every write
 * from anywhere else (a send's echo, a page landing) takes that same lock.
 */
internal class SessionStore(
    val storedId: String,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Runs the block after that many ms, under the same lock as every other write here. */
    private val later: (delayMs: Long, block: () -> Unit) -> Unit = { _, _ -> },
    /** The transport's media-tag split; it records remote paths as it goes. */
    private val expandMediaTags: (List<Message>) -> List<Message>,
) {
    val messages = MutableStateFlow<List<Message>>(emptyList())
    val agentTyping = MutableStateFlow(false)
    /**
     * What a turn from ANOTHER door is doing, in the banner's words (3.1.0-beta.4), from the
     * follower's pulse; null when nothing foreign is running or a local turn owns the banner.
     * This phone's own turns never write it — their live frames say far more.
     */
    val foreignActivity = MutableStateFlow<String?>(null)
    val history = MutableStateFlow(chat.keryx.core.model.HistoryState())
    var hydrated = false
        set(v) { field = v; if (v) known.value = true }
    /** Open timelines on this store; the foreign-turn follower runs while it is > 0. */
    var followers = 0
    var followJob: Job? = null
    /**
     * Live frames for a turn ANOTHER door runs (3.1.0-beta.5), off the Link's side-channel
     * (keryx-stream `stream.follow`). [foreignStreamJob] is the open subscription;
     * [foreignStreamTurn] is true from the turn's first frame to its stop, while the overlay is
     * drawn from it. Written by the follow loop and the stream job, hence volatile.
     */
    @Volatile var foreignStreamJob: Job? = null
    @Volatile var foreignStreamTurn = false
    @Volatile var foreignStreamOpenedAt = 0L
    @Volatile var foreignStreamLastFrameAt = 0L
    /** Since when the gateway's pulse has said "not working" while a stream was open. */
    @Volatile var foreignQuietSince: Long? = null
    /** A follow that carried nothing is not retried before this (epoch millis). */
    @Volatile var foreignStreamCooldownUntil = 0L

    /** The cached page is on screen (a paint, not a hydration — the wire still owes the truth). */
    var painted = false
        set(v) { field = v; if (v) known.value = true }

    /**
     * Whether this session's transcript is known yet (3.0): a page painted from cache, the
     * wire's page, or the wire's refusal. Before it, an empty list means "not here yet", not
     * "an empty session": opened as empty, a session on a slow link flashed a fresh session's
     * starters over the room being left (10-16, "ghost chats").
     */
    val known = MutableStateFlow(false)

    /** The transcript as a timeline should read it: nothing at all until it is [known], so an
     *  open room keeps its place instead of reading as an empty session. */
    fun transcript(): Flow<List<Message>> =
        combine(messages, known) { m, isKnown -> m.takeIf { isKnown || it.isNotEmpty() } }.filterNotNull()

    /** Honest tok/s (2.16): this turn's streamed characters, timed, and the gateway's
     *  cumulative output/call counters as they stood at `message.start`. */
    val meter = chat.keryx.core.transport.StreamRateMeter()
    var baseOutput: Long? = null
    var baseCalls: Int? = null
    /** A tool was generated or started this turn (3.0): with no call count, no per-reply rate. */
    var turnUsedTools = false
    var lastRatePublishAt = 0L

    /** The agent's own `todo` plan — newest tool result wins, live or hydrated
     *  (every call returns the FULL list, so the latest one is the whole truth). */
    val todoPlan = MutableStateFlow<chat.keryx.core.model.TodoPlan?>(null)

    /**
     * The transcript is TWO layers, and they must not be confused: [hydratedRows] is the
     * server's history (rebuilt wholesale every time paging walks further back, so a
     * tool result whose assistant row was on the previous page stops being an orphan),
     * while [local] is everything that happened since — folded live turns, local echoes,
     * slash output. Rebuilding must never take [local] with it.
     */
    private var hydratedRows: List<MessageRow> = emptyList()
    private var hydratedMessages: List<Message> = emptyList()
        set(v) { field = v; baseCache = null }
    private var local: List<Message> = emptyList()
        set(v) { field = v; baseCache = null }
    // A background fan-out can be witnessed twice — once as each wing lands live, and
    // again when its consolidated report arrives in history. Keep the persisted one.
    // Cached (invalidated by the setters above): publish() runs per streaming delta, and
    // the settled transcript must not pay a full dedup walk + media-tag regex scan of
    // every message per token — only the small live overlay changes between deltas.
    private var baseCache: List<Message>? = null
    private val base: List<Message>
        get() = baseCache ?: expandMediaTags(
            chat.keryx.core.model.DelegationReport
                .withoutSupersededLandings(hydratedMessages + local),
        ).also { baseCache = it }

    private val items = mutableListOf<TurnItem>()
    private var seq = 0
    /** Names this turn's rows, live and folded alike — see [LiveTurnIds]. */
    private var turnTag = 0L
    private var buffer = StringBuilder()
    private var streaming = false
    val isStreaming: Boolean get() = streaming

    /**
     * Counts the turns this store has drawn: bumped by every [streamStart], the lazy start a
     * stray frame makes included. Something aimed at ONE turn from outside the pump — the seal a
     * Stop schedules — holds the number it saw and stands down once it has moved, because the
     * overlay streaming by then is a newer turn's, not the one it was meant for.
     */
    var turnNumber = 0L
        private set
    // The turn's thinking: reasoning.delta/thinking.delta accumulate here (they stream
    // BEFORE answer tokens, so this is often the first life the turn shows). Duration is
    // measured delta-to-delta — the gateway doesn't persist one.
    private var reasonBuf = StringBuilder()
    private var reasonStartedAt = 0L
    private var reasonEndedAt = 0L

    /**
     * Aggregated reactions per event id. Keys are durable row ids (stringified — the same
     * ids TranscriptBuilder stamps on hydrated messages), plus the ephemeral `local-*` /
     * `live-*` id of any message reacted to before it round-tripped through hydration.
     * Seeded from hydration rows; updated from `message.react` round-trips.
     */
    val reactions = MutableStateFlow<Map<String, List<MessageReaction>>>(emptyMap())

    /** Fold a hydration page in — including rows with none, so a reaction someone cleared
     *  on the gateway also clears here on the next open. */
    private fun seedReactions(rows: List<MessageRow>) {
        if (rows.isEmpty()) return
        reactions.value = reactions.value +
            rows.associate { it.id.toString() to MessageReactions.aggregate(it.reactions) }
    }

    fun setReactions(keys: List<String>, aggregated: List<MessageReaction>) {
        reactions.value = reactions.value + keys.associateWith { aggregated }
    }

    /** Newest page: replaces history wholesale (this is the open-a-session path). */
    fun setHistory(rows: List<MessageRow>, more: Boolean) {
        hydratedRows = rows
        seedReactions(rows)
        hydratedMessages = chat.keryx.core.protocol.TranscriptBuilder.build(storedId, rows)
        history.value = history.value.copy(hasMore = more, loading = false, loaded = rows.size)
        // Seed the Flight Plan from the newest persisted `todo` result — rows arrive
        // chronological here, so scan from the end.
        rows.lastOrNull {
            it.role == "tool" && chat.keryx.core.model.TodoPlanParser.isTodoTool(it.toolName) &&
                chat.keryx.core.model.TodoPlanParser.parse(it.content) != null
        }?.let { row ->
            chat.keryx.core.model.TodoPlanParser.parse(row.content)
                ?.let { todoPlan.value = it }
        }
        publish()
    }

    /** An older page, prepended. Rebuilds from ALL rows so calls and their results
     *  re-pair across the page seam. */
    fun prependHistory(older: List<MessageRow>, more: Boolean) {
        // Row ids are the gateway's own AUTOINCREMENT keys, so this is an exact
        // identity check, not a heuristic — and it makes a double-fetch of the same
        // offset (two taps racing the loading flag) harmless instead of a doubled page.
        val have = hydratedRows.mapTo(HashSet()) { it.id }
        hydratedRows = older.filterNot { it.id in have } + hydratedRows
        seedReactions(older)
        hydratedMessages = chat.keryx.core.protocol.TranscriptBuilder.build(storedId, hydratedRows)
        history.value = history.value.copy(
            hasMore = more, loading = false, loaded = hydratedRows.size,
        )
        publish()
    }

    /**
     * A foreign turn's stream is about to replay that turn from its start (3.1.0-beta.5): the
     * rows it already saved step aside so they are not drawn twice — once held, once live. Only
     * rows after the turn's prompt ([chat.keryx.core.protocol.ForeignStream.liveTurnStart]); the
     * re-read at the turn's end puts the saved copies back. Returns whether anything moved.
     */
    fun setAsideLiveTurnRows(nowMs: Long): Boolean {
        val cut = chat.keryx.core.protocol.ForeignStream.liveTurnStart(hydratedRows, nowMs) ?: return false
        if (cut >= hydratedRows.size) return false
        hydratedRows = hydratedRows.take(cut)
        hydratedMessages = chat.keryx.core.protocol.TranscriptBuilder.build(storedId, hydratedRows)
        history.value = history.value.copy(loaded = hydratedRows.size)
        publish()
        return true
    }

    /** Newest row id held, or null before the first page (2.17.1). */
    fun newestRowId(): Long? = hydratedRows.maxOfOrNull { it.id }

    /**
     * A newer page, appended (2.17.1): the tail a foreign turn just wrote. Same identity
     * rule as [prependHistory]; rebuilt from ALL rows so a call and its result pair even
     * when the call was held and only the result is new.
     */
    fun appendHistory(newer: List<MessageRow>) {
        val have = hydratedRows.mapTo(HashSet()) { it.id }
        val fresh = newer.filterNot { it.id in have }.sortedBy { it.id }
        if (fresh.isEmpty()) return
        hydratedRows = hydratedRows + fresh
        seedReactions(fresh)
        hydratedMessages = chat.keryx.core.protocol.TranscriptBuilder.build(storedId, hydratedRows)
        history.value = history.value.copy(loading = false, loaded = hydratedRows.size)
        fresh.lastOrNull {
            it.role == "tool" && chat.keryx.core.model.TodoPlanParser.isTodoTool(it.toolName) &&
                chat.keryx.core.model.TodoPlanParser.parse(it.content) != null
        }?.let { row ->
            chat.keryx.core.model.TodoPlanParser.parse(row.content)?.let { todoPlan.value = it }
        }
        publish()
    }

    fun historyLoading(loading: Boolean) {
        history.value = history.value.copy(loading = loading)
    }

    /** Rows fetched so far = the offset the next (older) page starts at. */
    fun historyOffset(): Int = hydratedRows.size

    /**
     * Hermes 1.0 cursor paging (3.2): the `before_cursor` for the page older than everything
     * held, from the newest page read ([notePage] after [setHistory]) and then each older page.
     * Durable row ids, so a compaction or a set-aside tail between two pages never shifts it the
     * way the row-count offset shifts. Null with [cursorPaging] true = the start of the chat.
     */
    @Volatile var olderCursor: String? = null
        private set

    /** The gateway pages by cursor (its last page carried the `next_cursor` key). */
    @Volatile var cursorPaging: Boolean = false
        private set

    /** Take the paging facts of the page just applied (the newest page, or an older one). */
    fun notePage(page: chat.keryx.core.protocol.MessagePage) {
        cursorPaging = page.cursorPaging
        olderCursor = page.nextCursor
    }

    /** A page from the disk cache: its cursor is unknown, so offset paging until the wire's. */
    fun forgetPaging() {
        cursorPaging = false
        olderCursor = null
    }

    /** The messages the held rows draw as. Fewer than the rows whenever tool results fold into
     *  their calls, so a tool-heavy page of 120 rows can be only a few dozen messages. */
    fun drawnCount(): Int = hydratedMessages.size

    /** The persisted rows held, oldest first (2.16 branch-from-here counts over them). */
    fun rowsSnapshot(): List<MessageRow> = hydratedRows

    fun streamStart() {
        streaming = true
        turnNumber++
        items.clear(); buffer = StringBuilder(); seq = 0
        turnTag = System.currentTimeMillis()
        reasonBuf = StringBuilder(); reasonStartedAt = 0L; reasonEndedAt = 0L
        replyFinished = false; steerEchoes.clear()
        agentTyping.value = true
        publish()
    }

    // ---- E1: the per-token publish throttle -------------------------------------
    // publish() rewrites the whole messages list and re-groups the trailing block; at
    // ~50 tok/s the unthrottled append→publish was ~50 full republishes a second against
    // the Matrix door's ~10 (STREAM_DISPATCH_MS, since 1.18.3) — measured 08-24 at
    // 3.9-5.1% janky frames on a long direct stream. Every non-delta path
    // (interim, tool events, completion, handoff) still publishes immediately.
    //
    // Text the gate holds is published when the gate opens, not when the next delta happens to
    // come (12-27: a brain sending every ~95 ms kept just missing a 100 ms gate, so words showed
    // at 100 or 200 ms, one piece or two at once). At most one flush is queued, and it goes back
    // through the gate: the rate stays one publish per window, a flush whose text any other
    // publish already showed does nothing, and one that finds the turn over does nothing.
    private var lastStreamPublishAt = 0L
    private var textHeld = false
    private var flushQueued = false

    private fun publishThrottled() {
        val now = clock()
        val since = now - lastStreamPublishAt
        // A clock set backwards reads as an open gate, not as one shut until it catches up.
        if (since in 0 until STREAM_PUBLISH_MS) {
            textHeld = true
            if (!flushQueued) {
                flushQueued = true
                later(STREAM_PUBLISH_MS - since, ::flushHeld)
            }
            return
        }
        lastStreamPublishAt = now
        publish()
    }

    private fun flushHeld() {
        flushQueued = false
        if (textHeld && streaming) publishThrottled()
    }

    fun streamDelta(text: String) {
        if (!streaming) streamStart()
        replyFinished = false
        buffer.append(text)
        publishThrottled()
    }

    // ---- A second reply inside one turn (12-28) -----------------------------------------
    // A steer that arrives during the last words has no tool result to ride on, so Hermes 1.0
    // runs it as a follow-up under the SAME turn: one `message.start`, both replies' deltas with
    // nothing between them, one `message.complete` holding only the second reply. Folding that
    // text over the buffer threw the first reply away. What marks the seam is the run starting
    // over: the usage of a finished call, then `agent.step` back at iteration 1.
    /** Usage came in since the last streamed words: the call that wrote them is finished. */
    private var replyFinished = false
    /** This turn's steers no tool result has carried yet, by local row id. */
    private val steerEchoes = ArrayList<String>()

    fun usageReported() { if (streaming && buffer.isNotBlank()) replyFinished = true }

    /** `agent.step`. True when a new reply began, and the one before it was kept as its own row. */
    fun agentStep(iteration: Int): Boolean {
        if (!streaming || iteration != 1 || !replyFinished || buffer.isBlank()) return false
        sealBuffer()
        seatSteers()
        publish()
        return true
    }

    /** Echo a steer the gateway took: under the prompt for now, and between the two replies if
     *  it turns out to get one of its own ([agentStep]) — where the transcript files it. */
    fun steered(text: String) {
        val id = localUserMessage(text)
        if (streaming) steerEchoes += id
    }

    private fun seatSteers() {
        val said = local.filter { it.id in steerEchoes }
        steerEchoes.clear()
        if (said.isEmpty()) return
        local = local - said.toSet()
        said.forEach { items += TurnItem.Said(seq++, it.content) }
    }

    /** The seam without its marks (a gateway that sends no `agent.step`): a steer still waiting,
     *  and a final text that is only the end of what streamed. */
    private fun splitAtFinal(finalText: String) {
        val fin = finalText.trim()
        val all = buffer.toString().trimEnd()
        if (steerEchoes.isEmpty() || fin.isEmpty() || all.length <= fin.length || !all.endsWith(fin)) return
        buffer = StringBuilder(all.dropLast(fin.length))
        if (buffer.isBlank()) return
        sealBuffer()
        seatSteers()
        buffer.append(fin)
    }

    fun streamReasoning(text: String) {
        if (!streaming) streamStart()
        if (reasonStartedAt == 0L) reasonStartedAt = System.currentTimeMillis()
        reasonEndedAt = System.currentTimeMillis()
        reasonBuf.append(text)
        publishThrottled()
    }

    /** `reasoning.available`: the first 500 characters of what the agent SAID alongside a
     *  call (Hermes `_relay_thinking`, tags stripped), not its thinking. It used to replace the
     *  live thought, so the disclosure showed said-words where the thinking had been. Those
     *  words reach the transcript as their own bubble (`message.interim`), so the thought keeps
     *  only `reasoning.delta` (10-19). Still a sign of life for the turn. */
    fun reasoningAvailable(@Suppress("UNUSED_PARAMETER") text: String) {
        if (!streaming) streamStart()
    }

    /** Delta-to-delta span — the answer streaming after the thought must not inflate it. */
    private fun reasonSeconds(): Int? =
        if (reasonStartedAt == 0L) null
        else (((reasonEndedAt - reasonStartedAt).coerceAtLeast(0L)) / 1000L).toInt()

    fun interim(text: String, alreadyStreamed: Boolean) {
        if (!streaming) streamStart()
        if (alreadyStreamed) {
            // The segment a call sealed, looking back past the call cards after it: Hermes
            // emits the interim only once the row is saved, and by then `tool.generating`
            // has already put its card under the words (11-02, the words drawn twice).
            val ti = items.indexOfLast { it is TurnItem.Text }
            val sealed = (items.getOrNull(ti) as? TurnItem.Text)?.takeIf {
                it.provisional && items.subList(ti + 1, items.size).all { i -> i is TurnItem.Tool }
            }
            if (buffer.isBlank() && sealed != null) {
                // tool.start / tool.generating already sealed this segment; adopt the
                // authoritative text where it stands.
                items[ti] = sealed.copy(text = text.ifBlank { sealed.text }, provisional = false)
            } else {
                sealBuffer(finalText = text.ifBlank { null })
            }
        } else if (text.isNotBlank()) {
            items += TurnItem.Text(seq++, text.trim(), provisional = false)
        }
        publish()
    }

    private fun sealBuffer(finalText: String? = null, provisional: Boolean = false) {
        val t = (finalText ?: buffer.toString()).trim()
        buffer = StringBuilder()
        if (t.isNotBlank()) items += TurnItem.Text(seq++, t, provisional)
    }

    fun toolGenerating(name: String) {
        if (!streaming) streamStart()
        if (buffer.isNotBlank()) sealBuffer(provisional = true)
        val ghost = ToolCall(toolId = GHOST_TOOL_ID, name = name, context = "preparing…")
        val gi = items.indexOfLast { it is TurnItem.Tool && it.call.toolId == GHOST_TOOL_ID }
        if (gi >= 0) items[gi] = TurnItem.Tool(items[gi].seq, ghost)
        else items += TurnItem.Tool(seq++, ghost)
        publish()
    }

    fun toolStart(incoming: ToolCall) {
        if (!streaming) streamStart()
        if (buffer.isNotBlank()) sealBuffer(provisional = true)
        // A call that starts while another is STILL RUNNING genuinely overlaps it —
        // the only honest evidence of concurrency available, and the reason `concurrent`
        // is set here and nowhere else. History can group by dispatch but must not claim
        // parallelism: the runtime segments each batch (parallel-safe runs vs barriers).
        val running = items.lastOrNull {
            it is TurnItem.Tool && it.call.status == ToolStatus.EXECUTING &&
                it.call.toolId != GHOST_TOOL_ID
        } as? TurnItem.Tool
        val call = incoming.copy(
            batchId = running?.call?.batchId?.takeIf { it.isNotBlank() } ?: "live-batch-$seq",
            concurrent = running != null,
        )
        val gi = items.indexOfLast { it is TurnItem.Tool && it.call.toolId == GHOST_TOOL_ID }
        if (gi >= 0) items[gi] = TurnItem.Tool(items[gi].seq, call)
        else items += TurnItem.Tool(seq++, call)
        publish()
    }

    fun toolComplete(done: ToolCall) {
        if (!streaming) streamStart()
        val i = items.indexOfLast {
            it is TurnItem.Tool &&
                (it.call.toolId == done.toolId || it.call.toolId == GHOST_TOOL_ID)
        }
        if (i >= 0) {
            val prev = (items[i] as TurnItem.Tool).call
            items[i] = TurnItem.Tool(
                items[i].seq,
                done.copy(
                    context = prev.context.ifBlank { done.context },
                    // Completion frames carry neither the batch nor the overlap evidence.
                    batchId = prev.batchId,
                    concurrent = prev.concurrent,
                    risk = done.risk.ifBlank { prev.risk },
                    riskFindings = done.riskFindings.ifEmpty { prev.riskFindings },
                ),
            )
        } else {
            items += TurnItem.Tool(seq++, done) // start frame lost (reconnect); still show it
        }
        steerEchoes.clear() // a waiting steer goes in with this result
        publish()
    }

    /** Hermes flagged a call's output. It arrives just after that call's completion. */
    fun toolRisk(toolId: String, risk: String, findings: List<String>) {
        val i = items.indexOfLast { it is TurnItem.Tool && it.call.toolId == toolId }
        if (i < 0) return
        val call = (items[i] as TurnItem.Tool).call
        items[i] = TurnItem.Tool(items[i].seq, call.copy(risk = risk, riskFindings = findings))
        publish()
    }

    /**
     * Subagents currently in flight, in dispatch order.
     *
     * ⚠ These deliberately do NOT live in [items] with the turn's tool calls, because a
     * delegation OUTLIVES the turn that dispatched it: on stock 0.20.1 a top-level
     * `delegate_task` always runs in the BACKGROUND (verified live — the model doesn't
     * get to choose), so the parent turn completes at dispatch and the children report
     * back minutes later, in their own time. Folding them into the turn overlay would
     * either lose them at `message.complete` or hold a phantom turn open — a "working"
     * chip spinning over a session where nothing is streaming.
     *
     * So: while a wing flies it rides a live trailing card; when it lands it becomes an
     * ordinary transcript entry at the moment it actually finished.
     */
    private val flying = LinkedHashMap<String, chat.keryx.core.model.Delegation>()

    /**
     * Stop claiming a subagent is in flight. Called when the socket comes back: a wing's
     * completion event may have been lost while we were away, and a spinner that can
     * never resolve is worse than one that quietly stands down — the transcript still
     * holds every landing we did see, and the batch's own result message still arrives.
     */
    fun releaseFlyingWings() {
        if (flying.isEmpty()) return
        flying.clear()
        publish()
    }

    fun delegation(
        key: String,
        update: (chat.keryx.core.model.Delegation) -> chat.keryx.core.model.Delegation,
    ) {
        val prev = flying[key] ?: chat.keryx.core.model.Delegation(key = key)
        var next = update(prev)
        if (next.running && key !in flying) next = flyingAgain(key, next)
        if (next.running) {
            flying[key] = next
        } else {
            // Record every landing, including one whose flight we missed (a reconnect
            // mid-delegation still gets the completion, and it is still news). One row per
            // helper: a helper that flew again lands again under the same id, and two rows
            // with one key are one list item too many.
            flying.remove(key)
            local = local.filterNot { it.id == "wing-$key" } + Message(
                id = "wing-$key",
                roomId = storedId,
                sender = SenderType.HERMES,
                content = "",
                timestamp = System.currentTimeMillis(),
                delegations = listOf(next),
            )
        }
        publish()
    }

    /**
     * A helper we saw land is flying again: Hermes picked it back up (a restart, a provider
     * limit) or the agent gave it a follow-up — it keeps its `subagent_id` either way. Its
     * landed row gives way to the flying card, which carries the trail it already had and one
     * more [chat.keryx.core.model.Delegation.resumedTimes]. A key we never saw land is just new.
     */
    private fun flyingAgain(
        key: String,
        next: chat.keryx.core.model.Delegation,
    ): chat.keryx.core.model.Delegation {
        val landed = local.lastOrNull { it.id == "wing-$key" }
            ?.delegations?.firstOrNull { it.key == key } ?: return next
        local = local.filterNot { it.id == "wing-$key" }
        // Asked for here (a follow-up) or not (Hermes picking it back up): same fact on the
        // wire, told apart only by whether this phone just asked.
        val asked = askedFollowUp.remove(key)
        return next.copy(
            trail = if (next.trail.isEmpty()) landed.trail else next.trail,
            taskIndex = landed.taskIndex,
            taskCount = landed.taskCount,
            goal = next.goal.ifBlank { landed.goal },
            resumedTimes = landed.resumedTimes + if (asked) 0 else 1,
            followUps = landed.followUps + if (asked) 1 else 0,
            parentId = next.parentId.ifBlank { landed.parentId },
            delegationId = next.delegationId.ifBlank { landed.delegationId },
            origin = landed.origin,
            summary = "",
            durationSeconds = null,
        )
    }

    /** Helpers this phone just asked a follow-up of; their next flight is that answer. */
    private val askedFollowUp = HashSet<String>()

    /** Keryx sent [key] a follow-up: when it flies again, count it as one, not as a resume. */
    fun markFollowUp(key: String) {
        askedFollowUp += key
    }

    /** Stand down flying helpers [which] picks, without a landing row — for client-started
     *  work whose answer arrives as its own row (`/refine` → the review summary). */
    fun standDown(which: (chat.keryx.core.model.Delegation) -> Boolean) {
        val gone = flying.filterValues(which).keys
        if (gone.isEmpty()) return
        gone.forEach { flying.remove(it) }
        publish()
    }

    /**
     * The gateway's own account of this chat's helpers (`subagent.list`), read when the chat is
     * attached — a cold open, a reconnect, a restart of this process. Until now a wing existed
     * only if this phone heard its frames, so every reconnect stood the flying ones down for
     * good and a background failure that landed while we were away was never seen at all.
     *
     * [live] is authoritative for what runs NOW: each is folded into the wing we hold (its
     * trail kept) or added, and a gateway-named wing it no longer lists has finished somewhere
     * we couldn't hear — it stands down, and its landing or the batch report says how. [failed]
     * become landed red wings, unless a row already describes the same task (by goal, the one
     * vocabulary a report, a live landing and the failed store share).
     */
    fun rehydrateCrew(
        live: List<chat.keryx.core.model.Delegation>,
        failed: List<chat.keryx.core.model.CrewFailure>,
    ) {
        val listed = live.mapTo(HashSet()) { it.key }
        var changed = false
        flying.keys.filter { k -> flying[k]?.hasGatewayId == true && k !in listed }
            .forEach { flying.remove(it); changed = true }
        for (d in live) {
            val held = flying[d.key]
            val merged = chat.keryx.core.protocol.CrewWire.mergeLive(held, d)
                .let { if (held == null) flyingAgain(d.key, it) else it }
            if (merged != held) { flying[d.key] = merged; changed = true }
        }
        if (failed.isNotEmpty()) {
            val shown = (hydratedMessages + local).asSequence()
                .flatMap { it.delegations.asSequence() }
                .map { it.goal.trim() }.filter { it.isNotBlank() }.toHashSet()
            val ids = local.mapTo(HashSet()) { it.id }
            for (f in failed.reversed()) { // the store is newest first; the transcript reads down
                val id = "wing-${f.delegation.key}"
                val goal = f.delegation.goal.trim()
                if (id in ids || (goal.isNotBlank() && goal in shown)) continue
                local = local + Message(
                    id = id,
                    roomId = storedId,
                    sender = SenderType.HERMES,
                    content = "",
                    timestamp = f.atMs.takeIf { it > 0 } ?: System.currentTimeMillis(),
                    delegations = listOf(f.delegation),
                )
                changed = true
            }
        }
        if (changed) publish()
    }

    /** Whether any helper is flying here — the roster poll's reason to keep going. */
    val hasFlyingWings: Boolean get() = flying.isNotEmpty()

    fun streamComplete(
        finalText: String,
        error: Boolean,
        finalReasoning: String? = null,
        /** The gateway's account of a failed turn (2.10) — rides the final message. */
        failure: chat.keryx.core.model.TurnFailure? = null,
    ): String? {
        streaming = false
        agentTyping.value = false
        val now = System.currentTimeMillis()
        // A turn that completes without a start frame (reconnect mid-turn) still needs a name.
        if (turnTag == 0L) turnTag = now
        splitAtFinal(finalText)
        // Same ids the overlay wore while it streamed: the fold is the SAME rows settling,
        // and a row that changes its key is a row the list fades out beside its own copy.
        val folded = items.map { itemMessage(it, LiveTurnIds.item(turnTag, it.seq), now) }
        val fin = finalText.ifBlank { buffer.toString() }.trim()
        val lastSealed = (items.lastOrNull() as? TurnItem.Text)?.text
        val finMsg = if (fin.isNotBlank() && fin != lastSealed) listOf(
            Message(
                id = LiveTurnIds.answer(turnTag),
                roomId = storedId,
                sender = if (error) SenderType.SYSTEM else SenderType.HERMES,
                content = fin,
                timestamp = now,
                failure = failure,
            )
        ) else emptyList()
        // The thought led the turn, so it folds in FIRST — its own scaffold row, exactly
        // where the live disclosure sat. Wire text (message.complete.reasoning) wins over
        // our accumulation when both exist.
        val thought = (finalReasoning?.trim()?.takeIf { it.isNotEmpty() }
            ?: reasonBuf.toString().trim().takeIf { it.isNotEmpty() })
        val thoughtMsg = if (thought != null) listOf(
            Message(
                id = LiveTurnIds.thought(turnTag),
                roomId = storedId,
                sender = SenderType.HERMES,
                content = "",
                timestamp = now,
                reasoning = thought,
                reasoningSeconds = reasonSeconds(),
            )
        ) else emptyList()
        local = local + thoughtMsg + folded + finMsg
        val settledId = (finMsg.lastOrNull() ?: folded.lastOrNull { it.content.isNotBlank() })?.id
        items.clear(); buffer = StringBuilder(); turnTag = 0L
        replyFinished = false; steerEchoes.clear()
        reasonBuf = StringBuilder(); reasonStartedAt = 0L; reasonEndedAt = 0L
        publish()
        return settledId
    }

    /** Drop the rows this process life added on its own — a re-read is about to replace them. */
    fun clearLocal() { local = emptyList(); publish() }

    /**
     * A persisted page now holds this process's turns: drop their local copies (echoes,
     * folded live turns) or every turn shows twice once a re-read lands. Keeps what only
     * the phone ever had: slash output, review pills, wing landings. No paint; the caller
     * publishes the replacement next.
     */
    fun dropPersistedTwinsQuietly() { local = local.filter { LiveTurnIds.isPhoneOnly(it.id) } }

    /**
     * The turn on screen ended (or was lost) while the link was down, so no complete will
     * come to settle it: without this the bubble streamed forever. A turn still running
     * restarts its overlay with its next frame, and its complete carries the whole reply.
     */
    fun abandonTurnQuietly() {
        if (!streaming) return
        streaming = false
        agentTyping.value = false
        items.clear(); buffer = StringBuilder(); turnTag = 0L
        replyFinished = false; steerEchoes.clear()
        reasonBuf = StringBuilder(); reasonStartedAt = 0L; reasonEndedAt = 0L
    }

    /** Paint now. A replay applies a burst of deltas inside one throttle window, and its
     *  last words must not wait for the next live frame to show (2.16). */
    fun republish() = publish()

    /**
     * A redirect landed (2.16): the correction joins the live turn where it happened — under
     * the words already streamed (sealed, so the re-asked call's words start a new segment
     * instead of running on into the cancelled one), above whatever comes next. The order
     * the gateway records and Desktop draws. A turn already over gets a plain echo.
     */
    fun correction(text: String) {
        if (!streaming) { localUserMessage(text); return }
        if (buffer.isNotBlank()) sealBuffer()
        items += TurnItem.Said(seq++, text)
        publish()
    }

    /** Echo what I sent; returns its id so a send that fails can take it back. */
    fun localUserMessage(text: String): String {
        val id = "local-${System.currentTimeMillis()}"
        local = local + Message(
            id = id,
            roomId = storedId,
            sender = SenderType.ME,
            content = text,
            timestamp = System.currentTimeMillis(),
        )
        publish()
        return id
    }

    /** Is [text] already this chat's newest user message: an echo of mine from the last two
     *  minutes, or the last saved user row (a reattach replays a turn the history already has)? */
    fun alreadyShowsUserText(text: String): Boolean {
        val now = System.currentTimeMillis()
        if (local.any { it.sender == SenderType.ME && it.content.trim() == text && now - it.timestamp < 120_000 }) return true
        return hydratedRows.lastOrNull { it.role == "user" }?.content?.trim() == text
    }

    fun dropLocal(id: String) {
        if (local.none { it.id == id }) return
        local = local.filterNot { it.id == id }
        publish()
    }

    /** A quiet system line (slash-command output, local notices). */
    fun localSystemMessage(text: String) {
        local = local + Message(
            id = "local-sys-${System.currentTimeMillis()}",
            roomId = storedId,
            sender = SenderType.SYSTEM,
            content = text,
            timestamp = System.currentTimeMillis(),
        )
        publish()
    }

    /** The self-improvement review's "💾 …" summary, as an AGENT row.
     *
     *  Sender matters: the review renders through the telemetry path, and that path is
     *  keyed on [SenderType.HERMES] (ChatScreen's `isTelem` gate) — which is also the only
     *  way it reaches [MessageParser] with agent chrome on, and therefore the only way its
     *  skill items become pills instead of a wall of " · "-joined prose. A SYSTEM row would
     *  parse as human text and lose them. It is also the shape the rest of the app already
     *  assumes: ChatViewModel's turn-tail settles the working banner early on exactly this
     *  message arriving as the agent.
     *
     *  Not persisted by the gateway (it rides a `review.summary` event, never a message
     *  row), so nothing in history can duplicate it — and nothing restores it after a
     *  process death either. Same lifetime the desktop's own row has. */
    fun localReviewSummary(text: String) {
        local = local + Message(
            id = "local-review-${System.currentTimeMillis()}",
            roomId = storedId,
            sender = SenderType.HERMES,
            content = text,
            timestamp = System.currentTimeMillis(),
        )
        publish()
    }

    /** Local echo for an uploaded image; returns the message id (bytes key). */
    fun localUserImage(caption: String, fileName: String): String {
        val id = "local-img-${System.currentTimeMillis()}"
        local = local + Message(
            id = id,
            roomId = storedId,
            sender = SenderType.ME,
            content = caption,
            timestamp = System.currentTimeMillis(),
            mediaKind = chat.keryx.core.model.MediaKind.IMAGE,
            fileName = fileName,
        )
        publish()
        return id
    }

    /** Local echo for a staged non-image file (renders as the ⎘ file row). */
    fun localUserFile(caption: String, fileName: String) {
        local = local + Message(
            id = "local-file-${System.currentTimeMillis()}",
            roomId = storedId,
            sender = SenderType.ME,
            content = caption,
            timestamp = System.currentTimeMillis(),
            mediaKind = chat.keryx.core.model.MediaKind.FILE,
            fileName = fileName,
        )
        publish()
    }

    private fun itemMessage(item: TurnItem, id: String, ts: Long): Message = when (item) {
        is TurnItem.Text -> Message(
            id = id, roomId = storedId, sender = SenderType.HERMES,
            content = item.text, timestamp = ts,
        )
        is TurnItem.Tool -> Message(
            id = id, roomId = storedId, sender = SenderType.HERMES,
            content = "", timestamp = ts, toolCalls = listOf(item.call),
        )
        is TurnItem.Said -> Message(
            id = id, roomId = storedId, sender = SenderType.ME,
            content = item.text, timestamp = ts,
        )
    }

    /** The row each step was last drawn as, by seq. A step that hasn't changed hands back
     *  the same Message: rebuilt every tick with a fresh timestamp, no finished row of a
     *  live turn could ever skip recomposing (2.19.1). */
    private val itemRows = HashMap<Int, Pair<TurnItem, Message>>()

    private fun rowFor(item: TurnItem): Message {
        val id = LiveTurnIds.item(turnTag, item.seq)
        val prev = itemRows[item.seq]?.takeIf { it.second.id == id }
        if (prev != null && prev.first == item) return prev.second
        val row = itemMessage(item, id, prev?.second?.timestamp ?: System.currentTimeMillis())
        itemRows[item.seq] = item to row
        return row
    }

    private fun publish() {
        textHeld = false
        if (items.isEmpty()) itemRows.clear()
        val overlay = if (streaming) buildList {
            val now = System.currentTimeMillis()
            // Sealed items get seq-stable ids so Compose keys survive re-publishes — and
            // the fold in [streamComplete], which hands the same rows the same names.
            items.forEach { add(rowFor(it)) }
            add(
                Message(
                    id = LiveTurnIds.answer(turnTag),
                    roomId = storedId,
                    sender = SenderType.HERMES,
                    content = buffer.toString(),
                    timestamp = now,
                    isStreaming = true,
                    // The live thought rides the streaming message: the disclosure shows
                    // "Thinking…" with the accumulating text while answer tokens are
                    // still to come. Seconds tick because reasoning deltas re-publish.
                    reasoning = reasonBuf.toString().takeIf { it.isNotBlank() },
                    reasoningSeconds = reasonSeconds(),
                )
            )
        } else emptyList()
        // Wings in flight ride the very bottom: they are the one thing still happening,
        // and they belong under whatever the turn last said rather than pinned to where
        // they were dispatched.
        val wings = if (flying.isEmpty()) emptyList() else listOf(
            Message(
                id = "wings",
                roomId = storedId,
                sender = SenderType.HERMES,
                content = "",
                timestamp = System.currentTimeMillis(),
                delegations = flying.values.toList(),
            )
        )
        // base is already media-expanded (cached); only the live overlay + wings — a
        // handful of rows — get the per-publish expansion pass.
        messages.value = base + expandMediaTags(overlay + wings)
    }
}

/** One step of a live turn, in arrival order. [seq] is the append-stable overlay key. */
internal sealed interface TurnItem {
    val seq: Int
    data class Text(override val seq: Int, val text: String, val provisional: Boolean) : TurnItem
    data class Tool(override val seq: Int, val call: ToolCall) : TurnItem
    /** The user's own words, inside the turn they redirected (2.16). */
    data class Said(override val seq: Int, val text: String) : TurnItem
}
