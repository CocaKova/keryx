package chat.keryx.core.protocol

import chat.keryx.core.model.DisplayKind
import chat.keryx.core.model.ErrorSurfaces
import chat.keryx.core.model.RawReaction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * `GET /api/sessions/{id}/messages` → [MessageRow]s (and the page's paging facts). Moved out of the
 * Android REST client (3.2) so the row shape Hermes 1.0 grew — `display_content`, `failed_turn`,
 * `content_refused` — is unit-tested against JSON shaped like the real server's.
 *
 * Safe casts throughout: a field sent as an object or array where a string was expected reads as
 * absent, never throws.
 */
object MessageRows {

    private val json = Json { ignoreUnknownKeys = true }

    /** The rows of one page body, whether it came off the wire or out of the cache. */
    fun parse(body: String): List<MessageRow> = page(body).rows

    /** One page body with its `pagination` facts. */
    fun page(body: String): MessagePage {
        val root = json.parseToJsonElement(body) as? JsonObject ?: return MessagePage(emptyList(), null, null, false)
        val rows = (root["messages"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::row) }
        val pg = root["pagination"] as? JsonObject
        return MessagePage(
            rows = rows,
            hasMore = (pg?.get("has_more") as? JsonPrimitive)?.booleanOrNull,
            nextCursor = pg?.str("next_cursor")?.takeIf { it.isNotBlank() },
            cursorPaging = pg?.containsKey("next_cursor") == true,
        )
    }

    /** One message row; null without a durable integer id. */
    fun row(o: JsonObject): MessageRow? {
        val id = (o["id"] as? JsonPrimitive)?.longOrNull ?: return null
        val role = o.str("role") ?: "assistant"
        val content = o.textContent()
        val meta = o["display_metadata"] as? JsonObject
        // Rows a gateway wrote before the kind existed carry only the exact boundary notice.
        val kind = o.str("display_kind")
            ?: if (role == "assistant" && content.trim() in DisplayKind.FAILED_TURN_NOTICES) DisplayKind.FAILED_TURN else null
        return MessageRow(
            id = id,
            role = role,
            content = content,
            toolName = o.str("tool_name"),
            timestamp = o.epochMs("timestamp"),
            reasoning = o.str("reasoning") ?: o.str("reasoning_content"),
            toolCallId = o.str("tool_call_id"),
            toolCalls = (o["tool_calls"] as? JsonArray)?.mapNotNull { tc ->
                val call = tc as? JsonObject ?: return@mapNotNull null
                val fn = call["function"] as? JsonObject ?: return@mapNotNull null
                RestToolCall(
                    id = call.str("id") ?: call.str("call_id") ?: return@mapNotNull null,
                    name = fn.str("name") ?: return@mapNotNull null,
                    argumentsJson = fn.str("arguments") ?: "{}",
                )
            } ?: emptyList(),
            displayKind = kind,
            displayText = meta?.str("display_text"),
            // `display_metadata.reactions`: [{emoji, author, at}] — Tapback rows the gateway
            // persists per author (the desktop's and the react tool's writes both land here).
            reactions = (meta?.get("reactions") as? JsonArray)?.mapNotNull { r ->
                val ro = r as? JsonObject ?: return@mapNotNull null
                val emoji = ro.str("emoji") ?: return@mapNotNull null
                RawReaction(emoji, ro.str("author") ?: "user")
            } ?: emptyList(),
            interrupted = (meta?.get("interrupted") as? JsonPrimitive)?.contentOrNull == "true",
            displayContent = displayContent(o["display_content"]),
            failure = if (kind == DisplayKind.FAILED_TURN) ErrorSurfaces.parse(
                meta?.get("error_surface") as? JsonObject,
                meta?.str("error")?.takeIf { it.isNotBlank() } ?: content,
            ) else null,
            refusedNotice = if (kind == DisplayKind.CONTENT_REFUSED)
                ((meta?.get("content_refused") as? JsonObject)?.str("notice")?.takeIf { it.isNotBlank() }
                    ?: DEFAULT_REFUSED_NOTICE)
            else null,
        )
    }

    /** Hermes' own words for a refused row whose metadata lost its notice. */
    const val DEFAULT_REFUSED_NOTICE = "This message was refused by the model's safety filter — try a different query."

    /** `display_content` is a string, or (a projected multimodal row) a part list like `content`. */
    private fun displayContent(el: kotlinx.serialization.json.JsonElement?): String? = when (el) {
        null -> null
        is JsonPrimitive -> if (el.isString) imagePlaceholders(el.content) else null
        is JsonArray -> flattenParts(el)
        else -> null
    }

    private fun flattenParts(parts: JsonArray): String = parts.joinToString("\n") { part ->
        val p = (part as? JsonObject) ?: return@joinToString ""
        p.str("text") ?: p.str("content") ?: if (p.str("type") == "image_url") "🖼 image" else ""
    }.trim()

    private fun imagePlaceholders(text: String): String =
        if ("[image]" !in text) text
        else text.lines().joinToString("\n") { if (it.trim() == "[image]") "🖼 image" else it }.trim()

    /** `content` is a plain string OR a multimodal part array — flatten to displayable text. */
    private fun JsonObject.textContent(): String {
        val el = this["content"] ?: return ""
        return when (el) {
            is JsonArray -> flattenParts(el)
            // Hermes stores dict content as-is; show its text if it has one.
            is JsonObject -> el.str("text") ?: el.str("content") ?: ""
            // `inline_images=false` (the page query) sends each image as an "[image]" line.
            else -> (el as? JsonPrimitive)?.contentOrNull?.let(::imagePlaceholders) ?: ""
        }
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    /** Server timestamps are REAL epoch seconds (may be fractional); the app runs on millis. */
    private fun JsonObject.epochMs(key: String): Long =
        (((this[key] as? JsonPrimitive)?.doubleOrNull) ?: 0.0).let { (it * 1000).toLong() }
}
