package chat.keryx.app.presentation.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.core.model.Message
import chat.keryx.core.model.ToolCall
import chat.keryx.core.model.ToolGrammar
import chat.keryx.core.model.SenderType
import chat.keryx.core.protocol.MessageParser


/** One step inside a collapsed tool run: a tool invocation, a tool's own output (stdout, a
 *  vision result, a table, …), a structured action payload, or a telemetry aside. Reasoning is NOT
 *  an entry — it's gathered into [ChatRenderItem.ToolRun.reasoning]. */
sealed interface ToolRunEntry {
    data class Call(val call: ToolCall) : ToolRunEntry
    /** A subagent this turn dispatched (direct producer) — rendered as a wing, not a tool row. */
    data class Delegated(val run: chat.keryx.core.model.Delegation) : ToolRunEntry
    data class Note(val text: String) : ToolRunEntry
    data class Action(val action: MessageParser.Segment.ActionOutput) : ToolRunEntry
    data class Telemetry(val text: String) : ToolRunEntry
}

/** One rendered row in the chat list: either a normal message bubble or a collapsed tool run. */
sealed interface ChatRenderItem {
    val key: String

    /** [suppressQuote]: the gateway reply-threads EVERY prose chunk of a turn back to the
     *  triggering message, so a multi-part turn re-quoted the user's own last message over and
     *  over. A quote that merely points at the user's most recent message adds nothing — it's
     *  suppressed; a quote reaching further back (a genuine reference) still renders. */
    data class Single(val message: Message, val suppressQuote: Boolean = false) : ChatRenderItem {
        override val key get() = message.id
    }

    /**
     * A working burst — every step from the agent's first tool call to its last. [id] is the oldest
     * message id (stable as the run grows). [entries] are the tool calls + their outputs, in order;
     * [reasoning] is ALL of the burst's reasoning gathered into one block.
     */
    data class ToolRun(
        val id: String,
        val entries: List<ToolRunEntry>,
        val reasoning: String?,
        /** Timestamp of the run's first message — used for day-boundary placement. */
        val ts: Long = 0L,
    ) : ChatRenderItem {
        override val key get() = "toolrun:$id"
        val callCount: Int get() = entries.count { it is ToolRunEntry.Call }
    }

    /** A quiet centered chip marking a local-calendar day boundary in the timeline. */
    data class DayHeader(val epochMillis: Long, val dayKey: String) : ChatRenderItem {
        override val key get() = "day:$dayKey"
    }

    /**
     * An agent turn nobody asked for (2.3 §3). Sits immediately above the bubble it announces, so
     * a herald that speaks on its own initiative reads as an *arrival* rather than as an answer to
     * something you have long since forgotten saying.
     */
    data class Arrival(val message: Message) : ChatRenderItem {
        override val key get() = "arrival:${message.id}"
    }

    /**
     * Photos sent together, drawn as one stack you flick through (3.2, docs/FEEL.md). [photos]
     * are oldest first. The key is the oldest photo's id: the same key its bubble had alone, so
     * when a second photo lands the row turns into a stack instead of leaving and re-entering.
     */
    data class Album(val photos: List<Message>) : ChatRenderItem {
        override val key get() = photos.first().id
    }
}

/** How far apart two photos may be sent and still form one stack. */
const val ALBUM_GAP_MS: Long = 3L * 60L * 1000L

/** A photo that can join a stack: a still or moving image with no words of its own and no quote. */
fun isAlbumPhoto(item: ChatRenderItem): Boolean {
    val m = (item as? ChatRenderItem.Single)?.message ?: return false
    if (m.mediaKind != chat.keryx.core.model.MediaKind.IMAGE || m.isStreaming) return false
    val caption = m.content.trim()
    if (caption.isNotEmpty() && caption != m.fileName) return false
    return m.replyToId == null || item.suppressQuote
}

/**
 * Folds runs of two or more photos from the same sender, each sent within [ALBUM_GAP_MS] of the
 * one before, into one [ChatRenderItem.Album]. Display-only: it runs on the finished newest-first
 * list, so grouping, find and Tap-In still see one bubble per photo. Anything else between two
 * photos (a day header, words, a tool run) keeps them apart.
 */
fun gatherAlbums(itemsNewestFirst: List<ChatRenderItem>): List<ChatRenderItem> {
    if (itemsNewestFirst.count(::isAlbumPhoto) < 2) return itemsNewestFirst
    val out = ArrayList<ChatRenderItem>(itemsNewestFirst.size)
    var i = 0
    while (i < itemsNewestFirst.size) {
        val first = itemsNewestFirst[i]
        if (!isAlbumPhoto(first)) { out += first; i++; continue }
        val run = arrayListOf((first as ChatRenderItem.Single).message)
        var j = i + 1
        while (j < itemsNewestFirst.size && isAlbumPhoto(itemsNewestFirst[j])) {
            val older = (itemsNewestFirst[j] as ChatRenderItem.Single).message
            val newer = run.last()
            val sameSender = older.sender == newer.sender && older.senderId == newer.senderId
            if (!sameSender || kotlin.math.abs(newer.timestamp - older.timestamp) > ALBUM_GAP_MS) break
            run += older
            j++
        }
        if (run.size >= 2) out += ChatRenderItem.Album(run.asReversed().toList())
        else out += first
        i = j
    }
    return out
}

