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
 * Action buttons (3.2): one tap runs a fixed command on the gateway, without the agent.
 *
 * You ask the agent once ("please put blackpearl to sleep"), it does it, and a long-press on
 * that turn offers "Make this a button". The command comes from what the agent actually ran
 * in that turn — the `terminal` calls Keryx already holds, with their arguments and results —
 * never from the agent's words, and never invented. Only work that IS a fixed command
 * qualifies: a turn that searched, browsed or ran nothing gets a plain "not possible".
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
    /** The job's name on the gateway: "Button: Put blackpearl to sleep". */
    const val NAME_PREFIX = "Button: "
    /** The script's file name in the profile's `scripts/` folder. */
    const val SCRIPT_PREFIX = "keryx-button-"
    /**
     * A schedule that never comes round: every 100 years. Hermes has no "manual only" kind, and
     * a paused job will not do — Run now on a paused job RESUMES it (`claim_job_for_fire(force)`
     * → `_activate_job_record`), after which it would fire on its own. An enabled job far in the
     * future runs off-tick (`manual=True`) and its next slot is never touched.
     */
    const val SCHEDULE = "every 36500d"
    /** The most commands one button runs, in order. */
    const val MAX_STEPS = 3
    /** The most commands the sheet offers to pick from; more and the turn was not one job. */
    const val MAX_CHOICES = 6
    const val MAX_LABEL = 40

    // --- What a turn offers -------------------------------------------------------------------

    /** One command the agent ran, as the sheet offers it. */
    data class Step(
        val command: String,
        /** The terminal call's own `workdir`, when it named one. */
        val workdir: String = "",
        /** Changes something (vs. only looks: a ping, a status, a listing). */
        val action: Boolean,
        val destructive: Boolean,
    )

    enum class Why {
        /** No command ran in the turn (an answer from the agent's own head). */
        NO_COMMAND,
        /** The turn searched, browsed or handed work off: the agent's thinking IS the work. */
        THINKING,
        /** Too many different commands to call one of them the job. */
        TOO_MANY,
    }

    sealed interface Proposal {
        /** [steps] in the order they ran; [picked] the indices the sheet starts ticked. */
        data class Offer(val label: String, val steps: List<Step>, val picked: Set<Int>) : Proposal
        data class NotPossible(val why: Why) : Proposal
    }

    /** The request and every tool call the agent made answering it. */
    data class Turn(val request: String, val calls: List<ToolCall>)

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
        return Turn(messages[start].content, calls)
    }

    /** Tools that only look something up: they neither make nor change the work. */
    private val READING_TOOLS = setOf(
        "skill_view", "skills_list", "read_file", "search_files", "memory", "session_search",
        "todo", "todo_list", "clarify", "cronjob_manage", "cronjob", "process",
    )

    /**
     * What a turn could become. Every successful `terminal` call is a candidate (a failed
     * attempt the agent then fixed is not the job); the ones that change something are ticked,
     * the looking-around (the ping before, the check after) is offered unticked. A turn with
     * only looking-around offers that, since a status button is a real button too.
     */
    fun propose(turn: Turn): Proposal {
        val steps = ArrayList<Step>()
        for (call in turn.calls) {
            val step = stepOf(call) ?: continue
            if (steps.none { it.command == step.command && it.workdir == step.workdir }) steps += step
        }
        if (steps.isEmpty()) {
            val thinking = turn.calls.any { it.name !in READING_TOOLS && it.name != "terminal" }
            return Proposal.NotPossible(if (thinking) Why.THINKING else Why.NO_COMMAND)
        }
        val actions = steps.count { it.action }
        if (actions > MAX_CHOICES) return Proposal.NotPossible(Why.TOO_MANY)
        val shown = when {
            steps.size <= MAX_CHOICES -> steps
            actions > 0 -> steps.filter { it.action }
            else -> steps.takeLast(MAX_CHOICES)
        }
        val actionIdx = shown.indices.filter { shown[it].action }
        val picked = when {
            actionIdx.isEmpty() -> setOf(shown.lastIndex)
            actionIdx.size <= MAX_STEPS -> actionIdx.toSet()
            else -> setOf(actionIdx.last())
        }
        val first = shown[picked.minOrNull() ?: 0].command
        return Proposal.Offer(suggestLabel(turn.request, first), shown, picked)
    }

    /** A successful, foreground `terminal` call as a [Step]; null for anything else. */
    fun stepOf(call: ToolCall): Step? {
        if (call.name != "terminal" || call.failed || call.running) return null
        val args = runCatching { json.parseToJsonElement(call.argsJson) as? JsonObject }.getOrNull() ?: return null
        val command = (args["command"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (command.isEmpty()) return null
        // A background process is a thing left running, not a thing done.
        if ((args["background"] as? JsonPrimitive)?.booleanOrNull == true) return null
        if (call.result.isNotBlank() && ToolOutput.parse(call.result).bad) return null
        val workdir = (args["workdir"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        return Step(command, workdir, action = !ShellRead.looksOnly(command), destructive = ShellRead.destructive(command))
    }

    /** Whether any of these commands needs a second "yes" on every tap. */
    fun destructive(commands: String): Boolean = ShellRead.destructive(commands)

    // --- The label -----------------------------------------------------------------------------

    private val LEAD = Regex(
        """^(?:(?:hey|hi|hello|ok|okay|so|and|now|then|alright|sy|please|pls|plz|kindly|just|go ahead and|""" +
            """can you|could you|would you|will you|can u|could u|i want you to|i'd like you to|i need you to)\b[\s,:!-]*)+""",
        RegexOption.IGNORE_CASE,
    )
    private val TAIL = Regex(
        """(?:[\s,]+(?:please|pls|now|right now|quickly|asap|for me|thanks|thank you|again|real quick))+$""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * The button's words, from how you asked: "Well done! Please put blackpearl to sleep now"
     * → "Put blackpearl to sleep". English pleasantries only; anything else keeps your words
     * and you edit them. Falls back to the command's own name.
     */
    fun suggestLabel(request: String, command: String): String {
        val sentence = request.split(Regex("""[.!?\n]+""")).map { it.trim() }
            .lastOrNull { it.split(Regex("""\s+""")).size >= 2 }
            ?: request.trim()
        var s = sentence.replace(LEAD, "").replace(TAIL, "").trim().trim(',', ':', '-', ' ')
        if (s.isEmpty()) s = commandName(command)
        s = s.replaceFirstChar { it.uppercaseChar() }
        return clip(s)
    }

    /** The first program a command runs, by its file name: `~/.local/bin/bp-sleep` → bp-sleep. */
    fun commandName(command: String): String =
        ShellRead.programs(command).firstOrNull()?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "button"

    fun clip(label: String): String {
        val one = label.replace(Regex("""\s+"""), " ").trim()
        if (one.length <= MAX_LABEL) return one
        val cut = one.take(MAX_LABEL)
        val space = cut.lastIndexOf(' ')
        return (if (space >= MAX_LABEL / 2) cut.take(space) else cut).trimEnd()
    }

    // --- On the gateway ------------------------------------------------------------------------

    fun nameOf(label: String): String = NAME_PREFIX + clip(label)

    fun labelOf(name: String): String = name.removePrefix(NAME_PREFIX).trim().ifEmpty { name }

    /** A stock job Keryx made into a button: a script job, under the button's name or script. */
    fun isButtonJob(name: String, script: String, noAgent: Boolean): Boolean =
        noAgent && (script.substringAfterLast('/').startsWith(SCRIPT_PREFIX) || name.startsWith(NAME_PREFIX))

    /** `keryx-button-put-blackpearl-to-sleep-k3x9.sh` — [salt] keeps two same-named buttons apart. */
    fun scriptName(label: String, salt: String): String {
        val slug = label.lowercase().map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }
            .joinToString("").replace(Regex("-+"), "-").trim('-').take(32).trim('-')
            .ifEmpty { "button" }
        val tail = salt.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.take(8)
        return SCRIPT_PREFIX + slug + (if (tail.isNotEmpty()) "-$tail" else "") + ".sh"
    }

    private const val EXEC = "exec bash -lc '"

    /**
     * The script the job runs. A login shell, like the agent's own terminal, so PATH and the
     * tools it found are the same ones; a sequence stops at the first command that fails.
     * The commands sit in one single-quoted string, read back verbatim by [commandOf].
     */
    fun scriptBody(label: String, steps: List<Step>): String {
        val lines = steps.map { s ->
            if (s.workdir.isBlank()) s.command else "(cd ${quote(s.workdir)} && ${s.command})"
        }
        val body = if (lines.size == 1) lines.single() else "set -e\n" + lines.joinToString("\n")
        return "#!/usr/bin/env bash\n" +
            "# Keryx button: ${label.replace(Regex("""\s+"""), " ").trim()}\n" +
            "# Runs on its own when tapped, without the agent.\n" +
            EXEC + body.replace("'", "'\\''") + "'\n"
    }

    /** The commands a button runs, read back from its script; null for a script Keryx didn't write. */
    fun commandOf(script: String): String? {
        val at = script.indexOf(EXEC)
        if (at < 0) return null
        val end = script.lastIndexOf('\'')
        if (end < at + EXEC.length) return null
        val text = script.substring(at + EXEC.length, end).replace("'\\''", "'")
        return text.removePrefix("set -e\n").trim().ifEmpty { null }
    }

    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /** `POST /api/cron/jobs` (dashboard, `CronJobCreate`): a script job that never fires itself. */
    fun createBody(label: String, scriptFile: String): String = buildJsonObject {
        put("name", nameOf(label))
        put("schedule", SCHEDULE)
        put("prompt", "")
        put("script", scriptFile)
        put("no_agent", true)
        put("deliver", "local")
        // Missed-run policy off: a button is never "missed".
        put("catch_up", false)
    }.toString()

    /** `PUT /api/cron/jobs/{id}` rename. */
    fun renameBody(label: String): String = buildJsonObject {
        put("updates", buildJsonObject { put("name", nameOf(label)) })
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
    ) {
        val scriptPath: String get() = if (script.startsWith("/")) script else home.trimEnd('/') + "/scripts/" + script
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** The button jobs in a `GET /api/cron/jobs` answer (a bare list; `{"jobs": […]}` too). */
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
        return ButtonJob(
            id = id,
            label = labelOf(name),
            script = script,
            profile = o.str("profile") ?: o.str("profile_name") ?: "",
            home = o.str("hermes_home").orEmpty(),
            lastRunAt = o.str("last_run_at"),
            lastStatus = o.str("last_status"),
            lastError = o.str("last_error"),
            // The list carries the live run; a single job read only its fire claim, held from
            // the claim until the run is recorded.
            live = listOf("live_execution", "fire_claim").any { k -> o[k].let { it != null && it !is JsonNull } },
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
     * The finished run, in a line: the error's first line when it failed, else the last thing
     * the script printed (from the run's output document; `[SILENT]` is nothing printed).
     */
    fun outcome(job: ButtonJob, outputPreview: String?): Outcome {
        val ok = job.lastStatus.equals("ok", ignoreCase = true)
        if (!ok) {
            val err = job.lastError.orEmpty().lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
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
        return if (t.length <= 90) t else t.take(89).trimEnd() + "…"
    }

    private fun JsonObject.str(k: String): String? =
        (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

    private fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.booleanOrNull
}

/**
 * A shell command read just far enough to say two things about it: does it only LOOK (a ping,
 * a status, a listing — the agent checking before and after), and would running it again by
 * mistake hurt (rm, shutdown, kill, drop, git push …)? Quote-aware, and it reads through
 * `ssh host '…'`, `bash -c '…'`, `sudo` and PowerShell's `-Command`, because that is where
 * homelab commands keep their real work. It guesses; the sheet shows the command and you
 * choose, so a wrong guess costs a tick, never a run.
 */
object ShellRead {
    private enum class Kind { NEUTRAL, LOOK, ACT }

    /** Only looks: every program in it is a reader (or a no-op like echo/sleep). */
    fun looksOnly(command: String): Boolean = kind(command, 0) != Kind.ACT

    fun destructive(command: String): Boolean = harmful(command, 0)

    /** The programs a command runs, in order (wrappers like sudo skipped). */
    fun programs(command: String): List<String> = simple(command).mapNotNull { words(it).firstOrNull() }

    private const val MAX_DEPTH = 3

    private val NEUTRAL = setOf(
        "echo", "printf", "sleep", "cd", "pushd", "popd", "export", "set", "unset", "source", ".",
        "true", "false", ":", "local", "wait", "exit", "return", "shopt", "alias", "read",
        "fi", "done", "esac", "for", "case", "in",
    )
    private val LOOK = setOf(
        "ping", "ping6", "traceroute", "tracepath", "mtr", "dig", "nslookup", "host", "nc", "ls",
        "ll", "la", "cat", "bat", "head", "tail", "less", "more", "grep", "egrep", "fgrep", "rg",
        "ag", "wc", "sort", "uniq", "cut", "tr", "awk", "jq", "yq", "stat", "file", "which",
        "whereis", "type", "readlink", "realpath", "basename", "dirname", "tree", "ps", "pgrep",
        "pidof", "ss", "netstat", "lsof", "free", "df", "du", "uptime", "w", "who", "whoami", "id",
        "hostname", "uname", "date", "cal", "sensors", "lscpu", "lsblk", "lsusb", "lspci", "blkid",
        "findmnt", "vmstat", "iostat", "top", "htop", "btop", "nproc", "env", "printenv", "test",
        "[", "[[", "md5sum", "sha1sum", "sha256sum", "xxd", "hexdump", "column", "diff", "cmp",
        "getent", "groups", "last", "dmesg", "journalctl", "nvtop", "upower", "acpi", "smartctl",
        "systemd-analyze", "command", "fd", "find", "sed", "curl", "nvidia-smi", "tailscale",
        "systemctl", "docker", "podman", "git", "ip", "zpool", "zfs", "loginctl", "mount", "crontab",
        "powershell", "powershell.exe", "pwsh", "pwsh.exe",
    )
    private val WRAPPERS = setOf("sudo", "doas", "env", "nohup", "time", "nice", "ionice", "exec", "builtin", "stdbuf")
    private val KEYWORDS = setOf("if", "then", "else", "elif", "do", "while", "until", "!", "{", "}")

    private val SUB_LOOK = mapOf(
        "tailscale" to setOf("status", "ip", "ping", "whois", "netcheck", "version", "dns", "exit-node"),
        "systemctl" to setOf(
            "status", "is-active", "is-enabled", "is-failed", "list-units", "list-timers", "show",
            "cat", "list-unit-files", "list-dependencies",
        ),
        "docker" to setOf("ps", "logs", "inspect", "images", "stats", "top", "version", "info", "port", "events"),
        "podman" to setOf("ps", "logs", "inspect", "images", "stats", "top", "version", "info", "port"),
        "git" to setOf("status", "log", "diff", "show", "branch", "remote", "rev-parse", "describe", "fetch", "blame", "ls-files"),
        "zpool" to setOf("status", "list", "iostat", "get"),
        "zfs" to setOf("list", "get"),
        "loginctl" to setOf("list-sessions", "list-users", "show-session", "show-user", "session-status"),
    )

    private fun kind(command: String, depth: Int): Kind {
        var seen = Kind.NEUTRAL
        for (seg in simple(command)) {
            val k = kindOfSimple(seg, depth)
            if (k == Kind.ACT) return Kind.ACT
            if (k == Kind.LOOK) seen = Kind.LOOK
        }
        return seen
    }

    private fun kindOfSimple(seg: List<String>, depth: Int): Kind {
        if (writesFile(seg)) return Kind.ACT
        val w = words(seg)
        val prog = w.firstOrNull()?.substringAfterLast('/')?.lowercase() ?: return Kind.NEUTRAL
        val args = w.drop(1)
        val sub = args.firstOrNull { !it.startsWith("-") }?.lowercase()
        if (prog in NEUTRAL) return Kind.NEUTRAL
        if (depth < MAX_DEPTH) {
            inner(prog, args)?.let { return kind(it, depth + 1) }
            if (prog.startsWith("powershell") || prog.startsWith("pwsh")) return psKind(args.joinToString(" "))
        }
        if (prog !in LOOK) return Kind.ACT
        SUB_LOOK[prog]?.let { return if (sub == null || sub in it) Kind.LOOK else Kind.ACT }
        val lower = args.map { it.lowercase() }
        return when (prog) {
            "curl" -> if (curlWrites(args)) Kind.ACT else Kind.LOOK
            "sed" -> if (args.any { it == "-i" || (it.startsWith("-i") && !it.startsWith("--")) || it.startsWith("--in-place") }) Kind.ACT else Kind.LOOK
            "find" -> if (lower.any { it == "-delete" || it == "-exec" || it == "-execdir" || it == "-ok" }) Kind.ACT else Kind.LOOK
            "fd" -> if (args.any { it == "-x" || it == "-X" || it == "--exec" || it == "--exec-batch" }) Kind.ACT else Kind.LOOK
            "nvidia-smi" -> if (lower.any { a -> NVSMI_SET.any { a.startsWith(it) } }) Kind.ACT else Kind.LOOK
            "ip" -> if (lower.any { it in setOf("add", "del", "delete", "set", "flush", "change", "replace") }) Kind.ACT else Kind.LOOK
            "mount" -> if (args.isEmpty()) Kind.LOOK else Kind.ACT
            "crontab" -> if (lower == listOf("-l")) Kind.LOOK else Kind.ACT
            "command" -> if (lower.firstOrNull() == "-v") Kind.LOOK else Kind.ACT
            else -> Kind.LOOK
        }
    }

    private val NVSMI_SET = listOf("-pl", "-lgc", "-rgc", "-lmc", "-rmc", "--gpu-reset", "-pm", "-ac", "-rac", "--lock", "--power-limit", "--persistence-mode", "--reset")

    /** curl that sends something: a body, a form, an upload, or a method other than GET/HEAD. */
    private fun curlWrites(args: List<String>): Boolean {
        for ((i, a) in args.withIndex()) {
            if (a == "-d" || a == "-F" || a == "-T" || a == "--form" || a == "--upload-file" || a.startsWith("--data") || a.startsWith("--json")) return true
            val method = when {
                a == "-X" || a == "--request" -> args.getOrNull(i + 1)
                a.startsWith("-X") -> a.removePrefix("-X")
                a.startsWith("--request=") -> a.removePrefix("--request=")
                else -> null
            }
            if (method != null && method.uppercase() !in setOf("GET", "HEAD")) return true
        }
        return false
    }

    /** A redirect into a real file (not /dev/null or another stream) writes something. */
    private fun writesFile(seg: List<String>): Boolean {
        for ((i, t) in seg.withIndex()) {
            val m = REDIRECT.matchEntire(t) ?: continue
            val target = m.groupValues[2].ifEmpty { seg.getOrNull(i + 1).orEmpty() }
            if (target.isNotEmpty() && target != "/dev/null" && !target.startsWith("&")) return true
        }
        return false
    }

    private val REDIRECT = Regex("""^(\d*>>?|&>>?)(.*)$""")

    private val PS_DANGER = Regex(
        """\b(remove-item|stop-computer|restart-computer|stop-process|format-volume|clear-disk|""" +
            """remove-\w+|uninstall-\w+)\b|\bshutdown(\.exe)?\b|\brd\s+/s\b|\bdel\s""",
        RegexOption.IGNORE_CASE,
    )
    private val PS_ACT = Regex(
        """\b(stop|restart|set|remove|new|start|suspend|add|clear|disable|enable|install|uninstall|update|""" +
            """move|copy|rename|mount|dismount|lock|unlock|send|register|unregister|import|export)-\w+|\binvoke-command\b|""" +
            """\brundll32\b|\bshutdown(\.exe)?\b|setsuspendstate|-method\s+(post|put|delete|patch)""",
        RegexOption.IGNORE_CASE,
    )
    private val PS_LOOK = Regex(
        """\b(get|test|select|measure|where|sort|group|out|write|convertto|convertfrom|format)-\w+|""" +
            """\b(invoke-webrequest|invoke-restmethod|iwr|irm)\b""",
        RegexOption.IGNORE_CASE,
    )

    private fun psKind(text: String): Kind = when {
        PS_ACT.containsMatchIn(text) -> Kind.ACT
        PS_LOOK.containsMatchIn(text) -> Kind.LOOK
        else -> Kind.ACT
    }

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

    private fun harmful(command: String, depth: Int): Boolean {
        if (SQL_DANGER.containsMatchIn(command)) return true
        for (seg in simple(command)) {
            val w = words(seg)
            val prog = w.firstOrNull()?.substringAfterLast('/')?.lowercase() ?: continue
            val args = w.drop(1)
            if (prog.startsWith("mkfs")) return true
            if (prog in DANGER) return true
            val subs = args.filter { !it.startsWith("-") }.map { it.lowercase() }
            SUB_DANGER[prog]?.let { danger -> if (subs.take(2).any { it in danger }) return true }
            if (prog == "git" && subs.firstOrNull() == "reset" && args.any { it == "--hard" }) return true
            if ((prog == "docker" || prog == "podman") && subs.firstOrNull() in setOf("system", "volume", "image", "container", "network") &&
                subs.getOrNull(1) in setOf("prune", "rm")
            ) return true
            if (depth < MAX_DEPTH) {
                inner(prog, args)?.let { if (harmful(it, depth + 1)) return true }
                if ((prog.startsWith("powershell") || prog.startsWith("pwsh")) && PS_DANGER.containsMatchIn(args.joinToString(" "))) return true
            }
            if (args.any { it.startsWith("of=/dev/") }) return true
        }
        return false
    }

    // --- Reading the shell ---------------------------------------------------------------------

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

    /** A simple command's words with wrappers, assignments, keywords and redirects taken off. */
    private fun words(seg: List<String>): List<String> {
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
                        i++
                        while (i < seg.size && seg[i].startsWith("-")) i++
                        continue
                    }
                    t == "timeout" -> {
                        i++
                        while (i < seg.size && seg[i].startsWith("-")) i++
                        i++ // the duration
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
