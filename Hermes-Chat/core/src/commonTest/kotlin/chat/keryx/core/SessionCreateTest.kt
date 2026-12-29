package chat.keryx.core

import chat.keryx.core.protocol.SessionCreate
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

class SessionCreateTest {
    private val base = buildJsonObject { put("cwd", JsonPrimitive("/home/x")) }
    private val client = buildJsonObject { put("name", JsonPrimitive("keryx")) }

    private fun shapes(a: List<SessionCreate.Attempt>) = a.map { it.source to it.client }

    @Test fun phoneChatSaysTuiFirst() {
        val first = SessionCreate.attempts(base, client, sendSource = true, sendClient = true).first()
        assertEquals(JsonPrimitive("tui"), first.params["source"])
        assertEquals(client, first.params["client"])
        assertEquals(JsonPrimitive("/home/x"), first.params["cwd"])
    }

    @Test fun refusalsDropTheNewestKeyFirstAndEndBare() {
        val tries = SessionCreate.attempts(base, client, sendSource = true, sendClient = true)
        assertEquals(listOf(true to true, false to true, true to false, false to false), shapes(tries))
        assertEquals(base, tries.last().params)
    }

    @Test fun learnedRefusalsAreNotSentAgain() {
        assertEquals(listOf(false to true, false to false),
            shapes(SessionCreate.attempts(base, client, sendSource = false, sendClient = true)))
        assertEquals(listOf(true to false, false to false),
            shapes(SessionCreate.attempts(base, client, sendSource = true, sendClient = false)))
        assertEquals(listOf(false to false),
            shapes(SessionCreate.attempts(base, client, sendSource = false, sendClient = false)))
    }

    @Test fun noIdentityMeansNoClientKey() {
        assertEquals(listOf(true to false, false to false),
            shapes(SessionCreate.attempts(base, null, sendSource = true, sendClient = true)))
    }

    @Test fun anExplicitSourceIsKept() {
        val own = buildJsonObject { put("source", JsonPrimitive("oneshot")) }
        val tries = SessionCreate.attempts(own, null, sendSource = true, sendClient = true)
        assertEquals(1, tries.size)
        assertEquals(JsonPrimitive("oneshot"), tries.single().params["source"])
    }
}
