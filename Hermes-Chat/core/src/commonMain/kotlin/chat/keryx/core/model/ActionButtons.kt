package chat.keryx.core.model

import chat.keryx.core.protocol.ToolOutput
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Action buttons (3.2): one tap runs a fixed script on the gateway, without the agent.
 *
 * You ask the agent once ("please put office-pc to sleep"), it does it, and a long-press on
 * that turn offers "Make this a button". The agent then writes the button: Keryx hands it the
 * turn (your request, every tool call it made with its exit code and a clipped, secret-scrubbed
 * output, and what it told you) and asks for ONE script that does the job and checks it worked
 * ([prompt]). The answer is a fenced JSON block ([parseDraft]) the sheet shows as a name, one
 * sentence and the exact script. Nothing runs while a button is being made.
 *
 * The button lives on the gateway as a stock Hermes script job: a `.sh` in the profile's
 * `scripts/` folder, run by a `no_agent` cron job whose schedule never comes round
 * ([SCHEDULE]), so it only runs when tapped (`POST /api/cron/jobs/{id}/trigger`). Its name
 * carries [NAME_PREFIX] and its script [SCRIPT_PREFIX], so a reinstall — or the Desktop —
 * still knows it for what it is. Nothing here lives only on the phone.
 *
 * Pure Kotlin (KMP rule): no android.* here.
 */
object ActionButtons {
    /** The job's name on the gateway: "Button: Put office-pc to sleep". */
    const val NAME_PREFIX = "Button: "
    /** The script's file name in the profile's `scripts/` folder. */
    const val SCRIPT_PREFIX = "keryx-button-"
    /**
     * A toggle button's state check runs as a job of its own (`Button check: Sleep office-pc`,
     * `keryx-check-….sh`): hidden from every list like the button, run only to read the state.
     */
    const val CHECK_NAME_PREFIX = "Button check: "
    const val CHECK_PREFIX = "keryx-check-"
    /**
     * A schedule that never comes round: every 100 years. Hermes has no "manual only" kind, and
     * a paused job will not do — Run now on a paused job RESUMES it (`claim_job_for_fire(force)`
     * → `_activate_job_record`), after which it would fire on its own. An enabled job far in the
     * future runs off-tick (`manual=True`) and its next slot is never touched.
     */
    const val SCHEDULE = "every 36500d"
    const val MAX_LABEL = 40
    /** The longest script a button takes; a longer answer is not one fixed job. */
    const val MAX_SCRIPT = 8_000
    /** How long the agent gets to write a button before the sheet offers Retry. */
    const val ASK_TIMEOUT_MS = 180_000L

    // --- The turn a button is made from ---------------------------------------------------------

    /** Your request, every tool call the agent made answering it, and what it said at the end. */
    data class Turn(val request: String, val calls: List<ToolCall>, val reply: String = "")

    /**
     * The turn a long-pressed message belongs to: your message and everything after it up to
     * your next one; or, for the agent's reply, the request it answered. Null when there is no
     * request to stand on (a message before the first thing you said).
     */
    fun turnOf(messages: List<Message>, messageId: String): Turn? {
        val at = messages.indexOfFirst { it.id == messageId }
        if (at < 0) return null
        val start = if (messages[at].sender == SenderType.ME) at
        else (at downTo 0).firstOrNull { messages[it].sender == SenderType.ME } ?: return null
        val end = (start + 1 until messages.size).firstOrNull { messages[it].sender == SenderType.ME } ?: messages.size
        val calls = (start + 1 until end).flatMap { messages[it].toolCalls }
        val reply = (end - 1 downTo start + 1).map { messages[it] }
            .firstOrNull { it.sender != SenderType.ME && it.content.isNotBlank() }?.content.orEmpty()
        return Turn(messages[start].content, calls, reply)
    }

    /** Nothing ran in the turn (an answer from the agent's own head): no need to ask. */
    fun ranNothing(turn: Turn): Boolean = turn.calls.none { !it.running }

    /**
     * Tools the agent may reach for while writing a button without anything happening: reading
     * a skill or a file. Any other tool means it started DOING the job again, and the ask stops.
     */
    val READ_ONLY_TOOLS: Set<String> = setOf("skill_view", "skills_list", "read_file", "search_files", "session_search")

    // --- Asking the agent to write it -------------------------------------------------------------

    /** How much of one call's output the agent sees again: its start and its end. */
    private const val OUTPUT_HEAD = 900
    private const val OUTPUT_TAIL = 500
    /** Arguments and outputs of the tools that aren't the shell: enough to say what they did. */
    private const val OTHER_ARGS = 200
    private const val OTHER_OUTPUT = 400
    /** A command longer than this (a file written inline) is shown by its ends. */
    private const val COMMAND_CAP = 3_000
    private const val REPLY_CAP = 800
    /** The whole record of calls; past it, the middle calls are left out (the start and the end tell the story). */
    private const val RECORD_CAP = 14_000

