package chat.keryx.core.model

/**
 * One scheduled job and every session it has produced.
 *
 * [job] is null when runs exist but no matching job does — the job was deleted or renamed
 * after those runs happened. Their transcripts are still real work and still readable, so
 * they keep a card rather than disappearing.
 */
/** One scheduled run as the session list serves it — all the cron surface needs to know. */
data class CronRun(
    val id: String,
    val title: String,
    val timestamp: Long,
    /**
     * The gateway's durable "keep" flag on this run's session — the same pin the Desktop
     * sidebar sets. A pinned run is exempt from the auto-archive sweep and is back-filled
     * into every session page it has aged out of, so pinning a report is "keep this one",
     * not merely "sort it first". Server truth; never a phone ledger.
     */
    val pinned: Boolean = false,
    /**
     * What the gateway says about this run's read state (Hermes 1.0's `last_read_at`
     * watermark, shared with the Desktop and Web app). [CronReadState.UNTRACKED] when the
     * gateway can't say: an older gateway, the Link door, or a run nobody ever read or filed.
     */
    val gatewayRead: CronReadState = CronReadState.UNTRACKED,
)

/**
 * A run's read state as the gateway keeps it.
 *
 * Hermes stores read state as a per-session watermark (`last_read_at`): NULL = never tracked,
 * 0 = explicitly unread (an Inbox filing or a Mark as unread), a time = read up to then. The
 * row's `unread` is "activity after the watermark", and NULL reads as READ there — which is
 * true for a chat but wrong for a fresh report: a cron run that is not delivered to the Inbox
 * is never stamped, so "untracked" must not be taken for "read". It falls back to the phone's
 * own ledger instead (see [CronUnreadCalc]).
 */
enum class CronReadState {
    UNTRACKED, UNREAD, READ;

    companion object {
        /**
         * [unread] is the row's server-derived flag; [watermarkKnown] whether the row carried a
         * non-null `last_read_at`. An unread row is tracked even without the field: the gateway
         * only calls a row unread against a watermark.
         */
        fun of(unread: Boolean, watermarkKnown: Boolean): CronReadState = when {
            unread -> UNREAD
            watermarkKnown -> READ
            else -> UNTRACKED
        }
    }
}

data class CronJobCard(
    val name: String,
    /** True when a job with this exact name is currently configured ([CronGrouping.group]'s
     *  jobNames); false = runs survived a deleted or renamed job. The UI pairs the live job
     *  row by name — :core doesn't duplicate the job type. */
    val scheduled: Boolean,
    /** Runs newest-first. */
    val runs: List<CronRun>,
) {
    val latest: CronRun? get() = runs.firstOrNull()
    val runCount: Int get() = runs.size

    /** A job that is scheduled but has produced nothing we can see (new, or its runs aged out). */
    val neverRun: Boolean get() = runs.isEmpty()

    /** How many of this job's runs the user has kept. */
    val pinnedCount: Int get() = runs.count { it.pinned }
}

/**
 * Turns a flat list of cron sessions into one card per job.
 *
 * The gateway names every cron session `"<exact job name> · <when>"` and marks the title
 * `title_source: "user"` — it is written by the runner, not invented by a model — so matching
 * a run to its job is exact rather than fuzzy. Verified against a live gateway: all 13
 * configured job names appear verbatim as title prefixes.
 *
 * The matching is still defensive, because this ships to everyone's gateway, not one:
 *  - the LONGEST matching job name wins, so "Weekly Review" can't swallow a hypothetical
 *    "Weekly Review — Finance" run;
 *  - a run matching no known job falls back to the text before the separator, which keeps
 *    deleted and renamed jobs grouped instead of scattering them into singletons;
 *  - a run with no separator at all keeps its whole title as the group name.
 * Nothing is ever dropped: every session handed in comes back out in exactly one card.
 */
object CronGrouping {

    /** What the runner puts between the job name and the timestamp. */
    private const val SEP = " · "

