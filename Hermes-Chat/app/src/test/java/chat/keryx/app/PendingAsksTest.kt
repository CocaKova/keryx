package chat.keryx.app

import chat.keryx.app.transport.direct.GatewayRpc
import chat.keryx.app.transport.direct.PendingAsks
import chat.keryx.core.model.ApprovalRequest
import chat.keryx.core.model.BlockingKind
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingAsksTest {
    private fun approval(rid: String) = ApprovalRequest("rm -rf build", "clean", listOf("once", "deny"), requestId = rid)
    private fun req(id: String, method: String, vararg kv: Pair<String, String>) =
        GatewayRpc.ServerRequest(id, method, buildJsonObject { kv.forEach { (k, v) -> put(k, JsonPrimitive(v)) } })

    @Test
    fun `a card shows in its session and in the shade, and clearing it empties the shade`() {
        val asks = PendingAsks { null }
        asks.setApproval("s1", approval("a1"))
        assertEquals("a1", asks.approval("s1").value?.requestId)
        assertEquals("a1", asks.shade().value["s1"]?.approval?.requestId)
        asks.setApproval("s1", null)
        assertTrue(asks.shade().value.isEmpty())
    }

    @Test
    fun `a withdrawn request takes down only the card wearing its id`() {
        val asks = PendingAsks { null }
        asks.onServerRequest(req("srq-1", "sudo"), "s1")
        asks.withdraw("s1", "srq-old")
        assertEquals(BlockingKind.SUDO, asks.blocking("s1").value?.kind)
        asks.withdraw("s1", "srq-1")
        assertNull(asks.blocking("s1").value)
    }

    @Test
    fun `a compaction fork carries the card and the shade entry to the continuation`() {
        val asks = PendingAsks { null }
        asks.onServerRequest(req("srq-2", "clarify", "question" to "Which branch?"), "old")
        asks.rotate("old", "new")
        assertEquals("Which branch?", asks.blocking("new").value?.prompt)
        assertEquals(setOf("new"), asks.shade().value.keys)
    }

    @Test
    fun `approval cancelled clears the session's card and any card filed under a listed id`() {
        val asks = PendingAsks { null }
        asks.setApproval("s1", approval("a1"))
        asks.setApproval("s2", approval("a2"))
        asks.setApproval("s3", approval("a3"))
        asks.approvalsCancelled("s1", setOf("a2"))
        assertNull(asks.approval("s1").value)
        assertNull(asks.approval("s2").value)
        assertEquals("a3", asks.approval("s3").value?.requestId)
        asks.clear()
        assertNull(asks.approval("s3").value)
        assertTrue(asks.shade().value.isEmpty())
    }

    @Test
    fun `a sudo ask carries the command it is for, and an old gateway's bare ask still lands`() {
        val asks = PendingAsks { null }
        asks.onServerRequest(req("srq-3", "sudo", "command" to "sudo apt-get install -y ffmpeg"), "s1")
        assertEquals("sudo apt-get install -y ffmpeg", asks.blocking("s1").value?.command)
        asks.onServerRequest(req("srq-4", "sudo"), "s2")
        assertEquals(BlockingKind.SUDO, asks.blocking("s2").value?.kind)
        assertEquals("", asks.blocking("s2").value?.command)
    }

    private fun prompt(kind: String, id: String, gen: Int, vararg kv: Pair<String, String>) = buildJsonObject {
        put("kind", JsonPrimitive(kind)); put("prompt_id", JsonPrimitive(id)); put("execution_generation", JsonPrimitive(gen))
        kv.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
    }

    @Test
    fun `a Hermes 1_0 clarify prompt is filed under its prompt id with its generation`() {
        val asks = PendingAsks { null }
        asks.onLegacyEvent("clarify.request", "s1", prompt("clarify", "p1", 3, "question" to "Open the page?"))
        assertEquals("p1", asks.blocking("s1").value?.requestId)
        assertEquals("Open the page?", asks.blocking("s1").value?.prompt)
        assertEquals(3, asks.promptGeneration("p1"))
    }

    @Test
    fun `a server request for the same ask does not replace the prompt card`() {
        val asks = PendingAsks { null }
        asks.onLegacyEvent("clarify.request", "s1", prompt("clarify", "p1", 1, "question" to "Q"))
        asks.onServerRequest(req("srq-9", "clarify", "question" to "Q"), "s1")
        assertEquals("p1", asks.blocking("s1").value?.requestId)
    }

    @Test
    fun `a settled prompt takes its card down and forgets the generation`() {
        val asks = PendingAsks { null }
        asks.onLegacyEvent("approval.request", "s1", prompt("approval", "a9", 2, "command" to "ls"))
        assertEquals("a9", asks.approval("s1").value?.requestId)
        asks.onLegacyEvent("approval.settled", "s1", buildJsonObject {
            put("prompt_id", JsonPrimitive("a9")); put("execution_generation", JsonPrimitive(2))
        })
        assertNull(asks.approval("s1").value)
        assertNull(asks.promptGeneration("a9"))
    }
}
