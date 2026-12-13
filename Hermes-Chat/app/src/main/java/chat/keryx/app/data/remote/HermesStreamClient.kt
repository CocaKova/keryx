package chat.keryx.app.data.remote

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Tier-1 of the dual-tier streaming architecture: a transient Server-Sent-Events subscription to
 * the Hermes gateway's Keryx side-channel (`GET /keryx/stream` on the OpenAI-compatible API server,
 * see hermes-plugin/keryx-stream/). Tokens render live from here; the Matrix room only ever gets
 * the single final committed message — zero m.replace bloat on the homeserver.
 *
 * The subscription is per-turn and per-room: opened right before the command is sent, closed once
 * the final Matrix event has synced (or the turn is abandoned). If this channel can't connect at
 * all the caller falls back to tier-2 (rendering whatever the Matrix sync delivers, including
 * throttled m.replace edits when the gateway has protocol streaming enabled).
 *
 * Wire format (one JSON object per SSE `data:` line):
 *   event: delta   data: {"text": "…incremental tokens…"}
 *   event: segment data: {"final": false}          — a segment boundary (text → tool → text)
 *   event: status  data: {"text": "{kind,text?}"}  — lifecycle status (compaction above all); kind
 *                                                  "ready" clears it
 *   event: stop    data: {"text": "<full final>"}  — turn complete; text is the committed body
 *   event: ping    data: {}                        — keepalive, ignored
 */
