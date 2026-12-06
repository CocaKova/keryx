package chat.keryx.app

import chat.keryx.app.texts.RcsConnectJson
import chat.keryx.app.texts.RcsCookieSpec
import chat.keryx.app.texts.RcsSend
import chat.keryx.app.texts.RcsStep
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Connect Google Messages (3.1): the keryx-stream `/keryx/rcs/...` answers, and turning
 * CookieManager's strings into the field-keyed object the bridge wants. Synthetic values only.
 */
class RcsConnectJsonTest {
    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject

    @Test
    fun `status reads every field and fails soft`() {
        val st = RcsConnectJson.status(obj("""{"available":true,"connected":true,"reads":false,"name":"Pixel","state":"CONNECTED","login_id":"L1"}"""))
        assertTrue(st.available); assertTrue(st.connected); assertFalse(st.reads)
        assertEquals("Pixel", st.name); assertEquals("CONNECTED", st.state); assertEquals("L1", st.loginId)
        assertNull(st.error)

        val bare = RcsConnectJson.status(obj("""{"available":"yes","connected":null}"""))
        assertFalse(bare.available); assertFalse(bare.connected); assertNull(bare.name)
    }

    @Test
    fun `a cookies step carries its page and its cookies`() {
        val step = RcsConnectJson.step(obj("""
            {"type":"cookies","login_id":"L","step_id":"S","instructions":"Sign in",
             "url":"https://accounts.google.com/x",
             "cookies":[
               {"name":"SID","domain":".google.com","required":true,"field":"sid"},
               {"name":"OSID","domain":"messages.google.com","required":false},
               {"name":"HSID","domain":".google.com"},
               {"domain":".google.com"},
               "junk"
             ]}
        """.trimIndent()))
        assertEquals(RcsStep.COOKIES, step.type)
        assertEquals("L", step.loginId); assertEquals("S", step.stepId)
        assertEquals("https://accounts.google.com/x", step.url)
        assertEquals(listOf("SID", "OSID", "HSID"), step.cookies.map { it.name })
        assertEquals("sid", step.cookies[0].field)
        // No field → the name; no "required" → required.
        assertEquals("OSID", step.cookies[1].field)
        assertFalse(step.cookies[1].required)
        assertTrue(step.cookies[2].required)
    }

    @Test
    fun `an emoji step and an unknown one`() {
        val e = RcsConnectJson.step(obj("""{"type":"emoji","login_id":"L","step_id":"E","emoji":"🦊","image_url":"https://x/y.png"}"""))
        assertEquals(RcsStep.EMOJI, e.type); assertEquals("🦊", e.emoji); assertEquals("https://x/y.png", e.imageUrl)
        assertTrue(e.cookies.isEmpty())

        val odd = RcsConnectJson.step(obj("""{"type":"display_and_wait","instructions":"Scan the code"}"""))
        assertEquals("display_and_wait", odd.type); assertEquals("", odd.loginId); assertEquals("Scan the code", odd.instructions)

        assertEquals("", RcsConnectJson.step(obj("{}")).type)
    }

    @Test
    fun `cookie strings parse like CookieManager writes them`() {
        assertEquals(
            mapOf("A" to "1", "B" to "x=y", "C" to "3"),
            RcsConnectJson.parseCookieHeader("A=1; B=x=y;C=3 ; A=dup; =nameless; flag; D="),
        )
        assertTrue(RcsConnectJson.parseCookieHeader(null).isEmpty())
        assertTrue(RcsConnectJson.parseCookieHeader("   ").isEmpty())
    }

    @Test
    fun `each domain is read from the pages that can hold it`() {
        assertEquals(
            listOf("https://www.google.com", "https://accounts.google.com", "https://google.com"),
            RcsConnectJson.urlsFor(".google.com"),
        )
        assertEquals(listOf("https://messages.google.com"), RcsConnectJson.urlsFor("messages.google.com"))
        assertEquals(listOf("https://www.example.org", "https://example.org"), RcsConnectJson.urlsFor(".Example.org"))
    }

