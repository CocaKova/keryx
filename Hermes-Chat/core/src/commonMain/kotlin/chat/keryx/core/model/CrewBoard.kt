package chat.keryx.core.model

/** A helper the Crew page knows: as last seen flying, plus when it was found gone. */
data class CrewSeen(
    val member: CrewMember,
    /** The profile it was read through (null = the launch profile). */
    val profile: String? = null,
    /** The last read that still listed it, this phone's clock. */
    val seenAtMs: Long = 0L,
    /** The first read that no longer listed it; 0 while it is out. */
    val landedAtMs: Long = 0L,
    /** The user stopped it from here. */
    val stopped: Boolean = false,
) {
    val id: String get() = member.delegation.key
    val flying: Boolean get() = landedAtMs == 0L

    /**
     * How long it ran, or null when we can't say: a phone that slept through the landing only
     * knows it happened some time since the last look.
     */
    val ranMs: Long? get() {
        val start = member.delegation.startedAtMs
        return if (flying || start <= 0L || landedAtMs - seenAtMs > CrewBoard.SURE_MS) null
        else (landedAtMs - start).takeIf { it > 0L }
    }
}

enum class CrewStanding { WORKING, WAITING, DONE, STOPPED }

/** One row, with the helpers it sent out itself. */
data class CrewNode(
    val seen: CrewSeen,
    val name: String,
    val standing: CrewStanding,
    val children: List<CrewNode> = emptyList(),
) {
    val id: String get() = seen.id
    fun all(): List<CrewNode> = listOf(this) + children.flatMap { it.all() }
}

/** One chat's helpers. [rootSessionId] is the CHAT, never a helper's own session. */
data class CrewGroup(
    val rootSessionId: String,
    val startedAtMs: Long,
    val rows: List<CrewNode>,
) {
    fun all(): List<CrewNode> = rows.flatMap { it.all() }
}

/**
 * The Crew page's memory and its shape (3.2): short enough to read at a glance.
 *
 * `delegation.status` names only what is running this second, and names it once per profile
 * asked: a gateway that hosts several profiles answers every one of them with the same whole
 * list. A helper's helper also carries its parent's session as its owner, so it used to stand
 * under a chat called "A chat". So: one row per helper, nested under the one that sent it, under
 * the chat it all started from, and it stays for a while after it lands.
 */
object CrewBoard {
    /** A landed helper stays this long once its whole chat is quiet. */
    const val KEEP_MS = 2 * 60 * 60_000L
    /** A landing noticed later than this after the last sighting has no trustworthy time. */
    const val SURE_MS = 90_000L
    private const val MAX_HOPS = 8

    /** Fold one read into what we knew. [crews] empty = nobody answered: nothing changes. */
    fun fold(prev: Map<String, CrewSeen>, crews: List<CrewState>, nowMs: Long): Map<String, CrewSeen> {
        if (crews.isEmpty()) return prev
        val out = LinkedHashMap(prev)
        val live = HashSet<String>()
        crews.forEach { crew ->
            crew.active.forEach { m ->
                val id = m.delegation.key
                if (id.isBlank() || !live.add(id)) return@forEach
                val was = prev[id]
                out[id] = CrewSeen(
                    member = m.copy(
                        ownerSessionId = m.ownerSessionId.ifBlank { was?.member?.ownerSessionId.orEmpty() },
                        parentId = m.parentId.ifBlank { was?.member?.parentId.orEmpty() },
                    ),
                    profile = if (was != null) was.profile else crew.profile,
                    seenAtMs = nowMs,
                    // A stop is cooperative: until it lands it is still stopping. One that landed
                    // and flies again was picked up again, and is nobody's stopped helper.
                    stopped = was?.stopped == true && was.flying,
                )
            }
        }
        val read = crews.map { it.profile }.toSet()
        out.values.toList().forEach { s ->
            if (s.flying && s.id !in live && s.profile in read) out[s.id] = s.copy(landedAtMs = nowMs)
        }
        // A chat's landed helpers leave together, once none is out and the newest has aged.
        out.values.groupBy { rootOf(it, out) }.forEach { (_, all) ->
            if (all.none { it.flying } && all.maxOf { it.landedAtMs } + KEEP_MS < nowMs) all.forEach { out.remove(it.id) }
        }
        return out
    }

    /** The chat a helper answers to: up through its parents to the one a chat sent. */
    fun rootOf(s: CrewSeen, seen: Map<String, CrewSeen>): String {
        var cur = s
        repeat(MAX_HOPS) {
            val up = seen[cur.member.parentId] ?: return cur.member.ownerSessionId
            cur = up
        }
        return cur.member.ownerSessionId
    }

    /** Groups with something out first, then the newest; rows in the order they went out. */
    fun groups(seen: Map<String, CrewSeen>): List<CrewGroup> {
        if (seen.isEmpty()) return emptyList()
        val byStart = compareBy<CrewSeen>({ it.member.delegation.startedAtMs }, { it.id })
        val kids = seen.values.filter { it.member.parentId in seen && it.member.parentId != it.id }.groupBy { it.member.parentId }
        fun nodes(level: List<CrewSeen>, depth: Int): List<CrewNode> {
            val sorted = level.sortedWith(byStart)
            val names = CrewNames.of(sorted.map { it.member.delegation.goal })
            return sorted.mapIndexed { i, s ->
                val under = if (depth >= MAX_HOPS) emptyList() else nodes(kids[s.id].orEmpty(), depth + 1)
                CrewNode(s, names[i], standingOf(s, under), under)
            }
        }
        val tops = seen.values.filter { it.member.parentId !in seen || it.member.parentId == it.id }
        return tops.groupBy { it.member.ownerSessionId }
            .map { (root, level) ->
                CrewGroup(root, level.map { it.member.delegation.startedAtMs }.filter { it > 0L }.minOrNull() ?: 0L, nodes(level, 0))
            }
            .sortedWith(compareByDescending<CrewGroup> { g -> g.all().any { it.seen.flying } }.thenByDescending { it.startedAtMs })
    }