    /**
     * The one message the agent gets: the turn as it happened, the rules a button's script must
     * keep, and the exact answer shape [parseDraft] reads. Outputs are clipped and scrubbed of
     * anything that looks like a secret ([redact]); commands are sent as they ran, since the
     * script is written from them.
     */
    fun prompt(turn: Turn): String {
        val entries = turn.calls.filterNot { it.running }.mapIndexed { i, c -> callEntry(i + 1, c) }
        val record = fitRecord(entries)
        val reply = clipMiddle(redact(turn.reply.trim()), REPLY_CAP, REPLY_CAP / 2)
        return buildString {
            append("[From Keryx, the phone app: a button request. Do not run anything; answer with the JSON block only.]\n\n")
            append("Earlier the user asked you:\n> ")
            append(turn.request.trim().replace("\n", "\n> "))
            append("\n\nYou did it, and now they want a button for it: one tap on their phone runs a fixed script ")
            append("on this gateway, with no agent in the loop. Write that script from what you did.\n\n")
            append("What you ran in that turn, in order:\n\n")
            append(record)
            if (reply.isNotEmpty()) {
                append("\nWhat you told them afterwards:\n")
                append(reply)
                append('\n')
            }
            append("\nRules for the script:\n")
            append("- One bash script. It runs on the gateway host as the gateway's user, from cron, in a login shell ")
            append("(bash -l) with no terminal: no prompts, no sudo password, nothing interactive.\n")
            append("- Put a timeout on every network step (ssh -o ConnectTimeout=, curl --max-time, ping -W, or timeout).\n")
            append("- Do the action, then check that it actually worked.\n")
            append("- The LAST line it prints is one short sentence a person would say about the outcome, ")
            append("like \"the NAS is asleep\" or \"the NAS is still awake\". Send other output to /dev/null or stderr.\n")
            append("- Exit 0 when it worked and non-zero when it didn't.\n")
            append("- Leave out steps that were only there to figure things out (looking around, reading docs, listing jobs).\n")
            append("- If this can't be one fixed script (it needs judgment, or the right thing to do changes each time), say so instead.\n")
            append("- Don't run anything now and don't call tools: everything you need is above.\n\n")
            append("Also say what the button acts on (\"target\"): a short name for the machine, device or service, ")
            append("like \"office-pc\", \"living room lights\" or \"media server\". ")
            append("And pick an \"icon\" from: ").append(ButtonIcon.KEYS.joinToString(", ")).append(".\n\n")
            append("A toggle, only when it fits: if the action has a natural opposite (asleep/awake, on/off, running/stopped) ")
            append("AND there is a cheap, safe way to tell which of the two the target is in right now, add \"toggle\":\n")
            append("- \"toggle.script\": a second button script, by the same rules, that checks the state first, then does ")
            append("whichever action is right (puts it to sleep if it's awake, wakes it if it's asleep), checks it worked, and ")
            append("prints the outcome line, naming the state it left things in with one of the two state words ")
            append("(\"office-pc is asleep\").\n")
            append("- \"toggle.check\": a third script that only tells the state. No side effects at all, a timeout on every step, ")
            append("done in a few seconds. Its LAST line is exactly one of the two state words. Exit 0 whenever it could tell.\n")
            append("- \"toggle.states\": the two state words, short and lowercase. \"toggle.labels\": for each state, what a tap ")
            append("does while it's in that state (2 to 5 words). \"toggle.icons\" (optional): an icon for each state. ")
            append("\"toggle.how\": a few words on how the check tells, like \"by a ping\".\n")
            append("- \"script\" stays the one-way action you did, for when the user wants a plain button.\n")
            append("- No natural opposite, or no cheap safe check: leave \"toggle\" out. A one-way button is fine.\n\n")
            append("Reply with one ```json block and nothing else:\n")
            append("```json\n")
            append("{\"ok\": true, \"label\": \"2 to 5 word button name\", \"summary\": \"One plain sentence: what a tap does.\", ")
            append("\"script\": \"#!/usr/bin/env bash\\n...\", \"target\": \"office-pc\", \"icon\": \"moon\", ")
            append("\"toggle\": {\"states\": [\"awake\", \"asleep\"], ")
            append("\"labels\": {\"awake\": \"Sleep office-pc\", \"asleep\": \"Wake office-pc\"}, ")
            append("\"icons\": {\"awake\": \"moon\", \"asleep\": \"sun\"}, \"how\": \"by a ping\", ")
            append("\"script\": \"#!/usr/bin/env bash\\n...\", \"check\": \"#!/usr/bin/env bash\\n...\"}}\n")
            append("```\n")
            append("or, when it can't be a button:\n")
            append("```json\n")
            append("{\"ok\": false, \"reason\": \"One plain sentence saying why.\"}\n")
            append("```")
        }
    }