/** How long the room must have been quiet before an agent turn counts as unprompted. */
const val ARRIVAL_QUIET_MS: Long = 20L * 60L * 1000L

/**
 * True when [m] is a herald arriving of its own accord: an agent message whose predecessor is not
 * mine and is at least [ARRIVAL_QUIET_MS] old — nobody asked, and nothing was already in flight.
 *
 * Telemetry (cron check-ins, runtime footers) never arrives: those are already quiet low-contrast
 * rows and marking each one would turn the banner into wallpaper. A null [prev] is NOT an arrival
 * either — at the top of a loaded window "nothing before this" means "not paged in yet", and a
 * false banner on every scrollback boundary is worse than a missed one.
 */
fun isArrival(m: Message, prev: Message?): Boolean {
    if (m.sender != SenderType.HERMES) return false
    if (isTelemetryMessage(m)) return false
    if (prev == null) return false
    if (prev.sender == SenderType.ME) return false
    return m.timestamp - prev.timestamp >= ARRIVAL_QUIET_MS
}

/** Local-calendar day of a timestamp, as a stable key (year * 1000 + day-of-year). */
internal fun dayKeyOf(epochMillis: Long): String {
    val cal = java.util.Calendar.getInstance().apply { timeInMillis = epochMillis }
    return "${cal.get(java.util.Calendar.YEAR)}-${cal.get(java.util.Calendar.DAY_OF_YEAR)}"
}

/** [dayKeyOf]'s key as a sortable number (year * 1000 + day-of-year). */
private fun dayOrdinal(key: String): Long {
    val (y, d) = key.split('-')
    return y.toLong() * 1000 + d.toLong()
}

/** A message's contribution to a run: its tool calls/outputs and any reasoning, kept separate so
 *  reasoning can be consolidated and never interleaved with the steps. */
private class MsgParts(val entries: List<ToolRunEntry>, val reasoning: String?)

/** Split a parsed message into (entries, reasoning). Tool calls + tool output → entries; 💭/<think>
 *  reasoning → reasoning text. */
private fun segmentsToParts(segs: List<MessageParser.Segment>): MsgParts {
    val entries = mutableListOf<ToolRunEntry>()
    val reasoning = StringBuilder()
    segs.forEach { seg ->
        when (seg) {
            is MessageParser.Segment.Tools -> seg.calls.forEach { entries += ToolRunEntry.Call(it) }
            is MessageParser.Segment.Text -> if (seg.text.isNotBlank()) entries += ToolRunEntry.Note(seg.text)
            is MessageParser.Segment.Thinking -> if (seg.text.isNotBlank()) {
                if (reasoning.isNotEmpty()) reasoning.append("\n\n"); reasoning.append(seg.text.trim())
            }
            is MessageParser.Segment.Table -> {
                val t = (listOf(seg.header) + seg.rows).joinToString("\n") { it.joinToString(" | ") }
                if (t.isNotBlank()) entries += ToolRunEntry.Note(t)
            }
            is MessageParser.Segment.Mermaid -> if (seg.code.isNotBlank()) entries += ToolRunEntry.Note(seg.code)
            // Rich blocks inside a tool run keep their source as a note; the run is a log.
            is MessageParser.Segment.Math -> entries += ToolRunEntry.Note("$$" + seg.tex + "$$")
            is MessageParser.Segment.Rich -> entries += ToolRunEntry.Note(seg.raw)
            is MessageParser.Segment.Svg -> entries += ToolRunEntry.Note("```svg\n" + seg.code + "\n```")
            is MessageParser.Segment.ActionOutput -> entries += ToolRunEntry.Action(seg)
            is MessageParser.Segment.Telemetry -> if (seg.text.isNotBlank()) entries += ToolRunEntry.Telemetry(seg.text)
            is MessageParser.Segment.Citations -> Unit
            is MessageParser.Segment.SkillDistilled -> Unit
            // Decision chips belong to the dialogue bubble, never to a tool-run accordion.
            is MessageParser.Segment.QuickActions -> Unit
            is MessageParser.Segment.Hands -> Unit
        }
    }
    return MsgParts(entries, reasoning.toString().ifBlank { null })
}

/** True for an agent message that contains at least one tool call (not a human's, not mine, not a
 *  media message). The HERMES gate matters: a human whose text merely pattern-matches a tool line
 *  must never be dragged into a tool-run accordion. */
