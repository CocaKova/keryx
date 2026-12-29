package chat.keryx.core

import chat.keryx.core.model.DisplayKind
import chat.keryx.core.model.ErrorKind
import chat.keryx.core.model.SenderType
import chat.keryx.core.protocol.MessageRows
import chat.keryx.core.protocol.TranscriptBuilder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Hermes 1.0's stored-row shapes off `GET /api/sessions/{id}/messages`, shaped like the server's
 * own projection (hermes_cli/web_routers/sessions.py `_project_for_display`).
 */
class HermesOneRowsTest {

    private fun page(vararg rows: String, pagination: String = """{"limit":120,"offset":0,"order":"latest","returned":0}""") =
        """{"session_id":"s1","profile":"default","messages":[${rows.joinToString(",")}],"pagination":$pagination}"""

    private val ask = """{"id":10,"role":"user","content":"do the thing","timestamp":1765000000.5}"""

    private val failedTurn = """{"id":11,"role":"assistant","content":"Your request was not processed. Send it again if you still want me to carry it out.",
        "timestamp":1765000003.0,"display_kind":"failed_turn",
        "display_metadata":{"error":"Context length exceeded: 140000 > 128000",
        "error_surface":{"layer":"provider","code":"context_overflow","retryable":false,"provider":"openrouter","model":"some/model"}}}"""

    @Test
    fun aFailedTurnReloadsAsAFailure_notAsTheAgentSpeaking() {
        val rows = MessageRows.parse(page(ask, failedTurn))
        assertEquals(DisplayKind.FAILED_TURN, rows[1].displayKind)
        val f = assertNotNull(rows[1].failure)
        assertEquals("context_overflow", f.code)
        assertEquals("openrouter", f.provider)
        assertEquals(ErrorKind.CONTEXT_FULL, f.kind)
        val msgs = TranscriptBuilder.build("s1", rows)
        val card = msgs.single { it.id == "11" }
        assertEquals(SenderType.SYSTEM, card.sender)
        assertEquals("Context length exceeded: 140000 > 128000", card.content)
        assertEquals("context_overflow", card.failure?.code)
        assertTrue(msgs.none { it.sender == SenderType.HERMES && it.content.startsWith("Your request was not processed") })
    }

    @Test
    fun anUntypedBoundaryNoticeIsStillAFailedTurn() {
        val old = """{"id":12,"role":"assistant","content":"This turn did not complete. Some actions may already have run; verify their effects before resending.","timestamp":1}"""
        val row = MessageRows.parse(page(old)).single()
        assertEquals(DisplayKind.FAILED_TURN, row.displayKind)
        val msg = TranscriptBuilder.build("s1", listOf(row)).single()
        assertEquals(SenderType.SYSTEM, msg.sender)
        assertNotNull(msg.failure)
        // A real reply that merely quotes the notice inside more text stays a reply.
        val quoting = """{"id":13,"role":"assistant","content":"You saw: Your request was not processed. Send it again if you still want me to carry it out. That was a blip.","timestamp":1}"""
        val r2 = MessageRows.parse(page(quoting)).single()
        assertNull(r2.displayKind)
        assertEquals(SenderType.HERMES, TranscriptBuilder.build("s1", listOf(r2)).single().sender)
    }

    @Test
    fun displayContentWinsForAWithheldPrompt() {
        val withheld = """{"id":20,"role":"user","content":"[message withheld by a plugin]","display_content":"what I actually typed","timestamp":1}"""
        val msg = TranscriptBuilder.build("s1", MessageRows.parse(page(withheld))).single()
        assertEquals(SenderType.ME, msg.sender)
        assertEquals("what I actually typed", msg.content)
    }

    @Test
    fun aSteerShowsItsOwnWords_fromDisplayContent() {
        val steer = """{"id":21,"role":"user","display_kind":"steer",
            "content":"[OUT-OF-BAND USER MESSAGE — the turn's opening prompt is restated here]\nopening prompt\n[/OUT-OF-BAND USER MESSAGE]",
            "display_content":"use the smaller file","timestamp":1}"""
        val msg = TranscriptBuilder.build("s1", MessageRows.parse(page(steer))).single()
        assertEquals("use the smaller file", msg.content)
        assertEquals(SenderType.ME, msg.sender)
    }

    @Test
    fun aRefusedPromptCarriesItsNotice() {
        val refused = """{"id":30,"role":"user","content":"something the filter disliked","timestamp":1,
            "display_kind":"content_refused",
            "display_metadata":{"content_refused":{"notice":"This message was refused by the model's safety filter — try a different query."}}}"""
        val row = MessageRows.parse(page(refused)).single()
        assertEquals(DisplayKind.CONTENT_REFUSED, row.displayKind)
        val msg = TranscriptBuilder.build("s1", listOf(row)).single()
        assertEquals(SenderType.ME, msg.sender)
        assertEquals("something the filter disliked", msg.content)
        assertTrue(msg.refusedNotice!!.startsWith("This message was refused"))
        // A refused row whose metadata lost the notice still gets Hermes' words.
        val bare = """{"id":31,"role":"user","content":"x","timestamp":1,"display_kind":"content_refused"}"""
        assertEquals(MessageRows.DEFAULT_REFUSED_NOTICE, MessageRows.parse(page(bare)).single().refusedNotice)
    }

    @Test
    fun ordinaryRowsCarryNoneOfIt() {
        val rows = MessageRows.parse(page(ask, """{"id":14,"role":"assistant","content":"done","timestamp":2}"""))
        rows.forEach { assertNull(it.failure); assertNull(it.refusedNotice); assertNull(it.displayContent) }
        val msgs = TranscriptBuilder.build("s1", rows)
        assertEquals(listOf(SenderType.ME, SenderType.HERMES), msgs.map { it.sender })
        assertNull(msgs[0].refusedNotice)
    }

    @Test
    fun theCursorIsReadWhenTheServerPagesByCursor() {
        val p = MessageRows.page(page(ask, pagination = """{"limit":120,"offset":0,"order":"latest","returned":1,"has_more":true,"next_cursor":"abc.def"}"""))
        assertTrue(p.cursorPaging)
        assertEquals("abc.def", p.nextCursor)
        assertEquals(true, p.hasMore)
        // The start of the chat: the key is there, the cursor is null.
        val end = MessageRows.page(page(ask, pagination = """{"has_more":false,"next_cursor":null}"""))
        assertTrue(end.cursorPaging)
        assertNull(end.nextCursor)
        assertEquals(false, end.hasMore)
        // An older gateway: no cursor key at all, so offset paging stays.
        val old = MessageRows.page(page(ask))
        assertFalse(old.cursorPaging)
        assertNull(old.hasMore)
    }
}