class HermesStreamClient(
    private val baseUrl: String,
    private val apiKey: String,
    allowInsecure: Boolean = false,
    /** When set, every successful GET's raw body is handed here keyed by path — the Agent Hub's
     *  offline cache. Kept as a plain hook so this client stays free of Android storage types. */
    private val snapshotStore: ((path: String, json: String) -> Unit)? = null,
    /** The kanban board every `/keryx/kanban/…` call speaks to (3.0); null = the gateway's current. */
    private val kanbanBoardSlug: () -> String? = { null },
) {

    sealed interface Event {
        /** Incremental assistant text. */
        data class Delta(val text: String) : Event
        /** Incremental reasoning/thinking text (streamed live, before any answer tokens). */
        data class Reasoning(val text: String) : Event
        /** A segment boundary — the current text run ended (e.g. a tool call interleaves). */
        data object SegmentBreak : Event
        /** One beat of the tool / subagent theater (2.4). */
        data class Tool(val event: chat.keryx.core.model.TheaterEvent) : Event
        /** Turn finished. [finalText] is the exact body Hermes commits to Matrix (may be null if
         *  the server couldn't include it; match then falls back to accumulated text). */
        data class Stop(val finalText: String?) : Event
        /** Context occupancy at the finish line: the last API call's prompt size against the
         *  model's window. Published by the gateway just before stop (the channel is transient,
         *  so anything after stop would never arrive). */
        data class Usage(val used: Long, val max: Long, val model: String) : Event
        /** A lifecycle status the gateway would otherwise swallow — above all context compaction,
         *  which is minutes of silence with nothing else on the wire (2.5.7). `ready` (a null
         *  status) ends it. */
        data class Status(val status: chat.keryx.core.model.SessionStatus?) : Event
        /** A turn starts on the channel. [marker] is keryx-stream's `follow` when a follower opens a
         *  turn it replays from its beginning (3.1.0-beta.5): the view starts over. The plugin's own
         *  hooks send one per API call with no text; those must not reset anything. */
        data class Start(val marker: String?) : Event
        /** Commentary beside a tool call that the deltas did not carry (keryx-stream `interim`). */
        data class Interim(val text: String) : Event
        /** The SSE channel is connected and live. */
        data object Opened : Event
        /** The channel failed or dropped. [connected] tells whether any bytes ever flowed —
         *  a never-connected channel triggers the fallback tier, a dropped one shows an alert. */
        data class Failed(val reason: String, val connected: Boolean) : Event
    }

    private val json = Json { ignoreUnknownKeys = true }

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        // SSE is a long-lived read: no read timeout, the server pings to keep NATs open.
        .readTimeout(0, TimeUnit.MILLISECONDS)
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

    /**
     * Subscribe to the side-channel for [roomId]. Cold flow: the SSE connection lives exactly as
     * long as the collector. All terminal states surface as [Event.Failed]/[Event.Stop] rather
     * than exceptions, so the collector's `when` is the single place stream state is decided.
     */
    fun stream(roomId: String): Flow<Event> =
        subscribe("platform=matrix&chat_id=" + java.net.URLEncoder.encode(roomId, "UTF-8"))

    /**
     * A direct session some OTHER door is running (3.1.0-beta.5): keryx-stream 0.9 follows it on
     * the gateway's own socket and serves its turn here, keyed `platform=local` by the stored id.
     * [profile] names the agent profile the session lives in; null for the gateway's own. Only
     * worth calling when the Link's health lists `stream.follow` ([linkFeatures]).
     */
    fun streamLocal(storedId: String, profile: String?): Flow<Event> = subscribe(
        "platform=local&chat_id=" + java.net.URLEncoder.encode(storedId, "UTF-8") +
            (profile?.takeIf { it.isNotBlank() }?.let { "&profile=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""),
    )

    private fun subscribe(query: String): Flow<Event> = callbackFlow {
        val url = baseUrl.trimEnd('/') + "/keryx/stream?" + query
        val request = Request.Builder()
            .url(url)
            .header("Accept", "text/event-stream")
            .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
            .build()

        var connected = false
        val source = EventSources.createFactory(client).newEventSource(
            request,
            object : EventSourceListener() {
                override fun onOpen(eventSource: EventSource, response: Response) {
                    connected = true
                    trySendBlocking(Event.Opened)
                }

                override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                    when (type) {
                        "delta" -> parseText(data)?.let { trySendBlocking(Event.Delta(it)) }
                        "reasoning" -> parseText(data)?.let { trySendBlocking(Event.Reasoning(it)) }
                        "segment" -> trySendBlocking(Event.SegmentBreak)
                        "start" -> trySendBlocking(Event.Start(parseText(data)))
                        "interim" -> parseText(data)?.let { trySendBlocking(Event.Interim(it)) }
                        "tool" -> parseTheater(data)?.let { trySendBlocking(Event.Tool(it)) }
                        "usage" -> parseUsage(data)?.let { trySendBlocking(it) }
                        "status" -> parseStatus(data)?.let { trySendBlocking(it) }
                        "stop" -> {
                            trySendBlocking(Event.Stop(parseText(data)))
                            close() // turn done — tear the transient channel down
                        }
                        // "ping" and unknown events: ignore (forward-compatible).
                    }
                }

                override fun onClosed(eventSource: EventSource) {
                    // Server closed without a stop event: treat as a drop so the UI can recover.
                    trySendBlocking(Event.Failed("closed by server", connected))
                    close()
                }

                override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                    val reason = t?.message ?: response?.let { "HTTP ${it.code}" } ?: "connection failed"
                    trySendBlocking(Event.Failed(reason, connected))
                    close()
                }
            },
        )
        awaitClose { source.cancel() }
    }

    private fun parseText(data: String): String? = try {
        (json.parseToJsonElement(data).jsonObject["text"] as? JsonPrimitive)?.content
    } catch (e: Exception) {
        null
    }

    /**
     * A `tool` frame: the theater vocabulary, nested in the same {"text": …} envelope as usage.
     * Unknown phases parse fine and the reducer ignores them, so a newer gateway can add beats
     * without a client release.
     */
    private fun parseTheater(data: String): chat.keryx.core.model.TheaterEvent? = try {
        val obj = json.parseToJsonElement(parseText(data) ?: return null).jsonObject
        fun str(k: String) = (obj[k] as? JsonPrimitive)?.content.orEmpty()
        fun int(k: String) = (obj[k] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt()
        val phase = str("phase")
        if (phase.isBlank()) null
        else chat.keryx.core.model.TheaterEvent(
            phase = phase,
            kind = str("kind"),
            name = str("name"),
            preview = str("preview"),
            ok = (obj["ok"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull(),
            ms = str("ms").toLongOrNull() ?: 0L,
            result = str("result"),
            child = str("child"),
            diff = str("diff"),
            added = int("added") ?: 0,
            removed = int("removed") ?: 0,
            truncated = (obj["truncated"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false,
            goal = str("goal"),
            sessionId = str("session"),
            model = str("model"),
            status = str("status"),
            summary = str("summary"),
            taskIndex = int("task_index"),
            taskCount = int("task_count"),
            depth = int("depth"),
            toolCount = int("tool_count"),
            inputTokens = int("input_tokens"),
            outputTokens = int("output_tokens"),
            reasoningTokens = int("reasoning_tokens"),
            apiCalls = int("api_calls"),
            filesRead = int("files_read_n"),
            filesWritten = int("files_written_n"),
            durationSeconds = str("duration_seconds").toDoubleOrNull(),
        )
    } catch (e: Exception) {
        null
    }

    /** `{"kind": "compacting"|"lifecycle"|"warning"|"ready", "text"?: …}` in the envelope. */
    private fun parseStatus(data: String): Event.Status? = try {
        val inner = parseText(data) ?: return null
        val obj = json.parseToJsonElement(inner).jsonObject
        val kind = (obj["kind"] as? JsonPrimitive)?.content.orEmpty()
        val text = (obj["text"] as? JsonPrimitive)?.content.orEmpty()
        when {
            kind.isBlank() -> null
            kind == "ready" || text.isBlank() -> Event.Status(null)
            else -> Event.Status(chat.keryx.core.model.SessionStatus.of(kind, text))
        }
    } catch (e: Exception) {
        null
    }

    /** The usage frame nests its JSON in the standard {"text": …} envelope. */
    private fun parseUsage(data: String): Event.Usage? = try {
        val inner = parseText(data) ?: return null
        val obj = json.parseToJsonElement(inner).jsonObject
        val used = (obj["used"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
        val max = (obj["max"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
        if (used <= 0L || max <= 0L) null
        else Event.Usage(used, max, (obj["model"] as? JsonPrimitive)?.content.orEmpty())
    } catch (e: Exception) {
        null
    }

    /** What the active brain's reasoning dial looks like (from `GET /keryx/capabilities`). */
    data class ReasoningCaps(
        val model: String,
        /** "binary" (local enable_thinking switch), "effort" (full scale), or "none". */
        val mode: String,
        /** /reasoning command args in menu order (e.g. ["none","high"] for binary). */
        val levels: List<String>,
        /** Optional display labels per arg (binary: none→Off, high→On). */
        val labels: Map<String, String>,
        /** The currently configured arg. */
        val current: String,
        /** Matrix room id → agent profile name (the gateway's routing-only multiplex map).
         *  Empty when the gateway predates the field or no map is configured. */
        val roomProfiles: Map<String, String> = emptyMap(),
        /** The Shipyard door: `keryx.git.enabled` on the gateway. False when the gateway
         *  predates the field — no dead doors. */
        val git: Boolean = false,
        /** Provider slug behind [model] ("xai-oauth", "custom"); blank on older gateways. */
        val provider: String = "",
        /** Whose dial this is: "session" when the gateway resolved one session's brain,
         *  "global" when it answered with config.yaml's default (older gateways: blank). */
        val scope: String = "",
    )

    /**
     * Fetch the gateway's reasoning capabilities for the active brain, so the app's reasoning
     * menu can match what the model actually supports (a local vLLM brain is a binary
     * enable_thinking switch; cloud providers take the full effort scale). Gateways without the
     * keryx-stream plugin 404 here — callers treat failure as "unknown, show the generic menu".
     */
    suspend fun capabilities(
        model: String? = null,
        provider: String? = null,
        sessionId: String? = null,
    ): Result<ReasoningCaps> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            // Scope the probe to ONE brain: the session's live route when the door knows it
            // (model + provider), else the stored session (the gateway reads its row). Bare =
            // the global default — the pre-2.6.3 answer, and the wrong ladder for a session
            // that picked a cloud model while the profile default is the local brain.
            val url = (baseUrl.trimEnd('/') + "/keryx/capabilities").toHttpUrl().newBuilder().apply {
                model?.takeIf { it.isNotBlank() }?.let { addQueryParameter("model", it) }
                provider?.takeIf { it.isNotBlank() }?.let { addQueryParameter("provider", it) }
                sessionId?.takeIf { it.isNotBlank() }?.let { addQueryParameter("session_id", it) }
            }.build()
            val request = Request.Builder()
                .url(url)
                .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
                .build()
            val probe = client.newBuilder().readTimeout(5, TimeUnit.SECONDS).build()
            probe.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val reasoning = obj["reasoning"]?.jsonObject ?: error("no reasoning block")
                ReasoningCaps(
                    model = (obj["model"] as? JsonPrimitive)?.content.orEmpty(),
                    mode = (reasoning["mode"] as? JsonPrimitive)?.content ?: "effort",
                    levels = (reasoning["levels"] as? kotlinx.serialization.json.JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty(),
                    labels = (reasoning["labels"] as? kotlinx.serialization.json.JsonObject)
                        ?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }
                        ?.toMap().orEmpty(),
                    current = (reasoning["current"] as? JsonPrimitive)?.content.orEmpty(),
                    roomProfiles = (obj["room_profiles"] as? kotlinx.serialization.json.JsonObject)
                        ?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }
                        ?.toMap().orEmpty(),
                    git = (obj["git"] as? JsonPrimitive)?.content == "true",
                    provider = (obj["provider"] as? JsonPrimitive)?.content.orEmpty(),
                    scope = (obj["scope"] as? JsonPrimitive)?.content.orEmpty(),
                )
            }
        }
    }

    /** One slash command actually installed on the connected gateway (from `GET /keryx/commands`). */
    companion object {
        /** The gateway's catalog first (it has skills); the plugin's rows fill in what it lacks:
         *  commands it doesn't list, plus a category, aliases or argument hint it left blank. */
        fun mergeCommands(catalog: List<GatewayCommand>, plugin: List<GatewayCommand>): List<GatewayCommand> {
            if (catalog.isEmpty()) return plugin
            val pluginBy = plugin.associateBy { it.cmd }
            val merged = catalog.map { c ->
                val p = pluginBy[c.cmd] ?: return@map c
                c.copy(
                    category = c.category.ifBlank { p.category },
                    argsHint = c.argsHint.ifBlank { p.argsHint },
                    aliases = c.aliases.ifEmpty { p.aliases },
                )
            }
            val have = merged.mapTo(HashSet()) { it.cmd }
            return merged + plugin.filter { it.cmd !in have }
        }
    }

    data class GatewayCommand(
        val cmd: String,
        val description: String,
        val category: String,
        /** Argument placeholder ("<prompt>", "[name]"); blank = command takes no arguments. */
        val argsHint: String,
        val aliases: List<String>,
    )

    /**
     * Fetch the gateway's live slash-command registry (core commands + plugin-registered ones),
     * so the "/" autocomplete reflects the system Keryx is actually pointed at instead of a
     * hardcoded preset. Gateways without the keryx-stream plugin 404 — callers keep the preset.
     */
    suspend fun commands(): Result<List<GatewayCommand>> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(baseUrl.trimEnd('/') + "/keryx/commands")
                .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
                .build()
            val probe = client.newBuilder().readTimeout(5, TimeUnit.SECONDS).build()
            probe.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                (obj["commands"] as? kotlinx.serialization.json.JsonArray)
                    ?.mapNotNull { el ->
                        val c = el as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                        val cmd = (c["cmd"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                        GatewayCommand(
                            cmd = cmd,
                            description = (c["description"] as? JsonPrimitive)?.content.orEmpty(),
                            category = (c["category"] as? JsonPrimitive)?.content.orEmpty(),
                            argsHint = (c["args_hint"] as? JsonPrimitive)?.content.orEmpty(),
                            aliases = (c["aliases"] as? kotlinx.serialization.json.JsonArray)
                                ?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty(),
                        )
                    }.orEmpty()
            }
        }
    }

    /** Starter prompts for an empty chat (2.17.3), written by the gateway's title model from what
     *  this profile's user talks about. [pending] = nothing cached yet; ask again shortly. */
    data class StarterSuggestions(val prompts: List<String>, val pending: Boolean)

    /** `GET /keryx/suggestions` — 404 on a gateway whose keryx-stream predates it (callers keep
     *  their generic starters). [profile] null = the gateway's own profile. */
    suspend fun suggestions(profile: String?): Result<StarterSuggestions> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val q = profile?.takeIf { it.isNotBlank() }?.let { "?profile=" + java.net.URLEncoder.encode(it, "UTF-8") }.orEmpty()
            val request = Request.Builder()
                .url(baseUrl.trimEnd('/') + "/keryx/suggestions" + q)
                .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
                .build()
            val probe = client.newBuilder().readTimeout(8, TimeUnit.SECONDS).build()
            probe.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                StarterSuggestions(
                    prompts = (obj["prompts"] as? kotlinx.serialization.json.JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.takeIf(String::isNotEmpty) }
                        .orEmpty(),
                    pending = (obj["pending"] as? JsonPrimitive)?.content == "true",
                )
            }
        }
    }

    /** The active petdex mascot (from `GET /keryx/pet`) — spritesheet plus render geometry.
     *  Pets are configured server-side (`display.pet.*`), so the phone shows exactly the pet the
     *  desktop and TUI show. */
    data class PetInfo(
        val enabled: Boolean,
        val slug: String,
        val displayName: String,
        /** `mtime_ns:size` of the sheet on the gateway — cache key for the payload. */
        val revision: String,
        /** Base64 spritesheet (webp/png); empty on `meta=true` probes. */
        val spritesheetBase64: String,
        val frameW: Int,
        val frameH: Int,
        /** Frames one full animation loop steps through (petdex `steps(6)`). */
        val framesPerState: Int,
        /** Duration of one full loop, ms. */
        val loopMs: Int,
        /** Sheet row taxonomy top→bottom (legacy 8-row or Codex 9-row names). */
        val stateRows: List<String>,
        /** Real (padding-trimmed) frame count per concrete row name — ragged sheets pad short
         *  rows with blank frames, and stepping into the padding reads as the pet blinking out. */
        val framesByRow: Map<String, Int>,
    )

    /**
     * Fetch the gateway's active pet. `meta = true` asks for just enabled/slug/revision — a cheap
     * probe so callers can skip re-downloading an unchanged ~2MB spritesheet payload. Gateways
     * without the keryx-stream plugin (or with the pet disabled) come back as failure/enabled=false;
     * callers simply don't show a mascot.
     */
    suspend fun pet(meta: Boolean = false): Result<PetInfo> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(baseUrl.trimEnd('/') + "/keryx/pet" + if (meta) "?meta=1" else "")
                .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
                .build()
            // The full payload carries the whole spritesheet — give it more room than the
            // 5s metadata probes get.
            val probe = client.newBuilder().readTimeout(if (meta) 5 else 20, TimeUnit.SECONDS).build()
            probe.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                fun str(key: String) = (obj[key] as? JsonPrimitive)?.content.orEmpty()
                fun int(key: String, dflt: Int) = (obj[key] as? JsonPrimitive)?.content?.toIntOrNull() ?: dflt
                PetInfo(
                    enabled = (obj["enabled"] as? JsonPrimitive)?.content == "true",
                    slug = str("slug"),
                    displayName = str("displayName"),
                    revision = str("spritesheetRevision"),
                    spritesheetBase64 = str("spritesheetBase64"),
                    frameW = int("frameW", 192),
                    frameH = int("frameH", 208),
                    framesPerState = int("framesPerState", 6),
                    loopMs = int("loopMs", 1100),
                    stateRows = (obj["stateRows"] as? kotlinx.serialization.json.JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty(),
                    framesByRow = (obj["framesByRow"] as? kotlinx.serialization.json.JsonObject)
                        ?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.toIntOrNull()?.let { k to it } }
                        ?.toMap().orEmpty(),
                )
            }
        }
    }

    /** One adoptable pet in the picker (installed pets merged with the petdex catalog). */
    data class PetGalleryEntry(
        val slug: String,
        val displayName: String,
        val installed: Boolean,
        /** petdex's hand-picked set — the picker surfaces these first. */
        val curated: Boolean,
        /** Hatched locally on the desktop (AI-generated), not from the catalog. */
        val generated: Boolean,
        /** petdex CDN sheet URL — passed to the thumb endpoint for uninstalled previews. */
        val spritesheetUrl: String,
    )

    data class PetGallery(
        val enabled: Boolean,
        /** Currently active slug ("" when none). */
        val active: String,
        val pets: List<PetGalleryEntry>,
    )

    /**
     * Fetch the adoptable-pets list (`GET /keryx/pets`). `localOnly = true` skips the petdex
     * manifest so installed pets render instantly; callers follow up with a full fetch — the
     * same two-phase load the desktop picker does.
     */
    suspend fun petGallery(localOnly: Boolean = false): Result<PetGallery> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(baseUrl.trimEnd('/') + "/keryx/pets" + if (localOnly) "?localOnly=1" else "")
                .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
                .build()
            // The full list rides on a remote manifest fetch server-side — allow for a slow first hit.
            val probe = client.newBuilder().readTimeout(if (localOnly) 5 else 20, TimeUnit.SECONDS).build()
            probe.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                PetGallery(
                    enabled = (obj["enabled"] as? JsonPrimitive)?.content == "true",
                    active = (obj["active"] as? JsonPrimitive)?.content.orEmpty(),
                    pets = (obj["pets"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { el ->
                        val p = el as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                        val slug = (p["slug"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                        PetGalleryEntry(
                            slug = slug,
                            displayName = (p["displayName"] as? JsonPrimitive)?.content ?: slug,
                            installed = (p["installed"] as? JsonPrimitive)?.content == "true",
                            curated = (p["curated"] as? JsonPrimitive)?.content == "true",
                            generated = (p["generated"] as? JsonPrimitive)?.content == "true",
                            spritesheetUrl = (p["spritesheetUrl"] as? JsonPrimitive)?.content.orEmpty(),
                        )
                    }.orEmpty(),
                )
            }
        }
    }

    /**
     * Adopt a pet (`POST /keryx/pet/select`): the gateway installs it from petdex if needed and
     * persists `display.pet.*` — the same path the desktop picker takes. Success returns the
     * display name. Generous timeout: a first adopt downloads the sheet from the CDN server-side.
     */
    suspend fun petSelect(slug: String): Result<String> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val payload = "{\"slug\":" + kotlinx.serialization.json.JsonPrimitive(slug).toString() + "}"
            val request = Request.Builder()
                .url(baseUrl.trimEnd('/') + "/keryx/pet/select")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
                .build()
            val probe = client.newBuilder().readTimeout(90, TimeUnit.SECONDS).build()
            probe.newCall(request).execute().use { resp ->
                val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                if (!resp.isSuccessful) {
                    val msg = (obj["error"] as? kotlinx.serialization.json.JsonObject)
                        ?.get("message")?.let { (it as? JsonPrimitive)?.content }
                    error(msg ?: "HTTP ${resp.code}")
                }
                (obj["displayName"] as? JsonPrimitive)?.content ?: slug
            }
        }
    }

    /**
     * Small idle-frame PNG for one pet (`GET /keryx/pet/thumb`) — the picker's row preview.
     * [url] is the petdex sheet URL for not-yet-installed pets (the gateway crops + caches
     * server-side). Failure or `ok: false` → Result failure; callers draw a placeholder.
     */
    suspend fun petThumb(slug: String, url: String = ""): Result<ByteArray> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val q = "slug=" + java.net.URLEncoder.encode(slug, "UTF-8") +
                (if (url.isNotBlank()) "&url=" + java.net.URLEncoder.encode(url, "UTF-8") else "")
            val request = Request.Builder()
                .url(baseUrl.trimEnd('/') + "/keryx/pet/thumb?" + q)
                .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
                .build()
            // Uninstalled previews make the gateway pull the sheet from the CDN first.
            val probe = client.newBuilder().readTimeout(30, TimeUnit.SECONDS).build()
            probe.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                if ((obj["ok"] as? JsonPrimitive)?.content != "true") error("no thumb for $slug")
                val b64 = (obj["thumbBase64"] as? JsonPrimitive)?.content ?: error("no thumb payload")
                android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
            }
        }
    }

    /**
     * One-shot gateway health probe (`GET /health`) for the Settings "Test link" button. Success
     * returns a short human line ("ok · hermes-agent 0.18.0"); every failure mode comes back as a
     * plain Result failure so the caller can toast the reason.
     */
    /** The Link's own health (`GET /keryx/health`, open): its version, whatever is behind it. */
    suspend fun linkHealth(): Result<String> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(baseUrl.trimEnd('/') + "/keryx/health").build()
            val probe = client.newBuilder().readTimeout(5, TimeUnit.SECONDS).build()
            probe.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                "keryx-stream " + ((obj["version"] as? JsonPrimitive)?.content ?: "?")
            }
        }
    }

    /**
     * The Link's feature list (`GET /keryx/health`, open): what this keryx-stream can do on the
     * Hermes behind it, derived on the server, never assumed (3.1.0-beta.5 reads `stream.follow`).
     */
    suspend fun linkFeatures(): Result<Set<String>> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(baseUrl.trimEnd('/') + "/keryx/health").build()
            val probe = client.newBuilder().readTimeout(5, TimeUnit.SECONDS).build()
            probe.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                (obj["features"] as? kotlinx.serialization.json.JsonArray)
                    ?.mapNotNullTo(HashSet()) { (it as? JsonPrimitive)?.content }
                    ?: emptySet()
            }
        }
    }

    suspend fun health(): Result<String> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(baseUrl.trimEnd('/') + "/health")
                .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
                .build()
            // The shared client has no read timeout (SSE); a health probe must not hang like that.
            val probe = client.newBuilder().readTimeout(5, TimeUnit.SECONDS).build()
            probe.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val status = (obj["status"] as? JsonPrimitive)?.content ?: "ok"
                val platform = (obj["platform"] as? JsonPrimitive)?.content
                val version = (obj["version"] as? JsonPrimitive)?.content
                listOfNotNull(status, platform, version).joinToString(" · ")
            }
        }
    }

    // --- Kanban (Missions) — /keryx/kanban/* --------------------------------------------------

    /** One task card on the board (summary shape from `GET /keryx/kanban/board`). */
    data class KanbanTask(
        val id: String,
        val title: String,
        val assignee: String,
        val status: String,
        val priority: Int,
        val createdBy: String,
        val createdAt: Long,
        val startedAt: Long?,
        val completedAt: Long?,
        val consecutiveFailures: Int,
        val bodyExcerpt: String,
        /** Full body — only populated on the detail call. */
        val body: String = "",
        val result: String = "",
        val lastFailureError: String = "",
        /** v0.20 per-task overrides (detail call only). Empty = inherit the profile's own. */
        val modelOverride: String = "",
        val providerOverride: String = "",
        val reasoningEffort: String = "",
        /** Why a blocked card stopped: needs_input / capability (the owner's move) or
         *  dependency / transient (it clears itself). Blank on older gateways. */
        val blockKind: String = "",
        /** What the card is asking for, in the worker's words: the block reason, or the review
         *  ask. Board cards carry an excerpt, the detail call the whole text. */
        val ask: String = "",
        /** Newest run handoff summary (excerpt on the board, full on detail). */
        val latestSummary: String = "",
        /** Waiting on its owner — a review, or a block no worker will clear by itself. */
        val needsYou: Boolean = false,
        /** Worst live diagnostic on the card; count 0 = none. Stale = all of them outlived. */
        val diagCount: Int = 0,
        val diagSeverity: String = "",
        val diagStale: Boolean = false,
        /** Detail only: how many times this card has bounced blocked → unblocked. */
        val blockRecurrences: Int = 0,
    )

    data class KanbanComment(val author: String, val body: String, val createdAt: Long)

    /** [detail] is the payload's one readable line — a block reason, a handoff summary, the
     *  status it landed in — so an event row says what happened, not only that it did. */
    data class KanbanEvent(
        val id: Long,
        val taskId: String,
        val kind: String,
        val createdAt: Long,
        val detail: String = "",
        val runId: Long? = null,
    )

    /** One attempt at the mission (`task_runs`): who ran it, how it ended, what it handed off. */
    data class KanbanRun(
        val id: Long,
        val profile: String,
        val status: String,
        val outcome: String,
        val summary: String,
        val error: String,
        val startedAt: Long,
        val endedAt: Long?,
        val durationSeconds: Long?,
        /** The worker's own gateway session (2.14.1) — its transcript, readable while the run is
         *  live. Null on a gateway that predates the field, or a run that never got a session
         *  (a spawn failure): the run card then stays what it was, a card with nothing behind it. */
        val sessionId: String? = null,
    )

    /** One distress signal, from the same rules `hermes kanban diag` runs. [stale] = a crash or
     *  failure streak a later run has already outlived — history, rendered dimmed. */
    data class KanbanDiagnostic(
        val kind: String,
        val severity: String,
        val title: String,
        val detail: String,
        /** The suggested first step's label, e.g. "Check logs: hermes kanban log t_…". */
        val suggestedAction: String,
        val stale: Boolean,
    )

    data class KanbanLink(val id: String, val title: String, val status: String)

    data class KanbanAttachment(val id: Long, val filename: String, val contentType: String, val size: Long)

    /** The whole board: tasks grouped by raw gateway status (column layout is the app's call).
     *  [needsYou] is the gateway's own top-level count of cards waiting on their owner — null on
     *  a plugin that never sent one, where the app counts the cards' flags itself. */
    data class KanbanBoard(
        val board: String,
        val tasks: Map<String, List<KanbanTask>>,
        val needsYou: Int? = null,
    )

    data class KanbanDetail(
        val task: KanbanTask,
        val comments: List<KanbanComment>,
        val events: List<KanbanEvent>,
        val runs: List<KanbanRun> = emptyList(),
        val diagnostics: List<KanbanDiagnostic> = emptyList(),
        val parents: List<KanbanLink> = emptyList(),
        val children: List<KanbanLink> = emptyList(),
        val attachments: List<KanbanAttachment> = emptyList(),
    )

    /** What `POST /task/{id}/reply` did: the comment always lands; [unblocked] says whether the
     *  card went back to work, [status] where it is now. */
    data class KanbanReply(val unblocked: Boolean, val status: String)

    private suspend fun kanbanCall(
        path: String,
        post: kotlinx.serialization.json.JsonObject? = null,
    ): kotlinx.serialization.json.JsonObject =
        apiCall(onBoard(path), method = if (post != null) "POST" else "GET", body = post)

    /** [path] aimed at the chosen board: every keryx-stream kanban route reads `?board=`. */
    private fun onBoard(path: String): String {
        val board = kanbanBoardSlug()?.takeIf { it.isNotBlank() } ?: return path
        val sep = if ('?' in path) '&' else '?'
        return path + sep + "board=" + java.net.URLEncoder.encode(board, "UTF-8")
    }

    /**
     * One authenticated JSON round-trip to the gateway. The gateway speaks two error dialects —
     * keryx/openai routes wrap `{"error":{"message":…}}`, the /api/jobs routes return a bare
     * `{"error":"…"}` string — both surface here as the exception message so every caller's
     * `Result.onFailure` shows the gateway's own words instead of an HTTP code.
     */
    /** A refusal from the gateway, carrying whatever structured extras the route attached.
     *  Subclasses IllegalStateException so existing `error(...)`-shaped handling still works. */
    class GatewayError(
        message: String,
        /** The raw-config editor's "this looks like a truncated paste" confirmation gate. */
        val needsForce: Boolean = false,
        /** The HTTP status (0 when the failure never reached a response) — a caller that
         *  probes for a route an older plugin lacks branches on 404, not on message text. */
        val httpStatus: Int = 0,
    ) : IllegalStateException(message)

    private suspend fun apiCall(
        path: String,
        method: String = "GET",
        body: kotlinx.serialization.json.JsonObject? = null,
        snapshotAs: String? = null,
        /** false = never cache this GET (per-run status polls would grow the store forever). */
        snapshot: Boolean = true,
        /** How long to wait for the answer; a long-poll route asks for more than the default. */
        readTimeoutSeconds: Long = 8,
    ): kotlinx.serialization.json.JsonObject = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + path)
            .apply {
                if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey")
                val payload = body?.toString()?.toRequestBody("application/json".toMediaType())
                when (method) {
                    "GET" -> get()
                    "POST" -> post(payload ?: ByteArray(0).toRequestBody(null))
                    "PUT" -> put(payload ?: ByteArray(0).toRequestBody(null))
                    "PATCH" -> patch(payload ?: ByteArray(0).toRequestBody(null))
                    "DELETE" -> if (payload != null) delete(payload) else delete()
                    else -> error("unsupported method $method")
                }
            }
            .build()
        val probe = client.newBuilder().readTimeout(readTimeoutSeconds, TimeUnit.SECONDS).build()
        probe.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val err = runCatching {
                    json.parseToJsonElement(text).jsonObject["error"]
                }.getOrNull()
                val msg = when (err) {
                    is kotlinx.serialization.json.JsonObject ->
                        (err["message"] as? JsonPrimitive)?.content
                    is JsonPrimitive -> err.contentOrNull
                    else -> null
                }
                // Structured extras travel with the exception so callers branch on a flag
                // instead of sniffing the message text.
                val needsForce = (err as? kotlinx.serialization.json.JsonObject)
                    ?.get("needs_force")
                    ?.let { (it as? JsonPrimitive)?.contentOrNull == "true" } == true
                throw GatewayError(msg ?: "HTTP ${resp.code}", needsForce, resp.code)
            }
            // Snapshot plain GETs only: parameterized paths (event cursors, per-id lookups) would
            // grow the cache without ever being re-read. A caller whose query is fixed rather than
            // a cursor opts in via [snapshotAs], which pins the cache key the seeded panels read.
            val snapshotKey = snapshotAs ?: path.takeIf { '?' !in it }
            if (snapshot && method == "GET" && snapshotKey != null) snapshotStore?.invoke(snapshotKey, text)
            json.parseToJsonElement(text).jsonObject
        }
    }

    /** A raw, never-snapshotted call on the Link base, for a feature that keeps its parsing in
     *  its own file (2.16's Hermes update panel). Throws [GatewayError] with the status. */
    internal suspend fun linkCall(
        path: String,
        method: String = "GET",
        body: kotlinx.serialization.json.JsonObject? = null,
        readTimeoutSeconds: Long = 8,
    ): kotlinx.serialization.json.JsonObject =
        apiCall(path, method = method, body = body, snapshot = false, readTimeoutSeconds = readTimeoutSeconds)

    suspend fun kanbanBoard(): Result<KanbanBoard> = runCatching {
        HubJson.kanbanBoard(kanbanCall("/keryx/kanban/board"))
    }

    suspend fun kanbanTask(taskId: String): Result<KanbanDetail> = runCatching {
        HubJson.kanbanDetail(kanbanCall("/keryx/kanban/task/$taskId"), taskId)
    }

    /** Create a mission. [triage] parks it spec-first; false lets the dispatcher pick it up.
     *  [priority] is the dispatcher's tiebreaker (higher = sooner); [goalMode] runs the worker
     *  in a goal loop — a judge re-reads the brief after each turn and it keeps going until the
     *  judge agrees (2.16; the plugin has read both since its kanban create landed). */
    suspend fun kanbanCreate(
        title: String,
        assignee: String,
        body: String,
        triage: Boolean,
        priority: Int = 0,
        goalMode: Boolean = false,
    ): Result<String> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("title", kotlinx.serialization.json.JsonPrimitive(title))
            put("assignee", kotlinx.serialization.json.JsonPrimitive(assignee))
            if (body.isNotBlank()) put("body", kotlinx.serialization.json.JsonPrimitive(body))
            put("triage", kotlinx.serialization.json.JsonPrimitive(triage))
            if (priority != 0) put("priority", kotlinx.serialization.json.JsonPrimitive(priority))
            if (goalMode) put("goal_mode", kotlinx.serialization.json.JsonPrimitive(true))
        }
        val obj = kanbanCall("/keryx/kanban/task", post = payload)
        (obj["task_id"] as? JsonPrimitive)?.content ?: error("no task_id in response")
    }

    /** Pin (or with blank [model] clear) the task's model override; applies on next dispatch. */
    suspend fun kanbanSetModel(taskId: String, model: String, provider: String = ""): Result<Unit> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("model", kotlinx.serialization.json.JsonPrimitive(model))
            if (provider.isNotBlank()) put("provider", kotlinx.serialization.json.JsonPrimitive(provider))
        }
        kanbanCall("/keryx/kanban/task/$taskId/settings", post = payload)
        Unit
    }

    /** Pin the task's thinking depth ("" inherits the profile; "none" is a real value = thinking off). */
    suspend fun kanbanSetReasoning(taskId: String, effort: String): Result<Unit> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("reasoning_effort", kotlinx.serialization.json.JsonPrimitive(effort))
        }
        kanbanCall("/keryx/kanban/task/$taskId/settings", post = payload)
        Unit
    }

    /**
     * The phone's answer to the agent's `keryx_tour` call (keryx-stream 0.6, tour.py): what the
     * tour engine did with [callId]'s action, the `{success, …}` object the tool hands the model.
     */
    suspend fun tourRespond(
        sessionId: String,
        callId: String,
        result: kotlinx.serialization.json.JsonObject,
    ): Result<Unit> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("session_id", kotlinx.serialization.json.JsonPrimitive(sessionId))
            put("call_id", kotlinx.serialization.json.JsonPrimitive(callId))
            put("result", result)
        }
        apiCall("/keryx/tour/respond", method = "POST", body = payload, snapshot = false)
        Unit
    }

    /**
     * The phone's answer to a text tool call (keryx-stream 0.8, phone.py): `<call id>#seen` when
     * a draft is in front of the user, then the call id itself with what happened.
     */
    suspend fun phoneRespond(
        sessionId: String,
        callId: String,
        result: kotlinx.serialization.json.JsonObject,
    ): Result<Unit> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("session_id", kotlinx.serialization.json.JsonPrimitive(sessionId))
            put("call_id", kotlinx.serialization.json.JsonPrimitive(callId))
            put("result", result)
        }
        apiCall("/keryx/phone/respond", method = "POST", body = payload, snapshot = false)
        Unit
    }

    suspend fun kanbanComment(taskId: String, body: String): Result<Unit> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("body", kotlinx.serialization.json.JsonPrimitive(body))
        }
        kanbanCall("/keryx/kanban/task/$taskId/comment", post = payload)
        Unit
    }

    /**
     * Answer a card that asked for something: the comment lands in the owner's name, and with
     * [unblock] the card goes back to work so its next run reads the answer. A gateway whose
     * plugin predates the route (404) gets a plain comment instead — the answer still lands,
     * the card just stays where it is, and [KanbanReply.unblocked] says so.
     */
    suspend fun kanbanReply(taskId: String, body: String, unblock: Boolean): Result<KanbanReply> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("body", kotlinx.serialization.json.JsonPrimitive(body))
            put("unblock", kotlinx.serialization.json.JsonPrimitive(unblock))
        }
        try {
            HubJson.kanbanReply(kanbanCall("/keryx/kanban/task/$taskId/reply", post = payload))
        } catch (e: GatewayError) {
            if (e.httpStatus != 404) throw e
            kanbanComment(taskId, body).getOrThrow()
            KanbanReply(unblocked = false, status = "")
        }
    }

    /** Approve a card awaiting review — it completes, [note] as the closing summary. */
    suspend fun kanbanApprove(taskId: String, note: String): Result<String> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            if (note.isNotBlank()) put("note", kotlinx.serialization.json.JsonPrimitive(note))
        }
        val obj = kanbanCall("/keryx/kanban/task/$taskId/approve", post = payload)
        (obj["status"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    }

    /** Send a review back to its implementer with [reason]; returns where the card landed. */
    suspend fun kanbanRequestChanges(taskId: String, reason: String): Result<String> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("reason", kotlinx.serialization.json.JsonPrimitive(reason))
        }
        val obj = kanbanCall("/keryx/kanban/task/$taskId/request-changes", post = payload)
        (obj["status"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    }

    /** Where an owner move left the card. */
    data class KanbanMoved(val status: String, val assignee: String)

    /**
     * One owner move on a card (`POST /task/{id}/action`): unblock, promote, reclaim, reassign,
     * block, complete, archive — each the kanban_db call its `hermes kanban` verb makes. [note]
     * lands first as an owner comment (required for block); [assignee] only for reassign. A
     * refusal comes back as a [GatewayError] in the gateway's own words.
     */
    suspend fun kanbanAction(
        taskId: String,
        action: String,
        note: String = "",
        assignee: String = "",
    ): Result<KanbanMoved> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("action", kotlinx.serialization.json.JsonPrimitive(action))
            if (note.isNotBlank()) put("note", kotlinx.serialization.json.JsonPrimitive(note))
            if (assignee.isNotBlank()) put("assignee", kotlinx.serialization.json.JsonPrimitive(assignee))
        }
        val obj = kanbanCall("/keryx/kanban/task/$taskId/action", post = payload)
        KanbanMoved(
            status = (obj["status"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            assignee = (obj["assignee"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
        )
    }

    /** One page of the incremental event feed; pass [cursor] back as `since` next poll. */
    data class KanbanEventsPage(val events: List<KanbanEvent>, val cursor: Long)

    /** Poll `GET /keryx/kanban/events?since=` — the mission watcher's feed (≤200 events/page). */
    suspend fun kanbanEvents(since: Long): Result<KanbanEventsPage> = runCatching {
        HubJson.events(kanbanCall("/keryx/kanban/events?since=$since"), since)
    }

    /** One notify subscription — a chat the gateway pushes a native message into when the task
     *  hits a terminal state. The gateway deletes rows itself once the task is genuinely done,
     *  so a subscription vanishing between refreshes means "it fired", not an error. */
    data class KanbanSub(
        val taskId: String,
        val platform: String,
        val chatId: String,
        val threadId: String,
    )

    /** All notify subscriptions on the board (`GET /keryx/kanban/subs`). */
    suspend fun kanbanSubs(): Result<List<KanbanSub>> = runCatching {
        HubJson.subs(kanbanCall("/keryx/kanban/subs"))
    }

    /** Subscribe a chat to [taskId]'s terminal events. `matrix` + a room id: the gateway
     *  notifier delivers a real Matrix message into that room when the mission ends. `tui` + a
     *  gateway SESSION id: the gateway's per-session notification poller
     *  (`tui_gateway/session_notifications.py`, keyed `platform="tui", chat_id=<session id>`)
     *  hands the event to that session as a turn, so the agent reports it in the chat — the
     *  moment the session is open; a closed one gets it on its next resume. No polling here. */
    suspend fun kanbanSubscribe(taskId: String, roomId: String, platform: String = "matrix"): Result<Unit> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("platform", kotlinx.serialization.json.JsonPrimitive(platform))
            put("chat_id", kotlinx.serialization.json.JsonPrimitive(roomId))
        }
        kanbanCall("/keryx/kanban/task/$taskId/subscribe", post = payload)
        Unit
    }

    suspend fun kanbanUnsubscribe(
        taskId: String,
        chatId: String,
        platform: String = "matrix",
    ): Result<Unit> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("platform", kotlinx.serialization.json.JsonPrimitive(platform))
            put("chat_id", kotlinx.serialization.json.JsonPrimitive(chatId))
        }
        kanbanCall("/keryx/kanban/task/$taskId/unsubscribe", post = payload)
        Unit
    }

    // --- Agent Hub — gateway console (/health/detailed, /api/jobs, /api/sessions, /v1/*) -------

    /** One platform adapter's connection state from `GET /health/detailed`. */
    data class PlatformHealth(
        val name: String,
        /** "connected", "disconnected", "retrying", … — rendered as a status dot, never assumed. */
        val state: String,
        val errorMessage: String,
        val updatedAt: String,
    )

    data class HubHealth(
        val status: String,
        val version: String,
        val gatewayState: String,
        val platforms: List<PlatformHealth>,
        /** In-flight agent turns across all platforms (0 = idle). */
        val activeAgents: Int = 0,
        /** The gateway's own busy verdict (same contract its dashboard uses). */
        val busy: Boolean = false,
        /** Gateway process id — a restart shows as a pid change between refreshes. */
        val pid: Long = 0,
    )

    /** One scheduled job from `GET /api/jobs`. Timestamps stay the gateway's ISO strings — the UI
     *  formats them fail-soft so a schema change degrades to raw text, never a crash. */
    data class HubJob(
        val id: String,
        val name: String,
        val scheduleDisplay: String,
        val enabled: Boolean,
        val state: String,
        val nextRunAt: String?,
        val lastRunAt: String?,
        val lastStatus: String?,
        val lastError: String?,
        val deliver: String,
        val repeatCompleted: Int,
        /** What the agent is told each run — carried so the edit dialog can prefill. */
        val prompt: String = "",
        /** A script job (`no_agent`, or a `script` with no agent turn): it runs, but leaves no
         *  transcript — so the Runs page can't show it runs, only its status. */
        val scriptOnly: Boolean = false,
        /** Consecutive failed runs, as the scheduler counts them. */
        val failureStreak: Int = 0,
        /** The job's own model pin (2.16) — blank = the gateway's default. Read so the Runs
         *  editor opens on what the job really runs with; only the dashboard's cron routes
         *  can change it. */
        val model: String = "",
        val provider: String = "",
        /** The script a script job runs (a file in the profile's `scripts/`); blank for agent jobs. */
        val script: String = "",
    )

    /** One persisted Hermes session from `GET /api/sessions` (epoch-seconds timestamps). */
    data class HubSession(
        val id: String,
        val source: String,
        val model: String,
        val title: String?,
        val messageCount: Int,
        val toolCallCount: Int,
        val inputTokens: Long,
        val outputTokens: Long,
        val apiCallCount: Int,
        val startedAt: Double,
        val lastActive: Double,
        val endedAt: Double?,
        val preview: String,
        /** The gateway's durable keep flag (Desktop parity) — see [chat.keryx.core.model.CronRun.pinned]. */
        val pinned: Boolean = false,
    )

    /** One transcript entry from `GET /api/sessions/{id}/messages`, preview-shaped. */
    data class HubMessage(
        val role: String,
        val content: String,
        val toolName: String,
        val toolCallCount: Int,
    )

    /** [enabled] is null when the source can't say (the Link's /v1/skills); the dashboard's
     *  `/api/skills` knows, and the Skills spoke then draws a switch. */
    data class HubSkill(
        val name: String,
        val description: String,
        val enabled: Boolean? = null,
        val usage: Int = 0,
        /** Locked against the agent's own edits (Hermes 0.22.6+); null = the gateway can't lock. */
        val locked: Boolean? = null,
    )

    data class HubToolset(
        val name: String,
        val label: String,
        val description: String,
        val enabled: Boolean,
        val configured: Boolean,
        /** Pinned by the gateway operator (can't be flipped from the app) — render disabled. */
        val locked: Boolean = false,
        val tools: List<String>,
    )

    /** The toolset surface plus whether this gateway persists toggles (keryx-stream 1.16+). */
    data class HubToolsets(
        val canToggle: Boolean,
        val toolsets: List<HubToolset>,
    )

    suspend fun healthDetailed(): Result<HubHealth> =
        runCatching { HubJson.health(apiCall("/health/detailed")) }

    /** The gateway omits paused jobs by default; the hub is a management console, so it always
     *  requests the full list and lets [HubJob.enabled] drive the UI. */
    suspend fun jobs(): Result<List<HubJob>> =
        runCatching { HubJson.jobs(apiCall("/api/jobs?include_disabled=true", snapshotAs = "/api/jobs")) }

    /** [action] is one of the gateway's job verbs: "pause", "resume", "run". */
    suspend fun jobAction(jobId: String, action: String): Result<Unit> =
        runCatching { apiCall("/api/jobs/$jobId/$action", method = "POST"); Unit }

    suspend fun jobDelete(jobId: String): Result<Unit> =
        runCatching { apiCall("/api/jobs/$jobId", method = "DELETE"); Unit }

    /** Create a scheduled job. [deliver] is a gateway delivery target ("local" or "matrix:<room>"). */
    suspend fun jobCreate(name: String, schedule: String, prompt: String, deliver: String): Result<Unit> =
        runCatching {
            val payload = kotlinx.serialization.json.buildJsonObject {
                put("name", kotlinx.serialization.json.JsonPrimitive(name))
                put("schedule", kotlinx.serialization.json.JsonPrimitive(schedule))
                put("prompt", kotlinx.serialization.json.JsonPrimitive(prompt))
                put("deliver", kotlinx.serialization.json.JsonPrimitive(deliver))
            }
            apiCall("/api/jobs", method = "POST", body = payload)
            Unit
        }

    suspend fun sessions(): Result<List<HubSession>> =
        runCatching { HubJson.sessions(apiCall("/api/sessions")) }

    /**
     * Scheduled runs only. The api server honours the SINGULAR `source` filter (the plural
     * `sources` is the dashboard router's and is ignored here — verified live both ways), so
     * the page is cron from the gateway up: 150 runs, not 150 rows of which some are runs.
     * `include_pinned` is the server's default on this list, so a kept run that has aged out
     * of the window is back-filled rather than dropped. The client-side filter stays as the
     * belt to that brace — an older gateway that ignores `source` still gets a clean page.
     */
    suspend fun cronSessions(limit: Int = 150): Result<List<HubSession>> =
        runCatching {
            HubJson.sessions(apiCall("/api/sessions?limit=$limit&source=cron"))
                .filter { it.source == "cron" }
        }

    /**
     * Set or clear the gateway's durable pin on a session (`PATCH {"pinned": …}`) — the same
     * keep flag the Desktop sidebar writes; pinned sessions are exempt from auto-archive.
     */
    suspend fun sessionPin(sessionId: String, pinned: Boolean): Result<Unit> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("pinned", kotlinx.serialization.json.JsonPrimitive(pinned))
        }
        apiCall(sessionPath(sessionId), method = "PATCH", body = payload)
        Unit
    }

    suspend fun sessionMessages(sessionId: String): Result<List<HubMessage>> =
        runCatching { HubJson.messages(apiCall("/api/sessions/$sessionId/messages")) }

    /**
     * The helper ids a `delegate_task` dispatch named, found by reading [sessionId] from its
     * start. For a background report whose dispatch row sits outside the loaded transcript:
     * the report names its delegation but not its helpers, and only the dispatch result
     * (`{"delegation_id", "subagent_ids"}`) joins the two. Pages oldest-first, compacted rows
     * included, and stops at the first match or after [maxPages] pages.
     */
    suspend fun dispatchedHelperIds(sessionId: String, delegationId: String, maxPages: Int = 8): Result<List<String>> =
        runCatching {
            val page = 500
            for (n in 0 until maxPages) {
                val rows = HubJson.messages(apiCall(
                    "/api/sessions/$sessionId/messages?order=oldest&include_compacted=true&limit=$page&offset=${n * page}",
                    snapshot = false,
                    readTimeoutSeconds = 20,
                ))
                chat.keryx.core.protocol.DispatchRows.helperIds(
                    rows.filter { it.role == "tool" && it.toolName == "delegate_task" }.map { it.content },
                    delegationId,
                )?.let { return@runCatching it }
                if (rows.size < page) break
            }
            emptyList()
        }

    suspend fun skills(): Result<List<HubSkill>> =
        runCatching { HubJson.skills(apiCall("/v1/skills")) }

    /** The toolset surface the agent actually chats with. `/keryx/toolsets` (plugin 1.16+) is
     *  platform-aware (matrix by default) and accepts toggles; older gateways only offer the
     *  read-only, api_server-scoped `/v1/toolsets` — still shown, minus the switches. */
    suspend fun toolsets(): Result<HubToolsets> = runCatching {
        val obj = try {
            apiCall("/keryx/toolsets")
        } catch (_: Exception) {
            apiCall("/v1/toolsets")
        }
        HubJson.toolsets(obj)
    }

    /** Persist one toolset's enablement (PUT /keryx/toolsets/{name}). Failures carry the
     *  gateway's own refusal wording (unknown / locked by the operator). */
    suspend fun setToolsetEnabled(name: String, enabled: Boolean): Result<Unit> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("enabled", kotlinx.serialization.json.JsonPrimitive(enabled))
        }
        apiCall(
            "/keryx/toolsets/" + java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20"),
            method = "PUT",
            body = payload,
        )
        Unit
    }

    // --- Run Console — vanilla /v1/runs + session resume (1.20) --------------------------------
    // Everything here speaks the STOCK hermes-agent api_server: no /keryx/* plugin routes, so the
    // console works against any gateway the app can reach. Two SSE dialects exist upstream:
    // /v1/runs/{id}/events sends unnamed events (the JSON's own "event" field discriminates),
    // /api/sessions/{id}/chat/stream sends NAMED events with a different vocabulary. Both are
    // normalized into [RunEvent] here so the console renders one stream shape.

    /** One normalized live-run event, from either run-events or session-chat-stream. */
    sealed interface RunEvent {
        /** The SSE channel is connected and live. */
        data object Opened : RunEvent
        /** Incremental assistant text. */
        data class Delta(val text: String) : RunEvent
        /** Reasoning text (arrives in chunks before/between answer tokens). */
        data class Reasoning(val text: String) : RunEvent
        data class ToolStarted(val tool: String, val preview: String) : RunEvent
        data class ToolCompleted(val tool: String, val failed: Boolean) : RunEvent
        /** The agent is blocked on a tool approval; [choices] are the gateway's own verbs
         *  (once/session/always/deny) — answer via [runApproval]. */
        data class ApprovalRequest(val command: String, val tool: String, val choices: List<String>) : RunEvent
        /** Someone (this app or another client) resolved the pending approval. */
        data class ApprovalResponded(val choice: String) : RunEvent
        /** Terminal: the run finished; [output] is the full final response. */
        data class Completed(val output: String) : RunEvent
        /** Terminal: the run failed; [error] is the gateway's redacted message. */
        data class Failed(val error: String) : RunEvent
        /** Terminal: the run was stopped. */
        data object Cancelled : RunEvent
        /** The transport dropped without a terminal event — the run itself may still be going
         *  (poll [runStatus]). [connected] = whether the channel ever opened. */
        data class StreamLost(val reason: String, val connected: Boolean) : RunEvent
    }

    /** Pollable run state (`GET /v1/runs/{id}`) — the fallback surface when SSE is gone. */
    data class RunStatus(
        val runId: String,
        /** queued | running | waiting_for_approval | completed | failed | cancelled */
        val status: String,
        val model: String,
        val sessionId: String,
        val lastEvent: String,
        /** Final response — populated once completed. */
        val output: String,
        val error: String,
    )

    /** One model row from `GET /v1/models` (the gateway's own name + configured route aliases). */
    data class HubModel(val id: String, val resolvesTo: String)

    /** One remembered console run. The gateway has no list-runs route, so the app keeps its own
     *  registry of what it launched (persisted via the hub snapshot store, transcripts capped to
     *  the final output). [kind] "run" = /v1/runs; "session" = a resumed session turn. */
    data class ConsoleRun(
        val id: String,
        val kind: String,
        val prompt: String,
        val startedAt: Long,
        /** running | completed | failed | cancelled | lost */
        val status: String,
        val output: String = "",
        val error: String = "",
    )

    /** Start an agent run (`POST /v1/runs`, answers 202 immediately). Returns the run_id;
     *  subscribe [runEvents] with it right away — the gateway holds an event queue per run, but
     *  only one subscriber may drain it. */
    suspend fun runCreate(prompt: String, model: String? = null): Result<String> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("input", kotlinx.serialization.json.JsonPrimitive(prompt))
            if (!model.isNullOrBlank()) put("model", kotlinx.serialization.json.JsonPrimitive(model))
        }
        val obj = apiCall("/v1/runs", method = "POST", body = payload)
        (obj["run_id"] as? JsonPrimitive)?.contentOrNull ?: error("no run_id in response")
    }

    suspend fun runStatus(runId: String): Result<RunStatus> =
        runCatching { HubJson.runStatus(apiCall("/v1/runs/$runId", snapshot = false)) }

    /** Resolve a pending approval. [choice] is one of the event's `choices` verbs. */
    suspend fun runApproval(runId: String, choice: String): Result<Unit> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("choice", kotlinx.serialization.json.JsonPrimitive(choice))
        }
        apiCall("/v1/runs/$runId/approval", method = "POST", body = payload)
        Unit
    }

    /** Interrupt a running agent (`POST /v1/runs/{id}/stop`). The cancel confirmation arrives as
     *  [RunEvent.Cancelled] on the event stream, not in this response. */
    suspend fun runStop(runId: String): Result<Unit> =
        runCatching { apiCall("/v1/runs/$runId/stop", method = "POST"); Unit }

    /**
     * Live events for a run this app started (`GET /v1/runs/{id}/events`, SSE). Cold flow — the
     * subscription lives exactly as long as the collector. Terminal events close the flow; a
     * transport drop surfaces as [RunEvent.StreamLost] (the run may still be going server-side).
     * NOTE: the gateway pops the run's queue when the subscriber disconnects — re-subscribing
     * after a drop misses everything in between; recover via [runStatus] instead.
     */
    fun runEvents(runId: String): Flow<RunEvent> = callbackFlow {
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/v1/runs/$runId/events")
            .header("Accept", "text/event-stream")
            .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
            .build()
        var connected = false
        var terminal = false
        val source = EventSources.createFactory(client).newEventSource(
            request,
            object : EventSourceListener() {
                override fun onOpen(eventSource: EventSource, response: Response) {
                    connected = true
                    trySendBlocking(RunEvent.Opened)
                }

                override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                    val obj = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return
                    val ev = HubJson.runEvent(obj) ?: return
                    if (ev is RunEvent.Completed || ev is RunEvent.Failed || ev is RunEvent.Cancelled) terminal = true
                    trySendBlocking(ev)
                    if (terminal) close()
                }

                override fun onClosed(eventSource: EventSource) {
                    if (!terminal) trySendBlocking(RunEvent.StreamLost("closed by server", connected))
                    close()
                }

                override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                    if (!terminal) {
                        val reason = t?.message ?: response?.let { "HTTP ${it.code}" } ?: "connection failed"
                        trySendBlocking(RunEvent.StreamLost(reason, connected))
                    }
                    close()
                }
            },
        )
        awaitClose { source.cancel() }
    }

    /**
     * One live agent turn INTO an existing session (`POST /api/sessions/{id}/chat/stream`, SSE) —
     * the Sessions tab's Resume. Same normalized [RunEvent] stream as [runEvents]. No stop route
     * exists for this dialect; cancelling the collector closes the connection, which cancels the
     * turn server-side. Approvals never surface here (the vanilla session path has no approval
     * transport) — gateway approval policy decides alone.
     */
    fun sessionChatStream(sessionId: String, message: String): Flow<RunEvent> = callbackFlow {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("message", kotlinx.serialization.json.JsonPrimitive(message))
        }
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + sessionPath(sessionId) + "/chat/stream")
            .header("Accept", "text/event-stream")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
            .build()
        var connected = false
        var terminal = false
        val source = EventSources.createFactory(client).newEventSource(
            request,
            object : EventSourceListener() {
                override fun onOpen(eventSource: EventSource, response: Response) {
                    connected = true
                    trySendBlocking(RunEvent.Opened)
                }

                override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                    if (type == "done") { close(); return }
                    val obj = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return
                    val ev = HubJson.sessionEvent(type, obj) ?: return
                    if (ev is RunEvent.Completed || ev is RunEvent.Failed) terminal = true
                    trySendBlocking(ev)
                }

                override fun onClosed(eventSource: EventSource) {
                    if (!terminal) trySendBlocking(RunEvent.StreamLost("closed by server", connected))
                    close()
                }

                override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                    if (!terminal) {
                        val reason = t?.message ?: response?.let { "HTTP ${it.code}" } ?: "connection failed"
                        trySendBlocking(RunEvent.StreamLost(reason, connected))
                    }
                    close()
                }
            },
        )
        awaitClose { source.cancel() }
    }

    private fun sessionPath(sessionId: String): String =
        "/api/sessions/" + java.net.URLEncoder.encode(sessionId, "UTF-8").replace("+", "%20")

    /** Rename a session (`PATCH`, title only — the gateway whitelists its fields). */
    suspend fun sessionRename(sessionId: String, title: String): Result<Unit> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("title", kotlinx.serialization.json.JsonPrimitive(title))
        }
        apiCall(sessionPath(sessionId), method = "PATCH", body = payload)
        Unit
    }

    /** Delete a session and its transcript — permanent; callers gate with a destructive confirm. */
    suspend fun sessionDelete(sessionId: String): Result<Unit> =
        runCatching { apiCall(sessionPath(sessionId), method = "DELETE"); Unit }

    /** Branch a session (CLI /branch semantics: source is marked branched, the fork carries the
     *  transcript forward). Returns the forked session itself — the caller's next act is to
     *  take the user INTO it, and a bare id can't title a room or fill a detail view. */
    suspend fun sessionFork(sessionId: String, title: String? = null): Result<HubSession> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            if (!title.isNullOrBlank()) put("title", kotlinx.serialization.json.JsonPrimitive(title))
        }
        val obj = apiCall(sessionPath(sessionId) + "/fork", method = "POST", body = payload)
        val fork = (obj["session"] as? kotlinx.serialization.json.JsonObject)
            ?: error("no session in response")
        HubJson.session(fork).also { if (it.id.isBlank()) error("no session id in response") }
    }

    /** Edit a scheduled job (`PATCH /api/jobs/{id}`) — the missing verb next to the existing
     *  create/pause/run/delete. Only the gateway-whitelisted fields are sent. */
    suspend fun jobUpdate(
        jobId: String,
        name: String,
        schedule: String,
        prompt: String,
        deliver: String,
    ): Result<Unit> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("name", kotlinx.serialization.json.JsonPrimitive(name))
            put("schedule", kotlinx.serialization.json.JsonPrimitive(schedule))
            put("prompt", kotlinx.serialization.json.JsonPrimitive(prompt))
            put("deliver", kotlinx.serialization.json.JsonPrimitive(deliver))
        }
        apiCall("/api/jobs/$jobId", method = "PATCH", body = payload)
        Unit
    }

    /** The same PATCH with only the fields that changed (2.16 Runs editor): an untouched
     *  schedule the gateway displays as `once at …` must never be sent back as text its parser
     *  cannot read. The gateway whitelists the keys; unknown ones are dropped server side. */
    suspend fun jobPatch(jobId: String, fields: Map<String, String>): Result<Unit> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            fields.forEach { (k, v) -> put(k, kotlinx.serialization.json.JsonPrimitive(v)) }
        }
        apiCall("/api/jobs/$jobId", method = "PATCH", body = payload)
        Unit
    }

    suspend fun models(): Result<List<HubModel>> =
        runCatching { HubJson.models(apiCall("/v1/models")) }

    // --- Gateway Controls — /keryx/config, /keryx/reasoning, /keryx/logs, /keryx/brains (1.21) --
    // The plugin's curated config surface: whitelisted non-secret knobs, validated server-side.
    // Gateways without the keryx-stream plugin 404 all of these — panels hide, nothing breaks.

    /** One whitelisted config knob. [kind] is "enum" | "bool" | "int" | "float"; [value] arrives
     *  as the raw JSON text ("true", "queue", "90", "0.7") — [boolValue]/[intValue]/[floatValue]
     *  read it typed. [group] clusters knobs into titled sections (1.23). */
    data class ConfigKnob(
        val key: String,
        val label: String,
        val description: String,
        val kind: String,
        val group: String,
        val value: String,
        val choices: List<String>,
        val min: Int?,
        val max: Int?,
        /** Float-kind bounds — same JSON fields as [min]/[max], kept unrounded. */
        val minF: Double?,
        val maxF: Double?,
        /** When a change lands: "next turn" / "next session" / "gateway restart". */
        val applies: String,
        /** Operator-pinned (KERYX_CONFIG_LOCKED) — render read-only. */
        val locked: Boolean,
    ) {
        val boolValue: Boolean get() = value.toBooleanStrictOrNull() ?: false
        val intValue: Int? get() = value.toIntOrNull()
        val floatValue: Double? get() = value.toDoubleOrNull()
    }

    suspend fun configKnobs(): Result<List<ConfigKnob>> =
        runCatching { HubJson.configKnobs(apiCall("/keryx/config")) }

    /** Persist one knob. [value] must already be the right JSON type for the knob's kind. */
    suspend fun configSet(key: String, value: JsonPrimitive): Result<String> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("key", JsonPrimitive(key))
            put("value", value)
        }
        val obj = apiCall("/keryx/config", method = "PUT", body = payload)
        (obj["applies"] as? JsonPrimitive)?.contentOrNull ?: "saved"
    }

    /** Set the reasoning dial (write side of [capabilities]); the plugin validates against
     *  what the ACTIVE brain accepts. */
    suspend fun reasoningSet(level: String): Result<Unit> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("level", JsonPrimitive(level))
        }
        apiCall("/keryx/reasoning", method = "PUT", body = payload)
        Unit
    }

    /** A redacted tail of the gateway's own log. [source] = "journal" | "file". */
    data class LogsTail(val source: String, val text: String)

    suspend fun logsTail(lines: Int = 120): Result<LogsTail> = runCatching {
        val obj = apiCall("/keryx/logs?lines=$lines", snapshot = false)
        LogsTail(
            source = (obj["source"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            text = (obj["text"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
        )
    }

    /** The operator-configured brain picker ([] = unconfigured, hide the panel) plus what's
     *  actually serving right now (live-probed, so a finished swap shows up here). */
    data class Brains(val active: String, val brains: List<BrainEntry>)

    data class BrainEntry(val name: String, val description: String)

    /** The gateway's model catalog, the config default as current. `/keryx/model/options`
     *  (plugin 2.6.2+) answers in the desktop picker's explicit-only dialect — providers the
     *  user signed into or configured, never ones the gateway borrows ambient credentials for.
     *  An older plugin has no such route; the API server's own `/api/model/options` is the
     *  fallback, and it lists the whole universe (the `authenticated` flag still gates rows). */
    suspend fun modelOptions(): Result<chat.keryx.core.model.ModelCatalog> = runCatching {
        val obj = try {
            apiCall("/keryx/model/options", snapshot = false)
        } catch (e: GatewayError) {
            if (e.httpStatus != 404) throw e
            apiCall("/api/model/options", snapshot = false)
        }
        chat.keryx.core.model.ModelCatalog.parse(obj)
    }

    suspend fun brains(): Result<Brains> =
        runCatching { HubJson.brains(apiCall("/keryx/brains")) }

    /** Launch the operator's swap command for [name] (202 — the swap runs detached; watch
     *  [brains].active land on the new model). The gateway enforces a cooldown. */
    suspend fun brainSelect(name: String): Result<Unit> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("name", JsonPrimitive(name))
        }
        apiCall("/keryx/brain", method = "POST", body = payload)
        Unit
    }

    // --- Skill Forge — /keryx/skills/* ----------------------------------------------------------

    /** One skill's full SKILL.md. [name] is the CANONICAL directory basename — always use it for
     *  [skillPut], even when the lookup went through a frontmatter display name. [readonly] skills
     *  live in external dirs the gateway refuses to write. */
    data class SkillDetail(
        val name: String,
        val category: String?,
        val content: String,
        val files: List<String>,
        val readonly: Boolean,
    )

    /** [content] is null when the server won't show the file as text; [note] says why. */
    data class SkillFile(val path: String, val content: String?, val note: String?)

    private fun skillPath(name: String): String =
        "/keryx/skills/" + java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")

    suspend fun skillGet(name: String): Result<SkillDetail> =
        runCatching { HubJson.skillDetail(apiCall(skillPath(name))) }

    /** One sidecar file of a skill (references/x.md, scripts/…), read-only — keryx-stream 0.8.1+.
     *  An agent's skill edit often lands in one of these, not SKILL.md. Never snapshotted. */
    suspend fun skillFile(name: String, path: String): Result<SkillFile> = runCatching {
        val q = java.net.URLEncoder.encode(path, "UTF-8").replace("+", "%20")
        HubJson.skillFile(apiCall(skillPath(name) + "/file?path=" + q, snapshot = false))
    }

    /** Full SKILL.md rewrite through the gateway's own validation + security scan. Returns the
     *  server's note ("index refreshes for new sessions"); failures carry the gateway's own
     *  validation message. */
    suspend fun skillPut(name: String, content: String): Result<String> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("content", kotlinx.serialization.json.JsonPrimitive(content))
        }
        val obj = apiCall(skillPath(name), method = "PUT", body = payload)
        (obj["note"] as? JsonPrimitive)?.contentOrNull ?: "saved"
    }

    suspend fun skillCreate(name: String, content: String, category: String? = null): Result<Unit> =
        runCatching {
            val payload = kotlinx.serialization.json.buildJsonObject {
                put("name", kotlinx.serialization.json.JsonPrimitive(name))
                put("content", kotlinx.serialization.json.JsonPrimitive(content))
                if (!category.isNullOrBlank()) {
                    put("category", kotlinx.serialization.json.JsonPrimitive(category))
                }
            }
            apiCall("/keryx/skills", method = "POST", body = payload)
            Unit
        }

    // --- Skill trash (1.25) — DELETE /keryx/skills/{name} + /keryx/skill-trash/* -----------------

    /** A skill sitting in the trash. [restorable] is false when a skill of the same name has been
     *  created again since — restoring would collide, so the app offers only Purge. */
    data class TrashedSkill(
        val id: String,
        val name: String,
        val category: String?,
        val deletedAt: String,
        val restorable: Boolean,
    )

    private fun trashPath(id: String): String =
        "/keryx/skill-trash/" + java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20")

    /** Moves the skill out of the agent's scanned tree. Recoverable via [skillRestore] until
     *  purged. Returns the trash id so the caller can offer an immediate undo. */
    suspend fun skillDelete(name: String): Result<String> = runCatching {
        val obj = apiCall(skillPath(name), method = "DELETE")
        (obj["id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    }

    suspend fun skillTrash(): Result<List<TrashedSkill>> =
        runCatching { HubJson.trashedSkills(apiCall("/keryx/skill-trash", snapshot = false)) }

    /** The gateway's shared JSON handler requires an object body on POST, so this sends `{}`
     *  rather than an empty payload — a bodyless POST comes back 400 "invalid JSON body". */
    suspend fun skillRestore(id: String): Result<Unit> = runCatching {
        apiCall(
            trashPath(id) + "/restore",
            method = "POST",
            body = kotlinx.serialization.json.buildJsonObject { },
        )
        Unit
    }

    suspend fun skillPurge(id: String): Result<Unit> = runCatching {
        apiCall(trashPath(id), method = "DELETE")
        Unit
    }

    // --- Raw config editor (1.25) — /keryx/config/raw --------------------------------------------

    /** config.yaml as text. [hash] must be echoed back on save so a change made elsewhere in the
     *  meantime is a visible conflict instead of a silent overwrite. */
    data class RawConfig(
        val content: String,
        val hash: String,
        val path: String,
        val bytes: Int,
    )

    /** Outcome of a save. [needsForce] means the gateway thinks this looks like a truncated
     *  paste — most top-level sections would disappear — and wants explicit confirmation. */
    data class RawConfigSave(
        val ok: Boolean,
        val message: String,
        val backup: String? = null,
        val hash: String? = null,
        val needsForce: Boolean = false,
    )

    suspend fun configRawGet(): Result<RawConfig> =
        runCatching { HubJson.rawConfig(apiCall("/keryx/config/raw", snapshot = false)) }

    suspend fun configRawPut(
        content: String,
        baseHash: String?,
        force: Boolean = false,
    ): Result<RawConfigSave> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("content", JsonPrimitive(content))
            if (!baseHash.isNullOrBlank()) put("base_hash", JsonPrimitive(baseHash))
            if (force) put("force", JsonPrimitive(true))
        }
        val obj = apiCall("/keryx/config/raw", method = "PUT", body = payload)
        RawConfigSave(
            ok = true,
            message = (obj["applies"] as? JsonPrimitive)?.contentOrNull ?: "saved",
            backup = (obj["backup"] as? JsonPrimitive)?.contentOrNull,
            hash = (obj["hash"] as? JsonPrimitive)?.contentOrNull,
        )
    }

    // --- Session pruner — POST /keryx/sessions/prune ---------------------------------------------

    data class PruneSample(
        val id: String,
        val title: String?,
        val model: String,
        val startedAt: Double,
        val messageCount: Int,
    )

    /** Dry-run answer: true [matched] count with a phone-sized [sample] (server caps it at 50). */
    data class PrunePreview(
        val matched: Int,
        val oldestStartedAt: Double?,
        val newestStartedAt: Double?,
        val sample: List<PruneSample>,
    )

    /** Wet call → [removed] with null [preview]; dry-run → [preview] with removed = 0. */
    data class PruneResult(val removed: Int, val preview: PrunePreview?)

    /** Bulk-delete ENDED sessions (the gateway never touches an active one). Always preview with
     *  [dryRun] first — the wet call is permanent, transcripts included. */
    suspend fun sessionsPrune(
        olderThanDays: Int,
        maxMessages: Int?,
        includeArchived: Boolean,
        dryRun: Boolean,
    ): Result<PruneResult> = runCatching {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("older_than_days", kotlinx.serialization.json.JsonPrimitive(olderThanDays))
            if (maxMessages != null) put("max_messages", kotlinx.serialization.json.JsonPrimitive(maxMessages))
            put("include_archived", kotlinx.serialization.json.JsonPrimitive(includeArchived))
            put("dry_run", kotlinx.serialization.json.JsonPrimitive(dryRun))
        }
        HubJson.pruneResult(apiCall("/keryx/sessions/prune", method = "POST", body = payload))
    }
}

