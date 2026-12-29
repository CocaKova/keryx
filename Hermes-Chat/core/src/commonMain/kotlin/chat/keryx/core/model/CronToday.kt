package chat.keryx.core.model

/**
 * The Schedule's Today page (3.2): what comes next, what has come in, and the day in order.
 *
 * People open Schedule to read what their jobs sent, then to see what is coming. So the page
 * is three answers, top to bottom:
 *  - [next]: the one job that fires soonest (a countdown, not a list);
 *  - [fresh]: unread reports, newest first, the same ledger as the drawer's badge;
 *  - [timeline]: today's reports already read, then what is still due before midnight.
 *
 * Script jobs (`no_agent`) are left out of all three: they fire every few minutes, leave no
 * transcript, and would turn "next up" into a watchdog's heartbeat. A failing one still reaches
 * the page through [failing], which hides the routine, never the broken.
 *
 * Pure: same inputs, same page; `now` and the day's bounds are parameters.
 */
object CronToday {

    /** How many unread reports the page shows as cards before "and N more". */
    const val FRESH_MAX: Int = 6

    data class Next(val job: String, val atMs: Long, val sinceMs: Long?)

    data class Fresh(val job: String, val run: CronRun, val failed: Boolean)

    sealed interface Item {
        val atMs: Long
        /** A report from today that has been read. */
        data class Ran(val job: String, val run: CronRun, val failed: Boolean) : Item {
            override val atMs: Long get() = run.timestamp
        }
        /** Running right now. */
        data class Running(val job: String, override val atMs: Long) : Item
        /** Still due today. */
        data class Due(val job: String, override val atMs: Long) : Item
    }

    data class Page(
        val next: Next?,
        val failing: List<String>,
        val fresh: List<Fresh>,
        val moreFresh: Int,
        val timeline: List<Item>,
    )

    /**
     * The page for the day that runs from [dayStartMs] to [dayEndMs]: both local midnights, as
     * the caller measured them in the phone's zone. Pass [dayEndMs] (tomorrow's midnight): a day
     * is not always 24 h — a DST change makes it 23 or 25 — and the default, a plain 24 h after
     * [dayStartMs], loses or adds the day's last hour then. It is only there so older callers compile.
     */
    fun page(
        rows: List<CronRow>,
        unread: CronUnread,
        nowMs: Long,
        dayStartMs: Long,
        dayEndMs: Long = dayStartMs + 24L * 60 * 60 * 1000,
    ): Page {
        val agentRows = rows.filter { it.facts?.scriptOnly != true }
        val byRun = HashMap<String, CronRow>()
        rows.forEach { r -> r.card.runs.forEach { byRun[it.id] = r } }

        // A run reads as failed only when it is its job's newest and the job's verdict is a
        // failure: the scheduler keeps one verdict per job, never one per run. A failure that
        // left no transcript ([CronTriage.orphanFailure]) is not this run's: the newest run
        // stays as it went, the same call the strip makes.
        fun failedRun(row: CronRow?, run: CronRun): Boolean =
            row != null && row.facts?.lastFailed == true && row.card.latest?.id == run.id &&
                !CronTriage.orphanFailure(row.card, row.facts)

        val next = agentRows
            .filter { it.facts != null && !it.facts.off && it.health != CronHealth.RUNNING }
            .mapNotNull { r -> r.facts!!.nextRunAtMs?.takeIf { it > nowMs }?.let { r to it } }
            .minByOrNull { it.second }
            ?.let { (r, at) -> Next(r.name, at, r.facts!!.lastRunAtMs?.takeIf { it < at }) }

        val failing = rows.filter { it.health == CronHealth.FAILED }.map { it.name }

        val unreadRuns = unread.runs.map { run -> Fresh(byRun[run.id]?.name ?: run.title, run, failedRun(byRun[run.id], run)) }

        val ran = rows.flatMap { r ->
            r.card.runs.filter { it.timestamp in dayStartMs until dayEndMs && !unread.isNew(it.id) }
                .map { Item.Ran(r.name, it, failedRun(r, it)) }
        }
        val running = agentRows.filter { it.health == CronHealth.RUNNING }.map { Item.Running(it.name, nowMs) }
        val due = agentRows
            .filter { it.facts != null && !it.facts.off && it.health != CronHealth.RUNNING }
            .mapNotNull { r -> r.facts!!.nextRunAtMs?.takeIf { it in nowMs until dayEndMs }?.let { Item.Due(r.name, it) } }

        return Page(
            next = next,
            failing = failing,
            fresh = unreadRuns.take(FRESH_MAX),
            moreFresh = (unreadRuns.size - FRESH_MAX).coerceAtLeast(0),
            timeline = (ran + running + due).sortedBy { it.atMs },
        )
    }
}