fun isToolMessage(m: Message): Boolean {
    if (m.sender != SenderType.HERMES) return false
    if (m.mediaKind != null) return false
    // The direct producer: structured calls arrive ON the message — no parsing, same runs.
    if (m.toolCalls.isNotEmpty() || m.delegations.isNotEmpty()) return true
    if (m.content.isBlank()) return false
    // cacheable=!isStreaming (3.1 §E2): a streamed intermediate is parsed once and never seen
    // again — caching it evicts a committed message from the LRU for nothing.
    return MessageParser.parse(m.content, cacheable = !m.isStreaming).any {
        it is MessageParser.Segment.Tools || it is MessageParser.Segment.ActionOutput
    }
}

/** True for an agent message that is pure automated telemetry (runtime footer, cron check-in…). */
fun isTelemetryMessage(m: Message): Boolean {
    if (m.sender != SenderType.HERMES || m.mediaKind != null || m.content.isBlank()) return false
    return MessageParser.isTelemetryMessage(m.content)
}

/**
 * Whether a telemetry-classified agent message gets a row at all (2.11.5). "Show telemetry" off
 * hides the runtime footer and the automated check-ins — plumbing. The post-turn
 * self-improvement review ("💾 Self-improvement review: …") is the agent saying what it learned,
 * and on the direct door it is event-only (never a stored row): a hidden review is a review
 * lost. It shows whatever the toggle says. Device-caught 2026-09-15 — the toggle went off once
 * the composer's context ring made the footer redundant, and the reviews went with it.
 */
fun showsTelemetryRow(m: Message, showTelemetry: Boolean): Boolean =
    showTelemetry || MessageParser.isSelfImprovementReview(m.content)

private fun isRuntimeFooterMessage(m: Message): Boolean {
    if (m.sender != SenderType.HERMES || m.mediaKind != null || m.content.isBlank()) return false
    return MessageParser.isRuntimeFooterMessage(m.content)
}

private fun mergeRuntimeFooters(chrono: List<Message>): List<Message> {
    val out = mutableListOf<Message>()
    for (m in chrono) {
        if (isRuntimeFooterMessage(m)) {
            val prev = out.lastOrNull()
            if (prev != null && prev.sender == m.sender && prev.mediaKind == null && !isTelemetryMessage(prev)) {
                out[out.lastIndex] = prev.copy(
                    content = prev.content.trimEnd() + "\n\n" + m.content.trim()
                )
                continue
            }
        }
        out += m
    }
    return out
}

/**
 * Collapse the visually-doubled tool calls. Two duplication modes exist in the wild:
 *  1. adjacent re-emission of the same step (an edit replay while you switch apps);
 *  2. Hermes' `tool_progress_grouping: accumulate` — each new progress message repeats every
 *     PREVIOUS call of the turn before appending the new one, so a run built from N messages
 *     shows call #1 N times.
 * We therefore drop a Call when the same (name, args) pair was already contributed by an EARLIER
 * message of the run ([seenBefore]) or is strictly adjacent within this one. A genuine same-message
 * re-run (same command retried after its output) survives, because within one message only the
 * adjacent rule applies.
 */
private fun dedupCalls(entries: List<ToolRunEntry>, seenBefore: Set<Pair<String, String>>): List<ToolRunEntry> {
    val out = mutableListOf<ToolRunEntry>()
    for (e in entries) {
        if (e is ToolRunEntry.Call) {
            // Deliveries are exempt: messaging the same agent twice in a turn is two conversations,
            // not one step re-announced, and collapsing them loses a message the user was sent.
            if (deliveryTargetOf(e.call) != null) { out += e; continue }
            val key = e.call.name to e.call.context
            if (key in seenBefore) continue
            val prev = out.lastOrNull()
            if (prev is ToolRunEntry.Call && prev.call.name == e.call.name && prev.call.context == e.call.context) {
                // Same step re-announced adjacently: keep the one carrying a verdict if either does.
                if (e.call.verdictOk != null && prev.call.verdictOk == null) { out[out.size - 1] = e }
                continue
            }
        }
        out += e
    }
    return out
}

/** One of MY messages that is a slash command (`/steer …`, `/think …`): a control input to the
 *  running agent, not conversation — it must not split the surrounding tool run in two. */
private fun isCommandMessage(m: Message): Boolean =
    m.sender == SenderType.ME && m.mediaKind == null && m.content.trimStart().startsWith("/")

/** Total prose (Text-segment) length of an agent message. Drives the answer-vs-aside call below. */
private fun proseLength(segs: List<MessageParser.Segment>): Int =
    segs.filterIsInstance<MessageParser.Segment.Text>().sumOf { it.text.length }

/** A short course-correction ("Let me check the orphan logic…") folds into the run's reasoning; a
 *  substantial prose message is a REAL (interim or final) answer and must stay a visible bubble.
 *  Folding those in is what made steered turns swallow whole answers into the 💭 block. */
private const val ANSWER_PROSE_MIN = 240

