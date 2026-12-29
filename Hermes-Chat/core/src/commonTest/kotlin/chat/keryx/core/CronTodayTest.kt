package chat.keryx.core

import chat.keryx.core.model.CronJobCard
import chat.keryx.core.model.CronJobFacts
import chat.keryx.core.model.CronRun
import chat.keryx.core.model.CronToday
import chat.keryx.core.model.CronTriage
import chat.keryx.core.model.CronUnread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Schedule's Today page: next up, what came in, and the day in order. */
class CronTodayTest {

    private val hour = 60L * 60 * 1000
    // 2026-09-27T20:00:00Z, and that day's midnight (UTC)
    private val now = 1_790_539_200_000L
    private val dayStart = now - 20 * hour

    private fun iso(ms: Long): String = kotlinx.datetime.Instant.fromEpochMilliseconds(ms).toString()

    private fun card(name: String, vararg ages: Long) = CronJobCard(
        name = name,
        scheduled = true,
        runs = ages.mapIndexed { i, age -> CronRun("$name-$i", "$name · run $i", now - age) },
    )

    private fun facts(next: Long?, last: Long? = null, failed: Boolean = false, off: Boolean = false, script: Boolean = false) =
        CronJobFacts(
            enabled = !off, state = if (off) "paused" else "scheduled",
            lastStatus = if (failed) "error" else "ok", lastError = if (failed) "site timed out" else null,
            lastRunAt = last?.let { iso(now - it) }, nextRunAt = next?.let { iso(now + it) },
            schedule = "0 7 * * *", scriptOnly = script,
        )

    private fun page(cards: List<CronJobCard>, facts: Map<String, CronJobFacts>, unread: CronUnread = CronUnread()) =
        CronToday.page(CronTriage.rows(cards, facts, unread, now), unread, now, dayStart)

    @Test
    fun `next up is the soonest live agent job, never a script or a paused one`() {
        val cards = listOf(card("Brief", 13 * hour), card("Watchdog"), card("Journal"), card("Sweep", hour))
        val p = page(cards, mapOf(
            "Brief" to facts(next = 11 * hour, last = 13 * hour),
            "Watchdog" to facts(next = hour / 12, script = true),
            "Journal" to facts(next = hour / 6, off = true),
            "Sweep" to facts(next = hour, last = hour),
        ))
        assertEquals("Sweep", p.next?.job)
        assertEquals(now - hour, p.next?.sinceMs)
    }

    @Test
    fun `unread reports are fresh, read ones from today join the timeline with what is still due`() {
        val brief = card("Brief", 13 * hour, 37 * hour)
        val sweep = card("Sweep", hour)
        val unread = CronUnread(runs = listOf(sweep.runs[0]), byJob = mapOf("Sweep" to 1), ids = setOf(sweep.runs[0].id))
        val p = page(listOf(brief, sweep), mapOf(
            "Brief" to facts(next = 11 * hour, last = 13 * hour),
            "Sweep" to facts(next = 2 * hour, last = hour),
        ), unread)
        assertEquals(listOf("Sweep"), p.fresh.map { it.job })
        // Yesterday's brief (37 h ago) is not today; the brief due in 11 h is tomorrow.
        assertEquals(2, p.timeline.size)
        assertTrue(p.timeline[0] is CronToday.Item.Ran)
        assertEquals("Brief", (p.timeline[0] as CronToday.Item.Ran).job)
        assertEquals(CronToday.Item.Due("Sweep", now + 2 * hour), p.timeline[1])
    }

    @Test
    fun `only the newest run of a failing job reads as failed`() {
        val price = card("Price", hour, 3 * hour)
        val p = page(listOf(price), mapOf("Price" to facts(next = 10 * hour, last = hour, failed = true)))
        assertEquals(listOf("Price"), p.failing)
        val ran = p.timeline.filterIsInstance<CronToday.Item.Ran>().sortedByDescending { it.atMs }
        assertEquals(listOf(true, false), ran.map { it.failed })
    }

    @Test
    fun `a failure that left no transcript does not mark the newest run failed`() {
        // The newest run wrote its transcript 3 h ago; the failed fire came 2 h after it.
        val watch = card("Watch", 3 * hour)
        val p = page(listOf(watch), mapOf("Watch" to facts(next = 10 * hour, last = hour, failed = true)))
        assertEquals(listOf("Watch"), p.failing)
        assertEquals(listOf(false), p.timeline.filterIsInstance<CronToday.Item.Ran>().map { it.failed })
        // Completed 5 minutes after its last message: the failure is that run's.
        val digest = card("Digest", hour)
        val q = page(listOf(digest), mapOf("Digest" to facts(next = 10 * hour, last = hour - 5 * 60_000L, failed = true)))
        assertEquals(listOf(true), q.timeline.filterIsInstance<CronToday.Item.Ran>().map { it.failed })
    }

    @Test
    fun `a 25 hour day keeps its last hour`() {
        // America/Chicago, 2026-11-01: clocks fall back at 02:00, so the day runs 25 h, from
        // 00:00 CDT (05:00Z) to the next midnight, 00:00 CST (06:00Z on the 2nd).
        fun at(iso: String) = kotlinx.datetime.Instant.parse(iso).toEpochMilliseconds()
        val start = at("2026-11-01T05:00:00Z")
        val end = at("2026-11-02T06:00:00Z")
        val clock = at("2026-11-02T02:00:00Z") // 20:00 CST
        val due = at("2026-11-02T05:30:00Z")   // 23:30 CST, still the 1st
        val late = CronJobCard("Late", scheduled = true, runs = emptyList())
        val f = CronJobFacts(enabled = true, state = "scheduled", lastStatus = "ok", nextRunAt = iso(due), schedule = "30 23 * * *")
        val rows = CronTriage.rows(listOf(late), mapOf("Late" to f), CronUnread(), clock)
        val p = CronToday.page(rows, CronUnread(), clock, start, end)
        assertEquals(listOf<CronToday.Item>(CronToday.Item.Due("Late", due)), p.timeline)
        // A plain 24 h day would have ended at 23:00 CST and dropped it.
        assertTrue(CronToday.page(rows, CronUnread(), clock, start).timeline.isEmpty())
    }

    @Test
    fun `no jobs, no page`() {
        val p = page(emptyList(), emptyMap())
        assertNull(p.next)
        assertTrue(p.fresh.isEmpty() && p.timeline.isEmpty() && p.failing.isEmpty())
    }
}
