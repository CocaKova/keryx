package chat.keryx.app.texts

import chat.keryx.app.KeryxApp
import chat.keryx.app.data.remote.HermesStreamClient
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

/**
 * Google Messages over the server (3.1): the gateway runs a Google Messages bridge, and this
 * phone only helps it sign in once. The bridge then reads every RCS/SMS conversation (both
 * directions) on the server, whether or not this phone is on.
 *
 * Everything here is plain data and parsing, so it is tested without Android. Cookie VALUES pass
 * through [collect] and [cookiesBody] on their way to the gateway and nowhere else: never into a
 * log, a toString, an exception message or a file.
 */
data class RcsBridgeStatus(
    /** The bridge is set up on the server. False (or an older server) → the section stays hidden. */
    val available: Boolean,
    val connected: Boolean,
    val reads: Boolean,
    val name: String? = null,
    val state: String? = null,
    val loginId: String? = null,
    val error: String? = null,
)

/** How a send through the server's Google Messages bridge ended. */
sealed interface RcsSend {
    /** Google Messages sent it (RCS or SMS, its choice). */
    data class Sent(val number: String?) : RcsSend
    /** Nothing went: sending as SMS from the phone is safe. */
    data class NotSent(val why: String) : RcsSend
    /** Handed over without a verdict: it may well have gone, so don't send it again. */
    data object Unconfirmed : RcsSend
}

/** One cookie the bridge asks for. [field] is the key it goes under in the POST. */
data class RcsCookieSpec(
    val name: String,
    val domain: String,
    val required: Boolean,
    val field: String,
)

/** One step of the server's sign-in flow. */
data class RcsStep(
    val type: String,
    val loginId: String,
    val stepId: String,
    val instructions: String = "",
    /** cookies: the page to open in the WebView. */
    val url: String? = null,
    val cookies: List<RcsCookieSpec> = emptyList(),
    /** emoji: the one to tap in Google Messages. */
    val emoji: String? = null,
    val imageUrl: String? = null,
) {
    companion object {
        const val COOKIES = "cookies"
        const val EMOJI = "emoji"
        const val WAITING = "waiting"
        const val DONE = "done"
    }
}

object RcsConnectJson {
    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.bool(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull == true

    fun status(o: JsonObject): RcsBridgeStatus = RcsBridgeStatus(
        available = o.bool("available"),
        connected = o.bool("connected"),
        reads = o.bool("reads"),
        name = o.str("name"),
        state = o.str("state"),
        loginId = o.str("login_id"),
        error = o.str("error"),
    )

    fun step(o: JsonObject): RcsStep = RcsStep(
        type = o.str("type") ?: "",
        loginId = o.str("login_id") ?: "",
        stepId = o.str("step_id") ?: "",
        instructions = o.str("instructions") ?: "",
        url = o.str("url"),
        cookies = (o["cookies"] as? JsonArray).orEmpty().mapNotNull { e ->
            val c = e as? JsonObject ?: return@mapNotNull null
            val name = c.str("name") ?: return@mapNotNull null
            RcsCookieSpec(
                name = name,
                domain = c.str("domain") ?: "",
                // A cookie the server lists without saying is one it needs.
                required = (c["required"] as? JsonPrimitive)?.booleanOrNull ?: true,
                field = c.str("field") ?: name,
            )
        },
        emoji = o.str("emoji"),
        imageUrl = o.str("image_url"),
    )

    /** `a=b; c=d` (CookieManager's form) to a map. Later duplicates don't replace the first. */
    fun parseCookieHeader(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (part in raw.split(';')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val name = part.substring(0, eq).trim()
            val value = part.substring(eq + 1).trim()
            if (name.isNotEmpty() && value.isNotEmpty() && name !in out) out[name] = value
        }
        return out
    }

    /** The pages whose cookie jar can hold a cookie of [domain]. */
    fun urlsFor(domain: String): List<String> {
        val d = domain.trim().lowercase()
        if (d.isEmpty()) return listOf("https://messages.google.com")
        val bare = d.trimStart('.')
        return if (d.startsWith('.')) {
            buildList {
                add("https://www.$bare")
                if (d == ".google.com") add("https://accounts.google.com")
                add("https://$bare")
            }.distinct()
        } else listOf("https://$bare")
    }

    /**
     * What to POST: each wanted cookie under its field id. [read] returns CookieManager's raw
     * string for a URL. Optional cookies go along when present.
     */
    fun collect(specs: List<RcsCookieSpec>, read: (url: String) -> String?): Map<String, String> {
        val jars = HashMap<String, Map<String, String>>()
        fun jar(url: String) = jars.getOrPut(url) { parseCookieHeader(read(url)) }
        val out = LinkedHashMap<String, String>()
        for (spec in specs) {
            val value = urlsFor(spec.domain).firstNotNullOfOrNull { jar(it)[spec.name] } ?: continue
            out[spec.field] = value
        }
        return out
    }

    /** Names of required cookies [collected] (field-keyed, from [collect]) still lacks. */
    fun missing(specs: List<RcsCookieSpec>, collected: Map<String, String>): List<String> =
        specs.filter { it.required && it.field !in collected }.map { it.name }

    fun cookiesBody(step: RcsStep, values: Map<String, String>): JsonObject = buildJsonObject {
        put("login_id", JsonPrimitive(step.loginId))
        put("step_id", JsonPrimitive(step.stepId))
        put("cookies", JsonObject(values.mapValues { JsonPrimitive(it.value) }))
    }

    /** A WebView's user agent minus what marks it as embedded ("; wv", "Version/x"), which some
     *  Google sign-in pages refuse. Same engine, so the page works as it would in Chrome. */
    fun chromeUserAgent(ua: String): String = ua.replace("; wv", "").replace(Regex("Version/[\\d.]+ "), "")

    /** The server's /keryx/rcs/send answer. */
    fun send(o: JsonObject): RcsSend = when (o.str("status")) {
        "sent" -> RcsSend.Sent(o.str("number"))
        "unconfirmed" -> RcsSend.Unconfirmed
        else -> RcsSend.NotSent(o.str("error") ?: "Google Messages couldn't send it")
    }

    /** True when [e] (or its cause) is a failure to open the connection at all. */
    fun neverConnected(e: Throwable): Boolean {
        var t: Throwable? = e
        while (t != null) {
            if (t is java.net.ConnectException || t is java.net.UnknownHostException || t is java.net.NoRouteToHostException) return true
            t = t.cause
        }
        return false
    }

    fun idsBody(step: RcsStep): JsonObject = buildJsonObject {
        put("login_id", JsonPrimitive(step.loginId))
        put("step_id", JsonPrimitive(step.stepId))
    }
}

/** The bridge routes on Hermes Link (keryx-stream), on the same client as `/keryx/phone/respond`. */
class RcsBridgeClient(private val http: HermesStreamClient) {

