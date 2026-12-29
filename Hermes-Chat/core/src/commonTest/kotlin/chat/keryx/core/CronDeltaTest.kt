package chat.keryx.core

import chat.keryx.core.model.CronDeltaCalc
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The diff feed's pairing of changed lines. A short status line is where a flip matters most,
 * and where word overlap alone can never reach the update bar: one word of three changed is
 * already half the words gone.
 */
class CronDeltaTest {

    @Test
    fun `a short line with one word flipped is one update`() {
        val d = CronDeltaCalc.compute("- Backup status: failed", "- Backup status: succeeded")
        assertEquals(listOf("Backup status: succeeded"), d.updated)
        assertEquals(emptyList(), d.added)
        assertEquals(emptyList(), d.removed)
        assertEquals("~1", d.badge)
    }

    @Test
    fun `one shared word is not enough to call two lines the same`() {
        val d = CronDeltaCalc.compute("- Backup finished overnight", "- Backup crashed hard")
        assertEquals(emptyList(), d.updated)
        assertEquals(1, d.added.size)
        assertEquals(1, d.removed.size)
    }

    @Test
    fun `two words swapped on a short line is a new line, not an update`() {
        val d = CronDeltaCalc.compute("- Disk on nas almost full", "- Disk on router quite empty")
        assertEquals(emptyList(), d.updated)
        assertEquals("+1 new · 1 gone", d.summary)
    }

    @Test
    fun `a moved number on a long line is still an update`() {
        val d = CronDeltaCalc.compute("- 3 tasks are waiting on review", "- 4 tasks are waiting on review")
        assertEquals(listOf("4 tasks are waiting on review"), d.updated)
        assertEquals("1 updated", d.summary)
    }

    @Test
    fun `a stamp alone is not a change and unrelated lines stay apart`() {
        assertTrue(CronDeltaCalc.compute("- Gateway healthy at 05:12", "- Gateway healthy at 11:03 PM").same)
        val d = CronDeltaCalc.compute("- the old world was quiet today", "- a brand new topic entirely, unrelated words")
        assertEquals(1, d.added.size)
        assertEquals(1, d.removed.size)
        assertEquals(0f, d.carryOver)
    }
}
