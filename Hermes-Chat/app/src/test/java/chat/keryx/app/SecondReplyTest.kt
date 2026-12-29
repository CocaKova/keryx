package chat.keryx.app

import chat.keryx.app.transport.direct.SessionStore
import chat.keryx.core.model.SenderType
import chat.keryx.core.model.ToolCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A steer sent during the agent's last words (12-28). Frames as recorded off a stock Hermes 1.0:
 * one message.start, both replies' deltas, session.usage then agent.step back at 1 between them,
 * and one message.complete that holds only the second reply.
 */
class SecondReplyTest {
    private val long = "Line 1 of a slow answer. Line 2 of a slow answer."
    private val short = "Good morning."

    private fun rows(st: SessionStore) = st.messages.value.filter { it.content.isNotBlank() }.map { it.sender to it.content }
    private val whole = listOf(
        SenderType.ME to "Slow story please", SenderType.HERMES to long,
        SenderType.ME to "Also say hello", SenderType.HERMES to short,
    )

    private fun steeredTurn(): SessionStore {
        val st = SessionStore("s") { it }
        st.localUserMessage("Slow story please")
        Thread.sleep(2) // local ids are the clock
        st.streamStart()
        st.agentStep(1)
        st.streamDelta("Line 1 of a slow answer. ")
        st.steered("Also say hello")
        st.streamDelta("Line 2 of a slow answer.\n\n ")
        return st
    }

    @Test fun bothRepliesStayWithTheSteerBetweenThem() {
        val st = steeredTurn()
        st.usageReported()
        assertTrue(st.agentStep(1))
        st.streamDelta("Good "); st.streamDelta("morning. ")
        st.republish()
        assertEquals("while it streams", whole, rows(st).map { it.first to it.second.trim() })
        st.usageReported()
        st.streamComplete(short, error = false)
        assertEquals("once settled", whole, rows(st))
    }

    @Test fun aGatewayWithoutStepsIsSplitAtTheFinalText() {
        val st = steeredTurn()
        st.streamDelta("Good morning. ")
        st.streamComplete(short, error = false)
        assertEquals(whole, rows(st))
    }

    @Test fun aRetriedCallIsNotASecondReply() {
        val st = SessionStore("s") { it }
        st.streamStart()
        st.agentStep(1)
        st.streamDelta("Line 1 of")
        assertFalse(st.agentStep(1)) // the call dropped: no usage, and it starts over
        st.streamDelta(long)
        st.streamComplete(long, error = false)
        assertEquals(listOf(SenderType.HERMES to long), rows(st))
    }

    @Test fun aSteerAToolResultCarriedStaysWhereItWas() {
        val st = SessionStore("s") { it }
        st.streamStart()
        st.toolStart(ToolCall(toolId = "c1", name = "terminal", context = "ls"))
        st.steered("Also say hello")
        st.toolComplete(ToolCall(toolId = "c1", name = "terminal", context = "ls"))
        st.agentStep(2)
        st.streamDelta("Here it is. Good morning.")
        st.streamComplete(short, error = false)
        assertEquals(listOf(SenderType.ME to "Also say hello", SenderType.HERMES to short), rows(st))
    }
}