    @Test
    fun `collect maps names to fields across jars and says what is missing`() {
        val specs = listOf(
            RcsCookieSpec("SID", ".google.com", required = true, field = "sid"),
            RcsCookieSpec("SAPISID", ".google.com", required = true, field = "SAPISID"),
            RcsCookieSpec("OSID", "messages.google.com", required = true, field = "osid"),
            RcsCookieSpec("NID", ".google.com", required = false, field = "NID"),
        )
        val jars = mapOf(
            "https://www.google.com" to "SID=s1; NID=n1",
            "https://accounts.google.com" to "SAPISID=a1; SID=other",
            "https://messages.google.com" to "OSID=o1",
        )
        val reads = mutableListOf<String>()
        val got = RcsConnectJson.collect(specs) { url -> reads += url; jars[url] }
        assertEquals(mapOf("sid" to "s1", "SAPISID" to "a1", "osid" to "o1", "NID" to "n1"), got)
        assertTrue(RcsConnectJson.missing(specs, got).isEmpty())
        // Each jar is read once however many cookies live in it.
        assertEquals(reads.size, reads.toSet().size)

        val partial = RcsConnectJson.collect(specs) { url -> if (url == "https://www.google.com") "SID=s1" else null }
        assertEquals(mapOf("sid" to "s1"), partial)
        assertEquals(listOf("SAPISID", "OSID"), RcsConnectJson.missing(specs, partial))
    }

    @Test
    fun `the cookies body is ids plus a field-keyed object`() {
        val step = RcsStep(type = RcsStep.COOKIES, loginId = "L", stepId = "S")
        val body = RcsConnectJson.cookiesBody(step, mapOf("sid" to "v1", "osid" to "v2"))
        assertEquals(JsonPrimitive("L"), body["login_id"])
        assertEquals(JsonPrimitive("S"), body["step_id"])
        assertEquals(obj("""{"sid":"v1","osid":"v2"}"""), body["cookies"])
        assertEquals(obj("""{"login_id":"L","step_id":"S"}"""), RcsConnectJson.idsBody(step))
    }

    @Test
    fun `retry as Chrome drops only the embedded markers`() {
        val wv = "Mozilla/5.0 (Linux; Android 16; Pixel 9; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/140.0.0.0 Mobile Safari/537.36"
        assertEquals(
            "Mozilla/5.0 (Linux; Android 16; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36",
            RcsConnectJson.chromeUserAgent(wv),
        )
    }


    @Test
    fun `send answers map to sent, unconfirmed or not sent`() {
        assertEquals(RcsSend.Sent("+15125550100"), RcsConnectJson.send(obj("""{"status":"sent","number":"+15125550100"}""")))
        assertEquals(RcsSend.Unconfirmed, RcsConnectJson.send(obj("""{"status":"unconfirmed"}""")))
        assertEquals(RcsSend.NotSent("no chat"), RcsConnectJson.send(obj("""{"status":"failed","sent":false,"error":"no chat"}""")))
        // Anything unknown is "nothing went": the phone may fall back to SMS only when that's true,
        // and an answer it can't read came from a server that never sent.
        assertTrue(RcsConnectJson.send(obj("""{}""")) is RcsSend.NotSent)
    }

    @Test
    fun `only a failure to connect counts as never reaching the server`() {
        assertTrue(RcsConnectJson.neverConnected(java.net.ConnectException("refused")))
        assertTrue(RcsConnectJson.neverConnected(IllegalStateException("wrapped", java.net.UnknownHostException("x"))))
        assertFalse(RcsConnectJson.neverConnected(java.net.SocketTimeoutException("read timed out")))
        assertFalse(RcsConnectJson.neverConnected(java.io.IOException("unexpected end of stream")))
    }
}