    /** Null when the server has no bridge, or is too old to know about one (404). */
    suspend fun status(): Result<RcsBridgeStatus?> = runCatching {
        try {
            RcsConnectJson.status(http.linkCall("/keryx/rcs/status")).takeIf { it.available }
        } catch (e: HermesStreamClient.GatewayError) {
            if (e.httpStatus == 404) null else throw e
        }
    }

    suspend fun start(): Result<RcsStep> = runCatching {
        RcsConnectJson.step(http.linkCall("/keryx/rcs/connect/start", "POST", JsonObject(emptyMap())))
    }

    suspend fun sendCookies(step: RcsStep, values: Map<String, String>): Result<RcsStep> = runCatching {
        RcsConnectJson.step(
            http.linkCall("/keryx/rcs/connect/cookies", "POST", RcsConnectJson.cookiesBody(step, values), readTimeoutSeconds = 60),
        )
    }

    /** The server holds this up to ~60 s; "waiting" back means ask again with the same ids. */
    suspend fun await(step: RcsStep): Result<RcsStep> = runCatching {
        RcsConnectJson.step(http.linkCall("/keryx/rcs/connect/wait", "POST", RcsConnectJson.idsBody(step), readTimeoutSeconds = 90))
    }

    suspend fun disconnect(): Result<Unit> = runCatching {
        http.linkCall("/keryx/rcs/disconnect", "POST", JsonObject(emptyMap()))
        Unit
    }

    /**
     * Send through Google Messages on the server, for the card [callId] the user just approved
     * (the server takes each card once). Never throws: a connection that never reached the
     * server is [RcsSend.NotSent] (SMS is safe), but one that dropped after it may have gone, so
     * it is asked once more (the server remembers the card) and otherwise [RcsSend.Unconfirmed].
     */
    suspend fun send(sessionId: String, callId: String, to: String, body: String): RcsSend {
        val payload = buildJsonObject {
            put("session_id", JsonPrimitive(sessionId))
            put("call_id", JsonPrimitive(callId))
            put("to", JsonPrimitive(to))
            put("body", JsonPrimitive(body))
        }
        var reached = false
        repeat(2) {
            try {
                return RcsConnectJson.send(http.linkCall("/keryx/rcs/send", "POST", payload, readTimeoutSeconds = 75))
            } catch (e: HermesStreamClient.GatewayError) {
                // The server answered no (a 4xx: no card waiting, bad request): nothing went.
                if (e.httpStatus in 400..499) return if (reached) RcsSend.Unconfirmed else RcsSend.NotSent(e.message ?: "refused")
                if (e.httpStatus != 0 || !RcsConnectJson.neverConnected(e)) reached = true
            } catch (e: Exception) {
                if (!RcsConnectJson.neverConnected(e)) reached = true
            }
        }
        return if (reached) RcsSend.Unconfirmed else RcsSend.NotSent("the server couldn't be reached")
    }

    suspend fun setReads(on: Boolean): Result<Boolean> = runCatching {
        val o = http.linkCall("/keryx/rcs/reads", "PUT", buildJsonObject { put("on", JsonPrimitive(on)) })
        (o["reads"] as? JsonPrimitive)?.booleanOrNull ?: on
    }

    companion object {
        /** The client, or null without a direct gateway and Hermes Link to reach it on. */
        fun of(app: KeryxApp): RcsBridgeClient? {
            val s = app.settingsRepository
            val url = s.gatewayUrl.trim()
            if (!app.isDirectTransport || !s.sideChannelEnabled || url.isBlank()) return null
            return RcsBridgeClient(HermesStreamClient(url, s.gatewayApiKey, s.allowInsecure))
        }
    }
}
