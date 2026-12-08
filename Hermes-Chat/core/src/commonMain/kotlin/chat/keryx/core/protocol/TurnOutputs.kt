package chat.keryx.core.protocol

import chat.keryx.core.model.MediaKind
import chat.keryx.core.model.MediaTags
import chat.keryx.core.model.Message
import chat.keryx.core.model.OutputKind
import chat.keryx.core.model.SenderType
import chat.keryx.core.model.ToolCall
import chat.keryx.core.model.TurnOutput
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The files a turn's tools wrote, found in what the tools did — so a render, a print file or a
 * song shows up in the chat without the agent remembering to hand it over (3.2). The same idea
 * as [ToolShots], for everything a turn makes rather than what it looked at.
 *
 * What counts as written, strongest first:
 *  - a write tool's own declaration: `write_file` / `patch` answer with `files_modified` and
 *    `resolved_path` (`tools/file_operations_common.WriteResult`), and a refused write answers
 *    `{"error": …}` instead, which counts for nothing. Any tool that reports `files_modified`
 *    is believed the same way;
 *  - a media producer's path field: `image_generate` (`host_image`, `image`), `video_generate`
 *    (`video`), `text_to_speech` (`file_path`) — the fields Hermes' own gateway delivers from
 *    (`gateway/run_media_append.py`);
 *  - a shell's own words: a line of `terminal` / `execute_code` output that says it wrote the
 *    file ("wrote /…/cat.stl", "saved to out.png"), and, for a command that exited 0, its
 *    `-o <path>`, `> <path>` or ffmpeg's last argument. A path that is merely mentioned (an
 *    `ls` listing, a `cat`, an argument read from) is not a file the turn made.
 *
 * Only kinds the phone can show ([kindOf]); a turn writing `build.py` shows nothing. A relative
 * name resolves against the directory the command ran in (`workdir`, a leading `cd …`), else
 * the directory of an absolute path the same output wrote; with neither it is dropped. The
 * phone still confirms every file over the dashboard before it draws anything, so a wrong
 * guess costs one quiet miss, never a dead card.
 *
 * Pure Kotlin (KMP rule).
 */
object TurnOutputs {

    /** A turn rarely makes more than a handful; a frame dump is not a gallery. */
    const val MAX_PER_TURN = 24

    /** The id of a turn's outputs row: `<the turn's first agent row>#outputs`. */
    const val ID_SUFFIX = "#outputs"

    private val json = Json { ignoreUnknownKeys = true }

    private val KINDS: Map<String, OutputKind> = buildMap {
        listOf("png", "jpg", "jpeg", "webp", "gif").forEach { put(it, OutputKind.IMAGE) }
        put("svg", OutputKind.VECTOR)
        listOf("mp4", "webm", "mov", "m4v").forEach { put(it, OutputKind.VIDEO) }
        listOf("mp3", "wav", "ogg", "opus", "flac", "m4a").forEach { put(it, OutputKind.AUDIO) }
        listOf("stl", "obj", "3mf").forEach { put(it, OutputKind.MODEL) }
        put("pdf", OutputKind.PDF)
        listOf("html", "htm").forEach { put(it, OutputKind.PAGE) }
    }
    private val EXT = KINDS.keys.sortedByDescending { it.length }.joinToString("|")

    /** What [path] is, or null when it's nothing the phone shows. */
    fun kindOf(path: String): OutputKind? =
        KINDS[path.substringAfterLast('/').substringAfterLast('.', "").lowercase()]

    private val WRITE_TOOLS = setOf("write_file", "patch", "edit_file")
    private val PRODUCER_FIELDS = mapOf(
        "image_generate" to listOf("host_image", "image"),
        "video_generate" to listOf("video"),
        "text_to_speech" to listOf("file_path"),
    )
    private val SHELL = setOf("terminal")
    private val CODE = setOf("execute_code")

    // A path with no spaces: absolute, home, ./, ../ or a bare relative name, ending in a kind
    // we show. Not the middle of a longer token (a URL's path, `x.png.bak`, `a/b.png/c`).
    private val pathRe =
        """((?:~/|/|\./|\.\./)?(?:[\w@+\-.]+/)*[\w@+\-.]*[\w@+\-]\.(?i:""" + EXT + """))(?![\w/]|\.\w)"""
    private val HAS_EXT = Regex("""\.(?i:""" + EXT + """)(?![\w])""")
    private const val BEFORE = """(?<![\w/.~\-:])"""

