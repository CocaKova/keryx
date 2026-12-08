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
    fun `no jobs, no page`() {
        val p = page(emptyList(), emptyMap())
        assertNull(p.next)
        assertTrue(p.fresh.isEmpty() && p.timeline.isEmpty() && p.failing.isEmpty())
    }
}
