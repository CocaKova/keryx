package chat.keryx.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * One config.yaml problem Hermes found at startup (`GET /api/config/issues`, Hermes 1.0:
 * `validate_config_structure`) — the warnings the gateway prints to a terminal nobody reads on a
 * phone. "config.yaml has 2 problems", each with what to do.
 */
data class ConfigIssue(
    /** `error` or `warning` (kept as sent; anything else reads as a warning). */
    val severity: String,
    val message: String,
    /** What to change; may be blank. */
    val hint: String,
) {
    val isError: Boolean get() = severity.equals("error", ignoreCase = true)
}

object ConfigIssues {
    /** The issues out of the route's body (`{issues: [{severity, message, hint}]}`); errors first. */
    fun parse(root: JsonElement?): List<ConfigIssue> =
        ((root as? JsonObject)?.get("issues") as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val message = o.str("message")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            ConfigIssue(
                severity = o.str("severity")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: "warning",
                message = message,
                hint = o.str("hint")?.trim().orEmpty(),
            )
        }.sortedBy { if (it.isError) 0 else 1 }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