    /** "wrote X", "saved to X", "Output written to: X", "exported as X" — the verb right before the path. */
    private val SAID = Regex(
        """(?i)\b(?:wrote|written|saved|saving|writing|exported|exporting|rendered|created|generated|output)""" +
            """(?:\s+(?:to|as|at|into|file))?\s*(?::|=|->|→)?\s*[`'"(]?""" + BEFORE + pathRe,
    )
    private val FLAG_OUT = Regex(
        """(?:^|\s)(?:-o|--output|--out|--outfile|--output-file)(?:\s+|=)[`'"]?""" + BEFORE + pathRe,
    )
    private val REDIRECT = Regex("""(?<![<>&\d])>{1,2}\s*[`'"]?""" + BEFORE + pathRe)
    private val ANY_PATH = Regex(BEFORE + pathRe)
    private val CD = Regex("""(?:^|&&|;|\(|"|\n)\s*cd\s+([`'"]?)((?:~|/)[^\s`'";&|)]*)\1\s*(?:&&|;|\n)""")
    private val CHDIR = Regex("""os\.chdir\(\s*(?:os\.path\.expanduser\()?\s*['"]((?:~|/)[^'"]+)['"]""")
    private val CODE_WRITE = Regex(
        """\b(?:write_file|patch)\(\s*(?:path\s*=\s*)?(['"])""" + BEFORE + pathRe + """\1""",
    )

    /** Every showable file [call] says it wrote, as given (relative names already resolved). */
    fun pathsOf(call: ToolCall): List<String> {
        if (call.failed || call.running) return emptyList()
        // Cheap first: a call that names no file of a kind we show wrote none worth showing.
        if (!HAS_EXT.containsMatchIn(call.result) && !HAS_EXT.containsMatchIn(call.argsJson)) return emptyList()
        if (call.name !in WRITE_TOOLS && call.name !in PRODUCER_FIELDS && call.name !in SHELL && call.name !in CODE &&
            !call.result.contains("files_modified")
        ) return emptyList()
        val args = ToolText.parseArgs(call.argsJson)
        val result = resultObject(call.result)
        val found = ArrayList<String>()
        when {
            call.name in WRITE_TOOLS -> {
                if (result != null && hasError(result)) return emptyList()
                val declared = declaredFiles(result)
                if (declared.isNotEmpty()) found += declared
                else args.str("path")?.let(found::add)
            }
            call.name in PRODUCER_FIELDS -> {
                if (result != null && (result["success"] as? JsonPrimitive)?.contentOrNull != "false") {
                    PRODUCER_FIELDS.getValue(call.name).firstNotNullOfOrNull { result.str(it) }?.let(found::add)
                }
            }
            call.name in SHELL || call.name in CODE -> {
                val out = ToolOutput.parse(call.result)
                val source = if (call.name in SHELL) args.str("command").orEmpty() else args.str("code").orEmpty()
                // What a reader printed (a `cat`, a `sqlite3` dump of an old transcript, a remote
                // `ssh`) can say "wrote /x.png" about a file this turn never touched.
                val said = if (call.name in CODE || producesFiles(source)) {
                    SAID.findAll(out.body).map { it.groupValues[1] }.toList()
                } else emptyList()
                val fromSource = ArrayList<String>()
                if (call.name in SHELL && !out.bad) fromSource += commandOutputs(source)
                if (call.name in CODE) fromSource += CODE_WRITE.findAll(source).map { it.groupValues[2] }
                val base = args.str("workdir")?.takeIf(::isAbsolute)
                    ?: CD.find(source)?.groupValues?.get(2)
                    ?: CHDIR.find(source)?.groupValues?.get(1)
                    ?: (said + fromSource).firstOrNull(::isAbsolute)?.substringBeforeLast('/')
                (said + fromSource).forEach { p -> resolve(p, base)?.let(found::add) }
            }
            else -> found += declaredFiles(result)
        }
        return found.filter { kindOf(it) != null && isAbsolute(it) }.distinct()
    }

    /** `-o X`, `> X`, and an ffmpeg's last path: a shell command's own outputs. A fetch
     *  (`curl -o page.html`) or a search (`grep -o`) is not something the turn made. */
    private fun commandOutputs(command: String): List<String> {
        if (command.isBlank()) return emptyList()
        val out = ArrayList<String>()
        for (seg in segments(command)) {
            val word = commandWord(seg)
            // `echo '<svg…>' > icon.svg` writes what it was given; other readers only copy or fetch.
            if (word in WRITES_GIVEN) out += REDIRECT.findAll(seg).map { it.groupValues[1] }
            if (word in READERS || word in NEUTRAL) continue
            out += FLAG_OUT.findAll(seg).map { it.groupValues[1] }
            out += REDIRECT.findAll(seg).map { it.groupValues[1] }
            if (word == "ffmpeg") ANY_PATH.findAll(seg).lastOrNull()?.let { out += it.groupValues[1] }
        }
        // `cat > page.html <<EOF` writes a page; `cat x.html` only reads one.
        HEREDOC.findAll(command).forEach { out += it.groupValues[1] }
        return out
    }

