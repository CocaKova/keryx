package chat.keryx.core.model

/**
 * Reads the gateway would not record, kept on the phone (3.2).
 *
 * Opening a chat writes the gateway's read watermark. Some chats refuse that write: Hermes
 * answers every sidebar edit on a compressed kanban chat with 409 `admission_conflict`, so the
 * row came back unread after every open, forever. The phone keeps the read itself instead:
 * a held read covers the chat until it moves past the activity the user saw. New activity
 * (a later reply, a continuation) is news again, exactly as the gateway's own rule says.
 *
 * Stored as `id \u001F activityMs` strings, so a plain string set holds it.
 */
object HeldReads {

    /** Past this many, the oldest-activity holds go first: a hold is only ever a stopgap. */
    const val CAP: Int = 200

    private const val SEP = '\u001F'

    fun decode(stored: Set<String>): Map<String, Long> =
        stored.mapNotNull { s ->
            val i = s.lastIndexOf(SEP)
            if (i <= 0) return@mapNotNull null
            s.substring(i + 1).toLongOrNull()?.let { s.substring(0, i) to it }
        }.toMap()

    fun encode(holds: Map<String, Long>): Set<String> =
        holds.entries
            .sortedByDescending { it.value }
            .take(CAP)
            .mapTo(LinkedHashSet()) { (id, at) -> "$id$SEP$at" }

    /** Whether a hold still covers this row: nothing happened in it after the read. */
    fun covers(holds: Map<String, Long>, id: String, lastActiveMs: Long): Boolean {
        val at = holds[id] ?: return false
        return lastActiveMs <= at
    }

    /** A refusal is the gateway saying no; a timeout is the gateway saying nothing (retry). */
    fun isRefusal(message: String?): Boolean =
        message != null && Regex("""^HTTP 4\d\d\b""").containsMatchIn(message)
}