    private fun callEntry(n: Int, call: ToolCall): String {
        val args = runCatching { json.parseToJsonElement(call.argsJson) as? JsonObject }.getOrNull()
        val out = if (call.result.isBlank()) null else ToolOutput.parse(call.result)
        val exit = out?.exitCode ?: if (call.failed) 1 else null
        val sb = StringBuilder()
        sb.append(n).append(". ").append(call.name)
        if (exit != null) sb.append(" (exit ").append(exit).append(')') else if (call.failed) sb.append(" (failed)")
        sb.append('\n')
        val command = (args?.get("command") as? JsonPrimitive)?.contentOrNull?.trim()
        if (call.name == "terminal" && !command.isNullOrEmpty()) {
            (args?.get("workdir") as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { sb.append("   in ").append(it).append('\n') }
            if ((args?.get("background") as? JsonPrimitive)?.booleanOrNull == true) sb.append("   (left running in the background)\n")
            sb.append("   $ ").append(clipMiddle(command, COMMAND_CAP, 600).replace("\n", "\n     ")).append('\n')
            val body = cleanOutput(out?.body.orEmpty(), OUTPUT_HEAD + OUTPUT_TAIL, OUTPUT_TAIL)
            out?.error?.let { sb.append("   error: ").append(redact(it).safeTake(300)).append('\n') }
            sb.append(indentBlock("output:", body))
        } else {
            val a = call.argsJson.trim().takeIf { it.isNotEmpty() && it != "{}" }
            if (a != null) sb.append("   ").append(clipMiddle(a.replace("\n", " "), OTHER_ARGS, 40)).append('\n')
            sb.append(indentBlock("output:", cleanOutput(out?.body ?: call.result, OTHER_OUTPUT, 80)))
        }
        return sb.toString()
    }

    private fun indentBlock(head: String, body: String): String =
        if (body.isBlank()) "   $head (nothing)\n"
        else "   $head\n" + body.lineSequence().joinToString("\n") { "     $it" } + "\n"

    /** Outputs as the agent needs them back: the safety wrapper off, secrets out, clipped. */
    internal fun cleanOutput(text: String, cap: Int, tail: Int): String {
        val unwrapped = text.replace(UNTRUSTED_OPEN, "").replace(UNTRUSTED_NOTE, "").replace(UNTRUSTED_CLOSE, "")
        return clipMiddle(redact(unwrapped.replace("\r\n", "\n").replace('\r', '\n').trim()), cap, tail)
    }

    private val UNTRUSTED_OPEN = Regex("""<untrusted_tool_result[^>]*>\n?""")
    private val UNTRUSTED_CLOSE = Regex("""\n?</untrusted_tool_result>""")
    private val UNTRUSTED_NOTE = Regex("""The following content was retrieved from an external source\.[^\n]*\n*""")

    /** The start and the end of a long text, with a note where the middle was. */
    internal fun clipMiddle(text: String, cap: Int, tail: Int): String {
        if (text.length <= cap) return text
        val keepTail = tail.coerceIn(0, cap)
        val head = text.take(cap - keepTail).trimEnd()
        val end = if (keepTail == 0) "" else text.takeLast(keepTail).trimStart()
        val cut = text.length - head.length - end.length
        return "$head\n[… $cut characters left out …]" + if (end.isEmpty()) "" else "\n$end"
    }

    private fun fitRecord(entries: List<String>): String {
        if (entries.isEmpty()) return "(no tool calls)\n"
        if (entries.sumOf { it.length + 1 } <= RECORD_CAP) return entries.joinToString("\n")
        // Keep the first and the last calls whole, dropping from the middle out. One entry is
        // already clipped small, so the first and last together always fit.
        val keep = entries.toMutableList()
        var dropped = 0
        while (keep.size > 2 && keep.sumOf { it.length + 1 } > RECORD_CAP - 80) {
            keep.removeAt(keep.size / 2)
            dropped++
        }
        val mid = keep.size / 2
        val note = "[… $dropped more calls in the middle left out …]\n"
        return (keep.take(mid) + note + keep.drop(mid)).joinToString("\n")
    }

    // --- Secrets -------------------------------------------------------------------------------

    private const val HIDDEN = "[redacted]"

    private val PRIVATE_KEY = Regex("""-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\s\S]*?(?:-----END [A-Z0-9 ]*PRIVATE KEY-----|$)""")
    private val TOKEN_PREFIXES = Regex(
        """\b(?:sk-[A-Za-z0-9_-]{10,}|sk_(?:live|test)_[A-Za-z0-9]{10,}|rk_live_[A-Za-z0-9]{10,}|""" +
            """gh[pousr]_[A-Za-z0-9]{10,}|github_pat_[A-Za-z0-9_]{10,}|glpat-[A-Za-z0-9_-]{10,}|""" +
            """xox[baprs]-[A-Za-z0-9-]{10,}|xapp-\d+-[A-Za-z0-9-]{10,}|AIza[A-Za-z0-9_-]{30,}|ya29\.[A-Za-z0-9_.-]{20,}|""" +
            """AKIA[A-Z0-9]{16}|hf_[A-Za-z0-9]{10,}|npm_[A-Za-z0-9]{10,}|pypi-[A-Za-z0-9_-]{10,}|""" +
            """syt_[A-Za-z0-9_-]{10,}|tskey-[A-Za-z0-9-]{10,}|SG\.[A-Za-z0-9_-]{16,}\.[A-Za-z0-9_-]{16,})""",
    )
    private val JWT = Regex("""\beyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}""")
    private val BEARER = Regex("""(?i)\b(bearer|basic)\s+[A-Za-z0-9._~+/=-]{12,}""")
    /** `PASSWORD=…`, `"api_key": "…"`, `token: …` — the value goes, the name stays. */
    private val NAMED = Regex(
        """(?i)(["']?[A-Za-z0-9_.-]*(?:password|passwd|passphrase|secret|token|api[_-]?key|access[_-]?key|private[_-]?key|auth)[A-Za-z0-9_.-]*["']?\s*[:=]\s*)("[^"\n]*"|'[^'\n]*'|[^\s,;}"']+)""",
    )
    private val URL_PASSWORD = Regex("""(://[^/\s:@]+:)[^@\s/]+@""")
    /** A long run of key-like characters with letters and digits mixed (not a path, not a word). */
    private val BLOB = Regex("""(?<![A-Za-z0-9/._-])(?=[A-Za-z0-9+_-]*\d)(?=[A-Za-z0-9+_-]*[A-Za-z])[A-Za-z0-9+_-]{40,}={0,2}(?![A-Za-z0-9/._-])""")

    /** Anything in a tool's output that looks like a secret, replaced by [HIDDEN]. */
    fun redact(text: String): String {
        if (text.isEmpty()) return text
        var t = PRIVATE_KEY.replace(text, HIDDEN)
        t = TOKEN_PREFIXES.replace(t, HIDDEN)
        t = JWT.replace(t, HIDDEN)
        t = BEARER.replace(t) { it.groupValues[1] + " " + HIDDEN }
        t = NAMED.replace(t) { m ->
            // A name with nothing secret-shaped after it ("token: none", "auth: ok") stays readable.
            val v = m.groupValues[2].trim('"', '\'')
            if (v.length < 6 || v.lowercase() in PLAIN_VALUES) m.value else m.groupValues[1] + HIDDEN
        }
        t = URL_PASSWORD.replace(t) { it.groupValues[1] + HIDDEN + "@" }
        t = BLOB.replace(t, HIDDEN)
        return t
    }

    private val PLAIN_VALUES = setOf("none", "null", "false", "true", "missing", "required", "invalid", "expired", "unset", "redacted", "enabled", "disabled")

    // --- Reading the answer ----------------------------------------------------------------------

    /** What the agent answered. */
    sealed interface Draft {
        /**
         * A button: the name (editable), one sentence of what a tap does, the exact one-way
         * script, and what the agent worked out besides ([target], [icon], [toggle]).
         */
        data class Ready(
            val label: String,
            val summary: String,
            val script: String,
            val destructive: Boolean,
            val target: String? = null,
            val icon: ButtonIcon? = null,
            val toggle: ToggleDraft? = null,
        ) : Draft
        /** Not a button, in the agent's own words (blank when it gave none). */
        data class NotAButton(val reason: String) : Draft
    }

    /**
     * The toggle half of a draft: the check-then-act [script], the side-effect-free [check],
     * the two [states] and what a tap does in each ([labels]).
     */
    data class ToggleDraft(
        val states: List<String>,
        val labels: Map<String, String>,
        val icons: Map<String, ButtonIcon>,
        val how: String,
        val script: String,
        val check: String,
        val destructive: Boolean,
    )

    const val MAX_STATE = 20
    const val MAX_TARGET = 32
    private val STATE_WORD = Regex("""^[\p{L}\p{N}][\p{L}\p{N} _-]*$""")

    private val FENCE = Regex("""```[ \t]*([A-Za-z]*)[ \t]*\n([\s\S]*?)\n?[ \t]*```""")

    /**
     * The agent's answer read back: the fenced ```json block (prose around it is fine), or a bare
     * JSON object. Null when no readable answer is in it: no object with a boolean `ok`; an `ok`
     * button with no script, a script of nothing but comments, a script over [MAX_SCRIPT], or a
     * NUL in it. [request] names the button when the agent gave no label.
     */
    fun parseDraft(reply: String, request: String = ""): Draft? {
        val o = answerObject(reply) ?: return null
        val ok = (o["ok"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.booleanOrNull ?: return null
        if (!ok) {
            val reason = oneLine(o.str("reason").orEmpty(), 300)
            return Draft.NotAButton(reason)
        }
        val script = cleanScript(o.str("script") ?: return null) ?: return null
        val label = clip(o.str("label").orEmpty()).ifBlank { suggestLabel(request) }
        val summary = oneLine(o.str("summary").orEmpty(), 200)
        val target = oneLine(o.str("target").orEmpty(), MAX_TARGET).trimEnd('…').trim().ifEmpty { null }
        return Draft.Ready(
            label, summary, script, ShellRead.destructive(script),
            target = target,
            icon = ButtonIcon.of(o.str("icon")),
            toggle = (o["toggle"] as? JsonObject)?.let(::toggleOf),
        )
    }

    /**
     * The toggle, read strictly: two different short state words, a label for each, a toggle
     * script and a check. Anything off and the toggle is dropped, never the button: a one-way
     * button is a fine answer. A check that could change something (by [ShellRead]) is refused
     * outright — it runs every time the ring opens.
     */
    internal fun toggleOf(t: JsonObject): ToggleDraft? {
        val states = (t["states"] as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }
            ?.map { it.replace(Regex("""\s+"""), " ").trim().lowercase() } ?: return null
        if (states.size != 2 || states[0] == states[1]) return null
        if (states.any { it.isEmpty() || it.length > MAX_STATE || !STATE_WORD.matches(it) }) return null
        val labelsObj = t["labels"] as? JsonObject ?: return null
        val labels = states.associateWith { st ->
            val raw = labelsObj.entries.firstOrNull { it.key.trim().lowercase() == st }?.value
            clip((raw as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()).ifBlank { return null }
        }
        if (labels.values.distinct().size != 2) return null
        val iconsObj = t["icons"] as? JsonObject
        val icons = states.mapNotNull { st ->
            val raw = iconsObj?.entries?.firstOrNull { it.key.trim().lowercase() == st }?.value
            ButtonIcon.of((raw as? JsonPrimitive)?.contentOrNull)?.let { st to it }
        }.toMap()
        val script = cleanScript(t.str("script") ?: return null) ?: return null
        val check = cleanScript(t.str("check") ?: return null) ?: return null
        if (ShellRead.destructive(check)) return null
        return ToggleDraft(
            states = states,
            labels = labels,
            icons = icons,
            how = oneLine(t.str("how").orEmpty(), 40),
            script = script,
            check = check,
            destructive = ShellRead.destructive(script),
        )
    }

    private fun answerObject(reply: String): JsonObject? {
        val candidates = FENCE.findAll(reply).filter { it.groupValues[1].isEmpty() || it.groupValues[1].equals("json", true) }
            .map { it.groupValues[2] }.toList() +
            listOf(reply.trim()) +
            listOfNotNull(reply.indexOf('{').takeIf { it >= 0 }?.let { a -> reply.lastIndexOf('}').takeIf { it > a }?.let { reply.substring(a, it + 1) } })
        for (c in candidates) {
            val o = runCatching { json.parseToJsonElement(c.trim()) as? JsonObject }.getOrNull() ?: continue
            if ("ok" in o) return o
        }
        return null
    }

    /** The script as it will be saved: LF line ends, the shebang off (the job's wrapper is the shell). */
    private fun cleanScript(raw: String): String? {
        if ('\u0000' in raw) return null
        var s = raw.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (s.startsWith("#!")) s = s.substringAfter('\n', "").trimStart('\n')
        s = s.trimEnd()
        if (s.length > MAX_SCRIPT) return null
        val real = s.lineSequence().map { it.trim() }.any { it.isNotEmpty() && !it.startsWith("#") }
        return if (real) s else null
    }

    private fun oneLine(s: String, cap: Int): String {
        val t = s.replace(Regex("""\s+"""), " ").trim()
        return if (t.length <= cap) t else t.safeTake(cap - 1).trimEnd() + "…"
    }

    // --- The label -----------------------------------------------------------------------------

    private val LEAD = Regex(
        """^(?:(?:hey|hi|hello|ok|okay|so|and|now|then|alright|please|pls|plz|kindly|just|go ahead and|""" +
            """can you|could you|would you|will you|can u|could u|i want you to|i'd like you to|i need you to)\b[\s,:!-]*)+""",
        RegexOption.IGNORE_CASE,
    )
    private val TAIL = Regex(
        """(?:[\s,]+(?:please|pls|now|right now|quickly|asap|for me|thanks|thank you|again|real quick))+$""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * A name from how you asked, for when the agent gave none: "Well done! Please put
     * office-pc to sleep now" → "Put office-pc to sleep". English pleasantries only.
     */
    fun suggestLabel(request: String): String {
        val sentence = request.split(Regex("""[.!?\n]+""")).map { it.trim() }
            .lastOrNull { it.split(Regex("""\s+""")).size >= 2 }
            ?: request.trim()
        val s = sentence.replace(LEAD, "").replace(TAIL, "").trim().trim(',', ':', '-', ' ')
        return clip(s.ifEmpty { "Button" }.replaceFirstChar { it.uppercaseChar() })
    }

    fun clip(label: String): String {
        val one = label.replace(Regex("""\s+"""), " ").trim()
        if (one.length <= MAX_LABEL) return one
        val cut = one.safeTake(MAX_LABEL)
        val space = cut.lastIndexOf(' ')
        return (if (space >= MAX_LABEL / 2) cut.take(space) else cut).trimEnd()
    }

    // --- On the gateway ------------------------------------------------------------------------

    fun nameOf(label: String): String = NAME_PREFIX + clip(label)

    fun labelOf(name: String): String = name.removePrefix(NAME_PREFIX).trim().ifEmpty { name }

    /**
     * A stock job Keryx made for a button — the button itself or its state check: a script job,
     * under a button's name or script. Every list of jobs leaves these out.
     */
    fun isButtonJob(name: String, script: String, noAgent: Boolean): Boolean =
        noAgent && (isCheckJob(name, script) ||
            script.substringAfterLast('/').startsWith(SCRIPT_PREFIX) || name.startsWith(NAME_PREFIX))

    /** A toggle button's state check (never shown as a button of its own). */
    fun isCheckJob(name: String, script: String): Boolean =
        script.substringAfterLast('/').startsWith(CHECK_PREFIX) || name.startsWith(CHECK_NAME_PREFIX)

    fun checkNameOf(label: String): String = CHECK_NAME_PREFIX + clip(label)

    /** `keryx-button-put-office-pc-to-sleep-k3x9.sh` — [salt] keeps two same-named buttons apart. */
    fun scriptName(label: String, salt: String): String = fileName(SCRIPT_PREFIX, label, salt)

    /** `keryx-check-put-office-pc-to-sleep-k3x9.sh`: the button's state check, same salt. */
    fun checkScriptName(label: String, salt: String): String = fileName(CHECK_PREFIX, label, salt)

    private fun fileName(prefix: String, label: String, salt: String): String {
        val slug = label.lowercase().map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }
            .joinToString("").replace(Regex("-+"), "-").trim('-').take(32).trim('-')
            .ifEmpty { "button" }
        val tail = salt.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.take(8)
        return prefix + slug + (if (tail.isNotEmpty()) "-$tail" else "") + ".sh"
    }

    private const val EXEC = "exec bash -lc '"

    /**
     * The file the job runs: the agent's script inside one single-quoted `bash -l` string — a
     * login shell, like the agent's own terminal, so PATH and the tools it found are the same
     * ones. The script reads back verbatim through [commandOf], so the gateway stays the only
     * record of what a button runs.
     */
    fun scriptBody(label: String, script: String, meta: ButtonMeta? = null): String =
        "#!/usr/bin/env bash\n" +
            "# Keryx button: ${label.replace(Regex("""\s+"""), " ").trim()}\n" +
            "# Runs on its own when tapped, without the agent.\n" +
            (meta?.let { META + metaJson(it) + "\n" } ?: "") +
            EXEC + script.trim().replace("'", "'\\''") + "'\n"

    /** A toggle button's state check: the same wrapper, so [commandOf] reads it back too. */
    fun checkBody(label: String, script: String): String =
        "#!/usr/bin/env bash\n" +
            "# Keryx button check: ${label.replace(Regex("""\s+"""), " ").trim()}\n" +
            "# Only tells the state (its last line); changes nothing.\n" +
            EXEC + script.trim().replace("'", "'\\''") + "'\n"

    /** The comment line that carries a button's [ButtonMeta] at the head of its script. */
    private const val META = "# keryx-meta: "

    /** One line of JSON (newlines in values are escaped, so the comment never ends early). */
    fun metaJson(meta: ButtonMeta): String = buildJsonObject {
        put("v", 1)
        meta.target?.let { put("target", it) }
        meta.icon?.let { put("icon", it.key) }
        if (meta.summary.isNotBlank()) put("summary", meta.summary)
        meta.toggle?.let { t ->
            put("toggle", buildJsonObject {
                put("states", JsonArray(t.states.map { JsonPrimitive(it) }))
                put("labels", JsonObject(t.labels.mapValues { JsonPrimitive(it.value) }))
                if (t.icons.isNotEmpty()) put("icons", JsonObject(t.icons.mapValues { JsonPrimitive(it.value.key) }))
                if (t.how.isNotBlank()) put("how", t.how)
                put("check", t.check)
            })
        }
    }.toString()

    /**
     * The [ButtonMeta] at the head of a button's script; null for a script without one (a button
     * from before, or one written by hand) — a plain one-way button. A toggle whose check isn't
     * a check file of ours, or whose states don't line up with its labels, is read as no toggle.
     */
    fun metaOf(file: String): ButtonMeta? {
        val line = file.lineSequence().take(8).firstOrNull { it.startsWith(META) } ?: return null
        val o = runCatching { json.parseToJsonElement(line.removePrefix(META)) as? JsonObject }.getOrNull() ?: return null
        val t = o["toggle"] as? JsonObject
        val toggle = t?.let {
            val states = (it["states"] as? JsonArray)?.mapNotNull { e -> (e as? JsonPrimitive)?.contentOrNull } ?: return@let null
            val labels = (it["labels"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { l -> k to l } }?.toMap()
                ?: return@let null
            val check = it.str("check").orEmpty()
            if (states.size != 2 || states.any { s -> labels[s].isNullOrBlank() }) return@let null
            if (!check.startsWith(CHECK_PREFIX) || '/' in check) return@let null
            ButtonMeta.Toggle(
                states = states,
                labels = labels,
                icons = (it["icons"] as? JsonObject)?.mapNotNull { (k, v) -> ButtonIcon.of((v as? JsonPrimitive)?.contentOrNull)?.let { ic -> k to ic } }
                    ?.toMap().orEmpty(),
                how = it.str("how").orEmpty(),
                check = check,
            )
        }
        return ButtonMeta(
            target = o.str("target")?.trim()?.ifEmpty { null },
            icon = ButtonIcon.of(o.str("icon")),
            summary = o.str("summary").orEmpty(),
            toggle = toggle,
        )
    }

    /** The script a button runs, read back from its file; null for a file Keryx didn't write. */
    fun commandOf(file: String): String? {
        val at = file.indexOf(EXEC)
        if (at < 0) return null
        val end = file.lastIndexOf('\'')
        if (end < at + EXEC.length) return null
        return file.substring(at + EXEC.length, end).replace("'\\''", "'").trim().ifEmpty { null }
    }

    /** `POST /api/cron/jobs` (dashboard, `CronJobCreate`): a script job that never fires itself. */
    fun createBody(label: String, scriptFile: String, check: Boolean = false): String = buildJsonObject {
        put("name", if (check) checkNameOf(label) else nameOf(label))
        put("schedule", SCHEDULE)
        put("prompt", "")
        put("script", scriptFile)
        put("no_agent", true)
        put("deliver", "local")
        // Missed-run policy off: a button is never "missed".
        put("catch_up", false)
    }.toString()

    /** `PUT /api/cron/jobs/{id}` rename (of the button, or of its [check] job). */
    fun renameBody(label: String, check: Boolean = false): String = buildJsonObject {
        put("updates", buildJsonObject { put("name", if (check) checkNameOf(label) else nameOf(label)) })
    }.toString()

    // --- Reading jobs and runs back ------------------------------------------------------------

    /** One button job as the dashboard lists it (`GET /api/cron/jobs`). */
    data class ButtonJob(
        val id: String,
        val label: String,
        val script: String,
        /** The owning profile; every per-job call names it. */
        val profile: String,
        /** That profile's HERMES_HOME, where `scripts/` is. */
        val home: String,
        val lastRunAt: String?,
        val lastStatus: String?,
        val lastError: String?,
        /** A run is in flight right now. */
        val live: Boolean,
        /** A toggle button's state check, not a button. */
        val isCheck: Boolean = false,
    ) {
        val scriptPath: String get() = if (script.startsWith("/")) script else home.trimEnd('/') + "/scripts/" + script
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * The button jobs in a `GET /api/cron/jobs` answer (a bare list; `{"jobs": […]}` too), state
     * checks among them ([ButtonJob.isCheck]).
     */
    fun jobs(body: String): List<ButtonJob>? {
        val el = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return null
        val arr = el as? JsonArray ?: (el as? JsonObject)?.get("jobs") as? JsonArray ?: return null
        return arr.mapNotNull { (it as? JsonObject)?.let(::job) }
    }

    /** One job object (the list's rows, `GET /api/cron/jobs/{id}`, the trigger's answer). */
    fun job(o: JsonObject): ButtonJob? {
        if (o.bool("no_agent") != true) return null
        val id = o.str("id")?.ifBlank { null } ?: return null
        val name = o.str("name").orEmpty()
        val script = o.str("script").orEmpty()
        if (!isButtonJob(name, script, true)) return null
        val check = isCheckJob(name, script)
        return ButtonJob(
            id = id,
            label = if (check) name.removePrefix(CHECK_NAME_PREFIX).trim() else labelOf(name),
            script = script,
            profile = o.str("profile") ?: o.str("profile_name") ?: "",
            home = o.str("hermes_home").orEmpty(),
            lastRunAt = o.str("last_run_at"),
            lastStatus = o.str("last_status"),
            lastError = o.str("last_error"),
            // The list carries the live run; a single job read only its fire claim, held from
            // the claim until the run is recorded.
            live = listOf("live_execution", "fire_claim").any { k -> o[k].let { it != null && it !is JsonNull } },
            isCheck = check,
        )
    }

    fun jobOf(body: String): ButtonJob? =
        runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()?.let(::job)

    /** How a run came out: [ok], and one short line to show (blank = just "Done"). */
    data class Outcome(val ok: Boolean, val line: String)

    /** The run that started after [before] (the job's `last_run_at` at the tap) has finished. */
    fun settled(before: String?, job: ButtonJob): Boolean =
        !job.live && job.lastRunAt != null && job.lastRunAt != before

    /**
     * The finished run, in a line. Failed: the last line the script printed — a button's script
     * ends on its own sentence ("office-pc is still awake"), which the gateway keeps after
     * `stdout:` in the error (`cron/scheduler_script.py` `_run_job_script`) — else the error's
     * first line. Worked: the last thing it printed (from the run's output document; `[SILENT]`
     * is nothing printed).
     */
    fun outcome(job: ButtonJob, outputPreview: String?): Outcome {
        val ok = job.lastStatus.equals("ok", ignoreCase = true)
        if (!ok) {
            val error = job.lastError.orEmpty()
            val said = error.substringAfter("\nstdout:\n", "").lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() }
            val err = said ?: error.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
            return Outcome(false, shortLine(err))
        }
        return Outcome(true, shortLine(printed(outputPreview.orEmpty())))
    }

    /**
     * What the script printed, out of an output document's preview: the dashboard writes a
     * header (`# Cron Job: … **Mode:** no_agent (script)`), a `---` rule, then stdout — and
     * the run list collapses all of it onto one line.
     */
    fun printed(preview: String): String {
        val cut = preview.indexOf(" --- ").takeIf { it >= 0 }?.let { it + 5 }
            ?: preview.indexOf("---").takeIf { it >= 0 }?.let { it + 3 }
            ?: return ""
        val out = preview.substring(cut).trim()
        return if (out == "[SILENT]") "" else out
    }

    private fun shortLine(s: String): String {
        val t = s.replace(Regex("""\s+"""), " ").trim()
        return if (t.length <= 90) t else t.safeTake(89).trimEnd() + "…"
    }

    private fun JsonObject.str(k: String): String? =
        (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

    private fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.booleanOrNull
}

/**
 * A shell script read just far enough to say one thing about it: would running it again by
 * mistake hurt (rm, shutdown, kill, drop, git push …)? Then the button asks before every run.
 * Quote-aware, and it reads through `ssh host '…'`, `bash -c '…'`, `sudo` and PowerShell's
 * `-Command`, because that is where homelab commands keep their real work. It guesses on the
 * side of asking: a "yes" too many beats a surprise.
 */
object ShellRead {
    fun destructive(command: String): Boolean = harmful(command, 0)

    private const val MAX_DEPTH = 3

    // --- Destructive ----------------------------------------------------------------------------

    private val DANGER = setOf(
        "rm", "rmdir", "shred", "unlink", "shutdown", "reboot", "poweroff", "halt", "kill", "pkill",
        "killall", "mkfs", "dd", "wipefs", "fdisk", "sfdisk", "parted", "format", "truncate", "del",
        "erase", "rd", "srm",
    )
    private val SUB_DANGER = mapOf(
        "git" to setOf("push", "clean"),
        "systemctl" to setOf("stop", "disable", "mask", "kill", "poweroff", "reboot", "halt"),
        "docker" to setOf("rm", "rmi", "kill", "stop", "prune"),
        "podman" to setOf("rm", "rmi", "kill", "stop", "prune"),
        "kubectl" to setOf("delete", "drain"),
        "zfs" to setOf("destroy", "rollback"),
        "zpool" to setOf("destroy"),
        "virsh" to setOf("destroy", "undefine", "shutdown", "reboot"),
        "qm" to setOf("destroy", "stop", "shutdown", "reboot"),
        "pct" to setOf("destroy", "stop", "shutdown", "reboot"),
    )
    private val SQL_DANGER = Regex("""\b(drop|truncate)\s+(table|database|schema|index)\b|\bdelete\s+from\b""", RegexOption.IGNORE_CASE)
    private val PS_DANGER = Regex(
        """\b(remove-item|stop-computer|restart-computer|stop-process|format-volume|clear-disk|""" +
            """remove-\w+|uninstall-\w+)\b|\bshutdown(\.exe)?\b|\brd\s+/s\b|\bdel\s""",
        RegexOption.IGNORE_CASE,
    )

    private fun harmful(command: String, depth: Int): Boolean {
        if (SQL_DANGER.containsMatchIn(command)) return true
        // A script keeps work inside `$(…)` and backticks, often within double quotes.
        if (depth < MAX_DEPTH && substitutions(command).any { harmful(it, depth + 1) }) return true
        for (seg in simple(command)) if (hurts(seg, depth)) return true
        return false
    }

    /**
     * One simple command, as its raw words. A wrapper flag this doesn't know (so it can't tell
     * which word is the program) counts as harmful: guessing wrong there is how `sudo -u root rm`
     * would slip through.
     */
    private fun hurts(seg: List<String>, depth: Int): Boolean {
        val w = words(seg) ?: return true
        val prog = w.firstOrNull()?.substringAfterLast('/')?.lowercase() ?: return false
        val args = w.drop(1)
        if (prog.startsWith("mkfs")) return true
        if (prog in DANGER) return true
        val subs = args.filter { !it.startsWith("-") }.map { it.lowercase() }
        SUB_DANGER[prog]?.let { danger -> if (subs.take(2).any { it in danger }) return true }
        if (prog == "git" && subs.firstOrNull() == "reset" && args.any { it == "--hard" }) return true
        if ((prog == "docker" || prog == "podman") && subs.firstOrNull() in setOf("system", "volume", "image", "container", "network") &&
            subs.getOrNull(1) in setOf("prune", "rm")
        ) return true
        // `… | xargs rm`: xargs runs the command after its own flags.
        if (prog == "xargs") {
            val rest = afterFlags(args, XARGS) ?: return true
            if (rest.isNotEmpty() && hurts(rest, depth)) return true
        }
        // `find … -delete`, `find … -exec rm {} \;`: find runs the command up to `;` or `+`.
        if (prog == "find") {
            if (args.any { it == "-delete" }) return true
            var i = 0
            while (i < args.size) {
                if (args[i] in FIND_EXEC) {
                    val end = (i + 1 until args.size).firstOrNull { args[it] == ";" || args[it] == "+" } ?: args.size
                    val run = args.subList(i + 1, end)
                    if (run.isNotEmpty() && hurts(run, depth)) return true
                    i = end
                }
                i++
            }
        }
        if (depth < MAX_DEPTH) {
            inner(prog, args)?.let { if (harmful(it, depth + 1)) return true }
            if ((prog.startsWith("powershell") || prog.startsWith("pwsh")) && PS_DANGER.containsMatchIn(args.joinToString(" "))) return true
        }
        if (args.any { it.startsWith("of=/dev/") }) return true
        return false
    }

    // --- Reading the shell ---------------------------------------------------------------------

    /**
     * The flags a wrapper takes before the command it runs: [value] flags take the next word
     * (or the rest of a short cluster: `-uroot`, `-n19`), [plain] ones take nothing; long names
     * likewise, written without the dashes. Anything else on a wrapper is a flag we can't place.
     */
    private class Flags(
        val value: String = "",
        val plain: String = "",
        val longValue: Set<String> = emptySet(),
        val longPlain: Set<String> = emptySet(),
        /** Short flags whose value may only be attached (`xargs -i{}`), never the next word. */
        val attached: String = "",
    )

    private val WRAPPERS: Map<String, Flags> = mapOf(
        "sudo" to Flags(
            value = "ugChpUDrtTR", plain = "AbEeHiKklnPSsVv",
            longValue = setOf("user", "group", "close-from", "host", "prompt", "other-user", "chdir", "chroot", "role", "type", "command-timeout"),
            longPlain = setOf("preserve-env", "login", "shell", "non-interactive", "stdin", "background", "set-home", "askpass",
                "reset-timestamp", "remove-timestamp", "preserve-groups", "list", "validate", "version", "help", "edit"),
        ),
        "doas" to Flags(value = "uC", plain = "nsL"),
        "env" to Flags(
            value = "uC", plain = "i0v",
            longValue = setOf("unset", "chdir"), longPlain = setOf("ignore-environment", "null", "debug"),
        ),
        "nice" to Flags(value = "n", longValue = setOf("adjustment")),
        "ionice" to Flags(value = "cn", plain = "t", longValue = setOf("class", "classdata"), longPlain = setOf("ignore")),
        "stdbuf" to Flags(value = "ioe", longValue = setOf("input", "output", "error")),
        "nohup" to Flags(),
        "time" to Flags(value = "fo", plain = "pva", longValue = setOf("format", "output"), longPlain = setOf("portability", "verbose", "append")),
        "exec" to Flags(value = "a", plain = "cl"),
        "builtin" to Flags(),
        "timeout" to Flags(
            value = "sk", plain = "v",
            longValue = setOf("signal", "kill-after"), longPlain = setOf("preserve-status", "foreground", "verbose"),
        ),
    )
    private val XARGS = Flags(
        value = "ILnPsdEa", plain = "0rtpx", attached = "ile",
        longValue = setOf("max-args", "max-procs", "max-chars", "delimiter", "arg-file", "max-lines", "replace", "eof"),
        longPlain = setOf("null", "no-run-if-empty", "verbose", "interactive", "exit", "open-tty"),
    )
    private val FIND_EXEC = setOf("-exec", "-execdir", "-ok", "-okdir")
    private val KEYWORDS = setOf("if", "then", "else", "elif", "do", "while", "until", "!", "{", "}")
    private val REDIRECT = Regex("""^(\d*>>?|&>>?)(.*)$""")

    /** What `$(…)` and backtick substitutions in [command] run, outermost first. */
    private fun substitutions(command: String): List<String> {
        val out = ArrayList<String>()
        var i = 0
        while (i < command.length) {
            if (command[i] == '$' && command.getOrNull(i + 1) == '(' && command.getOrNull(i + 2) != '(') {
                var depth = 1
                var j = i + 2
                while (j < command.length && depth > 0) {
                    if (command[j] == '(') depth++ else if (command[j] == ')') depth--
                    j++
                }
                out += command.substring(i + 2, if (depth == 0) j - 1 else j)
                i = j
                continue
            }
            if (command[i] == '`') {
                val end = command.indexOf('`', i + 1)
                if (end < 0) break
                out += command.substring(i + 1, end)
                i = end + 1
                continue
            }
            i++
        }
        return out
    }

    private val SSH_ARG_FLAGS = setOf("-i", "-o", "-p", "-l", "-F", "-J", "-b", "-c", "-D", "-E", "-e", "-L", "-m", "-O", "-Q", "-R", "-S", "-W", "-w", "-B")

    /** The command a wrapper runs: `ssh host CMD`, `bash -c CMD`, `sh -lc CMD`. */
    private fun inner(prog: String, args: List<String>): String? = when (prog) {
        "ssh" -> {
            var i = 0
            while (i < args.size && args[i].startsWith("-")) i += if (args[i] in SSH_ARG_FLAGS) 2 else 1
            args.drop(i + 1).joinToString(" ").takeIf { it.isNotBlank() }
        }
        "bash", "sh", "zsh", "dash" -> {
            val c = args.indexOfFirst { it.startsWith("-") && !it.startsWith("--") && 'c' in it }
            if (c >= 0) args.getOrNull(c + 1) else null
        }
        else -> null
    }

    /**
     * A simple command's words with wrappers (and their flags), assignments, keywords and
     * redirects taken off. Null when a wrapper carries a flag [WRAPPERS] doesn't know.
     */
    private fun words(seg: List<String>): List<String>? {
        val out = ArrayList<String>()
        var i = 0
        var lead = true
        while (i < seg.size) {
            val t = seg[i]
            val redirect = REDIRECT.matchEntire(t)
            if (redirect != null) {
                i += if (redirect.groupValues[2].isEmpty()) 2 else 1
                continue
            }
            if (lead) {
                when {
                    t in KEYWORDS -> { i++; continue }
                    ASSIGN.matches(t) -> { i++; continue }
                    t in WRAPPERS -> {
                        val rest = afterFlags(seg.subList(i + 1, seg.size), WRAPPERS.getValue(t), numeric = t == "nice") ?: return null
                        i = seg.size - rest.size
                        if (t == "timeout") i++ // the duration
                        continue
                    }
                }
                lead = false
            }
            out += t
            i++
        }
        return out
    }

    private val ASSIGN = Regex("""^[A-Za-z_][A-Za-z0-9_]*=.*""")
    private val NUMERIC_FLAG = Regex("""^--?\d+$""")

    /**
     * [args] with the leading [flags] (and the values they take) skipped: what's left starts at
     * the command they run. Null on a flag that isn't in [flags]. [numeric]: `nice -19`, the old
     * way to give the niceness.
     */
    private fun afterFlags(args: List<String>, flags: Flags, numeric: Boolean = false): List<String>? {
        var i = 0
        while (i < args.size) {
            val t = args[i]
            if (t == "--") return args.subList(i + 1, args.size)
            if (t == "-") { i++; continue } // `env -`: an empty environment
            if (!t.startsWith("-")) break
            if (numeric && NUMERIC_FLAG.matches(t)) { i++; continue }
            if (t.startsWith("--")) {
                val name = t.substring(2).substringBefore('=')
                i += when {
                    '=' in t && (name in flags.longValue || name in flags.longPlain) -> 1
                    name in flags.longValue -> 2
                    name in flags.longPlain -> 1
                    else -> return null
                }
                continue
            }
            var takesNext = false
            for (k in 1 until t.length) {
                val c = t[k]
                if (c in flags.value) {
                    takesNext = k == t.length - 1 // `-u root`; `-uroot` carries its value
                    break
                }
                if (c in flags.attached) break
                if (c !in flags.plain) return null
            }
            i += if (takesNext) 2 else 1
        }
        return args.subList(i.coerceAtMost(args.size), args.size)
    }

    /**
     * The command split into simple commands (on `;` `&&` `||` `|` `&` and newlines outside
     * quotes), each as its words with quotes removed. `2>&1` stays a word, not a split.
     */
    internal fun simple(command: String): List<List<String>> {
        val out = ArrayList<List<String>>()
        var cur = ArrayList<String>()
        val word = StringBuilder()
        var hasWord = false
        var q: Char? = null
        var i = 0
        fun endWord() {
            if (hasWord) cur.add(word.toString())
            word.setLength(0)
            hasWord = false
        }
        fun endCmd() {
            endWord()
            if (cur.isNotEmpty()) out.add(cur)
            cur = ArrayList()
        }
        val s = command
        while (i < s.length) {
            val c = s[i]
            when {
                q == '\'' -> if (c == '\'') q = null else word.append(c)
                q == '"' -> when {
                    c == '"' -> q = null
                    c == '\\' && i + 1 < s.length && s[i + 1] in "\"\\$`" -> { word.append(s[i + 1]); i++ }
                    else -> word.append(c)
                }
                c == '\'' || c == '"' -> { q = c; hasWord = true }
                c == '\\' && i + 1 < s.length -> {
                    if (s[i + 1] != '\n') { word.append(s[i + 1]); hasWord = true }
                    i++
                }
                c == ' ' || c == '\t' -> endWord()
                c == ';' || c == '\n' || c == '(' || c == ')' -> endCmd()
                c == '|' -> { endCmd(); if (i + 1 < s.length && s[i + 1] == '|') i++ }
                c == '&' -> {
                    val prev = if (i > 0) s[i - 1] else ' '
                    val next = if (i + 1 < s.length) s[i + 1] else ' '
                    if (prev == '>' || prev == '<' || next == '>') { word.append(c); hasWord = true }
                    else { endCmd(); if (next == '&') i++ }
                }
                c == '#' && !hasWord -> {
                    // A comment runs to the end of the line.
                    while (i + 1 < s.length && s[i + 1] != '\n') i++
                }
                else -> { word.append(c); hasWord = true }
            }
            i++
        }
        endCmd()
        return out
    }
}