/**
 * Collapse each agent turn's "working" into [ChatRenderItem.ToolRun]s. We take a contiguous block
 * of agent messages — broken by one of my real messages or a media message, but NOT by one of my
 * slash commands (`/steer` mid-run used to cut every run in two) — and walk it chronologically:
 *
 *  - tool-bearing messages open/extend a run (deduped against accumulate-mode re-emission);
 *  - telemetry check-ins inside a run become quiet [ToolRunEntry.Telemetry] steps;
 *  - short asides between tools fold into the run's single reasoning block; a bare code-fence
 *    message (tool stdout that lost its header) becomes a [ToolRunEntry.Note] step instead;
 *  - substantial prose is an ANSWER: it closes the current run and stays a normal bubble, and any
 *    tools after it (a steered turn continuing) start a NEW run rather than dragging the answer in.
 *
 * This is what keeps a single long `terminal` call from fragmenting: even a one-tool turn is one
 * tidy "Ran 1 tool" group. Works chronologically, returns newest-first for the reverseLayout list.
 */
fun groupChatItems(orderedNewestFirst: List<Message>): List<ChatRenderItem> {
    val walk = walkRange(orderedNewestFirst.asReversed(), lastMineIdInit = null)
    insertDayHeaders(walk.items, lastDayInit = null)
    return walk.items.asReversed()
}

/** The chronological grouping walk over one message range, with the carried state injected so a
 *  range can be resumed mid-timeline: [lastMineIdInit] is the id of the user's most recent
 *  message BEFORE this range (quote suppression must see across the split). Returns the items in
 *  chronological order plus the carried state at the range's end. */
private class RangeWalk(
    val items: MutableList<ChatRenderItem>,
    val lastMineId: String?,
    /** Each run's gathered thought, by run id, for the next walk to reuse. */
    val thoughts: Map<String, RunThought> = emptyMap(),
)

/**
 * A run's gathered thought and the strings it was gathered from (3.0 perf). The trailing block is
 * walked again on every publish of the live row, up to ten a second, and a run opened mid-flight
 * (or re-read after a compaction) carries every stored row's thought: a long segment's runs held
 * a quarter of a megabyte of it, joined again on each tick. The next walk of the same run from
 * the same strings hands back this text instead; anything else joins afresh.
 */
internal class RunThought(val parts: List<String>, val text: String?)