    fun group(sessions: List<CronRun>, jobNames: List<String>): List<CronJobCard> {
        // Longest first so the most specific job name claims a title before a shorter prefix.
        val byLength = jobNames.filter { it.isNotBlank() }.sortedByDescending { it.length }
        val runsByName = LinkedHashMap<String, MutableList<CronRun>>()
        val named = jobNames.toSet()

        for (s in sessions) {
            val title = s.title.trim()
            val match = byLength.firstOrNull { n -> title == n || title.startsWith(n + SEP) }
            val key = match ?: fallbackName(title)
            runsByName.getOrPut(key) { mutableListOf() } += s
        }

        val cards = runsByName.map { (name, runs) ->
            CronJobCard(
                name = name,
                scheduled = name in named,
                runs = runs.sortedByDescending { it.timestamp },
            )
        }
        // Jobs that exist but have produced no visible run still deserve a card: "scheduled,
        // nothing yet" is information, and without it a fresh job looks like it isn't there.
        val seen = cards.mapTo(HashSet()) { it.name }
        val idle = jobNames.filterNot { it in seen }
            .map { CronJobCard(name = it, scheduled = true, runs = emptyList()) }

        // Most recently active first; never-run jobs settle at the bottom, alphabetically.
        return cards.sortedByDescending { it.latest?.timestamp ?: 0L } +
            idle.distinctBy { it.name }.sortedBy { it.name.lowercase() }
    }

    /** Group name for a run whose job we can't see: the text before the timestamp. */
    private fun fallbackName(title: String): String {
        val head = title.substringBefore(SEP).trim()
        return head.ifBlank { title.ifBlank { "Untitled job" } }
    }
}

/**
 * What has come in since you last looked.
 *
 * The Cron place answers "what does this gateway do on a schedule" well and "what do I have to
 * READ right now" not at all: nine cards, each showing its newest run, and no way to tell the
 * brief that landed twenty minutes ago from the one you read yesterday. On a gateway where the
 * machinery outnumbers the conversations several to one, that turns a page of reports into a
 * page of homework with no due dates.
 *
 * 3.2: where the gateway tracks a run's read state (Hermes 1.0's `last_read_at`, shared by the
 * Desktop and Web app), the gateway decides — read on one client is read everywhere. Where it
 * does not (an older gateway, the Link door, or a run nobody ever read: Hermes only stamps a
 * run unread when it is filed into the Inbox), the phone's own ledger decides, as before:
 *  - a **baseline**, stamped the first time this install ever sees the cron surface. Everything
 *    that already existed then is history, not a backlog — a fresh install must never open on
 *    forty-four unread reports, and a run that predates the app was never "delivered" to it.
 *  - a set of **seen run ids**. A run is read when the user opens it, or when they say so with
 *    mark-all-read. Fetching a run's headline is NOT reading it — the client seeing something
 *    and the person seeing it are different events, and only the second one clears a notice.
 *
 * Everything here is a pure function of those plus the current cards, so the same inputs
 * always give the same badge — no clock, no I/O, no ordering surprises.
 */
data class CronUnread(
    /** Unread runs, newest first, across every job. */
    val runs: List<CronRun> = emptyList(),
    /** Job name → how many of its runs are unread. Jobs with none are absent. */
    val byJob: Map<String, Int> = emptyMap(),
    /** Fast membership for row-level marks. */
    val ids: Set<String> = emptySet(),
) {
    val total: Int get() = runs.size
    val any: Boolean get() = runs.isNotEmpty()

    fun countFor(jobName: String): Int = byJob[jobName] ?: 0
    fun isNew(runId: String): Boolean = runId in ids
}

object CronUnreadCalc {

    /**
     * Whether one run is new. The gateway decides when it tracks the run, so a read on the
     * Desktop or the Web app clears the phone and an Inbox filing badges it:
     *  - [CronReadState.READ]: read, whatever the phone's ledger says.
     *  - [CronReadState.UNREAD]: new, unless the phone holds a read the gateway has not taken
     *    yet ([heldIds]: a mark still in flight, or one the gateway refused — see [HeldReads]).
     *    The baseline does not apply: the gateway saying "unread" is not a backlog guess.
     *  - [CronReadState.UNTRACKED]: the ledger, as before 3.2 — landed strictly after the
     *    [baseline] (0 = never baselined = nothing new yet) and not in [seenIds]. Strictly, so
     *    the newest run at first sight, the one the baseline is taken FROM, is history.
     */
    fun isNew(run: CronRun, seenIds: Set<String>, baseline: Long, heldIds: Set<String> = emptySet()): Boolean =
        when (run.gatewayRead) {
            CronReadState.READ -> false
            CronReadState.UNREAD -> run.id !in heldIds
            CronReadState.UNTRACKED -> baseline > 0L && run.timestamp > baseline && run.id !in seenIds
        }

