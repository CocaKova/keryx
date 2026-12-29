package chat.keryx.app

import chat.keryx.app.transport.direct.GatewayRpc
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Requests wait for the socket's handshake instead of racing it — but only on a client that is
 * trying to connect. One that was never connected (or was closed) fails at once, as before,
 * instead of hanging its caller for the wait.
 */
class GatewayGateTest {

    private fun rpc() = GatewayRpc("http://gateway.invalid:9119", credentialQuery = { "token=x" })

    @Test
    fun aClientThatIsNotConnectingFailsFast() = runTest {
        for (method in listOf("session.info", "prompt.submit", "client.capabilities")) {
            try {
                rpc().request(method)
                fail("$method went out on a client with no socket")
            } catch (e: IllegalStateException) {
                assertTrue(e.message.orEmpty().contains("not connected"))
            }
        }
    }

    @Test
    fun aClosedClientFailsFast() = runTest {
        val r = rpc()
        r.close()
        try {
            r.request("session.resume")
            fail("a closed client sent a request")
        } catch (e: IllegalStateException) {
            assertTrue(e.message.orEmpty().contains("not connected"))
        }
    }

    @Test
    fun eachSendGetsItsOwnSubmissionId() {
        val r = rpc()
        assertNotEquals(r.newSubmissionId(), r.newSubmissionId())
    }
}
