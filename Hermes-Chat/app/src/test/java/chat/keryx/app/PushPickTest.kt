package chat.keryx.app

import chat.keryx.app.notify.PushPick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Push (3.2): a push wakes the phone before sync has delivered its event, so the store's last row
 * is still the PREVIOUS message. The worker must wait for the pushed one, never notify the old.
 */
class PushPickTest {
    private data class Row(val id: String, val at: Long)

    private fun pick(rows: List<Row>, eventId: String?, floor: Long = 0L) =
        PushPick.pick(rows, eventId, floor, id = { it.id }, at = { it.at })

    private val old = Row("\$old", 1_000L)
    private val pushed = Row("\$new", 5_000L)

    @Test
    fun `with an event id only that row counts`() {
        assertNull(pick(listOf(old), "\$new"))
        assertEquals(pushed, pick(listOf(old, pushed), "\$new"))
        // A later row does not stand in for the pushed one (it has its own push).
        assertEquals(pushed, pick(listOf(old, pushed, Row("\$later", 9_000L)), "\$new"))
    }

    @Test
    fun `without an event id only a row no older than the floor counts`() {
        assertNull(pick(listOf(old), null, floor = 4_000L))
        assertEquals(pushed, pick(listOf(old, pushed), null, floor = 4_000L))
        assertNull(pick(emptyList(), null, floor = 0L))
    }
}