    /** True when some part of [command] runs a program that could make files, not just read them. */
    private fun producesFiles(command: String): Boolean =
        segments(command).any { seg -> commandWord(seg).let { it.isNotEmpty() && it !in READERS && it !in NEUTRAL } }

    /** [command] cut at `&&`, `||`, `;`, `|` and newlines that sit outside quotes: a `|` inside
     *  an SQL string or a `;` inside a user-agent is not a second command. */
    private fun segments(command: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        var i = 0
        while (i < command.length) {
            val c = command[i]
            when {
                quote != null -> {
                    if (c == '\\' && quote == '"' && i + 1 < command.length) {
                        cur.append(c).append(command[i + 1])
                        i += 2
                        continue
                    }
                    if (c == quote) quote = null
                    cur.append(c)
                }
                c == '\'' || c == '"' -> { quote = c; cur.append(c) }
                c == ';' || c == '\n' || c == '|' || (c == '&' && command.getOrNull(i + 1) == '&') -> {
                    if (cur.isNotBlank()) out += cur.toString()
                    cur.clear()
                    if ((c == '&' || c == '|') && command.getOrNull(i + 1) == c) i++
                }
                else -> cur.append(c)
            }
            i++
        }
        if (cur.isNotBlank()) out += cur.toString()
        return out
    }

    private val PREFIX = Regex("""^(?:\(|\s|[A-Za-z_]\w*=\S*|sudo\b|time\b|nice\b|nohup\b|exec\b|timeout\s+\S+|env\b|do\b|then\b|else\b|!)+""")

    /** The program a segment runs: `PYTHONPATH=x time python3 a.py` → `python3`. */
    private fun commandWord(seg: String): String {
        val rest = seg.trim().replace(PREFIX, "")
        return rest.substringBefore(' ').substringAfterLast('/').trim('(', ')', '`', '"', '\'')
    }

    private val READERS = setOf(
        "cat", "grep", "egrep", "fgrep", "rg", "head", "tail", "less", "more", "sqlite3", "jq", "sed", "awk",
        "ls", "find", "git", "curl", "wget", "ssh", "scp", "rsync", "echo", "printf", "sort", "uniq", "wc",
        "diff", "tree", "stat", "file", "du", "df", "xxd", "md5sum", "sha256sum", "cut", "tr", "column",
    )
    private val WRITES_GIVEN = setOf("echo", "printf")
    // Shell plumbing and file shuffling: neither makes nor reads content.
    private val NEUTRAL = setOf(
        "cd", "export", "set", "source", ".", "mkdir", "true", "false", "sleep", "date", "pwd", "test", "[", "[[",
        "for", "while", "until", "if", "elif", "fi", "done", "case", "esac", "local", "read", "wait", "exit", "return",
        "cp", "mv", "rm", "ln", "chmod", "touch", "kill", "pkill",
    )
    private val HEREDOC by lazy { Regex("""\bcat\s*>{1,2}\s*[`'"]?""" + BEFORE + pathRe + """[`'"]?\s*<<""") }

    private fun resolve(path: String, base: String?): String? {
        val p = path.removePrefix("./")
        if (isAbsolute(p)) return normalize(p)
        if (base == null || !isAbsolute(base)) return null
        return normalize(base.trimEnd('/') + "/" + p)
    }