    /** Every run on the cards that is new by [isNew], newest first, counted per job. */
    fun compute(
        cards: List<CronJobCard>,
        seenIds: Set<String>,
        baseline: Long,
        heldIds: Set<String> = emptySet(),
    ): CronUnread {
        val byJob = LinkedHashMap<String, Int>()
        val runs = ArrayList<CronRun>()
        for (card in cards) {
            var count = 0
            for (run in card.runs) {
                if (isNew(run, seenIds, baseline, heldIds)) {
                    runs += run
                    count++
                }
            }
            if (count > 0) byJob[card.name] = count
        }
        runs.sortByDescending { it.timestamp }
        return CronUnread(
            runs = runs,
            byJob = byJob,
            ids = runs.mapTo(LinkedHashSet()) { it.id },
        )
    }

    /**
     * The baseline to stamp when a gateway's cron runs are seen for the first time: the newest
     * run there is. Zero when there is nothing yet — a gateway whose jobs have never run must
     * stay un-baselined so its FIRST report still arrives as news.
     */
    fun baselineOf(cards: List<CronJobCard>): Long =
        cards.mapNotNull { it.latest?.timestamp }.maxOrNull()?.coerceAtLeast(0L) ?: 0L

    /** Every run id currently on the surface — the vocabulary a seen-set is allowed to hold. */
    fun knownIds(cards: List<CronJobCard>): Set<String> =
        cards.flatMapTo(LinkedHashSet()) { card -> card.runs.map { it.id } }

    /**
     * The phone's held reads that the gateway has now taken: ids it reports [CronReadState.READ].
     * A hold ends there, so a later Mark as unread on the Desktop badges the run again.
     */
    fun confirmedReads(cards: List<CronJobCard>, heldIds: Set<String>): Set<String> =
        if (heldIds.isEmpty()) emptySet()
        else cards.flatMapTo(LinkedHashSet()) { card ->
            card.runs.filter { it.id in heldIds && it.gatewayRead == CronReadState.READ }.map { it.id }
        }

    /**
     * Keep the seen-set from growing forever: past [cap] entries, drop the ids the gateway no
     * longer lists, since a run that has aged off the surface can never be shown as unread
     * again. Held until the cap because the cron list is a PAGE — an id can sit outside the
     * window this fetch happened to return and still come back into it, and dropping it there
     * would resurrect a report the user already read.
     */
    fun prune(seenIds: Set<String>, known: Set<String>, cap: Int = 400): Set<String> =
        if (seenIds.size <= cap || known.isEmpty()) seenIds
        else seenIds.filterTo(LinkedHashSet()) { it in known }
}

/**
 * The runs the user has KEPT — the shelf above the arrivals rail.
 *
 * A scheduled report is read once and then buried under the next forty; the one worth coming
 * back to (the quarterly plan the Monday brief produced, the arXiv sweep that found the paper)
 * has no address. Pinning gives it one. The flag lives on the gateway (`PATCH /api/sessions/{id}
 * {"pinned": true}` — the Desktop sidebar's keep flag), so the pin survives a reinstall, shows
 * in every client, and exempts the transcript from the auto-archive sweep.
 *
 * Pure over the cards: the same cards always give the same shelf, and flipping a pin
 * optimistically is a value operation the delegate can undo when the gateway refuses.
 */
object CronPins {

    /** Every pinned run across every job, newest first. */
    fun of(cards: List<CronJobCard>): List<CronRun> =
        cards.flatMap { card -> card.runs.filter { it.pinned } }
            .sortedByDescending { it.timestamp }

    /** Fast membership for row-level glyphs. */
    fun ids(cards: List<CronJobCard>): Set<String> =
        cards.flatMapTo(LinkedHashSet()) { card -> card.runs.filter { it.pinned }.map { it.id } }

    /**
     * The cards with one run's pin set to [pinned] — nothing else moves: card order, run order
     * and every other run are untouched, so an optimistic flip and its revert are both exact.
     * A [runId] no card holds returns the cards unchanged.
     */
    fun withPin(cards: List<CronJobCard>, runId: String, pinned: Boolean): List<CronJobCard> =
        cards.map { card ->
            if (card.runs.none { it.id == runId }) card
            else card.copy(runs = card.runs.map { if (it.id == runId) it.copy(pinned = pinned) else it })
        }
}
