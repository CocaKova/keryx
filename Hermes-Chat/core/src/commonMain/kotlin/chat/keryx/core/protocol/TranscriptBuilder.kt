package chat.keryx.core.protocol

import chat.keryx.core.protocol.MessageRow
import chat.keryx.core.protocol.RestToolCall
import chat.keryx.core.model.DelegationReport
import chat.keryx.core.model.DisplayKind
import chat.keryx.core.model.Message
import chat.keryx.core.model.SenderType
import chat.keryx.core.model.TimelineMarks
import chat.keryx.core.model.ToolCall
import chat.keryx.core.model.ToolStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/**
 * REST transcript rows → domain messages, tool theater included.
 *
 * The wire is the OpenAI conversation shape (protocol §4.3): an assistant row carries
 * `tool_calls[]`, and each result lands as a following role:"tool" row keyed by
 * `tool_call_id`. We fold every assistant row's calls into ONE tool-group [Message]
 * (id "tools-<rowId>") placed after that row's text (if any), with results resolved
 * from the tool rows — which are then consumed, never rendered standalone. A tool row
 * whose call id resolves nothing (history truncation cut the pair) still surfaces, as
 * a group of one, so no executed work silently vanishes from the story.
 */
object TranscriptBuilder {

    /**
     * `delegation_id` → the helpers' `subagent_id`s in task order, read off the `delegate_task`
     * dispatch results (Hermes 1.0 answers `{"delegation_id": …, "subagent_ids": [...]}`).
     *
     * The background report that lands later names its delegation but not its helpers, so a
     * chat rebuilt from history had threads that could no longer open the helper's own chat
     * (device, beta.38: "I came back to it and it's gone"). Joining the two gives each landed
     * thread its real id back, and the sheet looks the chat up by it.
     */
    internal fun dispatchedHelpers(rows: List<MessageRow>): Map<String, List<String>> {
        val out = HashMap<String, List<String>>()
        for (r in rows) {
            if (r.role != "tool" || r.toolName != "delegate_task" || !r.content.contains("subagent_ids")) continue
            val obj = runCatching { lenient.parseToJsonElement(r.content.trim()) as? JsonObject }.getOrNull() ?: continue
            val id = (obj["delegation_id"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: continue
            val ids = (obj["subagent_ids"] as? kotlinx.serialization.json.JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf { s -> s.isNotBlank() } }
                ?.takeIf { it.isNotEmpty() } ?: continue
            out[id] = ids
        }
        return out
    }

    /** A report's helpers, re-keyed by their real `subagent_id` where the dispatch named it. */
    internal fun withHelperIds(
        wings: List<chat.keryx.core.model.Delegation>,
        dispatched: Map<String, List<String>>,
    ): List<chat.keryx.core.model.Delegation> = if (dispatched.isEmpty()) wings else wings.map { d ->
        val delegation = d.key.substringBefore('#')
        val real = dispatched[delegation]?.getOrNull(d.taskIndex) ?: return@map d
        d.copy(key = real, delegationId = d.delegationId.ifBlank { delegation })
    }

    private val lenient = Json { ignoreUnknownKeys = true; isLenient = true }

    fun build(roomId: String, rows: List<MessageRow>): List<Message> {
        // Results first: tool rows indexed by the call they answer.
        val resultsByCallId = HashMap<String, MessageRow>()
        for (r in rows) if (r.role == "tool" && !r.toolCallId.isNullOrBlank()) {
            resultsByCallId.getOrPut(r.toolCallId) { r }
        }
        val consumed = HashSet<Long>()
        val resumed = InterruptSentinel.resumedIn(rows)
        val dispatched = dispatchedHelpers(rows)
        val out = ArrayList<Message>(rows.size)
        for (row in rows) {
            when (row.role) {
                // Not everything the gateway files as role:"user" is something you said. It
                // is also the channel it uses to hand the MODEL things between turns, and
                // those arrived wearing your name and your bubble colour.
                // Hermes 1.0 `display_content`: what to SHOW when it differs from what the model
                // was sent (a steer's words, a withheld prompt, a restated ask). A compaction
                // carry-over keeps its own handling below, which reads the raw carrier.
                "user" -> if ((row.content.isNotBlank() || !row.displayContent.isNullOrBlank()) &&
                    !DisplayKind.hidesText(row.displayKind)
                ) {
                    val carry = isCompactionCarryOver(row.content)
                    val shownText = if (!carry) row.displayContent?.takeIf { it.isNotBlank() } ?: row.content else row.content
                    val wings = if (DelegationReport.isReport(row.content))
                        withHelperIds(DelegationReport.parse(row.content), dispatched) else emptyList()
                    // Another AGENT talking to this one ("bot mode", upstream 08-14) — or, 2.18,
                    // a teammate's REPLY coming back into the sender's chat as the completion of
                    // its message_agent delivery. Both arrive on the user role because alternation
                    // requires it, and neither is the human speaking: the bubble is the other
                    // bot's, its words the content (they were blank here — "relayed · Vega" over
                    // nothing — while the Matrix door always carried them).
                    val delivery = chat.keryx.core.model.AgentDelivery.parse(row.content)
                        ?: chat.keryx.core.model.AgentDeliveryCommand.completionReply(row.content)
                    // A mid-turn steer is you, inside the marker the model trusts: your words,
                    // without the wrapper (2.19 — it used to show the whole marker).
                    val steer = if (row.displayKind == DisplayKind.STEER && !carry && !row.displayContent.isNullOrBlank())
                        row.displayContent else DisplayKind.steerText(row.displayKind, row.content)
                    // Hermes 1.0 folds the request a compaction absorbed INTO the summary row: the
                    // row's `content` is the summary the model reads, its `display_content` the
                    // words you typed (`_compressed_summary_has_user_turn`), and the original row is
                    // gone from the display read. Drawing only the divider lost the chat's opening
                    // request, so a compacted chat scrolled up to a tool call with nothing above it.
                    // Shown as yours under the divider, the same place a restated request goes.
                    val absorbed = if (carry) row.displayContent?.trim()
                        ?.takeIf { it.isNotBlank() && !isCompactionCarryOver(it) } else null
                    out += when {
                        steer != null -> text(roomId, row, SenderType.ME).copy(content = steer)
                        // Your message, refused by the model's safety filter: still yours, shown
                        // greyed with Hermes' notice; it never reached the model's context.
                        row.displayKind == DisplayKind.CONTENT_REFUSED ->
                            text(roomId, row, SenderType.ME).copy(content = shownText, refusedNotice = row.refusedNotice)
                        delivery != null -> Message(
                            id = row.id.toString(),
                            roomId = roomId,
                            sender = SenderType.SYSTEM,
                            content = delivery.body,
                            timestamp = row.timestamp,
                            agentDelivery = delivery,
                        )
                        // A background fan-out reporting back: render it as the wings card
                        // the live dispatch already uses — the same subagents, now landed.
                        wings.isNotEmpty() -> Message(
                            // Marked id: the store uses it to drop the live landing rows this
                            // consolidated report supersedes (see DelegationReport).
                            id = (if (DelegationReport.isEarlyFailure(row.content)) DelegationReport.EARLY_ROW_ID_PREFIX
                                else DelegationReport.ROW_ID_PREFIX) + row.id,
                            roomId = roomId,
                            sender = SenderType.HERMES,
                            content = "",
                            timestamp = row.timestamp,
                            delegations = wings,
                        )
                        // The gateway said so itself. Every branch above reads the row's TEXT
                        // to decide what it is; this one reads the row's own classification,
                        // which is why it catches the machinery no sniff was ever written for
                        // (a model switch, a personality switch, a resumed turn, a synthetic
                        // self-injected notice) — and why it sits below the two branches that
                        // render something RICHER than a line of prose. Where we have
                        // desktop's wording for the event we use it; where we don't, the row's
                        // own text in the system voice beats inventing a phrase for it.
                        // 2.16: the label now names what changed ("model → qwen3.8-flash-next"),
                        // and the row carries its mark so the timeline draws a divider.
                        DisplayKind.isMachinery(row.displayKind) -> {
                            val mark = TimelineMarks.of(row.displayKind, row.content, row.displayText)
                            val named = DisplayKind.timelineLabel(row.displayKind) != null ||
                                !row.displayText.isNullOrBlank()
                            text(roomId, row, SenderType.SYSTEM)
                                .copy(content = if (named) mark.label else row.content, mark = mark)
                        }
                        // Machinery we recognise but can't structure still must not speak in
                        // your voice; the quiet system row is the safe floor. (The todo
                        // re-injection is the FOURTH role:"user"-machinery instance.) The
                        // compaction carry-over keeps its own divider and so carries no mark.
                        isCompactionCarryOver(row.content) -> text(roomId, row, SenderType.SYSTEM)
                        DelegationReport.isReport(row.content) ||
                            chat.keryx.core.model.TodoPlanParser.isTodoInjection(row.content) ||
                            MessageParser.isGatewayNote(row.content) ->
                            markedNote(roomId, row)
                        else -> text(roomId, row, SenderType.ME).copy(content = shownText)
                    }
                    // A task still running when compaction struck is restated after the summary,
                    // and the gateway's display read then drops the original request row, so the
                    // chat opened on a tool call with no question above it. Show the restated
                    // request as yours, unless your own row for it is still in the history.
                    if (absorbed != null) out += text(roomId, row, SenderType.ME).copy(id = "${row.id}-ask", content = absorbed)
                    if (absorbed == null && isCompactionCarryOver(row.content)) CompactionCarryOver.restatedRequest(row.content)
                        ?.takeIf { ask -> rows.none { it.role == "user" && it.id != row.id && it.content.trim() == ask } }
                        ?.let { ask -> out += text(roomId, row, SenderType.ME).copy(id = "${row.id}-ask", content = ask) }
                }
                "system" -> if (row.content.isNotBlank() && !DisplayKind.hidesText(row.displayKind)) {
                    out += if (isCompactionCarryOver(row.content)) text(roomId, row, SenderType.SYSTEM)
                    else markedNote(roomId, row)
                }
                "assistant" -> {
                    // The stored row's `reasoning` column (populated by every thinking model —
                    // qwen's channel never touches `content`, which is why it was invisible).
                    // It rides the row's text message; a row that is ONLY tool calls gets a
                    // standalone reasoning message so the thought still precedes the work.
                    val thought = row.reasoning?.trim()?.takeIf { it.isNotEmpty() }
                    // A "hidden" row is an empty placeholder the model was handed, not a turn
                    // — but its tool_calls below are real work that really ran, so only the
                    // prose is suppressed. Dropping the whole row would vanish the tools.
                    // Hermes 1.0 types a failed turn's closing row (`failed_turn`): reopened, it is
                    // the failure card again, never Hermes' notice dressed as the agent's reply.
                    if (row.displayKind == DisplayKind.FAILED_TURN) {
                        val f = row.failure ?: chat.keryx.core.model.TurnFailure.fromWire(null, null, null, row.content.trim())
                        out += text(roomId, row, SenderType.SYSTEM).copy(
                            content = f.message.ifBlank { row.content.trim() },
                            failure = f,
                        )
                    } else if (row.content.isNotBlank() && !DisplayKind.hidesText(row.displayKind)) {
                        // The compaction handoff lands as role:"assistant" too (measured
                        // 2026-09-25, a cron session compacted mid-turn): the summary of
                        // everything before it, not a thing the agent said to you. The system
                        // voice; the timeline draws it as the compaction divider (2.13.11).
                        val shown = when {
                            isCompactionCarryOver(row.content) -> text(roomId, row, SenderType.SYSTEM)
                            // Hermes' stop sentinel, stored as if the agent said it (2.19). A turn
                            // that carried on by itself (a steer, a background notice) loses it;
                            // one that really stopped keeps a quiet divider.
                            InterruptSentinel.matches(row.content) ->
                                if (row.id in resumed) null
                                else text(roomId, row, SenderType.SYSTEM).copy(
                                    content = InterruptSentinel.LABEL,
                                    mark = chat.keryx.core.model.TimelineMark(
                                        InterruptSentinel.KIND, InterruptSentinel.LABEL, row.content.trim(),
                                    ),
                                )
                            // No column, but the body carries the thought itself (`🧠 …` lines,
                            // <think>): lift it off the parse, as the Matrix door does (3.1 §B1).
                            // The renderers draw a body's thought only from this field, so an
                            // unprompted `hermes send` row that was all 🧠 drew an EMPTY bubble
                            // (device, 10-21: the brain watcher's crash alert, unreadable).
                            // Parsed only when the body could hold a thought marker at all (the
                            // row renderer's guard): every append rebuilds the whole transcript.
                            else -> text(roomId, row, SenderType.HERMES).copy(
                                reasoning = thought ?: row.content.takeIf {
                                    it.contains('<') || it.contains('◁') || it.contains("💭") || it.contains("🧠")
                                }?.let(MessageParser::reasoningOf),
                            )
                        }
                        shown?.let { out += it }
                        // Hermes keeps a stopped reply's words and marks the row; without a
                        // divider the cut-off read as the agent trailing off (device, 10-09).
                        if (row.interrupted && shown != null) {
                            out += text(roomId, row, SenderType.SYSTEM).copy(
                                id = "stopped-${row.id}",
                                content = InterruptSentinel.STOPPED,
                                mark = chat.keryx.core.model.TimelineMark(InterruptSentinel.KIND, InterruptSentinel.STOPPED),
                            )
                        }
                    } else if (thought != null) {
                        out += Message(
                            id = "think-${row.id}",
                            roomId = roomId,
                            sender = SenderType.HERMES,
                            content = "",
                            timestamp = row.timestamp,
                            reasoning = thought,
                        )
                    }
                    if (row.toolCalls.isNotEmpty()) {
                        // One assistant row IS one dispatch: every call on it was fired in
                        // the same breath, which is exactly the batch the theater draws.
                        val batch = "b${row.id}"
                        val calls = row.toolCalls.map { tc ->
                            val res = resultsByCallId[tc.id]?.also { consumed += it.id }
                            toolCall(tc, res).copy(batchId = batch)
                        }
                        out += Message(
                            id = "tools-${row.id}",
                            roomId = roomId,
                            sender = SenderType.HERMES,
                            content = "",
                            timestamp = row.timestamp,
                            toolCalls = calls,
                        )
                    }
                }
                "tool" -> {
                    if (row.id in consumed) continue
                    // Orphaned result (its assistant row fell off the page): show what ran.
                    out += Message(
                        id = "tools-${row.id}",
                        roomId = roomId,
                        sender = SenderType.HERMES,
                        content = "",
                        timestamp = row.timestamp,
                        toolCalls = listOf(
                            ToolCall(
                                toolId = row.toolCallId ?: "row-${row.id}",
                                name = row.toolName ?: "tool",
                                status = resultStatus(row.content),
                                result = ToolText.displayResult(row.content),
                                imagePath = ToolShots.pathOf(row.toolName ?: "tool", row.content),
                            )
                        ),
                    )
                }
            }
        }
        // Consecutive marks that say the same thing (or a switch the next one overrode) are one
        // divider, not a stack of them (2.16).
        return TimelineMarks.collapse(out)
    }

    /** A machine note in the system voice, drawn as a divider; its text stays behind the tap. */
    private fun markedNote(roomId: String, row: MessageRow) = text(roomId, row, SenderType.SYSTEM)
        .copy(mark = TimelineMarks.of(row.displayKind, row.content, row.displayText))

    private fun isCompactionCarryOver(content: String): Boolean = CompactionCarryOver.isCarryOver(content)

    private fun text(roomId: String, row: MessageRow, sender: SenderType) = Message(
        id = row.id.toString(),
        roomId = roomId,
        sender = sender,
        content = row.content,
        timestamp = row.timestamp,
    )

    private fun toolCall(tc: RestToolCall, resultRow: MessageRow?): ToolCall {
        // A deferred tool is stored under the `tool_call` bridge; draw the call inside it.
        val call = chat.keryx.core.model.ToolWire.unwrap(tc.name, ToolText.parseArgs(tc.argumentsJson))
        return ToolCall(
            toolId = tc.id,
            name = call.name,
            context = ToolText.contextPreview(call.name, call.args),
            argsJson = call.args?.toString() ?: tc.argumentsJson,
            status = when {
                resultRow == null -> ToolStatus.COMPLETED // no result kept; assume it ran
                else -> resultStatus(resultRow.content)
            },
            result = resultRow?.let { ToolText.displayResult(it.content) } ?: "",
            imagePath = resultRow?.let { ToolShots.pathOf(call.name, it.content, argsJson = call.args?.toString() ?: tc.argumentsJson) } ?: "",
        )
    }

    private fun resultStatus(rawResult: String): ToolStatus =
        if (ToolText.looksFailed(rawResult)) ToolStatus.FAILED else ToolStatus.COMPLETED
}

/**
 * Shared text plumbing for tool payloads — used by hydration ([TranscriptBuilder]) and the
 * live event path so both produce byte-identical cards.
 */
object ToolText {
    /** UI keeps this much result text; the full output stays in the agent context. */
    const val RESULT_CAP = 6_000

    private val json = Json { ignoreUnknownKeys = true }

    /** Gateway parity: which argument IS the call, per tool — [chat.keryx.core.model.KnownWire.PRIMARY_ARGS]. */
    private val primaryArgs get() = chat.keryx.core.model.KnownWire.PRIMARY_ARGS

    /** Hermes' own fallback order (`agent/display._FALLBACK_PREVIEW_KEYS`) plus the pre-batch
     *  single-item keys, so an old transcript still previews after a tool went batch-shaped. */
    private val FALLBACK_KEYS = listOf("query", "text", "command", "path", "name", "prompt", "code", "goal", "question")

    /** What a batch item is called by: a question, a task goal, a skill op's target. */
    private val ITEM_KEYS = listOf("question", "goal", "name", "text")

    fun parseArgs(argumentsJson: String): JsonObject? =
        runCatching { json.parseToJsonElement(argumentsJson) as? JsonObject }.getOrNull()

    /** ≤80-char one-line preview of the call's primary argument — never a phrased label
     *  (the card owns its own verbs, same contract as the gateway's `context`). */
    private val CODE_TOOLS = setOf("execute_code", "browser_exec")
    private val CODE_PREAMBLE = Regex("""^(import\s|from\s+\S+\s+import\s|#|//|"use strict"|'use strict')""")

    /** The first line of [code] past its imports and comments; the code itself when that's all. */
    internal fun codeLine(code: String): String =
        code.lineSequence().map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !CODE_PREAMBLE.containsMatchIn(it) }
            ?: code

    fun contextPreview(name: String, args: JsonObject?): String {
        args ?: return ""
        // The plan has no one argument to quote: Hermes says how many steps it writes
        // (agent/display.py `_preview_todo_list`, en: "{verb} {count} task(s)").
        if (chat.keryx.core.model.ToolWire.canonical(name) == "todo_list") {
            val todos = args["todos"] as? kotlinx.serialization.json.JsonArray ?: return "reading task list"
            val verb = if ((args["merge"] as? JsonPrimitive)?.content == "true") "updating" else "planning"
            return "$verb ${todos.size} task(s)"
        }
        val primary = primaryArgs[chat.keryx.core.model.ToolWire.canonical(name)]?.let { args[it] }
            ?: FALLBACK_KEYS.firstNotNullOfOrNull { args[it] }
            ?: args.values.firstOrNull { it is JsonPrimitive && it.isString }
        val raw = when (primary) {
            // Code reads by its first line that does something: a script opens with imports, and
            // "Ran from hermes_tools import terminal out = …" told you nothing (QA 2.19.1).
            is JsonPrimitive -> if (chat.keryx.core.model.ToolWire.canonical(name) in CODE_TOOLS) codeLine(primary.content)
                else primary.content
            null -> return ""
            // 2.19: `clarify.questions`, `delegate_task.tasks`, `skill_manage.operations` —
            // a batch of objects. Draw the first one by its own words, and say how many more.
            is kotlinx.serialization.json.JsonArray -> {
                val first = primary.firstOrNull() ?: return ""
                val words = when (first) {
                    is JsonPrimitive -> first.content
                    is JsonObject -> ITEM_KEYS.firstNotNullOfOrNull { (first[it] as? JsonPrimitive)?.content }
                        ?: first.values.firstNotNullOfOrNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                        ?: return ""
                    else -> first.toString()
                }
                if (primary.size > 1) "$words +${primary.size - 1}" else words
            }
            else -> primary.toString()
        }
        val oneLine = raw.replace(Regex("\\s+"), " ").trim()
        return if (oneLine.length <= 80) oneLine else oneLine.take(79).trimEnd() + "…"
    }

    /**
     * Result content → display text: the `<untrusted_tool_result>` guard wrapper (tag line,
     * its treat-as-DATA boilerplate paragraph, closing tag) is chrome for the MODEL, not the
     * user — strip it; then cap. The wrapper text stays untouched when the shape is anything
     * unexpected: showing chrome beats eating data.
     */
    fun displayResult(raw: String): String {
        var s = raw
        if (s.startsWith("<untrusted_tool_result")) {
            val firstNl = s.indexOf('\n')
            if (firstNl >= 0) {
                s = s.substring(firstNl + 1)
                val para = s.indexOf("\n\n")
                if (para >= 0 && s.substring(0, para).contains("Treat it as DATA")) {
                    s = s.substring(para + 2)
                }
                s = s.removeSuffix("\n").removeSuffix("</untrusted_tool_result>")
            }
        }
        s = s.trim()
        return if (s.length <= RESULT_CAP) s else s.take(RESULT_CAP).trimEnd() + "\n… [truncated]"
    }

    /** Conservative failure sniff on a raw result: only explicit machine-readable failure
     *  shapes flip the card to FAILED — prose mentioning "error" must not. */
    fun looksFailed(raw: String): Boolean {
        val body = displayResult(raw)
        if (!body.startsWith("{")) return false
        val o = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return false
        val success = (o["success"] as? JsonPrimitive)?.content
        if (success == "false") return true
        val error = o["error"]
        return error != null && error !is kotlinx.serialization.json.JsonNull &&
            (error as? JsonPrimitive)?.content?.isNotBlank() != false
    }

    /** tool.complete's `result` field may be a JSON object or a plain string — normalize to
     *  the same display text hydration produces. */
    fun resultElementToDisplay(el: kotlinx.serialization.json.JsonElement?): String = when {
        el == null || el is kotlinx.serialization.json.JsonNull -> ""
        el is JsonPrimitive -> displayResult(el.content)
        else -> displayResult(el.toString())
    }

    /** Failure sniff on the already-parsed tool.complete result element. */
    fun elementLooksFailed(el: kotlinx.serialization.json.JsonElement?): Boolean = when {
        el == null -> false
        el is JsonPrimitive -> looksFailed(el.content)
        el is JsonObject -> looksFailed(el.toString())
        else -> false
    }

    /** Lazy pretty-print for the expanded card. Falls back to the raw string on non-JSON. */
    fun prettyArgs(argumentsJson: String): String {
        if (argumentsJson.isBlank() || argumentsJson == "{}") return ""
        return runCatching {
            val pretty = Json { prettyPrint = true; prettyPrintIndent = "  " }
            pretty.encodeToString(
                kotlinx.serialization.json.JsonElement.serializer(),
                json.parseToJsonElement(argumentsJson),
            )
        }.getOrDefault(argumentsJson)
    }
}

/**
 * The row a compaction leaves at the top of the continued session: the summary of every turn
 * before it. The gateway writes it as role "user" or role "assistant" depending on the path
 * that compacted; either way it is machinery, and the timeline draws it as a divider — the one
 * mark a compaction leaves once its live banner is gone (2.13.11).
 */
/**
 * Hermes' interrupt sentinel (`agent/conversation_loop.INTERRUPT_WAITING_FOR_MODEL_PREFIX`, and
 * the bare "Operation interrupted." a tool-tail close writes). The live gateway suppresses it
 * (`tui_gateway/prompt_turn`, #7921) but the transcript keeps it as an assistant row: reopened,
 * it read as the agent saying "Operation interrupted: waiting for model response (33.4s
 * elapsed)." — even when a steer or a background notice had interrupted the call and the turn
 * went straight on (2026-09-06 diagnosis, face 3).
 */
object InterruptSentinel {
    const val KIND = "interrupted"
    const val LABEL = "interrupted"
    /** A reply you stopped: Hermes keeps its words, flagged `display_metadata.interrupted`. */
    const val STOPPED = "stopped"