    /** `a/./b` → `a/b`, `a/x/../b` → `a/b`; never climbs above the root it started from. */
    private fun normalize(path: String): String {
        if (!path.contains("/.")) return path
        val lead = if (path.startsWith("~/")) "~" else ""
        val parts = ArrayList<String>()
        for (seg in path.removePrefix(lead).split('/')) {
            when (seg) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts += seg
            }
        }
        return lead + "/" + parts.joinToString("/")
    }

    private fun isAbsolute(p: String) = p.startsWith("/") || p.startsWith("~/")

    private fun resultObject(result: String): JsonObject? {
        val t = result.trim()
        if (!t.startsWith("{")) return null
        return runCatching { json.parseToJsonElement(t) as? JsonObject }.getOrNull()
    }

    private fun hasError(o: JsonObject): Boolean {
        val e = o["error"] as? JsonPrimitive ?: return false
        return e.contentOrNull?.isNotBlank() == true
    }

    private fun declaredFiles(o: JsonObject?): List<String> {
        o ?: return emptyList()
        val listed = (o["files_modified"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        return listed.ifEmpty { listOfNotNull(o.str("resolved_path")) }
    }

    private fun JsonObject?.str(k: String): String? =
        (this?.get(k) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }

    private val HOME = Regex("""(?<![\w/])(/home/[^/\s"'`]+|/Users/[^/\s"'`]+|/root)/""")

    /**
     * The gateway user's home as the turn's own absolute paths show it, so `~/x.png` and
     * `/home/u/x.png` are one file (a shell that `cd ~/…` and a script that prints its absolute
     * path name the same render both ways). Null when nothing in the turn says.
     */
    private fun homeOf(list: List<Message>, from: Int, to: Int): String? {
        val seen = HashMap<String, Int>()
        for (k in from until to) {
            val m = list[k]
            fun count(text: String) = HOME.findAll(text).forEach { h -> seen[h.groupValues[1]] = (seen[h.groupValues[1]] ?: 0) + 1 }
            m.mediaUrl?.let(::count)
            for (c in m.toolCalls) {
                count(c.argsJson.take(4_000))
                count(c.result.take(4_000))
            }
        }
        return seen.maxByOrNull { it.value }?.key
    }

    // ---- turns ---------------------------------------------------------------------------

    /**
     * Every settled turn that wrote something gets one outputs row after its last row: a
     * [Message] with [Message.outputs] set, id `<the turn's first agent row>`[ID_SUFFIX] so the
     * row keeps its key as the turn grows. A turn still streaming or with a call running gets
     * nothing yet. A file the turn already shows is left out: a `MEDIA:` hand-off (its media
     * row) or a tool's screenshot. Idempotent: a list that already has the row is left alone.
     */
    fun attach(list: List<Message>): List<Message> {
        if (list.none { it.toolCalls.isNotEmpty() }) return list
        var out: MutableList<Message>? = null
        var start = 0
        var i = 0
        while (i <= list.size) {
            val boundary = i == list.size || list[i].sender == SenderType.ME
            if (boundary) {
                if (i > start) {
                    rowFor(list, start, i)?.let { row ->
                        val o = out ?: ArrayList(list.subList(0, i)).also { out = it }
                        o += row
                    }
                }
                if (i < list.size) out?.add(list[i])
                start = i + 1
            } else {
                out?.add(list[i])
            }
            i++
        }
        return out ?: list
    }

    private fun rowFor(list: List<Message>, from: Int, to: Int): Message? {
        var hasCalls = false
        for (k in from until to) {
            val m = list[k]
            if (m.isStreaming || m.toolCalls.any { it.running }) return null
            if (m.id.endsWith(ID_SUFFIX)) return null
            if (m.toolCalls.isNotEmpty()) hasCalls = true
        }
        if (!hasCalls) return null
        // What each call wrote, in call order; most turns stop here with nothing.
        val written = ArrayList<Pair<String, String>>()
        for (k in from until to) for (c in list[k].toolCalls) for (p in pathsOf(c)) written += p to c.toolId
        if (written.isEmpty()) return null
        val home = homeOf(list, from, to)
        fun canon(p: String) = if (home != null && p.startsWith("~/")) home + p.substring(1) else p
        val shown = HashSet<String>()
        for (k in from until to) {
            val m = list[k]
            m.mediaUrl?.let { shown += canon(it) }
            if (m.sender == SenderType.HERMES && MediaTags.hasTag(m.content)) {
                MediaTags.split(m.content).refs.forEach { shown += canon(it.path) }
            }
            m.toolCalls.forEach { c -> if (c.imagePath.isNotBlank()) shown += canon(c.imagePath) }
        }
        // First-seen order; the last call to write a path is the one its copy is kept under.
        val order = ArrayList<String>()
        val writer = HashMap<String, String>()
        for ((raw, toolId) in written) {
            val p = canon(raw)
            if (p in shown) continue
            if (p !in writer) order += p
            writer[p] = toolId
        }
        if (order.isEmpty()) return null
        val outputs = order.takeLast(MAX_PER_TURN).map { p ->
            TurnOutput(path = p, name = MediaTags.nameOf(p), kind = kindOf(p)!!, toolId = writer.getValue(p))
        }
        val first = (from until to).map { list[it] }.firstOrNull { it.sender == SenderType.HERMES } ?: list[from]
        val last = list[to - 1]
        return Message(
            id = first.id + ID_SUFFIX,
            roomId = last.roomId,
            sender = SenderType.HERMES,
            content = "",
            timestamp = last.timestamp,
            senderId = last.senderId,
            senderName = last.senderName,
            // A file row to everything that sorts rows by kind: never folded into a tool run,
            // never an album photo, previewed as the file it is.
            mediaKind = MediaKind.FILE,
            fileName = outputs.first().name,
            outputs = outputs,
        )
    }
}
