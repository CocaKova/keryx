package chat.keryx.app

import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.app.presentation.ChatViewModel.PendingSend
import chat.keryx.core.model.Message
import chat.keryx.core.model.SenderType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the bubble shown at the tap on Send gives way to the message's own row. */
class PendingLandedTest {
    private fun row(id: String, from: SenderType, text: String) =
        Message(id = id, roomId = "r", sender = from, content = text, timestamp = 1L)

    @Test fun anAnswerAlreadyUnderMyMessageDoesNotHideIt() {
        val msgs = listOf(row("1", SenderType.ME, "hello"), row("2", SenderType.HERMES, "Good mor"))
        assertTrue(ChatViewModel.pendingLanded(msgs, PendingSend("r", "hello", 1L)))
    }

    @Test fun theSameWordsSentAgainWaitForTheirOwnRow() {
        val before = listOf(row("1", SenderType.ME, "yes"), row("2", SenderType.HERMES, "Done."))
        val pending = PendingSend("r", "yes", 1L, afterId = "1")
        assertFalse(ChatViewModel.pendingLanded(before, pending))
        assertTrue(ChatViewModel.pendingLanded(before + row("3", SenderType.ME, "yes"), pending))
    }

    @Test fun anotherRoomsRowIsNotIt() {
        assertFalse(ChatViewModel.pendingLanded(listOf(row("1", SenderType.ME, "hello")), PendingSend("other", "hello", 1L)))
    }
}