    private fun standingOf(s: CrewSeen, under: List<CrewNode>): CrewStanding = when {
        !s.flying -> if (s.stopped) CrewStanding.STOPPED else CrewStanding.DONE
        // Its last tool is still the hand-off and what it handed off is still out: it is waiting.
        ToolWire.canonical(s.member.delegation.lastTool) == "delegate_task" && under.any { it.seen.flying } -> CrewStanding.WAITING
        else -> CrewStanding.WORKING
    }
}

/**
 * A short name for a helper, from the instructions it was sent. Nobody names helpers: the wire has
 * only the goal, written for a model and often a paragraph long, and siblings tend to start with
 * the same twenty words. So the name is what is left once the manner ("strictly read-only"), the
 * ids, the paths and the reporting rules are taken off. Words are only ever dropped, never
 * replaced, and a goal in a language these rules don't know keeps its first clause.
 */
object CrewNames {
    const val MAX = 40

    private val ASIDE = Regex("""\s*[(\[][^()\[\]]*[)\]]""")
    private val ID = Regex("""\b(?=[0-9a-f]*\d)[0-9a-f]{8,}\b\s*""")
    private val PATH = Regex("""(?<![\w:/])~?/[\w.@-]+(?:/[\w.@-]+)+/?""")
    private val LEAD = Regex(
        """^(?:please\s+|you are (?:a|an|the)\s+|your (?:task|job) is to\s+|perform (?:a|an)\s+|do (?:a|an)\s+|(?:strictly|exactly|only|carefully|static|read[- ]only)[\s,]+|(?:an? )?(?=read[- ]only\s))+""",
        RegexOption.IGNORE_CASE,
    )
    private val FILLER = Regex("""\b(?:strictly|exactly)\s+""", RegexOption.IGNORE_CASE)
    private val MANNER = Regex("""\s+(?:read[- ]only(?=\s+(?:and|only)\b|$)|on \d{4}-\d{2}-\d{2}|right now)""", RegexOption.IGNORE_CASE)
    /** Where the subject ends and the how begins. */
    private val TAIL = Regex(
        """,?\s+(?:and (?:report|return|summari[sz]e|tell)|for current failures|for failures|listed in|using|with exact|with evidence|so that|in order to|making sure|without)\b.*$""",
        RegexOption.IGNORE_CASE,
    )
    /** "audit of two enabled cron jobs: A and B", "audit for cron jobs A and B": the list is the name. */
    private val LISTED = Regex("""^[^:]{3,80}?\b(?:jobs?|scripts?|files?|pages?|repos?|tasks?|items?|sites?|services?|tests?)(?::\s*|\s+)(?=\S)(.+)$""", RegexOption.IGNORE_CASE)

    fun of(goals: List<String>): List<String> {
        val names = goals.map(::one)
        val total = names.groupingBy { it }.eachCount()
        val nth = HashMap<String, Int>()
        // Two siblings with one name are numbered, so "stop the second one" is sayable.
        return names.map { n -> if (n.isNotEmpty() && total.getValue(n) > 1) "$n · ${(nth[n] ?: 0).plus(1).also { nth[n] = it }}" else n }
    }

    /** Blank for a blank goal: the page has its own word for that. */
    fun one(goal: String): String {
        val first = goal.trim().lineSequence().map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.trimEnd(':').equals("context", true) && !it.trimEnd(':').equals("task", true) }
            ?.trimStart('#', '*', '-', ' ')?.replace("**", "")?.replace("`", "").orEmpty()
        if (first.isEmpty()) return ""
        var s = first.replace(ASIDE, "").replace(PATH, "").replace(ID, "").replace(Regex("""\s+"""), " ").trim()
        s = sentence(s)
        s = s.replace(LEAD, "").replace(FILLER, "").replace(TAIL, "").replace(MANNER, "")
        LISTED.find(s)?.groupValues?.get(1)?.let { list ->
            // Only a real list of names: "jobs with local scripts" is not one.
            if (s.contains(':') || list.first().isUpperCase()) s = list
        }
        s = s.substringBefore(';').trim().trimEnd('.', ',', ':', ' ', '-', '—')
        if (s.isBlank()) s = first
        return clip(s).replaceFirstChar { it.uppercaseChar() }
    }

    /** Up to the first sentence end, not a dot inside "example.com" or "v3.2". */
    private fun sentence(s: String): String {
        val end = Regex("""[.!?](?=\s+\p{Lu})|[。！？]""").find(s)?.range?.first ?: return s
        return s.substring(0, end)
    }

    private fun clip(s: String): String {
        if (s.length <= MAX) return s
        val space = s.lastIndexOf(' ', MAX - 1)
        val cut = if (space > MAX / 2) space else MAX - 1
        return s.substring(0, cut).trimEnd(',', ' ', '-', '—', ':') + "…"
    }
}
