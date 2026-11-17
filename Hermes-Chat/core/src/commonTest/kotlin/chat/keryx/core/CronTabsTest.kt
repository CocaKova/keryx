package chat.keryx.core

import chat.keryx.core.model.CronJobCard
import chat.keryx.core.model.CronJobFacts
import chat.keryx.core.model.CronRun
import chat.keryx.core.model.CronTab
import chat.keryx.core.model.CronTriage
import chat.keryx.core.model.CronUnread
import kotlin.test.Test
import kotlin.test.assertEquals

/** The Runs page's Active / Paused / Failing tabs (11-16 revamp). */
class CronTabsTest {

    private val hour = 60L * 60 * 1000
    private val now = 1_790_539_200_000L

    private fun iso(ms: Long): String = kotlinx.datetime.Instant.fromEpochMilliseconds(ms).toString()

    private fun card(name: String, vararg ages: Long) = CronJobCard(
        name = name,
        scheduled = true,
        runs = ages.mapIndexed { i, age -> CronRun("$name-$i", "$name · run $i", now - age) },
    )

    private fun on(nextIn: Long?, lastAge: Long = hour) = CronJobFacts(
        enabled = true, state = "scheduled", lastStatus = "ok",
        lastRunAt = iso(now - lastAge), nextRunAt = nextIn?.let { iso(now + it) },
    )

    private fun paused(lastAge: Long) = CronJobFacts(
        enabled = false, state = "paused", lastStatus = "ok", lastRunAt = iso(now - lastAge),
    )

    private fun failing(lastAge: Long) = CronJobFacts(
        enabled = true, state = "scheduled", lastStatus = "error", lastError = "boom",
        lastRunAt = iso(now - lastAge), nextRunAt = iso(now + 5 * hour),
    )

    private val cards = listOf(
        card("Morning brief", 8 * hour), card("Inbox sweep", hour), card("No next"),
        card("Garden", 72 * hour), card("Backup", 300 * hour), card("Owl digest", 2 * hour),
    )
    private val facts = mapOf(
        "Morning brief" to on(nextIn = 9 * hour),
        "Inbox sweep" to on(nextIn = hour),
        "No next" to on(nextIn = null),
        "Garden" to paused(72 * hour),
        "Backup" to paused(300 * hour),
        "Owl digest" to failing(2 * hour),
    )
    private val rows = CronTriage.rows(cards, facts, CronUnread(), now)

    @Test
    fun `active is everything switched on, broken first then soonest next fire`() {
        assertEquals(
            listOf("Owl digest", "Inbox sweep", "Morning brief", "No next"),
            CronTriage.tabRows(rows, CronTab.ACTIVE).map { it.name },
        )
    }

    @Test
    fun `paused holds only switched-off jobs, newest first`() {
        assertEquals(listOf("Garden", "Backup"), CronTriage.tabRows(rows, CronTab.PAUSED).map { it.name })
    }

    @Test
    fun `a failing job counts in active and in failing`() {
        val counts = CronTriage.tabCounts(rows)
        assertEquals(4, counts[CronTab.ACTIVE])
        assertEquals(2, counts[CronTab.PAUSED])
        assertEquals(1, counts[CronTab.FAILING])
        assertEquals(listOf("Owl digest"), CronTriage.tabRows(rows, CronTab.FAILING).map { it.name })
    }

    @Test
    fun `a paused job that last failed stays in paused, not failing`() {
        val f = facts + ("Garden" to paused(72 * hour).copy(lastStatus = "error", lastError = "x"))
        val r = CronTriage.rows(cards, f, CronUnread(), now)
        assertEquals(listOf("Owl digest"), CronTriage.tabRows(r, CronTab.FAILING).map { it.name })
        assertEquals(2, CronTriage.tabCounts(r)[CronTab.PAUSED])
    }

    @Test
    fun `search narrows inside the tab`() {
        assertEquals(listOf("Inbox sweep"), CronTriage.tabRows(rows, CronTab.ACTIVE, "inbox").map { it.name })
        assertEquals(emptyList(), CronTriage.tabRows(rows, CronTab.PAUSED, "inbox").map { it.name })
    }
}
