package chat.keryx.core

import chat.keryx.core.model.TextActivity
import chat.keryx.core.model.TextCall
import chat.keryx.core.model.TextRules
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TextToolsTest {
    private fun obj(s: String) = Json.parseToJsonElement(s).jsonObject

    @Test fun aReadCallIsClampedAndDefaulted() {
        val r = assertIs<TextCall.Read>(TextCall.of("s", "c", "keryx_read_texts", obj("""{"contact":" Mom ","days":90,"limit":0}""")))
        assertEquals("Mom", r.contact); assertNull(r.query)
        assertEquals(30, r.days); assertEquals(1, r.limit); assertFalse(r.includeCodes)
        val d = assertIs<TextCall.Read>(TextCall.of("s", "c", "keryx_read_texts", null))
        assertEquals(7, d.days); assertEquals(20, d.limit)
    }

    @Test fun aSendNeedsBothFieldsAndAnIdAndOtherToolsAreNotTexts() {
        val s = assertIs<TextCall.Send>(TextCall.of("s", "c", "keryx_send_text", obj("""{"to":"Mom","body":" on my way "}""")))
        assertEquals("on my way", s.body)
        assertNull(TextCall.of("s", "c", "keryx_send_text", obj("""{"to":"Mom"}""")))
        assertNull(TextCall.of("s", "c", "keryx_send_text", obj("""{"to":"","body":"x"}""")))
        assertNull(TextCall.of("s", "", "keryx_send_text", obj("""{"to":"Mom","body":"x"}""")))
        assertNull(TextCall.of("s", "c", "terminal", obj("""{"command":"ls"}""")))
    }

    @Test fun aDeferredCallThroughToolCallIsPeeled() {
        val wrapped = obj("""{"name":"keryx_send_text","arguments":{"to":"Mom","body":"hi"}}""")
        assertIs<TextCall.Send>(TextCall.of("s", "c", "tool_call", wrapped))
    }

    @Test fun codesAreSpottedAndOrdinaryNumbersAreNot() {
        assertTrue(TextRules.looksLikeCode("Your verification code is 482913"))
        assertTrue(TextRules.looksLikeCode("G-123456 is your Google code"))
        assertTrue(TextRules.looksLikeCode("Use 123-456 to sign in"))
        assertFalse(TextRules.looksLikeCode("Dinner at 7, bring 2 bottles"))
        assertFalse(TextRules.looksLikeCode("The code review is done"))
        assertFalse(TextRules.looksLikeCode("It cost 1,250.00 at the store, use your pin pad"))
    }

    @Test fun numbersCompareByTheirLastTenDigits() {
        assertTrue(TextRules.sameNumber("+1 (512) 555-0100", "5125550100"))
        assertFalse(TextRules.sameNumber("5125550100", "5125550101"))
        assertTrue(TextRules.sameNumber("72345", "72345"))
        assertFalse(TextRules.sameNumber("72345", "5125572345"))
        assertTrue(TextRules.looksLikeNumber("+1 512-555-0100")); assertFalse(TextRules.looksLikeNumber("Mom"))
        assertTrue(TextRules.isShortCode("72345")); assertFalse(TextRules.isShortCode("5125550100"))
    }

    @Test fun cautionsAndTheHourlyCap() {
        assertEquals(TextRules.Caution.SHORT_CODE, TextRules.caution("72345", savedContact = true))
        assertEquals(TextRules.Caution.NOT_A_CONTACT, TextRules.caution("5125550100", savedContact = false))
        assertNull(TextRules.caution("5125550100", savedContact = true))
        val now = 10 * TextRules.HOUR_MS
        assertEquals(10, TextRules.sendsLeft(now, emptyList()))
        assertEquals(1, TextRules.sendsLeft(now, List(9) { now - 1000L * it }))
        assertEquals(10, TextRules.sendsLeft(now, List(9) { now - TextRules.HOUR_MS - it }))
    }

    @Test fun activityRoundTripsAndJunkIsSkipped() {
        val a = TextActivity(5, TextActivity.Kind.SENT, "Mom | home", 1, "sess")
        assertEquals(a, TextActivity.decode(a.encode()))
        assertNull(TextActivity.decode("nope"))
    }
}
