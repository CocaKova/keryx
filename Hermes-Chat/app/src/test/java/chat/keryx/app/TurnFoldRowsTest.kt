package chat.keryx.app

import chat.keryx.app.presentation.ui.components.ChatRenderItem
import chat.keryx.app.presentation.ui.components.TranscriptRow
import chat.keryx.app.presentation.ui.components.foldTranscript
import chat.keryx.core.model.Message
import chat.keryx.core.model.SenderType
import chat.keryx.core.model.TimelineMark
import chat.keryx.core.model.TurnFold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnFoldRowsTest {
    private fun msg(id: String, sender: SenderType, content: String = "x") =
        ChatRenderItem.Single(Message(id = id, roomId = "r", sender = sender, content = content, timestamp = 0L))

    private fun run(id: String) = ChatRenderItem.ToolRun(id = id, entries = emptyList(), reasoning = null)

    @Test fun stepsAboveTheAnswerRideInOneRowAboveIt() {
        // Newest first: answer, two steps, the prompt, an older answer.
        val items = listOf(msg("a", SenderType.HERMES), run("s2"), msg("s1", SenderType.HERMES), msg("p", SenderType.ME), msg("old", SenderType.HERMES))
        val fold = TurnFold(promptId = "p", answerId = "a", stepIds = listOf("s1", "s2"), durationMs = 33_000)
        val rows = foldTranscript(items, listOf(fold))
        assertEquals(listOf("a", "fold:p", "p", "old"), rows.map { it.key })
        val folded = rows[1] as TranscriptRow.Folded
        assertEquals(listOf(1, 2), folded.steps.map { it.second })
        assertEquals(3, (rows[2] as TranscriptRow.Plain).index)
    }

    @Test fun aDividerOrYourMessageEndsTheFold() {
        val mark = ChatRenderItem.Single(
            Message(id = "m", roomId = "r", sender = SenderType.HERMES, content = "", timestamp = 0L, mark = TimelineMark(kind = "note", label = "n")),
        )
        val items = listOf(msg("a", SenderType.HERMES), msg("s2", SenderType.HERMES), mark, msg("s1", SenderType.HERMES), msg("p", SenderType.ME))
        val fold = TurnFold(promptId = "p", answerId = "a", stepIds = listOf("s1", "s2"), durationMs = null)
        val rows = foldTranscript(items, listOf(fold))
        assertEquals(listOf("a", "fold:p", "m", "s1", "p"), rows.map { it.key })
    }

    @Test fun noFoldsLeavesTheListAsItWas() {
        val items = listOf(msg("a", SenderType.HERMES), msg("p", SenderType.ME))
        val rows = foldTranscript(items, emptyList())
        assertTrue(rows.all { it is TranscriptRow.Plain })
        assertEquals(listOf("a", "p"), rows.map { it.key })
    }
}
