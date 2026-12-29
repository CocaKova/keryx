package chat.keryx.app

import chat.keryx.app.data.archive.ArchiveIndexer
import chat.keryx.app.data.archive.ArchiveStore
import chat.keryx.core.protocol.MessageParser
import chat.keryx.app.presentation.ui.components.snippetRanges
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArchiveQueryTest {

    @Test
    fun `blank input builds no query`() {
        assertNull(ArchiveStore.buildMatchQuery(""))
        assertNull(ArchiveStore.buildMatchQuery("   "))
    }

    @Test
    fun `single word becomes a prefix query`() {
        assertEquals("\"palworld*\"", ArchiveStore.buildMatchQuery("palworld"))
    }

    @Test
    fun `only the last word gets the prefix star`() {
        assertEquals("\"server\" \"boot*\"", ArchiveStore.buildMatchQuery("server boot"))
    }

    @Test
    fun `quotes in input cannot break the match expression`() {
        assertEquals("\"say*\"", ArchiveStore.buildMatchQuery("\"say\""))
    }

    @Test
    fun `extra whitespace is collapsed`() {
        assertEquals("\"a\" \"b*\"", ArchiveStore.buildMatchQuery("  a   b  "))
    }

    @Test
    fun `snippet markers become highlight ranges`() {
        val (plain, ranges) = snippetRanges("…the ⟪palworld⟫ server is ⟪up⟫…")
        assertEquals("…the palworld server is up…", plain)
        assertEquals(2, ranges.size)
        assertEquals("palworld", plain.substring(ranges[0].first, ranges[0].last + 1))
        assertEquals("up", plain.substring(ranges[1].first, ranges[1].last + 1))
    }

    @Test
    fun `snippet without markers passes through`() {
        val (plain, ranges) = snippetRanges("no markers here")
        assertEquals("no markers here", plain)
        assertEquals(0, ranges.size)
    }

    @Test
    fun `remembered lines drop the markdown the bubble renders away`() {
        val (plain, ranges) = snippetRanges("the disk was **⟪full⟫**, see `df -h`")
        assertEquals("the disk was full, see df -h", plain)
        assertEquals(listOf(13 until 17), ranges)
    }

    @Test
    fun `unbalanced end marker is ignored`() {
        val (plain, ranges) = snippetRanges("odd⟫ text")
        assertEquals("odd text", plain)
        assertEquals(0, ranges.size)
    }

    // --- searchableText: the index carries the answer, never the machinery ---

    @Test
    fun `tool call innards stay out of the index`() {
        val body = "⚙️ graphiti_forget: \"User should still have keys\"\n" +
            "⚙️ terminal: `rm -rf /tmp/scratch`\n" +
            "Done — the stale memory is gone."
        val indexed = ArchiveIndexer.searchableText(body, fromMe = false)
        assertEquals("Done — the stale memory is gone.", indexed)
    }

    @Test
    fun `plain prose passes through whole`() {
        val body = "The Palworld server is up on 192.168.1.50."
        assertEquals(body, ArchiveIndexer.searchableText(body, fromMe = false))
    }

    @Test
    fun `own messages are never stripped`() {
        val body = "⚙️ terminal: \"this is me quoting a tool line\""
        assertEquals(body, ArchiveIndexer.searchableText(body, fromMe = true))
    }

    @Test
    fun `table content stays searchable when chrome is present`() {
        val body = "⚙️ vault_list: \"all\"\n" +
            "| Name | Kind |\n|---|---|\n| Palworld | Login |\n" +
            "Two entries found."
        val indexed = ArchiveIndexer.searchableText(body, fromMe = false)
        assert(indexed.contains("Palworld")) { "table cells should stay searchable: $indexed" }
        assert(indexed.contains("Two entries found."))
        assert(!indexed.contains("vault_list"))
    }

    // --- indexableEntries: the chat's grouping decides what search can find ---
    // Regression fixtures are real leaked shapes pulled from the on-device index on 07-31:
    // edited progress messages whose final body is a bare check-in/tool line that the strict
    // tool regexes reject ("⚙️ computer_use...", "⏰ Scheduling create"), which therefore parsed
    // as prose. Grouped with their tool-bearing neighbors they fold into the run — and stay out.

    private fun msg(id: String, content: String, me: Boolean = false, ts: Long = 1L) =
        chat.keryx.core.model.Message(
            id = id,
            roomId = "!room:x",
            sender = if (me) chat.keryx.core.model.SenderType.ME
            else chat.keryx.core.model.SenderType.HERMES,
            content = content,
            timestamp = ts,
            senderId = if (me) "@sam:x" else "@hermes:x",
        )

    @Test
    fun `progress lines inside a tool run stay out of the index`() {
        // newest-first, as the backwards walk delivers them; the progress line sits BETWEEN
        // tool messages, exactly as the leaked rows did in the real timeline.
        val block = listOf(
            msg("e4", "Done — the audit script is fixed and scheduled.", ts = 4),
            msg("e3", "⚙️ brain_store: \"audit fixed\"", ts = 3),
            msg("e2", "⚙️ computer_use...", ts = 2),
            msg("e1", "⚙️ graphiti_forget: \"stale entry\"", ts = 1),
        )
        val bodies = ArchiveIndexer.indexableEntries(block).map { it.body }
        assert(bodies.any { it.contains("audit script is fixed") }) { "answer must be indexed: $bodies" }
        assert(bodies.none { it.contains("computer_use") }) { "progress line leaked: $bodies" }
        assert(bodies.none { it.contains("graphiti_forget") }) { "tool call leaked: $bodies" }
    }

    @Test
    fun `standalone checkin message stays out even without tool neighbors`() {
        val block = listOf(msg("e1", "⏰ Scheduling create"))
        assert(ArchiveIndexer.indexableEntries(block).isEmpty())
    }

    @Test
    fun `truncated tool lines parse as tool calls and stay out`() {
        // The gateway's edited progress message can settle on `⚙️ name...` — no colon, no args.
        val call = MessageParser.parse("⚙️ brain_store...", cacheable = false)
            .filterIsInstance<MessageParser.Segment.Tools>().single().calls.single()
        assertEquals("brain_store", call.name)
        // With a repeat marker too.
        assert(
            MessageParser.parse("⚙️ computer_use… (×2)", cacheable = false)
                .any { it is MessageParser.Segment.Tools }
        )
        // Prose guard: trailing-off words are not tools.
        assert(
            MessageParser.parse("🔥 nice...", cacheable = false)
                .none { it is MessageParser.Segment.Tools }
        )
        // Standalone in a block → a one-call run, not a bubble → not indexed.
        assert(ArchiveIndexer.indexableEntries(listOf(msg("e1", "⚙️ brain_store..."))).isEmpty())
    }

    @Test
    fun `plain conversation indexes both sides`() {
        val block = listOf(
            msg("e2", "The server is back up.", ts = 2),
            msg("e1", "can you restart the palworld server", me = true, ts = 1),
        )
        val bodies = ArchiveIndexer.indexableEntries(block).map { it.body }
        assertEquals(2, bodies.size)
    }

    // --- who said it: the direct door names nobody, so search showed a blank face and " · chat" ---

    @Test
    fun `a direct door's messages are filed with their speaker`() {
        fun direct(id: String, me: Boolean, name: String = "") = msg(id, "hello $id", me).copy(senderId = "", senderName = name)
        val by = ArchiveIndexer.indexableEntries(
            listOf(direct("e3", me = false, name = "Quill"), direct("e2", me = false), direct("e1", me = true)),
        ).associate { it.eventId to it.sender }
        assertEquals(mapOf("e1" to ArchiveStore.SELF, "e2" to ArchiveStore.AGENT, "e3" to "Quill"), by)
    }

    @Test
    fun `a matrix message keeps its own id`() {
        assertEquals("@hermes:x", ArchiveStore.speakerOf(msg("e1", "hello")))
    }

    @Test
    fun `every speaker has a name to show`() {
        fun label(s: String) = chat.keryx.app.presentation.ui.components.senderLabel(s, "@sam:x", "You", "Agent")
        assertEquals(listOf("You", "You", "Agent", "Quill", "bob"), listOf("@sam:x", ArchiveStore.SELF, ArchiveStore.AGENT, "Quill", "@bob:x").map(::label))
    }
}
