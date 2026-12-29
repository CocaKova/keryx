package chat.keryx.core

import chat.keryx.core.protocol.LiveQuote
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LiveQuoteTest {

    private val warning = "> [!WARNING]\n> **\$2,050 isn't your complete income.** Stripe `wasn't` checked. See [the note](https://x.dev/a) for **more**."

    @Test
    fun `other paragraphs are not its business`() {
        assertNull(LiveQuote.source("plain **bold"))
        assertNull(LiveQuote.source("a > b"))
        assertNull(LiveQuote.source("- > item"))
        assertNull(LiveQuote.source(""))
    }

    @Test
    fun `the header waits for the first word`() {
        for (s in listOf(">", "> ", "> [", "> [!", "> [!WARN", "> [!WARNING]", "> [!WARNING]\n", "> [!WARNING]\n>", "> [!WARNING]\n> ")) {
            assertEquals("", LiveQuote.source(s), s)
        }
        assertEquals("> [!WARNING]\n> S", LiveQuote.source("> [!WARNING]\n> S"))
    }

    @Test
    fun `open marks are closed as it types`() {
        assertEquals("> **still typ**", LiveQuote.source("> **still typ"))
        assertEquals("> **still**", LiveQuote.source("> **still "))
        assertEquals("> **still**", LiveQuote.source("> **still*"))
        assertEquals("> so", LiveQuote.source("> so **"))
        assertEquals("> run `val x`", LiveQuote.source("> run `val x"))
        assertEquals("> run", LiveQuote.source("> run `"))
        assertEquals("> **run `x`**", LiveQuote.source("> **run `x"))
        assertEquals("> see docs", LiveQuote.source("> see [docs](https://x.de"))
        assertEquals("> **a** b", LiveQuote.source("> **a** b"))
    }

    @Test
    fun `every length of a real warning is drawable and keeps its header`() {
        for (n in 1..warning.length) {
            val out = assertNotNull(LiveQuote.source(warning.substring(0, n)), "at $n")
            if (out.isEmpty()) continue
            assertEquals("> [!WARNING]", out.lines().first(), "at $n")
            assertEquals(0, Regex("""\*\*""").findAll(out).count() % 2, "at $n: $out")
            assertEquals(0, out.count { it == '`' } % 2, "at $n: $out")
            assertFalse(out.endsWith("***"), "at $n: $out")
        }
        assertEquals(warning, LiveQuote.source(warning))
    }

    @Test
    fun `a second paragraph inside the box stays in it`() {
        assertEquals("> [!NOTE]\n> One.\n>\n> **Tw**", LiveQuote.source("> [!NOTE]\n> One.\n>\n> **Tw"))
        assertEquals("> [!NOTE]\n> One.", LiveQuote.source("> [!NOTE]\n> One.\n>\n>"))
    }
}