private fun walkRange(
    chronoRange: List<Message>,
    lastMineIdInit: String?,
    /** The message immediately before this range, when the timeline was split — [isArrival] needs
     *  it or the first turn of every resumed suffix would lose its banner. */
    prevBeforeRange: Message? = null,
    /** The last walk's run thoughts, reused where a run's strings are unchanged. */
    thoughtsBefore: Map<String, RunThought>? = null,
): RangeWalk {
    // A bot that chose to stay silent (`[SILENT]`, `NO_REPLY`, 2.17.3) on a turn a machine
    // started keeps its turn in the transcript but shows nothing. A turn you started keeps it.
    val silent = chat.keryx.core.model.SilenceTokens.vanishingIds(chronoRange, prevBeforeRange)
    val chrono = mergeRuntimeFooters(chronoRange.filterNot { it.id in silent })
    val out = mutableListOf<ChatRenderItem>()
    val thoughts = HashMap<String, RunThought>()
    // The user's most recent message so far in the walk. An agent quote pointing at it is the
    // gateway's per-chunk reply-threading, not a meaningful reference — those quotes are hidden.
    var lastMineId: String? = lastMineIdInit
    fun agentSingle(m: Message) = ChatRenderItem.Single(
        m,
        suppressQuote = m.replyToId != null && m.replyToId == lastMineId,
    )
    var i = 0
    while (i < chrono.size) {
        val start = chrono[i]
        // OTHER (human) senders are never part of an agent block: like media, they render as
        // plain bubbles and break the run — a human interjection must not fold into a tool run's
        // reasoning or get counted as a step.
        if (start.sender != SenderType.HERMES || start.mediaKind != null) {
            if (start.sender == SenderType.ME) lastMineId = start.id
            out += ChatRenderItem.Single(start); i++; continue
        }
        // Extent of this contiguous agent block. My slash commands don't break it — the agent's
        // run continues right through a /steer.
        var blockEnd = i
        while (blockEnd < chrono.size) {
            val m = chrono[blockEnd]
            if (m.mediaKind != null) break
            if (m.sender == SenderType.OTHER) break
            if (m.sender == SenderType.ME && !isCommandMessage(m)) break
            blockEnd++
        }
        // One classification pass over the block (3.1 §E3): the answer-boundary lookahead below
        // re-asked these questions for every message ahead of every position — O(block²) in
        // parses, and §E2's uncached streaming bodies remove the LRU's protection for exactly
        // the case where the block is longest. Indexed by (q - i).
        val isToolAt = BooleanArray(blockEnd - i) { isToolMessage(chrono[i + it]) }
        val isTelemAt = BooleanArray(blockEnd - i) { isTelemetryMessage(chrono[i + it]) }
        val proseAt = IntArray(blockEnd - i) {
            val n = chrono[i + it]
            proseLength(MessageParser.parse(n.content, cacheable = !n.isStreaming))
        }
        // The direct door carries its calls structurally, so prose in its block is the agent
        // speaking between tools: Hermes' interim message, which its own TUI prints in line.
        // Folded into the run like Matrix-era narration, it vanished into the collapsed thought
        // live, and on reload was dropped for the row's own reasoning (10-16, REA run:
        // 12 of 14 lines gone). It stays a visible bubble, its thought above it.
        val spoken = (i until blockEnd).any { chrono[it].toolCalls.isNotEmpty() }
        if (isToolAt.none { it }) {
            // A plain agent reply (no tools anywhere): normal bubbles.
            for (p in i until blockEnd) {
                val m = chrono[p]
                if (m.sender == SenderType.ME) { lastMineId = m.id; out += ChatRenderItem.Single(m) }
                else out += agentSingle(m)
            }
            i = blockEnd; continue
        }

        // Sequential walk: build runs, splitting at answer-prose boundaries.
        var runInsertAt = -1 // where in [out] the open run's card belongs (its chronological spot)
        val entries = mutableListOf<ToolRunEntry>()
        val reasoning = ArrayList<String>()
        val seenCalls = mutableSetOf<Pair<String, String>>()
        var runStartId: String? = null
        var runStartTs = 0L
        // Once a real tool has run in this block, a message that is nothing but ``` fences is that
        // tool's continued output (Hermes drops the glyph header on follow-up progress sends) —
        // NOT an answer. Without this, mid-run fences broke the run and floated as code bubbles.
        // The one exception is the block's LAST substantive agent message (see
        // moreAgentContentAhead below): a turn ends on its answer, never on raw stdout.
        var toolSeen = false
        fun fenceOnly(m: Message) = m.content.trimStart().startsWith("```")
        fun addReasoning(t: String) {
            if (t.isNotBlank()) reasoning += t
        }
        fun openRun(at: Message) {
            if (runStartId == null) { runStartId = at.id; runStartTs = at.timestamp; runInsertAt = out.size }
        }
        fun closeRun() {
            val id = runStartId ?: return
            // A run holding ONLY header-less fence Notes is still real tool output: Hermes puts
            // the 💻 header on just the FIRST progress send of its group, so when an interim
            // answer (a steered turn's narration) splits the block mid-group, the continuation
            // run has Notes but no Call. Dropping those runs vanished the output AND every
            // aside folded into their reasoning the moment the room reloaded.
            // A run holding ONLY a wing is real too (2.12): the direct door records a landing
            // as its own message at the moment the child finishes, minutes after the turn that
            // sent it — a block with nothing else in it. Dropping it lost every late landing.
            if (entries.any { it is ToolRunEntry.Call || it is ToolRunEntry.Note || it is ToolRunEntry.Delegated }) {
                val thought = thoughtsBefore?.get(id)?.takeIf { it.parts == reasoning }
                    ?: RunThought(
                        reasoning.toList(),
                        if (reasoning.isEmpty()) null else reasoning.joinToString("\n\n") { it.trim() },
                    )
                thoughts[id] = thought
                out.add(runInsertAt, ChatRenderItem.ToolRun(id, entries.toList(), thought.text, runStartTs))
            }
            runStartId = null; runInsertAt = -1
            entries.clear(); reasoning.clear(); seenCalls.clear()
        }
        for (p in i until blockEnd) {
            val m = chrono[p]
            if (m.sender == SenderType.ME) { // an embedded slash command: keep it visible in place
                lastMineId = m.id
                out += ChatRenderItem.Single(m)
                continue
            }
            // Two producers, one grouping (§2): a direct-transport message carries its calls
            // and reasoning structurally; a Matrix message carries text the parser reads the
            // same facts out of. From here down the two are indistinguishable. Reasoning prefers
            // the field on both paths (3.1 §B1 — one owner per fact); the segment gather survives
            // only as the fallback for a producer that never lifted it.
            val segs = MessageParser.parse(m.content, cacheable = !m.isStreaming)
            val parts = if (m.toolCalls.isNotEmpty() || m.delegations.isNotEmpty()) {
                MsgParts(
                    m.toolCalls.map { ToolRunEntry.Call(it) } +
                        m.delegations.map { ToolRunEntry.Delegated(it) },
                    m.reasoning,
                )
            } else {
                segmentsToParts(segs).let { MsgParts(it.entries, m.reasoning ?: it.reasoning) }
            }
            // Is there more tool activity before the next answer boundary? Decides whether
            // trailing prose/telemetry still belongs to this run or the run is over. Header-less
            // fence messages count as tool activity (they're tool output continuations).
            val toolAhead = (p + 1 until blockEnd).asSequence()
                .takeWhile { q ->
                    val n = chrono[q]
                    n.sender == SenderType.ME || isToolAt[q - i] || isTelemAt[q - i] ||
                        (toolSeen && fenceOnly(n)) ||
                        proseAt[q - i] < ANSWER_PROSE_MIN
                }
                .any { q -> isToolAt[q - i] || (toolSeen && fenceOnly(chrono[q])) }
            // A fence-starting message is only a stdout CONTINUATION while more of the turn is
            // still coming — a real turn always ends on its answer, so stdout is never the last
            // substantive agent message of the block (telemetry heartbeats and embedded slash
            // commands don't count). An answer the user asked for "in a code block" also starts
            // with ``` and used to be swallowed into the run as a Note step — live-caught
            // 2026-07-24 when an X-post draft rendered inside its turn's ✍️ write_file run.
            val moreAgentContentAhead = (p + 1 until blockEnd).any { q ->
                chrono[q].sender == SenderType.HERMES && !isTelemAt[q - i]
            }
            when {
                // Telemetry FIRST: a "⏳ Working…" heartbeat can also match the tool-line shapes,
                // and it must stay a quiet aside, not inflate the "Ran N tools" count.
                isTelemAt[p - i] -> {
                    if (runStartId != null) entries += ToolRunEntry.Telemetry(m.content.trim())
                    else out += ChatRenderItem.Single(m) // renders as the quiet telemetry row
                }
                isToolAt[p - i] -> {
                    toolSeen = true
                    openRun(m)
                    val deduped = dedupCalls(parts.entries, seenCalls)
                    entries += deduped
                    deduped.forEach { if (it is ToolRunEntry.Call) seenCalls += it.call.name to it.call.context }
                    parts.reasoning?.let { addReasoning(it) }
                }
                // Header-less tool output mid-run: a machine-output step inside the run, however
                // long the fences are — never an answer boundary, never a loose code bubble.
                // Requires more of the turn ahead: a fence-starting FINAL message is the answer.
                toolSeen && fenceOnly(m) && moreAgentContentAhead -> {
                    openRun(m)
                    entries += ToolRunEntry.Note(m.content.trim())
                }
                runStartId != null && !toolAhead -> {
                    // First prose after the run's last tool: the answer. Close the run; bubble.
                    closeRun()
                    out += agentSingle(m)
                }
                (runStartId != null || toolAhead) &&
                    (proseAt[p - i] >= ANSWER_PROSE_MIN || (spoken && proseAt[p - i] > 0)) -> {
                    // A substantial INTERIM answer mid-run (steer continued the turn), or any
                    // words the agent says between its tools on the direct door: visible
                    // bubble, and whatever tools follow start a fresh run.
                    closeRun()
                    out += agentSingle(m)
                }
                runStartId != null -> {
                    // A short aside BETWEEN tools folds into the run.
                    if (m.content.trimStart().startsWith("```")) {
                        // Tool output that lost its header (a bare fenced block): a machine-output
                        // step, not inner monologue.
                        entries += ToolRunEntry.Note(m.content.trim())
                    } else {
                        // "working…" status / mid-run course-correction → the reasoning block.
                        // Its words AND its thought: a message carrying both kept only the
                        // thought, and the words were gone.
                        if (parts.reasoning == null) addReasoning(m.content)
                        else {
                            addReasoning(parts.reasoning)
                            addReasoning(
                                segs.filterIsInstance<MessageParser.Segment.Text>().joinToString("\n\n") { it.text.trim() },
                            )
                        }
                    }
                }
                toolAhead -> {
                    // Turn-OPENING prose before the first tool ("No worries — let's do it again.
                    // **1. Create file**") is dialogue, not inner monologue: folding it into the
                    // collapsed run made turns appear to start with a bare tool chip and the
                    // intro text silently vanished. Keep it a visible bubble; the run opens at
                    // its first actual tool call.
                    out += agentSingle(m)
                }
                else -> out += agentSingle(m)
            }
        }
        closeRun()
        i = blockEnd
    }
    insertArrivals(out, chrono, prevBeforeRange)
    return RangeWalk(out, lastMineId, thoughts)
}

