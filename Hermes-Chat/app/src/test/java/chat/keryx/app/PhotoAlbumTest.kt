package chat.keryx.app

import chat.keryx.app.presentation.ui.components.ALBUM_GAP_MS
import chat.keryx.app.presentation.ui.components.ChatRenderItem
import chat.keryx.app.presentation.ui.components.gatherAlbums
import chat.keryx.core.model.MediaKind
import chat.keryx.core.model.Message
import chat.keryx.core.model.SenderType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The photo stack (3.2, docs/FEEL.md): which photos fold into one stack and which stay apart. */
class PhotoAlbumTest {

    private val t0 = 1_700_000_000_000L

    private fun photo(id: String, at: Long, from: SenderType = SenderType.ME, caption: String = "") =
        Message(id, "!r", from, caption, at, mediaKind = MediaKind.IMAGE, fileName = "$id.jpg")

    private fun words(id: String, at: Long) = Message(id, "!r", SenderType.ME, "look at these", at)

    /** Newest first, as the chat list holds them. */
    private fun items(vararg oldestFirst: Message) = oldestFirst.reversed().map { ChatRenderItem.Single(it) }

    @Test
    fun photosSentTogetherFormOneStackOldestFirst() {
        val out = gatherAlbums(items(photo("a", t0), photo("b", t0 + 1_000), photo("c", t0 + 2_000)))
        assertEquals(1, out.size)
        val album = out.single() as ChatRenderItem.Album
        assertEquals(listOf("a", "b", "c"), album.photos.map { it.id })
        // The stack keeps the key its first photo had alone, so the row morphs instead of re-entering.
        assertEquals("a", album.key)
    }

    @Test
    fun aSinglePhotoStaysABubble() {
        val input = items(words("w", t0), photo("a", t0 + 1_000))
        assertSame(input, gatherAlbums(input))
    }

    @Test
    fun wordsBetweenPhotosKeepThemApart() {
        val out = gatherAlbums(items(photo("a", t0), words("w", t0 + 500), photo("b", t0 + 1_000)))
        assertEquals(3, out.size)
        assertTrue(out.all { it is ChatRenderItem.Single })
    }

    @Test
    fun aCaptionedPhotoIsItsOwnBubble() {
        val out = gatherAlbums(items(photo("a", t0), photo("b", t0 + 1_000, caption = "this one"), photo("c", t0 + 2_000)))
        assertEquals(listOf("c", "b", "a"), out.map { it.key })
        assertTrue(out.none { it is ChatRenderItem.Album })
    }

    @Test
    fun aFilenameBodyIsNotACaption() {
        val out = gatherAlbums(items(photo("a", t0, caption = "a.jpg"), photo("b", t0 + 1_000, caption = "b.jpg")))
        assertTrue(out.single() is ChatRenderItem.Album)
    }

    @Test
    fun differentSendersAreDifferentStacks() {
        val out = gatherAlbums(
            items(
                photo("a", t0), photo("b", t0 + 1_000),
                photo("x", t0 + 2_000, from = SenderType.HERMES), photo("y", t0 + 3_000, from = SenderType.HERMES),
            ),
        )
        assertEquals(2, out.size)
        assertEquals(listOf("x", "y"), (out[0] as ChatRenderItem.Album).photos.map { it.id })
        assertEquals(listOf("a", "b"), (out[1] as ChatRenderItem.Album).photos.map { it.id })
    }

    @Test
    fun aLongPauseStartsANewStack() {
        val later = t0 + 1_000 + ALBUM_GAP_MS + 5_000
        val out = gatherAlbums(items(photo("a", t0), photo("b", t0 + 1_000), photo("c", later), photo("d", later + 1_000)))
        assertEquals(listOf("c", "a"), out.map { it.key })
        assertTrue(out.all { it is ChatRenderItem.Album })
    }

    @Test
    fun otherRowsPassThroughInPlace() {
        val day = ChatRenderItem.DayHeader(t0, "2023-11-14")
        val input = items(photo("a", t0), photo("b", t0 + 1_000)) + day
        val out = gatherAlbums(input)
        assertEquals(2, out.size)
        assertTrue(out[0] is ChatRenderItem.Album)
        assertSame(day, out[1])
    }
}
