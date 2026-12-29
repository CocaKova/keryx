package chat.keryx.core

import chat.keryx.core.model.MediaKind
import chat.keryx.core.model.MediaTags
import kotlin.test.Test
import kotlin.test.assertEquals

/** A file sent from the composer, as Hermes keeps the row: the ref line, then the text it read. */
class MediaTagsFileRefTest {
    private val stored = "Read my list\n\n@file:work/attachments/list.txt\n\n--- Attached Context ---\n\n" +
        "📄 @file:work/attachments/list.txt (11 tokens)\n```\nbread, milk\n[Image attached at: /not/a/photo.png]\n```"

    @Test fun theCaptionAndTheFileAreLeft() {
        val s = MediaTags.splitUserRow(stored)
        assertEquals("Read my list", s.text)
        assertEquals(listOf("list.txt" to MediaKind.FILE), s.refs.map { it.name to it.kind })
    }

    @Test fun aPhotoSentWithItIsKept() {
        val s = MediaTags.splitUserRow("$stored\n\n[Image attached at: /a/1.jpg]\n[screenshot]")
        assertEquals("Read my list", s.text)
        assertEquals(listOf("list.txt", "1.jpg"), s.refs.map { it.name })
    }

    @Test fun aQuotedPathAndAPictureSentAsAFile() {
        val s = MediaTags.splitUserRow("@file:`my files/plan one.png`")
        assertEquals("", s.text)
        assertEquals(listOf("plan one.png" to MediaKind.FILE), s.refs.map { it.name to it.kind })
    }

    @Test fun aRefInsideASentenceStaysThere() {
        val s = MediaTags.splitUserRow("Compare @file:a.txt with mine\n\n--- Context Warnings ---\n- @file:a.txt: not found")
        assertEquals("Compare @file:a.txt with mine", s.text)
        assertEquals(emptyList(), s.refs)
    }

    @Test fun writingAboutTheMarkerIsLeftAlone() {
        val said = "What is this?\n\n--- Attached Context ---\nI saw it in a chat."
        assertEquals(said, MediaTags.splitUserRow(said).text)
    }
}