/**
 * Put an [ChatRenderItem.Arrival] above every bubble that turns out to be unprompted. Done as a
 * pass over the finished items rather than inside the block walk: only messages that survived as
 * their own bubble can arrive (anything folded into a tool run is mid-turn by definition), and the
 * walk is intricate enough without another branch in it.
 */
private fun insertArrivals(
    items: MutableList<ChatRenderItem>,
    chrono: List<Message>,
    prevBeforeRange: Message?,
) {
    if (items.isEmpty()) return
    val prevOf = HashMap<String, Message?>(chrono.size)
    for ((idx, m) in chrono.withIndex()) {
        prevOf[m.id] = if (idx == 0) prevBeforeRange else chrono[idx - 1]
    }
    var at = 0
    while (at < items.size) {
        val item = items[at]
        if (item is ChatRenderItem.Single && isArrival(item.message, prevOf[item.message.id])) {
            items.add(at, ChatRenderItem.Arrival(item.message))
            at++ // skip the bubble we just announced
        }
        at++
    }
}

/** Day boundaries: [items] is chronological here, so a single walk inserts one quiet header
 *  before the first item of each new local-calendar day. Items without a real timestamp
 *  (synthetic ts=0 placeholders) never trigger a boundary. [lastDayInit] carries the last day
 *  seen before this range so a resumed suffix doesn't repeat its prefix's header; returns the
 *  last day seen, for the next resume. */
