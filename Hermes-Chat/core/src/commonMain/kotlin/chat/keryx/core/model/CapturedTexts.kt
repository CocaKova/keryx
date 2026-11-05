package chat.keryx.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * A message Keryx copied from a texting app's notification (3.1). RCS chats never reach the
 * phone's SMS store, so with "Include RCS chats" on, each message is kept the moment its
 * notification appears; reading or swiping the notification away later changes nothing.
 * [sender] null means the user wrote it (a reply sent from the notification or from Keryx).
 */
data class CapturedText(
    /** The conversation: the app's own conversation id when it gives one, else its title. */
    val chat: String,
    val chatTitle: String,
    val group: Boolean,
    val sender: String?,
    val senderNumber: String?,
    val at: Long,
    val text: String,
    /** File name of the kept photo (a small JPEG), if this message carried one and it could be read. */
    val photo: String? = null,
    /** The message had an image Keryx couldn't keep (shown to the agent as "[photo]"). */
    val photoMissing: Boolean = false,
) {
    /** The same message reposted (texting apps resend a chat's recent history with each new one) maps to one key. */
    val key: String get() = "$chat\u001F$at\u001F${sender.orEmpty()}\u001F${text.hashCode()}"

    val incoming: Boolean get() = sender != null

    fun encode(): JsonObject = JsonObject(buildMap {
        put("c", JsonPrimitive(chat)); put("t", JsonPrimitive(chatTitle)); put("g", JsonPrimitive(group))
        sender?.let { put("s", JsonPrimitive(it)) }
        senderNumber?.let { put("n", JsonPrimitive(it)) }
        put("a", JsonPrimitive(at)); put("x", JsonPrimitive(text))
        photo?.let { put("p", JsonPrimitive(it)) }
        if (photoMissing) put("pm", JsonPrimitive(true))
    })

    companion object {
        fun decode(o: JsonObject): CapturedText? = runCatching {
            fun s(k: String) = o[k]?.jsonPrimitive?.contentOrNull
            CapturedText(
                chat = s("c") ?: return null,
                chatTitle = s("t").orEmpty(),
                group = o["g"]?.jsonPrimitive?.booleanOrNull ?: false,
                sender = s("s"),
                senderNumber = s("n"),
                at = o["a"]?.jsonPrimitive?.longOrNull ?: return null,
                text = s("x").orEmpty(),
                photo = s("p"),
                photoMissing = o["pm"]?.jsonPrimitive?.booleanOrNull ?: false,
            )
        }.getOrNull()
    }
}

object CapturedRules {
    const val KEEP_DAYS = 30
    const val KEEP_MAX = 2000
    const val PHOTO_DAYS = 7
    const val PHOTO_BYTES_MAX = 50L * 1024 * 1024
    /** Longest side of a kept photo; at JPEG q75 that is ~100–200 KB. */
    const val PHOTO_EDGE_PX = 1024
    /** Photos one read may hand the agent (each is sent to the model). */
    const val PHOTOS_PER_READ = 3
    /** An SMS the store also has: same words within this window. */
    const val SMS_OVERLAP_MS = 120_000L
    const val DAY_MS = 86_400_000L

    /**
     * [existing] plus [incoming], one entry per message, newest first, and pruned: nothing
     * older than [KEEP_DAYS], at most [KEEP_MAX]. An incoming copy that found its photo
     * replaces one that didn't.
     */
    fun merge(existing: List<CapturedText>, incoming: List<CapturedText>, now: Long): List<CapturedText> {
        val byKey = LinkedHashMap<String, CapturedText>()
        for (m in existing) byKey[m.key] = m
        for (m in incoming) {
            val old = byKey[m.key]
            if (old == null || (old.photo == null && m.photo != null)) byKey[m.key] = m
        }
        val floor = now - KEEP_DAYS * DAY_MS
        return byKey.values.filter { it.at >= floor }.sortedByDescending { it.at }.take(KEEP_MAX)
    }

    /** Whether [m] is an SMS the phone's SMS store already returned (texting apps notify for SMS too). */
    fun inSms(m: CapturedText, sms: List<Pair<Long, String>>): Boolean =
        sms.any { (at, body) -> body.trim() == m.text.trim() && kotlin.math.abs(at - m.at) <= SMS_OVERLAP_MS }

    /** Whether [m] is from or with [who] (a contact name, a number, or a group's title). */
    fun matches(m: CapturedText, who: String, numbers: List<String>): Boolean {
        val w = who.trim()
        if (w.isEmpty()) return true
        if (m.senderNumber != null && numbers.any { TextRules.sameNumber(it, m.senderNumber) }) return true
        if (TextRules.looksLikeNumber(w) && m.senderNumber != null && TextRules.sameNumber(w, m.senderNumber)) return true
        val lw = w.lowercase()
        return m.chatTitle.lowercase().contains(lw) || (m.sender?.lowercase()?.contains(lw) == true)
    }

    /** Photos to delete: older than [PHOTO_DAYS], then oldest first until the rest fit [PHOTO_BYTES_MAX]. */
    fun photosToDrop(photos: List<Pair<String, Pair<Long, Long>>>, now: Long): Set<String> {
        // name -> (modifiedAt, bytes)
        val drop = HashSet<String>()
        val floor = now - PHOTO_DAYS * DAY_MS
        photos.filter { it.second.first < floor }.forEach { drop += it.first }
        var total = photos.filterNot { it.first in drop }.sumOf { it.second.second }
        for ((name, meta) in photos.filterNot { it.first in drop }.sortedBy { it.second.first }) {
            if (total <= PHOTO_BYTES_MAX) break
            drop += name; total -= meta.second
        }
        return drop
    }

    fun encodeAll(list: List<CapturedText>): String = JsonArray(list.map { it.encode() }).toString()

    fun decodeAll(s: String): List<CapturedText> = runCatching {
        kotlinx.serialization.json.Json.parseToJsonElement(s).jsonArray.mapNotNull { (it as? JsonObject)?.let(CapturedText::decode) }
    }.getOrDefault(emptyList())
}
