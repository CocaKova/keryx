package chat.keryx.core

import chat.keryx.core.model.CapturedRules
import chat.keryx.core.model.CapturedText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CapturedTextsTest {
    private val now = 1_800_000_000_000L
    private fun msg(at: Long, text: String, sender: String? = "Sam", chat: String = "c1", photo: String? = null) =
        CapturedText(chat, "Sam", false, sender, "+15125550100", at, text, photo)

    @Test fun repostsCollapseToOneAndNewestComesFirst() {
        val a = msg(now - 5_000, "hi")
        val b = msg(now - 1_000, "you there?")
        // A notification repeats the chat's recent history with each new message.
        val merged = CapturedRules.merge(listOf(a), listOf(a, b), now)
        assertEquals(listOf(b, a), merged)
    }

    @Test fun aCopyWithItsPhotoReplacesOneWithout() {
        val bare = msg(now, "", photo = null)
        val withPhoto = bare.copy(photo = "p1.jpg")
        assertEquals("p1.jpg", CapturedRules.merge(listOf(bare), listOf(withPhoto), now).single().photo)
        assertEquals("p1.jpg", CapturedRules.merge(listOf(withPhoto), listOf(bare), now).single().photo)
    }

    @Test fun pruneByAgeAndCount() {
        val old = msg(now - 31 * CapturedRules.DAY_MS, "old")
        assertTrue(CapturedRules.merge(listOf(old), emptyList(), now).isEmpty())
        val many = (0 until CapturedRules.KEEP_MAX + 50).map { msg(now - it * 1000L, "m$it") }
        val kept = CapturedRules.merge(emptyList(), many, now)
        assertEquals(CapturedRules.KEEP_MAX, kept.size)
        assertEquals("m0", kept.first().text)
    }

    @Test fun smsTheStoreAlreadyHasIsDropped() {
        val m = msg(now, "lunch?")
        assertTrue(CapturedRules.inSms(m, listOf((now + 30_000) to "lunch? ")))
        assertFalse(CapturedRules.inSms(m, listOf((now + 10 * 60_000) to "lunch?")))
        assertFalse(CapturedRules.inSms(m, listOf(now to "dinner?")))
    }

    @Test fun matchByNumberNameOrGroupTitle() {
        val m = msg(now, "x")
        assertTrue(CapturedRules.matches(m, "Sam", emptyList()))
        assertTrue(CapturedRules.matches(m, "Whoever", listOf("(512) 555-0100")))
        assertTrue(CapturedRules.matches(m, "512-555-0100", emptyList()))
        assertFalse(CapturedRules.matches(m, "Alex", listOf("+15125550199")))
        val group = CapturedText("g1", "Climbing crew", true, "Jo", null, now, "x")
        assertTrue(CapturedRules.matches(group, "climbing", emptyList()))
    }

    @Test fun roundTrips() {
        val list = listOf(msg(now, "a\"b\nc", photo = "p.jpg"), msg(now - 1, "mine", sender = null).copy(photoMissing = true))
        assertEquals(list, CapturedRules.decodeAll(CapturedRules.encodeAll(list)))
        assertTrue(CapturedRules.decodeAll("not json").isEmpty())
    }

    @Test fun photosDropOldThenOldestOverBudget() {
        val mb = 1024L * 1024
        val photos = listOf(
            "ancient" to ((now - 8 * CapturedRules.DAY_MS) to mb),
            "a" to ((now - 3000) to 30 * mb),
            "b" to ((now - 2000) to 15 * mb),
            "c" to ((now - 1000) to 15 * mb),
        )
        assertEquals(setOf("ancient", "a"), CapturedRules.photosToDrop(photos, now))
    }
}