private fun insertDayHeaders(items: MutableList<ChatRenderItem>, lastDayInit: String?): String? {
    var lastDay: String? = lastDayInit
    var j = 0
    while (j < items.size) {
        val ts = when (val item = items[j]) {
            is ChatRenderItem.Single -> item.message.timestamp
            is ChatRenderItem.ToolRun -> item.ts
            is ChatRenderItem.DayHeader -> 0L
            // The arrival carries its bubble's own timestamp, so a day boundary lands *above* the
            // mark instead of between the mark and the message it announces.
            is ChatRenderItem.Arrival -> item.message.timestamp
            is ChatRenderItem.Album -> item.photos.first().timestamp
        }
        if (ts > 0L) {
            val day = dayKeyOf(ts)
            // Only a day LATER than any already headed gets a header. Timestamps are not always in
            // order (a compacted session carries older messages after its summary), and a day
            // that came back would repeat its key and crash the LazyColumn.
            if (lastDay == null || dayOrdinal(day) > dayOrdinal(lastDay)) {
                items.add(j, ChatRenderItem.DayHeader(ts, day))
                j++
                lastDay = day
            }
        }
        j++
    }
    return lastDay
}

/**
 * A grouped timeline plus the state needed to regroup the next emission incrementally: the
 * rendered [items] (newest-first), and internally the input fingerprint, the prefix/suffix split
 * point, and the carried walk state at the split.
 */
class GroupedTimeline internal constructor(
    /** The rendered items, newest-first — what the LazyColumn consumes. */
    val items: List<ChatRenderItem>,
    /** (id, content-length) fingerprint of the CHRONOLOGICAL input this grouping was built from. */
    internal val ids: Array<String>,
    internal val lens: IntArray,
    /** Chrono index where the trailing (mutable) region begins — just past the last hard boundary. */
    internal val suffixStart: Int,
    /** Grouped items for chrono[0, suffixStart), chronological, day headers included. */
    internal val prefixItems: List<ChatRenderItem>,
    internal val prefixLastMineId: String?,
    internal val prefixLastDay: String?,
    /** The trailing region's run thoughts, for the next emission's walk to reuse. */
    internal val suffixThoughts: Map<String, RunThought> = emptyMap(),
)

/** A message no run, footer-merge, or agent block can span: the safe splice point. Mirrors the
 *  block-extent scan in [walkRange] — a human message (not a slash command), any OTHER sender, or
 *  any media message breaks the walk there, so everything before it groups independently of
 *  everything after. */
private fun isHardBoundary(m: Message): Boolean =
    m.mediaKind != null || m.sender == SenderType.OTHER ||
        (m.sender == SenderType.ME && !isCommandMessage(m))

/**
 * [groupChatItems], but O(changed block) per emission instead of O(timeline): during a streamed
 * or multi-message agent turn only the trailing agent block changes, so the grouped prefix up to
 * the last hard boundary is spliced from [previous] and only the tail is re-walked. Any other
 * change (older history loaded, room switch, edits behind the boundary, the boundary itself
 * moving) falls back to the full walk — the fast path is an optimization, never a semantic:
 * `groupChatItemsIncremental(msgs, anything).items == groupChatItems(msgs)` always.
 */
fun groupChatItemsIncremental(
    orderedNewestFirst: List<Message>,
    previous: GroupedTimeline?,
): GroupedTimeline {
    val chrono = orderedNewestFirst.asReversed()
    val n = chrono.size
    var suffixStart = 0
    for (i in n - 1 downTo 0) {
        if (isHardBoundary(chrono[i])) { suffixStart = i + 1; break }
    }
    // The cached prefix is reusable only when it was split at the SAME boundary and every
    // message before it is unchanged (id + length; edits behind the boundary are rare and a
    // length change is how m.replace edits manifest).
    val prefixReusable = previous != null &&
        previous.suffixStart == suffixStart &&
        previous.ids.size >= suffixStart &&
        (0 until suffixStart).all { i ->
            previous.ids[i] == chrono[i].id && previous.lens[i] == chrono[i].content.length
        }
    val prefixItems: List<ChatRenderItem>
    val prefixLastMineId: String?
    val prefixLastDay: String?
    if (prefixReusable) {
        prefixItems = previous!!.prefixItems
        prefixLastMineId = previous.prefixLastMineId
        prefixLastDay = previous.prefixLastDay
    } else {
        val walk = walkRange(chrono.subList(0, suffixStart), lastMineIdInit = null)
        prefixLastDay = insertDayHeaders(walk.items, lastDayInit = null)
        prefixItems = walk.items
        prefixLastMineId = walk.lastMineId
    }
    val suffix = walkRange(
        chrono.subList(suffixStart, n),
        lastMineIdInit = prefixLastMineId,
        prevBeforeRange = chrono.getOrNull(suffixStart - 1),
        thoughtsBefore = previous?.suffixThoughts,
    )
    insertDayHeaders(suffix.items, lastDayInit = prefixLastDay)
    val combined = ArrayList<ChatRenderItem>(prefixItems.size + suffix.items.size)
    combined.addAll(prefixItems)
    combined.addAll(suffix.items)
    return GroupedTimeline(
        items = combined.asReversed(),
        ids = Array(n) { chrono[it].id },
        lens = IntArray(n) { chrono[it].content.length },
        suffixStart = suffixStart,
        prefixItems = prefixItems,
        prefixLastMineId = prefixLastMineId,
        prefixLastDay = prefixLastDay,
        suffixThoughts = suffix.thoughts,
    )
}