    fun matches(content: String): Boolean {
        val t = content.trim()
        return t.startsWith("Operation interrupted: waiting for ") || t == "Operation interrupted."
    }

    /**
     * Sentinel rows the turn carried on past by itself: the next row that says anything is the
     * agent's (prose, tools, a tool result) or machinery — a steer, a gateway note — rather than
     * a person speaking. A sentinel followed by your own message, or by nothing, really stopped.
     */
    fun resumedIn(rows: List<MessageRow>): Set<Long> {
        val out = HashSet<Long>()
        for ((i, row) in rows.withIndex()) {
            if (row.role != "assistant" || !matches(row.content)) continue
            val next = rows.subList(i + 1, rows.size).firstOrNull {
                it.content.isNotBlank() || it.toolCalls.isNotEmpty()
            } ?: continue
            val human = next.role == "user" && (next.displayKind == null || next.displayKind == DisplayKind.CONTENT_REFUSED) &&
                !MessageParser.isGatewayNote(next.content) && DisplayKind.steerText(null, next.content) == null
            if (!human) out += row.id
        }
        return out
    }
}

object CompactionCarryOver {
    /** The gateway's compaction preamble, verified on the wire:
     *  "[CONTEXT COMPACTION — REFERENCE ONLY] Earlier turns were compacted…". */
    fun isCarryOver(content: String): Boolean = content.trimStart().startsWith("[CONTEXT COMPACTION")

    /** The summary itself, preamble and its boilerplate paragraph stripped — what the divider
     *  shows when opened. Falls back to the whole text when the shape is not the known one. */
    fun summary(content: String): String {
        val t = content.trim()
        val marker = t.indexOf("\n\n")
        val body = if (marker > 0 && t.startsWith("[CONTEXT COMPACTION")) t.substring(marker).trim() else t
        return body.ifBlank { t }
    }

    private const val END = "--- END OF CONTEXT SUMMARY"
    private const val IN_PROGRESS = "[STILL IN PROGRESS"

    /**
     * The unfinished request the gateway restated after the summary, verified on the wire:
     * "--- END OF CONTEXT SUMMARY … ---", a blank line, "[STILL IN PROGRESS — …]", then the
     * request as it was sent. Null when the carry-over restates nothing.
     */
    fun restatedRequest(content: String): String? {
        val end = content.lastIndexOf(END)
        if (end < 0) return null
        val after = content.substring(end).substringAfter('\n', "").trim()
        if (!after.startsWith(IN_PROGRESS)) return null
        return after.substringAfter(']', "").trim().ifBlank { null }
    }
}

