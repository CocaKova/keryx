package chat.keryx.core

import chat.keryx.core.model.CronGrouping
import chat.keryx.core.model.CronReadState
import chat.keryx.core.model.CronRun
import chat.keryx.core.model.CronUnreadCalc
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Read on one client is read everywhere (3.2): where Hermes tracks a run's read watermark, the
 * gateway decides; where it does not, the phone's baseline + seen-ids ledger still does, so a
 * fresh report from a job Hermes never stamps keeps arriving as news.
 */
class CronGatewayReadTest {

    private val baseline = 100L

    private fun run(ts: Long, read: CronReadState = CronReadState.UNTRACKED, job: String = "Daily Brief") =
        CronRun(id = "s$ts", title = "$job · $ts", timestamp = ts, gatewayRead = read)

    private fun cards(vararg runs: CronRun) = CronGrouping.group(runs.toList(), listOf("Daily Brief", "ArXiv"))

    @Test
    fun watermarkMapsToState() {
        assertEquals(CronReadState.UNREAD, CronReadState.of(unread = true, watermarkKnown = true))
        assertEquals(CronReadState.UNREAD, CronReadState.of(unread = true, watermarkKnown = false))
        assertEquals(CronReadState.READ, CronReadState.of(unread = false, watermarkKnown = true))
        // NULL last_read_at reads as "read" on the gateway, but for a report it means "never tracked".
        assertEquals(CronReadState.UNTRACKED, CronReadState.of(unread = false, watermarkKnown = false))
    }

    @Test
    fun gatewayUnreadRunShows() {
        val inbox = run(200, CronReadState.UNREAD)
        val u = CronUnreadCalc.compute(cards(inbox), emptySet(), baseline)
        assertTrue(u.isNew(inbox.id))
        assertEquals(1, u.countFor("Daily Brief"))
    }

    @Test
    fun gatewayUnreadIsNotABacklogGuess() {
        // Filed into the Inbox before this install's first sight, or on an un-baselined install:
        // the Desktop badges it, so the phone does too.
        val old = run(50, CronReadState.UNREAD)
        assertTrue(CronUnreadCalc.compute(cards(old), emptySet(), baseline).isNew(old.id))
        assertTrue(CronUnreadCalc.compute(cards(old), emptySet(), baseline = 0L).isNew(old.id))
    }

    @Test
    fun gatewayReadRunHiddenEvenIfNeverSeenOnThePhone() {
        val readOnDesktop = run(200, CronReadState.READ)
        val u = CronUnreadCalc.compute(cards(readOnDesktop), seenIds = emptySet(), baseline)
        assertFalse(u.isNew(readOnDesktop.id))
        assertEquals(0, u.total)
    }

    @Test
    fun untrackedRunFallsBackToTheLedger() {
        val fresh = run(200)
        val history = run(90)
        val c = cards(fresh, history)
        val u = CronUnreadCalc.compute(c, emptySet(), baseline)
        assertTrue(u.isNew(fresh.id))
        assertFalse(u.isNew(history.id))
        assertFalse(CronUnreadCalc.compute(c, setOf(fresh.id), baseline).isNew(fresh.id))
        // Un-baselined: the ledger shows nothing yet, exactly as before 3.2.
        assertEquals(0, CronUnreadCalc.compute(c, emptySet(), baseline = 0L).total)
    }

    @Test
    fun readOnTheDesktopClearsThePhoneAtTheNextRefresh() {
        val before = run(200) // nobody has read it: untracked, the ledger says new
        assertTrue(CronUnreadCalc.compute(cards(before), emptySet(), baseline).isNew(before.id))
        // The Desktop opens it; the next fetch carries the watermark.
        val after = before.copy(gatewayRead = CronReadState.READ)
        assertEquals(0, CronUnreadCalc.compute(cards(after), emptySet(), baseline).total)
    }

    @Test
    fun aHeldReadCoversTheGatewayUntilItTakesIt() {
        val run = run(200, CronReadState.UNREAD)
        val c = cards(run)
        // Opened on the phone: the mark is in flight (or was refused), the gateway still says unread.
        assertFalse(CronUnreadCalc.compute(c, setOf(run.id), baseline, heldIds = setOf(run.id)).isNew(run.id))
        // The seen ledger alone does not overrule the gateway: a Mark as unread elsewhere wins.
        assertTrue(CronUnreadCalc.compute(c, setOf(run.id), baseline).isNew(run.id))
        // The gateway takes it: the hold is confirmed and can end.
        val taken = cards(run.copy(gatewayRead = CronReadState.READ))
        assertEquals(setOf(run.id), CronUnreadCalc.confirmedReads(taken, setOf(run.id)))
        assertEquals(emptySet<String>(), CronUnreadCalc.confirmedReads(c, setOf(run.id)))
    }

    @Test
    fun mixedSurfaceCountsPerJob() {
        val c = cards(
            run(300, CronReadState.UNREAD, job = "ArXiv"),
            run(250, CronReadState.READ),
            run(220),
            run(80),
        )
        val u = CronUnreadCalc.compute(c, emptySet(), baseline)
        assertEquals(listOf("s300", "s220"), u.runs.map { it.id })
        assertEquals(1, u.countFor("ArXiv"))
        assertEquals(1, u.countFor("Daily Brief"))
    }
}