/**
 * Pure JSON→model mapping for the Agent Hub endpoints, split out of the client so unit tests can
 * feed it fixture JSON without a network. Every accessor is null-tolerant: a missing or retyped
 * field degrades to a blank/zero, never a parse crash (the gateway's schema is not ours to pin).
 */
internal object HubJson {
    private fun kotlinx.serialization.json.JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun kotlinx.serialization.json.JsonObject.strOrNull(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun kotlinx.serialization.json.JsonObject.long(key: String): Long =
        (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toLong() ?: 0L

    private fun kotlinx.serialization.json.JsonObject.dbl(key: String): Double? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()

    private fun kotlinx.serialization.json.JsonObject.bool(key: String): Boolean =
        (this[key] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: false

    private fun kotlinx.serialization.json.JsonObject.arr(key: String): kotlinx.serialization.json.JsonArray? =
        this[key] as? kotlinx.serialization.json.JsonArray

    private fun kotlinx.serialization.json.JsonObject.objs(key: String): List<kotlinx.serialization.json.JsonObject> =
        arr(key)?.mapNotNull { it as? kotlinx.serialization.json.JsonObject }.orEmpty()

    fun health(obj: kotlinx.serialization.json.JsonObject): HermesStreamClient.HubHealth =
        HermesStreamClient.HubHealth(
            status = obj.str("status"),
            version = obj.str("version"),
            gatewayState = obj.str("gateway_state"),
            platforms = (obj["platforms"] as? kotlinx.serialization.json.JsonObject)
                ?.mapNotNull { (name, v) ->
                    val p = v as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                    HermesStreamClient.PlatformHealth(
                        name = name,
                        state = p.str("state"),
                        errorMessage = p.str("error_message"),
                        updatedAt = p.str("updated_at"),
                    )
                }
                ?.sortedBy { it.name }
                .orEmpty(),
            activeAgents = obj.long("active_agents").toInt(),
            busy = obj.bool("gateway_busy"),
            pid = obj.long("pid"),
        )

    /** Action buttons (3.2) are script jobs that never run on a clock: they are left out here,
     *  so the Schedule's Today and Jobs never read them as broken scheduled jobs. */
    fun jobs(obj: kotlinx.serialization.json.JsonObject): List<HermesStreamClient.HubJob> =
        allJobs(obj).filterNot { chat.keryx.core.model.ActionButtons.isButtonJob(it.name, it.script, it.scriptOnly) }

    fun allJobs(obj: kotlinx.serialization.json.JsonObject): List<HermesStreamClient.HubJob> =
        obj.objs("jobs").map { j ->
            HermesStreamClient.HubJob(
                id = j.str("id"),
                name = j.str("name"),
                scheduleDisplay = j.str("schedule_display").ifBlank {
                    (j["schedule"] as? kotlinx.serialization.json.JsonObject)?.str("display").orEmpty()
                },
                enabled = j.bool("enabled"),
                state = j.str("state"),
                nextRunAt = j.strOrNull("next_run_at"),
                lastRunAt = j.strOrNull("last_run_at"),
                lastStatus = j.strOrNull("last_status"),
                lastError = j.strOrNull("last_error"),
                deliver = j.str("deliver"),
                repeatCompleted = (j["repeat"] as? kotlinx.serialization.json.JsonObject)
                    ?.long("completed")?.toInt() ?: 0,
                prompt = j.str("prompt"),
                scriptOnly = j.bool("no_agent"),
                failureStreak = j.long("failure_streak").toInt(),
                model = j.str("model"),
                provider = j.str("provider"),
                script = j.str("script"),
            )
        }

    /** One session object → [HermesStreamClient.HubSession] — the list rows and the fork
     *  response's `session` are the same shape on the wire. */
    fun session(s: kotlinx.serialization.json.JsonObject): HermesStreamClient.HubSession =
        HermesStreamClient.HubSession(
            id = s.str("id"),
            source = s.str("source"),
            model = s.str("model"),
            title = s.strOrNull("title"),
            messageCount = s.long("message_count").toInt(),
            toolCallCount = s.long("tool_call_count").toInt(),
            inputTokens = s.long("input_tokens"),
            outputTokens = s.long("output_tokens"),
            apiCallCount = s.long("api_call_count").toInt(),
            startedAt = s.dbl("started_at") ?: 0.0,
            lastActive = s.dbl("last_active") ?: 0.0,
            endedAt = s.dbl("ended_at"),
            preview = s.str("preview"),
            pinned = s.bool("pinned"),
        )

    // distinctBy: every consumer keys rows by session id (LazyColumn keys included, where a
    // duplicate is a crash, not a cosmetic double), so id-uniqueness is this parser's contract —
    // the wire has repeated an id (gateway lineage projection converging two chains on one tip).
    fun sessions(obj: kotlinx.serialization.json.JsonObject): List<HermesStreamClient.HubSession> =
        obj.objs("data").distinctBy { it.str("id") }.map { session(it) }

    fun messages(obj: kotlinx.serialization.json.JsonObject): List<HermesStreamClient.HubMessage> =
        obj.objs("data").map { m ->
            HermesStreamClient.HubMessage(
                role = m.str("role"),
                content = m.str("content"),
                toolName = m.str("tool_name"),
                toolCallCount = m.arr("tool_calls")?.size ?: 0,
            )
        }

    fun skills(obj: kotlinx.serialization.json.JsonObject): List<HermesStreamClient.HubSkill> =
        obj.objs("data").map { s ->
            HermesStreamClient.HubSkill(
                name = s.str("name"), description = s.str("description"),
                enabled = (s["enabled"] as? kotlinx.serialization.json.JsonPrimitive)?.booleanOrNull,
            )
        }

    /** The mission watcher's feed page. [since] is the caller's cursor, kept when the gateway's
     *  answer omits one so the watcher never accidentally rewinds to 0 and re-alerts history. */
    fun events(obj: kotlinx.serialization.json.JsonObject, since: Long): HermesStreamClient.KanbanEventsPage =
        HermesStreamClient.KanbanEventsPage(
            events = obj.objs("events").map { e -> kanbanEvent(e, e.str("task_id")) },
            cursor = obj.dbl("cursor")?.toLong() ?: since,
        )

    private fun kanbanEvent(e: kotlinx.serialization.json.JsonObject, taskId: String): HermesStreamClient.KanbanEvent =
        HermesStreamClient.KanbanEvent(
            id = e.long("id"),
            taskId = taskId,
            kind = e.str("kind"),
            createdAt = e.long("created_at"),
            detail = eventDetail(e["payload"]),
            runId = e.dbl("run_id")?.toLong(),
        )

    /** The payload's one readable line. Payloads are free-form per event kind; these are the
     *  keys that carry words (reason, summary) before the ones that carry state. */
    private fun eventDetail(payload: kotlinx.serialization.json.JsonElement?): String {
        val p = payload as? kotlinx.serialization.json.JsonObject ?: return ""
        for (key in listOf("reason", "summary", "error", "note")) {
            p.strOrNull(key)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        val status = p.strOrNull("status") ?: p.strOrNull("resume_status")
        val author = p.strOrNull("author")
        return listOfNotNull(author?.let { "by $it" }, status?.let { "→ $it" }).joinToString(" ")
    }

    /** A task card — the board's summary shape, or the detail call's full one. Every field
     *  degrades to its blank on an older gateway that never sent it. */
    fun kanbanTask(o: kotlinx.serialization.json.JsonObject): HermesStreamClient.KanbanTask {
        fun l(k: String) = o.dbl(k)?.toLong()
        val diag = o["diagnostics"] as? kotlinx.serialization.json.JsonObject
        return HermesStreamClient.KanbanTask(
            id = o.str("id"),
            title = o.str("title"),
            assignee = o.str("assignee"),
            status = o.str("status"),
            priority = l("priority")?.toInt() ?: 0,
            createdBy = o.str("created_by"),
            createdAt = l("created_at") ?: 0L,
            startedAt = l("started_at"),
            completedAt = l("completed_at"),
            consecutiveFailures = l("consecutive_failures")?.toInt() ?: 0,
            bodyExcerpt = o.str("body_excerpt"),
            body = o.str("body"),
            result = o.str("result"),
            lastFailureError = o.str("last_failure_error"),
            modelOverride = o.str("model_override"),
            providerOverride = o.str("provider_override"),
            reasoningEffort = o.str("reasoning_effort"),
            blockKind = o.str("block_kind"),
            ask = o.strOrNull("ask") ?: o.str("ask_excerpt"),
            latestSummary = o.strOrNull("latest_summary") ?: o.str("latest_summary_excerpt"),
            needsYou = o.bool("needs_you"),
            diagCount = diag?.long("count")?.toInt() ?: 0,
            diagSeverity = diag?.str("severity").orEmpty(),
            diagStale = diag?.bool("stale") ?: false,
            blockRecurrences = l("block_recurrences")?.toInt() ?: 0,
        )
    }

    /** The board answer. Pure (moved out of the client in 2.14.1) so the needs-you count's
     *  fallback is unit-testable: the top-level `needs_you` wins when the plugin sends it. */
    fun kanbanBoard(obj: kotlinx.serialization.json.JsonObject): HermesStreamClient.KanbanBoard =
        HermesStreamClient.KanbanBoard(
            board = (obj["board"] as? JsonPrimitive)?.content ?: "default",
            tasks = (obj["tasks"] as? kotlinx.serialization.json.JsonObject)
                ?.mapValues { (_, v) ->
                    (v as? kotlinx.serialization.json.JsonArray)
                        ?.mapNotNull { (it as? kotlinx.serialization.json.JsonObject)?.let { t -> kanbanTask(t) } }
                        .orEmpty()
                }.orEmpty(),
            needsYou = obj.dbl("needs_you")?.toInt(),
        )

    fun kanbanDetail(obj: kotlinx.serialization.json.JsonObject, taskId: String): HermesStreamClient.KanbanDetail {
        val diags = obj.objs("diagnostics").map { d ->
            val actions = d.objs("actions")
            HermesStreamClient.KanbanDiagnostic(
                kind = d.str("kind"),
                severity = d.str("severity"),
                title = d.str("title"),
                detail = d.str("detail"),
                suggestedAction = (actions.firstOrNull { it.bool("suggested") } ?: actions.firstOrNull())
                    ?.str("label").orEmpty(),
                stale = d.bool("stale"),
            )
        }
        val task = kanbanTask(obj["task"] as? kotlinx.serialization.json.JsonObject ?: error("no task in response"))
        fun links(key: String) = obj.objs(key).map {
            HermesStreamClient.KanbanLink(id = it.str("id"), title = it.str("title"), status = it.str("status"))
        }
        return HermesStreamClient.KanbanDetail(
            // The detail answer carries the diagnostics as a list, not the board's badge: derive
            // the badge here so the sheet and the card can share one renderer.
            task = if (diags.isEmpty()) task else task.copy(
                diagCount = diags.size,
                diagSeverity = worstSeverity(diags.filterNot { it.stale }.ifEmpty { diags }),
                diagStale = diags.all { it.stale },
            ),
            comments = obj.objs("comments").map { c ->
                HermesStreamClient.KanbanComment(author = c.str("author"), body = c.str("body"), createdAt = c.long("created_at"))
            },
            events = obj.objs("events").map { kanbanEvent(it, taskId) },
            runs = obj.objs("runs").map { r ->
                HermesStreamClient.KanbanRun(
                    id = r.long("id"),
                    profile = r.str("profile"),
                    status = r.str("status"),
                    outcome = r.str("outcome"),
                    summary = r.str("summary"),
                    error = r.str("error"),
                    startedAt = r.long("started_at"),
                    endedAt = r.dbl("ended_at")?.toLong(),
                    durationSeconds = r.dbl("duration_seconds")?.toLong(),
                    // String or JSON null; absent on older gateways. Blank reads as none.
                    sessionId = r.strOrNull("session_id")?.trim()?.takeIf { it.isNotEmpty() },
                )
            },
            diagnostics = diags,
            parents = links("parents"),
            children = links("children"),
            attachments = obj.objs("attachments").map { a ->
                HermesStreamClient.KanbanAttachment(
                    id = a.long("id"), filename = a.str("filename"),
                    contentType = a.str("content_type"), size = a.long("size"),
                )
            },
        )
    }

    private val SEVERITIES = listOf("warning", "error", "critical")

    private fun worstSeverity(diags: List<HermesStreamClient.KanbanDiagnostic>): String =
        diags.maxByOrNull { SEVERITIES.indexOf(it.severity) }?.severity.orEmpty()

    fun kanbanReply(obj: kotlinx.serialization.json.JsonObject): HermesStreamClient.KanbanReply =
        HermesStreamClient.KanbanReply(unblocked = obj.bool("unblocked"), status = obj.str("status"))

    fun pruneResult(obj: kotlinx.serialization.json.JsonObject): HermesStreamClient.PruneResult =
        HermesStreamClient.PruneResult(
            removed = obj.long("removed").toInt(),
            // "sessions" only appears on dry-run answers — its presence is the discriminator.
            preview = if (obj["sessions"] != null) HermesStreamClient.PrunePreview(
                matched = obj.long("matched").toInt(),
                oldestStartedAt = obj.dbl("oldest_started_at"),
                newestStartedAt = obj.dbl("newest_started_at"),
                sample = obj.objs("sessions").map { s ->
                    HermesStreamClient.PruneSample(
                        id = s.str("id"),
                        title = s.strOrNull("title"),
                        model = s.str("model"),
                        startedAt = s.dbl("started_at") ?: 0.0,
                        messageCount = s.long("message_count").toInt(),
                    )
                },
            ) else null,
        )

    fun trashedSkills(obj: kotlinx.serialization.json.JsonObject): List<HermesStreamClient.TrashedSkill> =
        obj.objs("entries").map { e ->
            HermesStreamClient.TrashedSkill(
                id = e.str("id"),
                name = e.str("name"),
                category = e.strOrNull("category"),
                deletedAt = e.str("deleted_at"),
                // Absent on an older gateway → assume restorable and let the server refuse.
                restorable = e["restorable"]?.let { (it as? JsonPrimitive)?.contentOrNull != "false" } ?: true,
            )
        }

    fun rawConfig(obj: kotlinx.serialization.json.JsonObject): HermesStreamClient.RawConfig =
        HermesStreamClient.RawConfig(
            content = obj.str("content"),
            hash = obj.str("hash"),
            path = obj.str("path"),
            bytes = obj.long("bytes").toInt(),
        )

    fun skillFile(obj: kotlinx.serialization.json.JsonObject): HermesStreamClient.SkillFile =
        HermesStreamClient.SkillFile(
            path = obj.str("path"),
            content = obj.strOrNull("content"),
            note = obj.strOrNull("note"),
        )

    fun skillDetail(obj: kotlinx.serialization.json.JsonObject): HermesStreamClient.SkillDetail =
        HermesStreamClient.SkillDetail(
            name = obj.str("name"),
            category = obj.strOrNull("category"),
            content = obj.str("content"),
            files = obj.arr("files")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
            readonly = obj.bool("readonly"),
        )

    fun subs(obj: kotlinx.serialization.json.JsonObject): List<HermesStreamClient.KanbanSub> =
        obj.objs("subs").map { s ->
            HermesStreamClient.KanbanSub(
                taskId = s.str("task_id"),
                platform = s.str("platform"),
                chatId = s.str("chat_id"),
                threadId = s.str("thread_id"),
            )
        }

    fun toolsets(obj: kotlinx.serialization.json.JsonObject): HermesStreamClient.HubToolsets =
        HermesStreamClient.HubToolsets(
            // Absent on /v1/toolsets answers (and old cached snapshots) → read-only view.
            canToggle = obj.bool("canToggle"),
            toolsets = obj.objs("data").map { t ->
                HermesStreamClient.HubToolset(
                    name = t.str("name"),
                    label = t.str("label"),
                    description = t.str("description"),
                    enabled = t.bool("enabled"),
                    configured = t.bool("configured"),
                    locked = t.bool("locked"),
                    tools = t.arr("tools")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                )
            },
        )

    // --- Run Console (1.20) -----------------------------------------------------------------

    /** One `/v1/runs/{id}/events` SSE payload (unnamed events; the JSON's "event" field is the
     *  discriminator) → normalized [HermesStreamClient.RunEvent]. Null = structural/unknown event,
     *  skipped (forward-compatible). */
    fun runEvent(obj: kotlinx.serialization.json.JsonObject): HermesStreamClient.RunEvent? =
        when (obj.str("event")) {
            "message.delta" -> HermesStreamClient.RunEvent.Delta(obj.str("delta"))
            "reasoning.available" -> HermesStreamClient.RunEvent.Reasoning(obj.str("text"))
            "tool.started" -> HermesStreamClient.RunEvent.ToolStarted(obj.str("tool"), obj.str("preview"))
            "tool.completed" -> HermesStreamClient.RunEvent.ToolCompleted(obj.str("tool"), obj.bool("error"))
            "approval.request" -> HermesStreamClient.RunEvent.ApprovalRequest(
                command = obj.str("command"),
                tool = obj.str("tool"),
                choices = obj.arr("choices")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                    .orEmpty().ifEmpty { listOf("once", "deny") },
            )
            "approval.responded" -> HermesStreamClient.RunEvent.ApprovalResponded(obj.str("choice"))
            "run.completed" -> HermesStreamClient.RunEvent.Completed(obj.str("output"))
            "run.failed" -> HermesStreamClient.RunEvent.Failed(obj.str("error").ifBlank { "run failed" })
            "run.cancelled" -> HermesStreamClient.RunEvent.Cancelled
            else -> null
        }

    /** One `/api/sessions/{id}/chat/stream` SSE payload (NAMED events — [name] is the SSE event
     *  line) → the same normalized [HermesStreamClient.RunEvent]. The session dialect signals
     *  reasoning as `tool.progress` with tool_name "_thinking", and the final text rides on
     *  `assistant.completed` rather than run.completed. Null = structural/unknown, skipped. */
    fun sessionEvent(name: String?, obj: kotlinx.serialization.json.JsonObject): HermesStreamClient.RunEvent? =
        when (name) {
            "assistant.delta" -> HermesStreamClient.RunEvent.Delta(obj.str("delta"))
            "tool.progress" -> HermesStreamClient.RunEvent.Reasoning(obj.str("delta"))
            "tool.started" -> HermesStreamClient.RunEvent.ToolStarted(obj.str("tool_name"), obj.str("preview"))
            "tool.completed" -> HermesStreamClient.RunEvent.ToolCompleted(obj.str("tool_name"), false)
            "tool.failed" -> HermesStreamClient.RunEvent.ToolCompleted(obj.str("tool_name"), true)
            "assistant.completed" -> HermesStreamClient.RunEvent.Completed(obj.str("content"))
            "error" -> HermesStreamClient.RunEvent.Failed(obj.str("message").ifBlank { "run failed" })
            // run.started / message.started / run.completed / done are structural framing.
            else -> null
        }

    fun runStatus(obj: kotlinx.serialization.json.JsonObject): HermesStreamClient.RunStatus =
        HermesStreamClient.RunStatus(
            runId = obj.str("run_id"),
            status = obj.str("status"),
            model = obj.str("model"),
            sessionId = obj.str("session_id"),
            lastEvent = obj.str("last_event"),
            output = obj.str("output"),
            error = obj.str("error"),
        )

    fun models(obj: kotlinx.serialization.json.JsonObject): List<HermesStreamClient.HubModel> =
        obj.objs("data").map { m ->
            HermesStreamClient.HubModel(id = m.str("id"), resolvesTo = m.str("root"))
        }

    fun configKnobs(obj: kotlinx.serialization.json.JsonObject): List<HermesStreamClient.ConfigKnob> =
        obj.objs("knobs").map { k ->
            HermesStreamClient.ConfigKnob(
                key = k.str("key"),
                label = k.str("label"),
                description = k.str("description"),
                kind = k.str("kind"),
                group = k.str("group").ifBlank { "Gateway" },
                value = k.str("value"),
                choices = k.arr("choices")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                min = k.long("min").toInt().takeIf { k["min"] != null && k["min"] !is kotlinx.serialization.json.JsonNull },
                max = k.long("max").toInt().takeIf { k["max"] != null && k["max"] !is kotlinx.serialization.json.JsonNull },
                minF = k.dbl("min"),
                maxF = k.dbl("max"),
                applies = k.str("applies"),
                locked = k.bool("locked"),
            )
        }

    fun brains(obj: kotlinx.serialization.json.JsonObject): HermesStreamClient.Brains =
        HermesStreamClient.Brains(
            active = obj.str("active"),
            brains = obj.objs("brains").map { b ->
                HermesStreamClient.BrainEntry(name = b.str("name"), description = b.str("description"))
            },
        )

    /** The console's persisted run registry (app-local, rides the hub snapshot store). */
    fun consoleRuns(obj: kotlinx.serialization.json.JsonObject): List<HermesStreamClient.ConsoleRun> =
        obj.objs("runs").map { r ->
            HermesStreamClient.ConsoleRun(
                id = r.str("id"),
                kind = r.str("kind").ifBlank { "run" },
                prompt = r.str("prompt"),
                startedAt = r.long("started_at"),
                status = r.str("status").ifBlank { "lost" },
                output = r.str("output"),
                error = r.str("error"),
            )
        }

    fun buildConsoleRuns(runs: List<HermesStreamClient.ConsoleRun>): kotlinx.serialization.json.JsonObject =
        kotlinx.serialization.json.buildJsonObject {
            put("runs", kotlinx.serialization.json.buildJsonArray {
                runs.forEach { r ->
                    add(kotlinx.serialization.json.buildJsonObject {
                        put("id", JsonPrimitive(r.id))
                        put("kind", JsonPrimitive(r.kind))
                        put("prompt", JsonPrimitive(r.prompt))
                        put("started_at", JsonPrimitive(r.startedAt))
                        put("status", JsonPrimitive(r.status))
                        put("output", JsonPrimitive(r.output))
                        put("error", JsonPrimitive(r.error))
                    })
                }
            })
        }

    /**
     * Parse the gateway's ISO-8601 offset timestamps ("2026-07-07T07:00:00-05:00", optionally with
     * fractional seconds) to epoch millis without java.time — hand-rolled from when minSdk was 24
     * and it was the only option; kept because it is allocation-free on a hot parse path. Null on any
     * surprise — callers fall back to showing the raw string.
     */
    fun isoToMillis(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        // SimpleDateFormat's X can't take fractional seconds and a colon offset together reliably;
        // strip the fraction, it never matters for schedule display.
        val cleaned = iso.replace(Regex("\\.\\d+"), "")
        return runCatching {
            java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", java.util.Locale.US)
                .parse(cleaned)?.time
        }.getOrNull()
    }
}
