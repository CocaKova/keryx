package chat.keryx.core.preview

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PreviewNetTest {
    private fun ip(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
    private fun v6(vararg words: Int) = ByteArray(16) { i -> (words[i / 2] shr (if (i % 2 == 0) 8 else 0)).toByte() }

    @Test
    fun `a public https host on its usual port`() {
        assertTrue(PreviewNet.allows("https", "cdn.example.com", 443))
        assertTrue(PreviewNet.allows("HTTPS", "CDN.Example.com.", 443))
    }

    @Test
    fun `everything nearer is refused by name`() {
        assertFalse(PreviewNet.allows("http", "cdn.example.com", 80))
        assertFalse(PreviewNet.allows("https", "cdn.example.com", 8443))
        for (h in listOf("localhost", "router", "nas.local", "box.lan", "host.example-net.ts.net", "x.home.arpa", "a.internal", "10.0.0.1",
            "127.1", "0x7f.0.0.1", "1.2.3.0x4", "[::1]", "::1", "", ".", "x.onion"))
            assertFalse(PreviewNet.allows("https", h, 443), h)
    }

    @Test
    fun `the gateway is refused even on a public name`() {
        assertFalse(PreviewNet.allows("https", "agent.example.org", 443, setOf("Agent.example.org")))
        assertTrue(PreviewNet.allows("https", "cdn.example.org", 443, setOf("agent.example.org")))
    }

    @Test
    fun `addresses at home are not public`() {
        for (a in listOf(ip(10, 0, 0, 1), ip(127, 0, 0, 1), ip(192, 168, 1, 1), ip(172, 16, 0, 1), ip(172, 31, 9, 9), ip(100, 64, 0, 1),
            ip(100, 127, 1, 1), ip(169, 254, 169, 254), ip(0, 0, 0, 0), ip(224, 0, 0, 1), ip(255, 255, 255, 255)))
            assertFalse(PreviewNet.isPublic(a), a.joinToString("."))
        for (a in listOf(ip(1, 1, 1, 1), ip(172, 32, 0, 1), ip(100, 128, 0, 1), ip(192, 169, 0, 1)))
            assertTrue(PreviewNet.isPublic(a), a.joinToString("."))
        assertFalse(PreviewNet.isPublic(ByteArray(0)))
    }

    @Test
    fun `nor by way of ipv6`() {
        assertTrue(PreviewNet.isPublic(v6(0x2606, 0x4700, 0, 0, 0, 0, 0, 1)))
        assertFalse(PreviewNet.isPublic(v6(0, 0, 0, 0, 0, 0, 0, 1)))
        assertFalse(PreviewNet.isPublic(v6(0xfe80, 0, 0, 0, 0, 0, 0, 1)))
        assertFalse(PreviewNet.isPublic(v6(0xfd00, 0, 0, 0, 0, 0, 0, 1)))
        assertFalse(PreviewNet.isPublic(v6(0, 0, 0, 0, 0, 0xffff, 0xc0a8, 0x0101)))
        // A carrier's translation prefix is judged by the address inside it.
        assertFalse(PreviewNet.isPublic(v6(0x64, 0xff9b, 0, 0, 0, 0, 0xc0a8, 0x0101)))
        assertTrue(PreviewNet.isPublic(v6(0x64, 0xff9b, 0, 0, 0, 0, 0x0101, 0x0101)))
        assertFalse(PreviewNet.isPublic(v6(0x2002, 0xc0a8, 0x0101, 0, 0, 0, 0, 1)))
    }
}
