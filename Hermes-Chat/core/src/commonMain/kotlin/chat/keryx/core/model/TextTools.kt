package chat.keryx.core.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Texts (3.1): the agent reading and sending the user's text messages, through keryx-stream's
 * `keryx_read_texts` / `keryx_send_text` (phone.py). The phone holds every decision — the two
 * switches in Settings, the permission, the tap on Send — and this file holds the rules those
 * decisions use: what a call asked for, what looks like a one-time code, which numbers deserve
 * a second look, and how many sends an hour is too many. The app does the Android parts.
 */
sealed class TextCall {
    abstract val sessionId: String
    abstract val callId: String

    data class Read(
        override val sessionId: String,
        override val callId: String,
        val contact: String?,
        val query: String?,
        val days: Int,
        val limit: Int,
        val includeCodes: Boolean,
        /** Hand the agent the photos among the results (RCS photos Keryx kept), up to [CapturedRules.PHOTOS_PER_READ]. */
        val includePhotos: Boolean = false,
    ) : TextCall()

    data class Send(
        override val sessionId: String,
        override val callId: String,
        val to: String,
        val body: String,
    ) : TextCall()

    companion object {
        const val READ_TOOL = "keryx_read_texts"
        const val SEND_TOOL = "keryx_send_text"

        /** The text call a `tool.start` describes, if it is one (a deferred tool's `tool_call` bridge peeled first). */
        fun of(sessionId: String, toolId: String?, name: String?, args: JsonObject?): TextCall? {
            if (toolId.isNullOrBlank()) return null
            val wire = ToolWire.unwrap(name.orEmpty(), args)
            val a = wire.args ?: JsonObject(emptyMap())
            fun str(k: String) = (a[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            fun int(k: String) = (a[k] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() }
            return when (wire.name) {
                READ_TOOL -> Read(
                    sessionId, toolId,
                    contact = str("contact"), query = str("query"),
                    days = (int("days") ?: 7).coerceIn(1, TextRules.DAYS_MAX),
                    limit = (int("limit") ?: 20).coerceIn(1, TextRules.LIMIT_MAX),
                    includeCodes = (a["include_codes"] as? JsonPrimitive)?.booleanOrNull ?: false,
                    includePhotos = (a["include_photos"] as? JsonPrimitive)?.booleanOrNull ?: false,
                )
                SEND_TOOL -> {
                    val to = str("to") ?: return null
                    val body = (a["body"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return null
                    Send(sessionId, toolId, to, body.take(TextRules.BODY_MAX))
                }
                else -> null
            }
        }
    }
}

object TextRules {
    const val DAYS_MAX = 30
    const val LIMIT_MAX = 50
    const val BODY_MAX = 1000
    /** A draft nobody answers is dropped after this, and the agent is told nothing was sent. */
    const val DRAFT_TTL_MS = 10 * 60_000L
    /** Sends allowed in any rolling hour. A person texting through their agent rarely needs more. */
    const val SENDS_PER_HOUR = 10
    const val HOUR_MS = 3_600_000L

    private val CODE_WORDS = Regex(
        "\\b(code|otp|passcode|password|pin|verif\\w*|2fa|one[- ]time|security|login|sign[- ]in|authenticat\\w*)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val CODE_DIGITS = Regex("(?<![\\d.,])(\\d{4,8}|\\d{3}[- ]\\d{3})(?![\\d.,])")

    /** A message that looks like a one-time code: a code word and a 4–8 digit run. Hidden unless asked. */
    fun looksLikeCode(body: String): Boolean = CODE_WORDS.containsMatchIn(body) && CODE_DIGITS.containsMatchIn(body)

    fun digits(number: String): String = number.filter { it.isDigit() }

    /** Whether [s] reads as a phone number rather than a name (digits, spaces, + - ( ) . only). */
    fun looksLikeNumber(s: String): Boolean {
        val t = s.trim()
        return t.isNotEmpty() && t.all { it.isDigit() || it in " +-().".toSet() } && digits(t).length >= 3
    }

    /** Two spellings of one number: the same last ten digits (or the whole thing, when shorter). */
    fun sameNumber(a: String, b: String): Boolean {
        val x = digits(a); val y = digits(b)
        if (x.isEmpty() || y.isEmpty()) return false
        return if (x.length >= 10 && y.length >= 10) x.takeLast(10) == y.takeLast(10) else x == y
    }

    /** Short codes (banks, carriers, 2FA senders) take 3–6 digits: a text to one can cost money or confirm something. */
    fun isShortCode(number: String): Boolean = digits(number).length in 3..6

    /** Sends left in this hour, given the times of earlier sends. */
    fun sendsLeft(now: Long, sentAt: List<Long>): Int =
        (SENDS_PER_HOUR - sentAt.count { now - it in 0 until HOUR_MS }).coerceAtLeast(0)

    /** Why a recipient deserves a warning on the card, or null for a saved contact's ordinary number. */
    enum class Caution { NOT_A_CONTACT, SHORT_CODE }

    fun caution(number: String, savedContact: Boolean): Caution? = when {
        isShortCode(number) -> Caution.SHORT_CODE
        !savedContact -> Caution.NOT_A_CONTACT
        else -> null
    }
}

/** One line of the Texts activity log: what the agent read or sent, and from which chat. */
data class TextActivity(
    val at: Long,
    val kind: Kind,
    /** Who: a contact name, a number, or the read's filter ("all texts"). */
    val who: String,
    /** How many messages a read returned; 1 for a send. */
    val count: Int,
    val sessionId: String,
) {
    enum class Kind(val wire: String) { READ("read"), SENT("sent"), DECLINED("declined"), EXPIRED("expired"), FAILED("failed"), HANDED_OFF("handoff") }

    fun encode(): String = listOf(at.toString(), kind.wire, count.toString(), sessionId, who).joinToString("\u001F")

    companion object {
        const val KEEP = 100

        fun decode(s: String): TextActivity? {
            val p = s.split('\u001F')
            if (p.size != 5) return null
            val kind = Kind.entries.firstOrNull { it.wire == p[1] } ?: return null
            return TextActivity(p[0].toLongOrNull() ?: return null, kind, p[4], p[2].toIntOrNull() ?: 0, p[3])
        }
    }
}
