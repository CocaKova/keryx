package chat.keryx.app.transport.direct

import chat.keryx.core.protocol.MAX_PAGE
import chat.keryx.core.protocol.MessageRow
import chat.keryx.core.protocol.SessionPulse
import chat.keryx.core.protocol.RestToolCall
import chat.keryx.core.protocol.sessionMessagesQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * The ambient (non-conversational) half of the transport: the dashboard REST surface.
 * TALARIA-PROTOCOL.md §4. Phase-1 scope: connection probe, session list, transcript
 * hydration. Auth = `X-Hermes-Session-Token` (token mode) or a rotating Bearer access
 * token via [DirectAuth] (native mode, gated gateways) — with a rotate-once retry on 401.
 */
class GatewayRest(
    baseUrl: String,
    private val token: String,
    allowInsecure: Boolean = false,
    /** Native-dialect credentials (gated gateways). Null = legacy token-header auth. */
    private val auth: DirectAuth? = null,
) {
    private val base = baseUrl.trimEnd('/')
    private val json = Json { ignoreUnknownKeys = true }

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .apply {
            if (allowInsecure) {
                val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
                    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                    override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
                })
                val ssl = SSLContext.getInstance("TLS").apply { init(null, trustAll, SecureRandom()) }
                sslSocketFactory(ssl.socketFactory, trustAll[0] as X509TrustManager)
                hostnameVerifier { _, _ -> true }
            }
        }
        .build()

    data class SessionRow(
        val id: String,
        val title: String,
        val preview: String,
        val startedAt: Long,      // epoch millis
        val lastActive: Long,     // epoch millis
        val messageCount: Long,
        val isActive: Boolean,
        val archived: Boolean,
        val pinned: Boolean,
        val source: String,
        /** The gateway's read watermark, derived server-side (activity after the last read). */
        val unread: Boolean = false,
        /** The profile whose store holds the row, as the gateway tagged it ("" = untagged). */
        val profile: String = "",
        /**
         * Every id this conversation has worn through compaction, root first, tip (= [id]) last
         * — `_lineage_ids`, or just `_lineage_root_id` from older gateways. Empty when it never
         * compacted. A held row whose id is in here has been replaced by this one (2.19).
         */
        val lineage: List<String> = emptyList(),
        /** The session this one was forked from (`_branched_from`); null for anything else. */
        val forkOf: String? = null,
        /**
         * The gateway's mid-turn label (`last_activity_description`, 3.1.0-beta.4): set while
         * a turn runs in ANY door — the terminal, cron, another phone — and cleared when it
         * exits. The list rows already carried it; the drawer only knew this phone's own turns
         * were running, so a session the agent was working from elsewhere sat there looking idle.
         */
        val activity: String? = null,
        /** The gateway stamped an end on the session (`ended_at`). */
        val ended: Boolean = false,
        /**
         * The row carried a read watermark (`last_read_at` non-null, Hermes 1.0). NULL means
         * "never tracked", which [unread] reports as read — right for a chat, wrong for a fresh
         * cron report nobody stamped, so the Runs surface tells the two apart (3.2).
         */
        val readTracked: Boolean = false,
    )

    // MessageRow / RestToolCall moved to chat.keryx.core.protocol (:shared) —
    // TranscriptBuilder consumes them from commonMain now.

    data class GatewayStatus(
        val version: String,
        val authRequired: Boolean,
        val gatewayRunning: Boolean,
    )

    /** Public probe — also the onboarding "test connection" call (no auth needed). */
    suspend fun status(): Result<GatewayStatus> = get("/api/status").mapCatching { body ->
        val o = json.parseToJsonElement(body).jsonObject
        GatewayStatus(
            version = o.str("version") ?: "?",
            authRequired = o["auth_required"]?.jsonPrimitive?.contentOrNull == "true",
            gatewayRunning = o["gateway_running"]?.jsonPrimitive?.contentOrNull == "true",
        )
    }

    /** Authenticated probe: proves the token works (status alone is public). */
    suspend fun validateToken(): Result<Unit> = get("/api/system/stats").map { }

    /**
     * Session list. [sources] / [excludeSources] filter SERVER-side (stock query params), which
     * matters more than it looks: on a gateway with busy cron jobs the automated runs are the
     * majority of recent activity, so an unfiltered first page can push every real conversation
     * off it. Filtering at the source means a page of conversations is a page of conversations.
     */
    suspend fun sessions(
        limit: Int = 50,
        offset: Int = 0,
        sources: List<String> = emptyList(),
        excludeSources: List<String> = emptyList(),
        profile: String? = null,
        /** The gateway's own vocabulary: `exclude` (default) · `only` · `include`. */
        archived: String = "exclude",
    ): Result<List<SessionRow>> =
        get(
            "/api/sessions?limit=${limit.coerceAtMost(100)}&offset=$offset&order=recent" +
                (if (archived == "exclude") "" else "&archived=$archived") +
                (if (sources.isEmpty()) "" else "&sources=" + sources.joinToString(",")) +
                (if (excludeSources.isEmpty()) "" else "&exclude_sources=" + excludeSources.joinToString(",")) +
                profileQuery(profile)
        ).mapCatching { body ->
            val rows = json.parseToJsonElement(body).jsonObject["sessions"]?.jsonArray ?: JsonArray(emptyList())
            // distinctBy: the drawer (and every other roster consumer) keys rows by session id,
            // and a LazyColumn duplicate key is a crash — id-uniqueness is this parser's
            // contract even when the gateway repeats a row.
            rows.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                SessionRow(
                    id = o.str("id") ?: return@mapNotNull null,
                    title = o.str("title") ?: "",
                    preview = o.str("preview") ?: "",
                    startedAt = o.epochMs("started_at"),
                    lastActive = o.epochMs("last_active"),
                    messageCount = (o["message_count"] as? JsonPrimitive)?.longOrNull ?: 0,
                    isActive = o.bool("is_active"),
                    archived = o.bool("archived"),
                    pinned = o.bool("pinned"),
                    source = o.str("source") ?: "",
                    unread = o.bool("unread"),
                    readTracked = (o["last_read_at"] as? JsonPrimitive)?.doubleOrNull != null,
                    profile = o.str("profile") ?: "",
                    lineage = o.lineage(),
                    forkOf = o.str("_branched_from")?.takeIf { it.isNotBlank() },
                    activity = o.str("last_activity_description")?.takeIf { it.isNotBlank() },
                    ended = (o["ended_at"] as? JsonPrimitive)?.doubleOrNull != null,
                )
            }.distinctBy { it.id }
        }

    /**
     * `/api/profiles/sessions` (2.17.3): one page across EVERY profile's store, newest first,
     * each row tagged with the profile that owns it. Read-only and window-merged server-side.
     */
    suspend fun profileSessions(
        limit: Int = 50,
        sources: List<String> = emptyList(),
    ): Result<List<SessionRow>> =
        get(
            "/api/profiles/sessions?profile=all&order=recent&limit=${limit.coerceAtMost(500)}" +
                (if (sources.isEmpty()) "" else "&sources=" + sources.joinToString(","))
        ).mapCatching { body ->
            val rows = json.parseToJsonElement(body).jsonObject["sessions"]?.jsonArray ?: JsonArray(emptyList())
            rows.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                SessionRow(
                    id = o.str("id") ?: return@mapNotNull null,
                    title = o.str("title") ?: "",
                    preview = o.str("preview") ?: "",
                    startedAt = o.epochMs("started_at"),
                    lastActive = o.epochMs("last_active"),
                    messageCount = (o["message_count"] as? JsonPrimitive)?.longOrNull ?: 0,
                    isActive = o.bool("is_active"),
                    archived = o.bool("archived"),
                    pinned = o.bool("pinned"),
                    source = o.str("source") ?: "",
                    unread = o.bool("unread"),
                    readTracked = (o["last_read_at"] as? JsonPrimitive)?.doubleOrNull != null,
                    profile = o.str("profile") ?: return@mapNotNull null,
                    lineage = o.lineage(),
                    forkOf = o.str("_branched_from")?.takeIf { it.isNotBlank() },
                    activity = o.str("last_activity_description")?.takeIf { it.isNotBlank() },
                    ended = (o["ended_at"] as? JsonPrimitive)?.doubleOrNull != null,
                )
            }.distinctBy { it.id }
        }

    /**
     * Transcript hydration. The query shape — paging direction, the server cap, and the
     * compaction flag that makes this a display read — lives in [sessionMessagesQuery],
     * shared with the iOS client and held by tests; the rationale for each param is there.
     */
    suspend fun messages(
        sessionId: String,
        limit: Int = MAX_PAGE,
        offset: Int = 0,
        newestFirst: Boolean = true,
        profile: String? = null,
    ): Result<List<MessageRow>> = messagesRaw(sessionId, limit, offset, newestFirst, profile).map(::parseMessages)

    /**
     * One session's pulse (2.11.1): the row count, last activity and end state, straight off
     * `GET /api/sessions/{id}`. What the foreign-turn follower polls — a single small row, never
     * a transcript page, so tailing a session that another door is driving costs the gateway
     * almost nothing per tick. The detail route returns the raw row, whose activity column is
     * `last_activity_at`; the list route's derived `last_active` is accepted too.
     */
    suspend fun sessionPulse(sessionId: String, profile: String? = null): Result<SessionPulse> =
        get("/api/sessions/$sessionId" + profileQuery(profile, first = true)).mapCatching { body ->
            val o = json.parseToJsonElement(body).jsonObject
            val lastActive = listOf("last_active", "last_activity_at", "started_at")
                .map { o.epochMs(it) }.firstOrNull { it > 0L } ?: 0L
            SessionPulse(
                messageCount = (o["message_count"] as? JsonPrimitive)?.longOrNull ?: 0L,
                lastActiveMs = lastActive,
                ended = (o["ended_at"] as? JsonPrimitive)?.doubleOrNull != null,
                working = !o.str("last_activity_description").isNullOrBlank(),
                // The words too, not just the fact (3.1.0-beta.4): the open room's banner says
                // what a turn from another door is doing, as it does for this phone's own.
                activity = o.str("last_activity_description")?.takeIf { it.isNotBlank() },
            )
        }

    /** The page as the gateway sent it — what the transcript cache keeps (2.10). */
    suspend fun messagesRaw(
        sessionId: String,
        limit: Int = MAX_PAGE,
        offset: Int = 0,
        newestFirst: Boolean = true,
        profile: String? = null,
    ): Result<String> =
        get(
            "/api/sessions/$sessionId/messages?" + sessionMessagesQuery(limit, offset, newestFirst) +
                profileQuery(profile)
        )

    /** One parser for a page, whether it came off the wire or out of the cache. */
    fun parseMessages(body: String): List<MessageRow> {
            val rows = json.parseToJsonElement(body).jsonObject["messages"]?.jsonArray ?: JsonArray(emptyList())
            return rows.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                MessageRow(
                    id = (o["id"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null,
                    role = o.str("role") ?: "assistant",
                    content = o.textContent(),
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
                    displayKind = o.str("display_kind"),
                    displayText = (o["display_metadata"] as? JsonObject)?.str("display_text"),
                    // `display_metadata.reactions`: [{emoji, author, at}] — Tapback rows the
                    // gateway persists per author (the desktop's and the react tool's writes
                    // both land here).
                    reactions = ((o["display_metadata"] as? JsonObject)
                        ?.get("reactions") as? JsonArray)
                        ?.mapNotNull { r ->
                            val ro = r as? JsonObject ?: return@mapNotNull null
                            val emoji = ro.str("emoji") ?: return@mapNotNull null
                            chat.keryx.core.model.RawReaction(emoji, ro.str("author") ?: "user")
                        } ?: emptyList(),
                    interrupted = ((o["display_metadata"] as? JsonObject)?.get("interrupted") as? JsonPrimitive)
                        ?.contentOrNull == "true",
                )
            }
    }

    /** One hit from the gateway's FTS index: the session, plus the line that matched. */
    data class SearchHit(
        val sessionId: String,
        val title: String,
        val preview: String,
        /** The matching message text, with the query wrapped in `>>>…<<<` by the server. */
        val snippet: String,
        val role: String,
        val lastActive: Long,
        val messageCount: Long,
    )

    /**
     * Server-side session search: FTS5 over message CONTENT plus session-id prefix matching,
     * deduped by compression lineage (one logical chat that auto-compaction split across
     * several stored ids answers once). The thing a client cannot do for itself — local
     * filtering only ever sees the titles it has already downloaded.
     */
    suspend fun searchSessions(query: String, limit: Int = 20): Result<List<SearchHit>> =
        get("/api/sessions/search?q=" + java.net.URLEncoder.encode(query, "UTF-8") + "&limit=$limit")
            .mapCatching { body ->
                val rows = json.parseToJsonElement(body).jsonObject["results"]?.jsonArray
                    ?: JsonArray(emptyList())
                rows.mapNotNull { el ->
                    val o = el as? JsonObject ?: return@mapNotNull null
                    SearchHit(
                        sessionId = o.str("id") ?: o.str("session_id") ?: return@mapNotNull null,
                        title = o.str("title") ?: "",
                        preview = o.str("preview") ?: "",
                        snippet = o.str("snippet") ?: "",
                        role = o.str("role") ?: "",
                        // A text hit has no recency (null): its session's start, not 1970.
                        lastActive = o.epochMs("last_active").takeIf { it > 0 } ?: o.epochMs("session_started"),
                        messageCount = (o["message_count"] as? JsonPrimitive)?.longOrNull ?: 0,
                    )
                }
                    // One row per session (2.19): a compacted chat whose segments match
                    // separately can come back twice under its tip's id, and the drawer keys
                    // hits by session — a duplicate key crashed it on scroll (device, 10-09).
                    .distinctBy { it.sessionId }
            }

    /** One PATCH covers rename + archive + pin + read state (server merges non-null fields).
     *  `unread` is the gateway's own name for the toggle: true = mark explicitly unread,
     *  false = read up to now. */
    suspend fun patchSession(
        sessionId: String,
        title: String? = null,
        archived: Boolean? = null,
        pinned: Boolean? = null,
        unread: Boolean? = null,
        profile: String? = null,
        hidden: Boolean? = null,
    ): Result<Unit> {
        val edit = buildJsonObject {
            title?.let { put("title", it) }
            archived?.let { put("archived", it) }
            pinned?.let { put("pinned", it) }
            unread?.let { put("unread", it) }
            hidden?.let { put("hidden", it) }
            // The PATCH names its profile in the BODY (the router's SessionRename model),
            // where GET/DELETE take it as a query — the gateway's own asymmetry, mirrored.
            profile?.takeIf { it.isNotBlank() }?.let { put("profile", it) }
        }
        val path = "/api/sessions/$sessionId"
        return SessionFence.mutate({ m, p, b -> exchange(m, p, b) }, "PATCH", path, profileQuery(profile, first = true),
            build = { id -> path to SessionFence.withIdentity(edit, id).toString() }).map { }
    }

    suspend fun deleteSession(sessionId: String, profile: String? = null): Result<Unit> {
        val path = "/api/sessions/$sessionId"
        return SessionFence.mutate({ m, p, b -> exchange(m, p, b) }, "DELETE", path, profileQuery(profile, first = true),
            build = { id -> (path + SessionFence.deleteQuery(profile, id)) to null }).map { }
    }

    /**
     * Bot Mode (2.8): a Bot Chat lives in ITS profile's state.db, and the dashboard serves
     * every local profile from one process — `?profile=<name>` on the session routes opens
     * that profile's store instead of the launch profile's. Blank/null = the launch profile,
     * exactly the old request.
     */
    private fun profileQuery(profile: String?, first: Boolean = false): String {
        val p = profile?.trim().orEmpty()
        if (p.isEmpty()) return ""
        return (if (first) "?" else "&") + "profile=" + java.net.URLEncoder.encode(p, "UTF-8")
    }

    /**
     * Gateway-native STT (protocol §5.1): the recorded take, base64'd into a data URL.
     * Zero-config on a stock install — the gateway lazy-installs local faster-whisper on
     * FIRST use, so the first call can sit for a while (long read timeout, caller shows a
     * warming state). An empty transcript is SUCCESS (silence), not an error.
     */
    suspend fun transcribe(audio: ByteArray, mime: String = "audio/mp4"): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                // android.util.Base64, not java.util.Base64: both are available at minSdk 26,
                // and this one has the NO_WRAP flag the header needs.
                val b64 = android.util.Base64.encodeToString(audio, android.util.Base64.NO_WRAP)
                val body = """{"data_url":"data:$mime;base64,$b64"}"""
                val hdr = authHeader()
                val req = Request.Builder()
                    .url("$base/api/audio/transcribe")
                    .post(body.toRequestBody("application/json".toMediaType()))
                    .apply { hdr?.let { header(it.first, it.second) } }
                    .build()
                // Not the shared client: its 30s read timeout is tuned for list calls, and a
                // cold faster-whisper install/first-load can legitimately take minutes.
                val sttClient = client.newBuilder()
                    .readTimeout(240, TimeUnit.SECONDS)
                    .build()
                sttClient.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) error(
                        "HTTP ${resp.code} for /api/audio/transcribe" +
                            raw.take(160).let { if (it.isBlank()) "" else " — $it" }
                    )
                    val o = json.parseToJsonElement(raw).jsonObject
                    if (o.bool("ok")) o.str("transcript").orEmpty()
                    else error("transcribe not ok: ${raw.take(160)}")
                }
            }
        }

    /**
     * `POST /api/audio/speak` — the gateway's own one-shot TTS (protocol §5.2). JSON `{text}`
     * in, `{ok, data_url: "data:audio/mpeg;base64,…"}` out; returns the decoded audio bytes.
     * Zero-config on stock (edge TTS, keyless). No voice params on the wire — config-driven.
     */
    suspend fun speak(text: String): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            val body = kotlinx.serialization.json.buildJsonObject {
                put("text", kotlinx.serialization.json.JsonPrimitive(text))
            }.toString()
            val hdr = authHeader()
            val req = Request.Builder()
                .url("$base/api/audio/speak")
                .post(body.toRequestBody("application/json".toMediaType()))
                .apply { hdr?.let { header(it.first, it.second) } }
                .build()
            // Synthesis is compute/network-bound server-side; the list-call timeout is too tight.
            val ttsClient = client.newBuilder().readTimeout(120, TimeUnit.SECONDS).build()
            ttsClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error(
                    "HTTP ${resp.code} for /api/audio/speak" +
                        raw.take(160).let { if (it.isBlank()) "" else " — $it" }
                )
                val o = json.parseToJsonElement(raw).jsonObject
                if (!o.bool("ok")) error("speak not ok: ${raw.take(160)}")
                val dataUrl = o.str("data_url") ?: error("speak reply had no data_url")
                val b64 = dataUrl.substringAfter("base64,", "")
                if (b64.isEmpty()) error("speak data_url not base64: ${dataUrl.take(40)}")
                android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
            }
        }
    }

    /**
     * `GET /api/files/download?path=` — bytes of a file the agent wrote on the gateway host
     * (protocol §4.2 managed files; the `MEDIA:<path>` hand-off resolves through here, same
     * as Desktop's `#media:` links). Auth is the session-token header; on a stock local install
     * any path under the gateway user's home is servable, hosted installs lock to their root.
     * 100 MB server cap; a long read timeout because a PDF over the tailnet is not a list call.
     */
    suspend fun downloadFile(path: String): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "$base/api/files/download?path=" + java.net.URLEncoder.encode(path, "UTF-8")
            val hdr = authHeader()
            val req = Request.Builder()
                .url(url)
                .apply { hdr?.let { header(it.first, it.second) } }
                .build()
            val dl = client.newBuilder().readTimeout(120, TimeUnit.SECONDS).build()
            dl.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val raw = resp.body?.string().orEmpty()
                    error("HTTP ${resp.code} for /api/files/download" + raw.take(160).let { if (it.isBlank()) "" else " — $it" })
                }
                resp.body?.let(::boundedBytes) ?: error("empty body for /api/files/download")
            }
        }
    }

    /**
     * How big a file on the gateway host is, without moving its bytes (3.2 turn outputs): the
     * dashboard's `GET /api/fs/stat`. Null when the host says there is no such file (never
     * written, or removed since). A dashboard that predates the route is asked with a one-byte
     * ranged `GET /api/files/download` instead, and its `Content-Range` names the size.
     */
    suspend fun fileSize(path: String): Result<Long?> = withContext(Dispatchers.IO) {
        runCatching {
            val q = java.net.URLEncoder.encode(path, "UTF-8")
            val (code, body) = exchange("GET", "/api/fs/stat?path=$q", null).getOrThrow()
            when {
                code in 200..299 -> (json.parseToJsonElement(body).jsonObject["size"] as? JsonPrimitive)?.longOrNull
                    ?: error("stat answered without a size")
                code == 404 && body.contains("No such API endpoint") -> rangeProbe(q)
                code == 404 -> null
                else -> error("HTTP $code for /api/fs/stat" + body.take(160).let { if (it.isBlank()) "" else " — $it" })
            }
        }
    }

    private suspend fun rangeProbe(encodedPath: String): Long? {
        val req = Request.Builder()
            .url("$base/api/files/download?path=$encodedPath")
            .header("Range", "bytes=0-0")
            .apply { authHeader()?.let { header(it.first, it.second) } }
            .build()
        return client.newCall(req).execute().use { resp ->
            when {
                resp.code == 404 -> null
                resp.code == 206 -> resp.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                    ?: error("no Content-Range on a ranged reply")
                resp.isSuccessful -> resp.body?.contentLength()?.takeIf { it >= 0 } ?: error("no length")
                else -> error("HTTP ${resp.code} for /api/files/download")
            }
        }
    }

    /**
     * A file off the gateway host, streamed to [dest] on the phone (3.2 turn outputs): never
     * held in memory, so a long render or a big print file costs disk, not heap. [media]
     * (audio, video) reads `GET /api/files/stream`, which has no size cap for media; anything
     * else reads `/api/files/download` (the server's 100 MB cap). Refused past [maxBytes].
     * Written beside [dest] and renamed in, so a cut transfer never leaves half a file.
     */
    suspend fun downloadToFile(
        path: String,
        dest: java.io.File,
        maxBytes: Long,
        media: Boolean = false,
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val route = if (media) "/api/files/stream" else "/api/files/download"
            val req = Request.Builder()
                .url("$base$route?path=" + java.net.URLEncoder.encode(path, "UTF-8"))
                .apply { authHeader()?.let { header(it.first, it.second) } }
                .build()
            val dl = client.newBuilder().readTimeout(120, TimeUnit.SECONDS).build()
            dl.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code} for $route")
                val body = resp.body ?: error("empty body for $route")
                if (body.contentLength() > maxBytes) error("too large (${body.contentLength() / (1024 * 1024)} MB)")
                dest.parentFile?.mkdirs()
                val tmp = java.io.File(dest.parentFile, dest.name + ".part")
                var total = 0L
                try {
                    body.byteStream().use { input ->
                        tmp.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > maxBytes) error("too large (over ${maxBytes / (1024 * 1024)} MB)")
                                out.write(buf, 0, n)
                            }
                        }
                    }
                    if (!tmp.renameTo(dest)) error("could not keep $path")
                } finally {
                    tmp.delete()
                }
                total
            }
        }
    }

    /**
     * A text file off the gateway host, as the dashboard's spot editor reads it (2.13 artifact
     * viewer). [truncated] means the server stopped at its preview cap (512 KiB) and [text] is
     * the head of the file — fetch the whole thing through [downloadFile] then. [language] is
     * the server's guess from the extension; [mimeType] likewise.
     */
    data class ReadText(
        val text: String,
        val language: String,
        val mimeType: String,
        val byteSize: Long,
        val truncated: Boolean,
    )

    /**
     * `GET /api/fs/read-text?path=` — any absolute path the agent names, gated only by the
     * dashboard's sensitive-path denylist (`web_routers/files.py`); a `.env` answers 403 with
     * the server's own sentence, which [send] carries into the failure. The route reads no
     * `profile` today; it is accepted here so the call shape matches its siblings and the
     * query is already right the day the server learns it.
     */
    suspend fun readText(path: String, profile: String? = null): Result<ReadText> =
        get("/api/fs/read-text?path=" + java.net.URLEncoder.encode(path, "UTF-8") + profileQuery(profile))
            .mapCatching { body ->
                val o = json.parseToJsonElement(body).jsonObject
                ReadText(
                    text = o.str("text").orEmpty(),
                    language = o.str("language") ?: "text",
                    mimeType = o.str("mimeType") ?: "text/plain",
                    byteSize = (o["byteSize"] as? JsonPrimitive)?.longOrNull ?: 0L,
                    truncated = o.bool("truncated"),
                )
            }

    /**
     * Bytes of an absolute `http(s)` URL an agent handed over as a `MEDIA:` ref — a reaction GIF
     * it pulled off the web, an image it linked rather than wrote to disk. `/api/files/download`
     * cannot serve these: it resolves a PATH on the gateway host, and hands back an HTTP error
     * for anything that starts with a scheme, which is what a linked GIF looked like until now.
     *
     * The session token goes ONLY to the gateway's own origin. An agent's `MEDIA:` value is
     * remote text; sending Keryx's credential along to whatever host it names would hand the
     * gateway's key to a stranger because a model typed a URL.
     */
    suspend fun downloadUrl(url: String): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            val hdr = if (sameOrigin(url, base)) authHeader() else null
            val req = Request.Builder()
                .url(url)
                .apply { hdr?.let { header(it.first, it.second) } }
                .build()
            val dl = client.newBuilder().readTimeout(120, TimeUnit.SECONDS).build()
            dl.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code} for $url")
                resp.body?.let(::boundedBytes) ?: error("empty body for $url")
            }
        }
    }

    /** A body read into memory, refused past [MAX_DOWNLOAD_BYTES] (a `MEDIA:` link to a disk
     *  image ran the app out of memory). Checks the declared length, then counts. */
    private fun boundedBytes(body: okhttp3.ResponseBody): ByteArray {
        if (body.contentLength() > MAX_DOWNLOAD_BYTES) error("too large to open here (${body.contentLength() / (1024 * 1024)} MB)")
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        body.byteStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > MAX_DOWNLOAD_BYTES) error("too large to open here (over ${MAX_DOWNLOAD_BYTES / (1024 * 1024)} MB)")
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    /** Same scheme, host and port — a path prefix is not identity, and neither is a suffix match. */
    private fun sameOrigin(a: String, b: String): Boolean = runCatching {
        val x = java.net.URI(a)
        val y = java.net.URI(b)
        x.scheme.equals(y.scheme, ignoreCase = true) &&
            x.host.equals(y.host, ignoreCase = true) &&
            x.port == y.port
    }.getOrDefault(false)

    /** The auth header for one request: native bearer (rotating) or the legacy token. */
    private suspend fun authHeader(): Pair<String, String>? =
        auth?.header(base)
            ?: token.takeIf { it.isNotBlank() }?.let { "X-Hermes-Session-Token" to it }

    /**
     * One authenticated request, answered with its status and body WHATEVER the status. For the
     * callers that branch on the code rather than fail on it (2.16 Hub tools): a route an older
     * dashboard lacks answers 404/405, which hides a panel instead of erroring it. [send] is
     * this plus "anything outside 2xx is a failure".
     */
    /**
     * The shared client's 30 s read timeout, stretched for the few routes the gateway builds
     * slowly (3.0): the plugin hub took 22 to 109 s inside a busy gateway on 11-04 while the same
     * work took 3 s on its own, and an install clones a repo.
     */
    private val slowClient by lazy { client.newBuilder().readTimeout(SLOW_READ_S, TimeUnit.SECONDS).build() }

    internal suspend fun exchange(
        method: String,
        path: String,
        jsonBody: String?,
        slow: Boolean = false,
    ): Result<Pair<Int, String>> = withContext(Dispatchers.IO) {
        runCatching {
            fun run(hdr: Pair<String, String>?): Pair<Int, String> {
                val req = Request.Builder()
                    .url(base + path)
                    .method(method, jsonBody?.toRequestBody("application/json".toMediaType()))
                    .apply { hdr?.let { header(it.first, it.second) } }
                    .build()
                return (if (slow) slowClient else client).newCall(req).execute().use { resp ->
                    resp.code to resp.body?.string().orEmpty()
                }
            }
            var (code, body) = run(authHeader())
            // A native-mode 401 = the access token died server-side (restart, clock skew) —
            // rotate through the refresh token once and retry once; a second 401 is real.
            if (code == 401 && auth?.nativeMode == true && auth.bearer(base, force = true) != null) {
                val retry = run(authHeader()); code = retry.first; body = retry.second
            }
            code to body
        }
    }

    private suspend fun send(method: String, path: String, jsonBody: String?): Result<String> =
        exchange(method, path, jsonBody).mapCatching { (code, body) ->
            // Carry the server's own words into the failure: "HTTP 404" alone sent us
            // hunting the transport when the gateway was already explaining itself.
            if (code !in 200..299) error(
                "HTTP $code for $path" + body.take(160).let { if (it.isBlank()) "" else " — $it" }
            )
            body
        }

    private suspend fun get(path: String): Result<String> = send("GET", path, null)

    /**
     * One dashboard REST call for a surface that keeps its own parsing elsewhere (2.16: the
     * Runs editor's `/api/cron/…`, the mission editor's `/api/plugins/kanban/…`). Same auth and
     * rotate-once retry as every call here — never a second client beside this one. A non-2xx
     * fails as `HTTP <code> for <path> — <body>`, the server's words included.
     */
    suspend fun call(method: String, path: String, jsonBody: String? = null): Result<String> =
        send(method, path, jsonBody)

    // The Shipyard moved to ShipyardRest (Hermes Link base) — this base never mounts the
    // git routes (2.6.0 device walk, 08-31).

    // Safe casts throughout: a field Hermes sends as an object or array reads as absent, never throws.
    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    /** `_lineage_ids` (root → tip), else the bare `_lineage_root_id` an older gateway sends. */
    private fun JsonObject.lineage(): List<String> =
        (this["_lineage_ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?: listOfNotNull(str("_lineage_root_id")?.takeIf { it.isNotBlank() })

    private fun JsonObject.bool(key: String): Boolean = (this[key] as? JsonPrimitive)?.contentOrNull == "true"
    /** Server timestamps are REAL epoch seconds (may be fractional); the app runs on millis. */
    private fun JsonObject.epochMs(key: String): Long =
        (((this[key] as? JsonPrimitive)?.doubleOrNull) ?: 0.0).let { (it * 1000).toLong() }

    private fun imagePlaceholders(text: String): String =
        if ("[image]" !in text) text
        else text.lines().joinToString("\n") { if (it.trim() == "[image]") "🖼 image" else it }.trim()

    /** `content` is a plain string OR a multimodal part array — flatten to displayable text. */
    private fun JsonObject.textContent(): String {
        val el = this["content"] ?: return ""
        return when (el) {
            is JsonArray -> el.joinToString("\n") { part ->
                val p = (part as? JsonObject) ?: return@joinToString ""
                p.str("text") ?: p.str("content") ?: if (p.str("type") == "image_url") "🖼 image" else ""
            }.trim()
            // Hermes stores dict content as-is; show its text if it has one.
            is JsonObject -> el.str("text") ?: el.str("content") ?: ""
            // `inline_images=false` (the page query) sends each image as an "[image]" line.
            else -> (el as? JsonPrimitive)?.contentOrNull?.let(::imagePlaceholders) ?: ""
        }
    }
}

/** The most a media or file download reads into memory. */
private const val MAX_DOWNLOAD_BYTES = 64L * 1024 * 1024

/** How long a slow dashboard route may take to answer (see GatewayRest.exchange). */
private const val SLOW_READ_S = 150L
