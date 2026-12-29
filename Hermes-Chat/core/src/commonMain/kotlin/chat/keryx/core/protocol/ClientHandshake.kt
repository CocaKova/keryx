package chat.keryx.core.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Hermes 1.0's connection handshake, the parts that are protocol facts rather than socket plumbing:
 * naming the client (`client.capabilities {client}`, `session.create {client}`), reading what the
 * capabilities answer allows, the folded reconnect (`client.hello`), and `client.activity`.
 *
 * Every piece is advisory upstream and feature-detected here: an older backend refuses an unknown
 * key, so each is sent only where the server said it takes it, or as its own call whose refusal
 * costs nothing else.
 */
object ClientHandshake {

    /** Upstream's label rule (`gateway/session_client.py`): a lowercase name, an ASCII version. */
    private val NAME = Regex("^[a-z0-9][a-z0-9._-]{0,63}$")
    private val VERSION = Regex("^[\\x21-\\x7e]{1,64}$")

    const val CLIENT_NAME = "keryx"
    const val CLIENT_KIND = "mobile"

    /**
     * `{name, version, kind}` naming this app. The version is dropped when it would fail upstream's
     * rule (a refused label refuses the whole call, `4001`), never sent malformed.
     */
    fun identity(version: String?, name: String = CLIENT_NAME, kind: String = CLIENT_KIND): JsonObject {
        val n = name.lowercase().takeIf { NAME.matches(it) } ?: CLIENT_NAME
        return buildJsonObject {
            put("name", n)
            version?.trim()?.takeIf { VERSION.matches(it) }?.let { put("version", it) }
            if (kind.length in 1..32) put("kind", kind)
        }
    }

    /** What a `client.capabilities` answer (or `client.hello`'s `capabilities_result`) allows. */
    data class Capabilities(
        /** `client.activity` reports are kept on this connection. */
        val clientActivity: Boolean = false,
        /** A canonical owner admits `clarify_batch` on `prompt.submit`. */
        val clarifyBatch: Boolean = false,
        /** A `4404` decline counts as one vote, not the answer. */
        val declinesNotShown: Boolean = false,
    )

    fun capabilities(result: JsonObject?): Capabilities = Capabilities(
        clientActivity = result.bool("client_activity"),
        clarifyBatch = result.bool("canonical_clarify_batch"),
        declinesNotShown = result.bool("declines_not_shown"),
    )

    /** `gateway.ready.resumed_handshake`: this connection answers `client.hello`. */
    fun resumedHandshake(ready: JsonObject?): Boolean = ready.bool("resumed_handshake")

    /**
     * The `client.hello` params: the capabilities as `client.capabilities` would send them, the
     * ready's replay epoch, and the last seq seen per live session id.
     */
    fun helloParams(capabilities: JsonObject, replayEpoch: String?, watermarks: Map<String, Long>): JsonObject =
        buildJsonObject {
            put("capabilities", capabilities)
            replayEpoch?.let { put("replay_epoch", it) }
            put("watermarks", buildJsonObject { watermarks.forEach { (sid, seq) -> put(sid, seq) } })
        }

    /**
     * One session's window out of a `client.hello` answer, in the shape a per-session
     * `session.events.since` answer has — so the same replay planner reads both. [error] is the
     * owner's per-session refusal (`not_found`, …); null when the window is good.
     */
    data class HelloWindow(val sessionId: String, val window: JsonObject, val error: String?)

    data class Hello(
        val capabilities: Capabilities,
        val windows: Map<String, HelloWindow>,
        /** Every open server→client request across the replayed sessions, oldest first, deduped. */
        val openRequests: List<JsonObject>,
    )

    /**
     * Read a `client.hello` answer. Each window gets back the `open_requests` the answer pooled at
     * the top level, matched by the request's own `session_id`, so the planner hands each session
     * the questions still open for it AFTER its replayed frames (a replayed frame clears a card).
     */
    fun hello(result: JsonObject): Hello {
        val open = (result["open_requests"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        fun sessionOf(req: JsonObject): String? =
            ((req["params"] as? JsonObject)?.get("session_id") as? JsonPrimitive)?.contentOrNull
        val windows = (result["per_session_replay"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val sid = (o["session_id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val mine = open.filter { sessionOf(it) == sid }
            val window = JsonObject(o + ("open_requests" to JsonArray(mine)))
            HelloWindow(sid, window, (o["error"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() })
        }.associateBy { it.sessionId }
        return Hello(capabilities(result["capabilities_result"] as? JsonObject), windows, open)
    }

    /**
     * `client.activity` params: the sessions on screen (at most 16, upstream's cap) and how long
     * since the user's last input. [away] (app backgrounded, screen off) clears this connection's
     * reports. `basis: "page"` — Keryx only knows input inside its own window.
     */
    fun activityParams(sessions: List<String>, idleSeconds: Double, away: Boolean): JsonObject = buildJsonObject {
        put("sessions", JsonArray(if (away) emptyList() else sessions.distinct().take(16).map { JsonPrimitive(it) }))
        put("idle_seconds", idleSeconds.coerceAtLeast(0.0))
        put("basis", "page")
        put("can_alert", true)
        if (away) put("away", true)
    }

    private fun JsonObject?.bool(key: String): Boolean =
        ((this?.get(key) as? JsonPrimitive)?.booleanOrNull) == true
}