/**
 * Fold the live turn's tool calls into the transcript (3.1 §A1).
 *
 * Two sources describe one run. The gateway *narrates* each call as a real message
 * (`tool_progress`, on by default), which syncs in and groups into a [ChatRenderItem.ToolRun];
 * the side-channel reports the same calls as `event: tool` frames, which arrive first and carry
 * what the narration never could — durations, verdicts, real diffs. Until 3.1 the frames had
 * their own renderer inside the streaming bubble, so a watched turn showed every call twice, in
 * two different vocabularies, a few dp apart. (on device, 2.4: "the tool call log and the
 * new tool call kind of fight.")
 *
 * They are one run at two ages. The transcript is where a run lives, so the frames come here:
 *
 *  - a call the transcript **already carries** stays the transcript's row, enriched by its beat
 *    (`ToolTheaterRun(structured = …)`, positional-by-name via `Theater.align`);
 *  - a call the transcript **does not carry yet** — because `tool_progress` is `off`/`new`, or
 *    because the narration simply hasn't synced — has nowhere else to appear, and lands here as
 *    a live row that its committed twin replaces the moment it arrives.
 *
 * The join is the same one `Theater.align` uses and for the same reason: both lists describe the
 * same sequence in the same order, and there is no call id in committed text to join on. The run
 * holds N parsed calls, the theater holds M ≥ N beats; the first N are the same calls seen twice
 * and the last M − N are the ones only the side-channel knows about.
 *
 * ⚠️ Only folds into a run that is still the newest thing in the room. A run with anything after
 * it belongs to a turn that already delivered its answer, and a live beat is never part of that.
 *
 * ⚠️ **`tool_progress: off`/`new` keeps its live rows only while the turn is live.** With narration
 * off the room carries no record of the calls at all, so once the answer commits there is no run
 * to grow and this opens none: a run materialising *under* an already-delivered answer is a turn
 * that never happened. That is the same call [ChatViewModel.lastTurnTheater] already makes for the
 * structured record — the phone shows what it watched, and does not become a second store of tool
 * results. Under the default (`all`) the narration always lands, so the rows simply settle.
 *
 * @param itemsNewestFirst the grouped timeline, as [groupChatItems] returns it.
 * @param live the turn is still in flight.
 */
fun withLiveTheater(
    itemsNewestFirst: List<ChatRenderItem>,
    beats: List<ToolCall>,
    delegations: List<chat.keryx.core.model.Delegation> = emptyList(),
    live: Boolean = true,
): List<ChatRenderItem> {
    if (beats.isEmpty() && delegations.isEmpty()) return itemsNewestFirst
    // Newest-first: the leading run is this turn's; anything else is history with an answer
    // already under it. DayHeaders and Arrivals are chrome the walk inserts around a run, never
    // a turn boundary, so they don't disqualify it.
    val leadIndex = itemsNewestFirst.indexOfFirst { it !is ChatRenderItem.DayHeader && it !is ChatRenderItem.Arrival }
    val lead = itemsNewestFirst.getOrNull(leadIndex) as? ChatRenderItem.ToolRun
    val carried = lead?.entries?.count { it is ToolRunEntry.Call } ?: 0
    val fresh = beats.drop(carried)
    val known = lead?.entries.orEmpty().filterIsInstance<ToolRunEntry.Delegated>().mapTo(HashSet()) { it.run.key }
    val freshWings = delegations.filterNot { it.key in known }
    if (fresh.isEmpty() && freshWings.isEmpty()) return itemsNewestFirst

    val added = fresh.map { ToolRunEntry.Call(it) } + freshWings.map { ToolRunEntry.Delegated(it) }
    return if (lead != null) {
        itemsNewestFirst.toMutableList().also {
            it[leadIndex] = lead.copy(entries = lead.entries + added)
        }
    } else if (live) {
        // No run to grow: the beats ARE the run, and it opens at the newest position — which is
        // right whether the turn has said nothing yet (the lead is my own message) or opened with
        // prose before reaching for a tool (the lead is that prose, and the tools did follow it).
        // Its own id, so the accordion's expand state never transfers to a committed run that
        // lands later under the same key.
        itemsNewestFirst.toMutableList().also {
            it.add(leadIndex.coerceAtLeast(0), ChatRenderItem.ToolRun("live", added, reasoning = null))
        }
    } else {
        itemsNewestFirst
    }
}
