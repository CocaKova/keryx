package chat.keryx.app.transport.direct

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.URLEncoder
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * The Keryx transport spine: JSON-RPC 2.0 over the gateway's `WS /api/ws` — the same
 * dispatcher surface Hermes Desktop and the TUI use. See TALARIA-PROTOCOL.md §3.
 *
 * One socket carries everything conversational: `prompt.submit`, streaming deltas, tool
 * events, approvals, reactions, wake word. Requests are matched to responses by id (slow
 * handlers respond out of order); everything else arrives as `method:"event"` frames and
 * is fanned out through [events].
 *
 * Auth, both dialects via [credentialQuery]: token mode (`?token=`, stable — ungated /
 * loopback gateways) and ticket mode (`?ticket=`, minted fresh per attempt by [DirectAuth]
 * — GATED gateways, hermes ≥0.20.5, where the legacy token is rejected by design).
 *
 * Deliberately NO Origin header is sent (OkHttp adds none): the stock WS guard admits
 * absent Origins unconditionally, so the WebView-shell 403 saga cannot happen here. The
 * Host header OkHttp derives from the dialed URL, which must therefore match the
 * gateway's bound host exactly (stock `_is_accepted_host` rule).
 */
class GatewayRpc(
    baseUrl: String,
    /** Mints the pre-encoded credential query for ONE connect attempt ("token=…" or
     *  "ticket=…"). A supplier, not a string: gated gateways issue single-use 30s tickets,
     *  so every attempt — first dial and every reconnect — needs a fresh mint. */
    private val credentialQuery: suspend () -> String,
    allowInsecure: Boolean = false,
    /** True while nobody is looking (app in the background): retries stretch to minutes, not
     *  seconds. A return to the foreground or a network change wakes the loop at once. */
    private val idle: () -> Boolean = { false },
    /** How this app names itself to the gateway (`{name, version, kind}`, Hermes 1.0); null = say
     *  nothing. Built by [chat.keryx.core.protocol.ClientHandshake.identity]. */
    private val clientIdentity: JsonObject? = null,
) {
    sealed interface ConnState {
        data object Disconnected : ConnState
        data object Connecting : ConnState
        /** `gateway.ready` arrived; [skin] is the server's branding payload (colors, name). */
        data class Ready(val skin: JsonObject?) : ConnState
        /** Terminal for this attempt; the reconnect loop decides what happens next.
         *  [wsCloseCode] 4401 = credential rejected, 4403 = Host/Origin boundary. */
        data class Failed(val reason: String, val wsCloseCode: Int? = null) : ConnState
    }

    /**
     * One `method:"event"` frame: `params.type` + `params.session_id` + `params.payload`.
     *
     * [seq] is the gateway's per-session stamp (hermes `tui_gateway/event_replay.py`): every
     * event for a session counts up from 1 in one gateway process, and the same numbers key the
     * replay ring `session.events.since` reads after a socket drop. Null on a session-less
     * broadcast and on a gateway that predates the ring.
     */
    data class GatewayEvent(
        val type: String,
        val sessionId: String,
        val payload: JsonObject?,
        val seq: Long? = null,
    )

    /**
     * One server→client request: the backend asking THIS client a question (`clarify`,
     * `approval`, `sudo`, `secret`, …) and blocking until a response frame carrying [id] comes
     * back — the agent's turn is stopped inside a tool call until then. The id is a string
     * (`srq-<12 hex>`) so it never collides with our own integer request ids; that is how the
     * two directions are told apart on one socket (hermes `tui_gateway/server_requests.py`).
     */
    data class ServerRequest(val id: String, val method: String, val params: JsonObject)

    /** What one inbound frame is. Pure, so the split is testable without a socket. */
    sealed interface Inbound {
        data class Event(val event: GatewayEvent) : Inbound
        data class Request(val request: ServerRequest) : Inbound
        /** A response to one of OUR requests, keyed by the integer id we minted. */
        data class Response(val id: Long, val result: JsonObject?, val error: JsonObject?) : Inbound
        /** A notification we don't model, or a frame with neither id nor method. */
        data object Ignored : Inbound
    }

    class RpcException(val code: Int, message: String) : Exception("rpc $code: $message")

    private val json = Json { ignoreUnknownKeys = true }
    private val wsBase: String = baseUrl.trimEnd('/')
        .replaceFirst("http://", "ws://")
        .replaceFirst("https://", "wss://") + "/api/ws"

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        // The JSON-RPC protocol has no app-level ping; WS-level pings keep NATs open and
        // detect dead sockets (the gateway itself pings every 20s on non-loopback binds).
        // Never parked off screen, on purpose (2.16): on this door the socket IS the
        // notification channel — push is Matrix-only — so a parked socket would silence message
        // alerts, turn-end alerts and approvals alike. Replay makes catching up after a park
        // free; what is missing is a gateway-side push to wake the phone while it sleeps.
        .pingInterval(20, TimeUnit.SECONDS)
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

    private val _state = MutableStateFlow<ConnState>(ConnState.Disconnected)
    val state: StateFlow<ConnState> = _state.asStateFlow()

    // A lost delta corrupts the transcript, so nothing off the socket is ever dropped. The
    // socket reader can't suspend (it is OkHttp's thread), and `tryEmit` on a full buffer
    // DROPS — it never waited, whatever the buffer size. So every frame goes into [inbox]
    // first (unbounded, in arrival order) and one drain emits it with a suspending `emit`:
    // a slow collector holds the drain back, the reader never, and the order survives.
    private val _events = MutableSharedFlow<GatewayEvent>(extraBufferCapacity = 512)
    val events: SharedFlow<GatewayEvent> = _events.asSharedFlow()

    // Questions the backend is waiting on. Rare and never bursty — but one dropped is an agent
    // stopped for good, so they take the same lossless road as events.
    private val _serverRequests = MutableSharedFlow<ServerRequest>(extraBufferCapacity = 64)
    val serverRequests: SharedFlow<ServerRequest> = _serverRequests.asSharedFlow()

    /** Events and server requests off the socket, waiting for [drainJob] to hand them on. */
    private val inbox = kotlinx.coroutines.channels.Channel<Inbound>(kotlinx.coroutines.channels.Channel.UNLIMITED)
    private var drainJob: Job? = null

    private val nextId = AtomicLong(1)
    private val pending = java.util.concurrent.ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>()

    @Volatile private var socket: WebSocket? = null
    private var reconnectJob: Job? = null
    @Volatile private var wantConnected = false

    /**
     * Whether this socket may carry ordinary requests yet. Opens once the transport has taken
     * `gateway.ready` in ([readyHandled]) — or, when the ready offered `client.hello` (Hermes
     * 1.0), once that hello has been answered: the hello must be the connection's first word, and
     * a send queued during the reconnect used to go out ahead of it, on the dead socket's ids.
     * Closed again the moment a socket is dialled, fails or closes.
     */
    private val requestsOpen = MutableStateFlow(false)

    /** Bumped per dialled socket, so a timer started for one never acts on the next. */
    private val socketGeneration = AtomicLong(0)

    /**
     * The transport has taken this socket's `gateway.ready` in — its cached live ids are reset —
     * so, unless a folded `client.hello` is still to be answered, ordinary requests may go now.
     * Opening at the frame itself let a send that waited out the reconnect resolve its session
     * against ids the ready was about to wipe.
     */
    fun readyHandled() {
        if (_state.value is ConnState.Ready && !resumedHandshake) requestsOpen.value = true
    }

    /** Did the CURRENT attempt reach `gateway.ready`? Decides whether backoff resets. */
    @Volatile private var reachedReady = false
    @Volatile private var readyAt = 0L
    @Volatile private var scope: CoroutineScope? = null

    /**
     * A signal that the outside world changed and waiting out the backoff is pointless —
     * the network came back, or the user asked. CONFLATED: many kicks collapse into one
     * early retry, and a stale one costs a single extra connection attempt.
     */
    private val wake = kotlinx.coroutines.channels.Channel<Unit>(
        kotlinx.coroutines.channels.Channel.CONFLATED,
    )

    /** Upgrade rejects (401/403) since the last socket that reached Ready. */
    @Volatile private var authRejects = 0

    /**
     * Reconnect NOW instead of sleeping out the remaining backoff.
     *
     * The backoff exists for a gateway that is down; it is exactly wrong for a phone whose
     * route just came back (VPN up, wifi joined, plane mode off). Without this the app sits
     * on a 30 s timer while the gateway is reachable — which reads as "the app is broken,
     * reopen it", and reopening only helps because a fresh process starts at 1 s again.
     */
    fun retryNow() {
        if (wantConnected) wake.trySend(Unit)
    }

    /** Open the socket and keep it open (exponential backoff reconnect) until [close]. */
    fun connect(scope: CoroutineScope) {
        this.scope = scope
        wantConnected = true
        if (drainJob?.isActive != true) drainJob = scope.launch {
            for (item in inbox) when (item) {
                is Inbound.Event -> _events.emit(item.event)
                is Inbound.Request -> _serverRequests.emit(item.request)
                else -> Unit
            }
        }
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            var backoffMs = 1_000L
            while (wantConnected) {
                requestsOpen.value = false
                _state.value = ConnState.Connecting
                reachedReady = false
                // Mint this attempt's credential. A mint failure is an attempt failure: back
                // off and retry — EXCEPT a dead sign-in (refresh token rejected), which no
                // retry can heal; surface it as 4401 so the one re-onboard path serves both
                // dialects.
                val query = try {
                    credentialQuery()
                } catch (e: Exception) {
                    val dead = e.message?.contains("sign-in expired") == true
                    _state.value = ConnState.Failed(e.message ?: "credential unavailable", if (dead) 4401 else null)
                    if (dead) break
                    withTimeoutOrNull(backoffMs) { wake.receive() }
                    backoffMs = (backoffMs * 2).coerceAtMost(if (idle()) IDLE_BACKOFF_MS else 30_000L)
                    continue
                }
                val closed = CompletableDeferred<Unit>()
                openSocket("$wsBase?$query", closed)
                // Wait for this socket's lifetime to end, then back off and retry.
                closed.await()
                if (!wantConnected) break
                val st = _state.value
                // Credential rejection won't fix itself — stop and let the UI re-onboard.
                // WIRE FACT (measured through tailscale-serve against hermes 0.20.5): a
                // pre-accept ws.close(4401/4403) surfaces to the client as a plain HTTP 403
                // upgrade reject — the 4xx01 close codes only exist when the server accepts
                // first. So the terminal set is all four: 401/403 (upgrade reject, via
                // onFailure's response code) and 4401/4403 (post-accept close).
                if (st is ConnState.Failed && st.wsCloseCode in TERMINAL_CREDENTIAL_CODES) break
                // Reset on a socket that actually WORKED, so a long-lived connection that
                // finally drops retries promptly instead of inheriting an ancient backoff.
                // (Testing `_state` here instead — as this once did — can never be true: by
                // this line the socket has closed, so the state is Failed. The backoff only
                // ever grew, pinned at 30 s after a few failures, and an overnight outage
                // guaranteed the worst case for the morning's first launch.)
                // "Worked" means it stayed up a while: a gateway that accepts, says ready and
                // closes again (1011 under load) must not be redialled every second.
                if (reachedReady && System.currentTimeMillis() - readyAt >= STABLE_MS) backoffMs = 1_000L
                // Sleep out the backoff — unless something tells us the world changed. Jitter
                // keeps a fleet of phones from redialling a restarted gateway in lockstep.
                withTimeoutOrNull(backoffMs + (backoffMs * kotlin.random.Random.nextDouble(0.0, 0.2)).toLong()) { wake.receive() }
                backoffMs = (backoffMs * 2).coerceAtMost(if (idle()) IDLE_BACKOFF_MS else 30_000L)
            }
        }
    }

    fun close() {
        wantConnected = false
        requestsOpen.value = false
        reconnectJob?.cancel()
        drainJob?.cancel()
        socket?.close(1000, "client closing")
        socket = null
        failAllPending("connection closed")
        _state.value = ConnState.Disconnected
    }

    private fun openSocket(url: String, closed: CompletableDeferred<Unit>) {
        socketGeneration.incrementAndGet()
        val request = Request.Builder().url(url).build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()?.let(::route)
            }

            // The server closing first (1011 on a send deadline, a shutdown) only reaches
            // onClosed once we close back; without this the link read Ready for the 20-40 s
            // until a ping failed, and the close code (4401/4403) was lost.
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                requestsOpen.value = false
                _state.value = ConnState.Failed(reason.ifBlank { "closed $code" }, code)
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                requestsOpen.value = false
                if (_state.value !is ConnState.Failed) {
                    _state.value = ConnState.Failed(reason.ifBlank { "closed $code" }, code)
                }
                failAllPending("socket closed: $code $reason")
                inbox.trySend(SOCKET_CLOSED_FRAME)
                closed.complete(Unit)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) {
                // A rejected upgrade (4401/4403 close-before-accept) surfaces here with the
                // HTTP response; map it so onboarding can give a targeted hint.
                requestsOpen.value = false
                val code = response?.code
                val reported = upgradeRejectCode(code, authRejects)
                if (code in UPGRADE_REJECTS) authRejects++
                _state.value = ConnState.Failed(t.message ?: "connect failed", reported)
                if (code in UPGRADE_REJECTS && reported == null) wake.trySend(Unit)   // redial now, fresh ticket
                failAllPending("socket failure: ${t.message}")
                inbox.trySend(SOCKET_CLOSED_FRAME)
                closed.complete(Unit)
            }
        })
    }

    private fun route(frame: JsonObject) {
        when (val inbound = classify(frame)) {
            is Inbound.Event -> {
                val ev = inbound.event
                if (ev.type == "gateway.ready") {
                    reachedReady = true
                    authRejects = 0
                    readyAt = System.currentTimeMillis()
                    _capabilities.value = chat.keryx.core.protocol.ClientHandshake.Capabilities()
                    resumedHandshake = chat.keryx.core.protocol.ClientHandshake.resumedHandshake(ev.payload)
                    submitTakesId = true // a new socket may be a newer gateway, as for session.create
                    _state.value = ConnState.Ready(ev.payload?.get("skin") as? JsonObject)
                    // The gate opens when the transport has taken this ready in ([readyHandled]) or
                    // the folded hello is answered ([request]); this is only the net under both.
                    val dialled = socketGeneration.get()
                    scope?.launch {
                        delay(HANDSHAKE_GRACE_MS)
                        if (socketGeneration.get() == dialled && _state.value is ConnState.Ready) requestsOpen.value = true
                    }
                    // Say so on EVERY fresh socket: the backend keeps the flag per connection,
                    // and without it every clarify/approval/sudo for our sessions fails in the
                    // same millisecond it is asked (the wire pinned on 09-24: three clarify calls,
                    // each back empty in 20 ms). An older backend answers -32601; ignored.
                    // Hermes 1.0 (`resumed_handshake`): the transport folds this into ONE
                    // `client.hello` as its first frame instead, and calls [advertiseCapabilities]
                    // itself only if the hello is refused.
                    if (!resumedHandshake) advertiseCapabilities()
                }
                inbox.trySend(inbound)
            }
            is Inbound.Request -> inbox.trySend(inbound)
            is Inbound.Response -> {
                val waiter = pending.remove(inbound.id) ?: return
                val error = inbound.error
                if (error != null) {
                    val code = error["code"]?.jsonPrimitive?.longOrNull?.toInt() ?: -1
                    val base = error["message"]?.jsonPrimitive?.contentOrNull ?: "unknown error"
                    // Hermes 1.0 names the refused keys (`data.fields`); without them a 4001 said
                    // only "invalid_params", and which key a new gateway refused stayed a guess.
                    val fields = (error["data"] as? JsonObject)?.get("fields") as? kotlinx.serialization.json.JsonArray
                    val named = fields?.mapNotNull { it.jsonPrimitive.contentOrNull }?.takeIf { it.isNotEmpty() }
                    val msg = if (named != null) "$base (${named.joinToString()})" else base
                    waiter.completeExceptionally(RpcException(code, msg))
                } else {
                    waiter.complete(inbound.result ?: JsonObject(emptyMap()))
                }
            }
            Inbound.Ignored -> Unit
        }
    }

    /**
     * Tell the backend this connection answers server→client requests. Fire-and-forget: the
     * ack lists the request methods it may send, which we don't need, and a failure only means
     * an older backend that still speaks `*.request` events — those are handled as before.
     */
    fun advertiseCapabilities() {
        scope?.launch {
            runCatching {
                request("client.capabilities", buildJsonObject { put("server_requests", JsonPrimitive(true)) })
            }.onSuccess(::noteCapabilities)
            // Who we are, as its OWN call (Hermes 1.0 `client`): a backend older than the field
            // refuses the unknown key, and that refusal must not cost the server_requests above.
            clientIdentity?.let { id ->
                runCatching { request("client.capabilities", buildJsonObject { put("client", id) }) }
                    .onSuccess(::noteCapabilities)
            }
        }
    }

    /** The capabilities this app declares, as `client.hello` carries them (identity included:
     *  a backend that folds the handshake is new enough to take it). */
    fun capabilitiesParams(): JsonObject = buildJsonObject {
        put("server_requests", JsonPrimitive(true))
        clientIdentity?.let { put("client", it) }
    }

    /** Record what a capabilities answer (or `client.hello`'s `capabilities_result`) allows. */
    fun noteCapabilities(result: JsonObject?) {
        _capabilities.value = chat.keryx.core.protocol.ClientHandshake.capabilities(result)
    }

    /** Whether THIS socket's `gateway.ready` advertised `client.hello` (Hermes 1.0). */
    @Volatile var resumedHandshake: Boolean = false
        private set

    private val _capabilities = MutableStateFlow(chat.keryx.core.protocol.ClientHandshake.Capabilities())

    /** What the backend said this connection supports; reset on every fresh socket. */
    val capabilities: StateFlow<chat.keryx.core.protocol.ClientHandshake.Capabilities> = _capabilities.asStateFlow()

    /** The identity this connection declared, for `session.create {client}` (null = none). */
    fun identity(): JsonObject? = clientIdentity

    /** Answer a [ServerRequest] with [result]. False when the socket is gone (the backend will
     *  time the request out on its own; a reconnect replays it). */
    fun respondToRequest(id: String, result: JsonObject): Boolean {
        val ws = socket ?: return false
        return ws.send(buildJsonObject {
            put("jsonrpc", JsonPrimitive("2.0"))
            put("id", JsonPrimitive(id))
            put("result", result)
        }.toString())
    }

    /**
     * Refuse a [ServerRequest]. [NOT_SHOWN] (the default) says "nothing here shows this", which
     * the backend counts as one vote: the request settles only once EVERY attached client said
     * so (tui_gateway/server_requests.py `_decline`). So a Desktop window on the same session
     * still gets to answer its own tour or preview, and with no Desktop at all the tool fails
     * at once. Any other code settles the request on the spot — before 2.19 the phone sent
     * -32601 and killed Desktop's tour from under it.
     */
    fun declineRequest(
        id: String,
        message: String = "not supported by this client",
        code: Int = NOT_SHOWN,
    ): Boolean {
        val ws = socket ?: return false
        return ws.send(buildJsonObject {
            put("jsonrpc", JsonPrimitive("2.0"))
            put("id", JsonPrimitive(id))
            put("error", buildJsonObject {
                put("code", JsonPrimitive(code))
                put("message", JsonPrimitive(message))
            })
        }.toString())
    }

    /**
     * Issue one JSON-RPC request. Throws [RpcException] on an error response, or a timeout /
     * IllegalState when the socket can't carry it. `prompt.submit` acks fast (`status:
     * streaming`) — the turn itself arrives via [events], so the default timeout is fine.
     */
    /** The profile a live session belongs to, or null for the default one. Hermes 1.0 serves
     *  each profile's chats on its own lane of a shared socket: a request that doesn't name the
     *  profile lands on the default one, which has never heard of another bot's chat, and a send
     *  there was refused `permission_denied` ("resume required"). */
    @Volatile var profileOfSession: (String) -> String? = { null }

    suspend fun request(
        method: String,
        params0: JsonObject = JsonObject(emptyMap()),
        timeoutMs: Long = 30_000,
    ): JsonObject {
        val params = scopedToProfile(method, params0)
        // Nothing but the handshake goes out ahead of the handshake: a request made while the
        // socket is down or still dialling waits for it (within its own timeout, and never
        // longer than [READY_WAIT_MS]: a ten-minute `/compress` must not hang ten minutes on a
        // dead link) instead of racing the new socket's `client.hello`. A closed client fails at once.
        if (method !in HANDSHAKE_METHODS && !requestsOpen.value) {
            check(wantConnected) { "gateway socket not connected" }
            val started = System.currentTimeMillis()
            val waitMs = minOf(timeoutMs, READY_WAIT_MS)
            withTimeoutOrNull(waitMs) { requestsOpen.first { it } }
                ?: throw IllegalStateException("gateway not ready after $waitMs ms")
            return exchangeSubmit(method, params, (timeoutMs - (System.currentTimeMillis() - started)).coerceAtLeast(1L))
        }
        if (method != "client.hello") return exchangeSubmit(method, params, timeoutMs)
        // The hello's answer — or refusal, after which the transport declares the old way — is
        // the end of this socket's handshake either way.
        try {
            return exchange(method, params, timeoutMs)
        } finally {
            if (_state.value is ConnState.Ready) requestsOpen.value = true
        }
    }

    /**
     * Hermes 1.0 admits a turn into a chat it created only with a `submission_id` (the
     * admission's own request id); without one the send is refused 4001 invalid_params and
     * nothing is written, so a new chat stayed empty. Older gateways close their params and
     * refuse the unknown key (4000, naming it): that send is made again without it, and this
     * connection stops sending it. A refused send admitted nothing, so the retry never doubles.
     *
     * The id is the gateway's idempotency key: a caller that may ask twice for ONE action (a
     * lost answer) passes its own `submission_id` and passes the same one again, and the
     * gateway answers the second with the admission it already holds. Left out, one is minted
     * per request.
     */
    private suspend fun exchangeSubmit(method: String, params: JsonObject, timeoutMs: Long): JsonObject {
        if (method != "prompt.submit") return exchange(method, params, timeoutMs)
        params["input_id"]?.jsonPrimitive?.contentOrNull?.let(::markOwn)
        if (submitTakesId) {
            val sid = params["submission_id"]?.jsonPrimitive?.contentOrNull
                ?: kotlinx.coroutines.currentCoroutineContext()[SameSend]?.id ?: newSubmissionId()
            markOwn(sid)
            val withId = JsonObject(params + ("submission_id" to JsonPrimitive(sid)))
            try {
                return exchange(method, withId, timeoutMs)
            } catch (e: RpcException) {
                if (e.code != 4000 || "submission_id" !in e.message.orEmpty()) throw e
                submitTakesId = false
            }
        }
        // An owner that refuses the key gets the send without it, the caller's own id included.
        return exchange(method, if (submitTakesId) params else JsonObject(params - "submission_id"), timeoutMs)
    }

    /** One send that may be asked twice (a worker's retry): both carry [id], so it runs once. */
    class SameSend(val id: String) : kotlin.coroutines.AbstractCoroutineContextElement(SameSend) {
        companion object Key : kotlin.coroutines.CoroutineContext.Key<SameSend>
    }

    /** A fresh `submission_id` for one send; reuse it to ask again for the same send. */
    fun newSubmissionId(): String = java.util.UUID.randomUUID().toString()

    /** Reset on every `gateway.ready`: the socket after an older owner may reach a newer one. */
    @Volatile private var submitTakesId = true

    private fun scopedToProfile(method: String, params: JsonObject): JsonObject {
        if (method !in PROFILE_SCOPED || "profile" in params) return params
        val sid = params["session_id"]?.jsonPrimitive?.contentOrNull ?: return params
        val profile = profileOfSession(sid)?.takeIf { it.isNotBlank() } ?: return params
        return JsonObject(params + ("profile" to JsonPrimitive(profile)))
    }

    /** The submission ids this connection sent (newest 200). Hermes 1.0 lists every admitted
     *  input in `session.info.pending` with its `input_id`: one not in here came from another
     *  client, the way Hermes' own viewer tells its turns from another surface's. */
    private val ownInputs = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, Unit>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?) = size > 200
        })

    private fun markOwn(id: String) { ownInputs[id] = Unit }

    /** Did this connection send the input [inputId]? */
    fun sentHere(inputId: String): Boolean = ownInputs.containsKey(inputId)

    private suspend fun exchange(method: String, params: JsonObject, timeoutMs: Long): JsonObject {
        val ws = socket ?: throw IllegalStateException("gateway socket not connected")
        val id = nextId.getAndIncrement()
        val waiter = CompletableDeferred<JsonObject>()
        pending[id] = waiter
        val frame = buildJsonObject {
            put("jsonrpc", JsonPrimitive("2.0"))
            put("id", JsonPrimitive(id))
            put("method", JsonPrimitive(method))
            put("params", params)
        }
        if (!ws.send(frame.toString())) {
            pending.remove(id)
            throw IllegalStateException("gateway socket send failed")
        }
        return try {
            // Its own failure, never a cancellation: that would end the caller without a word, and a
            // message nobody answered for would vanish instead of going back to the text box.
            withTimeoutOrNull(timeoutMs) { waiter.await() }
                ?: throw java.io.IOException("the gateway did not answer in ${timeoutMs / 1000} s")
        } finally {
            pending.remove(id)
        }
    }

    private fun failAllPending(reason: String) {
        val err = IllegalStateException(reason)
        pending.values.forEach { it.completeExceptionally(err) }
        pending.clear()
    }

    companion object {
        /** What may go out before the handshake has finished (see [request]). */
        internal val HANDSHAKE_METHODS = setOf("client.hello", "client.capabilities")

        /** The chat verbs Hermes 1.0 routes by an explicit `profile` (and accepts it on). */
        internal val PROFILE_SCOPED = setOf(
            "session.info", "session.resume", "prompt.submit", "prompt.resume_queue", "session.interrupt",
            "session.events.since", "session.mutate", "session.stats", "approval.respond", "clarify.respond",
            // The helper verbs take `SessionParams`, which accept `profile`: a Bot Chat's helpers
            // live in its profile's controls, and the default ones answer "session not found".
            "subagent.list", "subagent.steer", "subagent.interrupt", "subagent.tail",
            // A landed helper's saved chat is read through its parent, in the parent's profile.
            "session.transcript",
            // Console verbs and side agents too: `/review`, `/bg`, an aside or a skill run in a
            // Bot Chat must reach that profile's live session, or they answer "no session".
            "slash.exec", "command.dispatch", "prompt.btw", "prompt.background",
            // What rides with a message, corrects a running turn, or reads and sets the chat's own
            // model and switches (3.2): photos, files and the picker were refused in a Bot Chat.
            "image.attach_bytes", "file.attach", "session.steer", "session.redirect", "message.react",
            "model.options", "config.get", "config.set", "session.control", "session.control.read",
            "session.context_breakdown",
        )

        /**
         * A synthetic event, delivered through [events] after a socket's last frame: the socket
         * is gone. In the stream rather than beside it, so whatever the transport resets on it is
         * reset only once every frame that socket carried has been applied.
         */
        const val SOCKET_CLOSED = "keryx.socket_closed"
        private val SOCKET_CLOSED_FRAME = Inbound.Event(GatewayEvent(SOCKET_CLOSED, "", null))

        /** Past this after `gateway.ready`, requests flow even if nobody said the handshake is done. */
        private const val HANDSHAKE_GRACE_MS = 25_000L

        /** The longest a request waits for a reconnecting socket's handshake before failing. */
        private const val READY_WAIT_MS = 30_000L

        /** A socket up this long counts as having worked: the next drop retries promptly. */
        private const val STABLE_MS = 30_000L
        /** The retry ceiling while the app is in the background. */
        private const val IDLE_BACKOFF_MS = 300_000L
        /** "No window here shows this session" (server_requests.py `NOT_SHOWN_CODE`). */
        const val NOT_SHOWN = 4404

        /** JSON-RPC "invalid params": the request itself is unusable, settle it now. */
        const val INVALID_PARAMS = -32602

        fun tokenQuery(token: String): String = "token=" + URLEncoder.encode(token, "UTF-8")

        /**
         * Which of the three things one frame is. JSON-RPC is peer-to-peer on this socket:
         * `method:"event"` is a notification; a `method` with a STRING `id` is the backend
         * asking us (`srq-…`, [ServerRequest]); an integer `id` with no method is the answer to
         * something we sent. Before 2.13.6 the string-id case fell through the integer parse
         * and was dropped on the floor — the backend then waited on an answer that could
         * never come, and with no capability handshake, didn't even wait.
         */
        fun classify(frame: JsonObject): Inbound {
            val method = frame["method"]?.jsonPrimitive?.contentOrNull
            val idPrim = frame["id"] as? JsonPrimitive
            if (method == "event") {
                val params = frame["params"] as? JsonObject ?: return Inbound.Ignored
                return eventOf(params)?.let { Inbound.Event(it) } ?: Inbound.Ignored
            }
            if (method != null) {
                if (idPrim == null || !idPrim.isString) return Inbound.Ignored
                return Inbound.Request(
                    ServerRequest(idPrim.content, method, frame["params"] as? JsonObject ?: JsonObject(emptyMap())),
                )
            }
            val id = idPrim?.longOrNull ?: return Inbound.Ignored
            return Inbound.Response(id, frame["result"] as? JsonObject, frame["error"] as? JsonObject)
        }

        /**
         * An event out of its `params` object — the shape a live frame carries AND the shape
         * `session.events.since` hands back (the ring stores params, not envelopes), so a
         * replayed event and a live one are read by the same rule.
         */
        fun eventOf(params: JsonObject): GatewayEvent? {
            val type = (params["type"] as? JsonPrimitive)?.contentOrNull ?: return null
            val sessionId = (params["session_id"] as? JsonPrimitive)?.contentOrNull ?: ""
            val seq = (params["seq"] as? JsonPrimitive)?.longOrNull
            return GatewayEvent(type, sessionId, params["payload"] as? JsonObject, seq)
        }

        /** Failure codes no retry can heal: the credential (or Host boundary) is rejected
         *  as configured. HTTP 401/403 = upgrade rejected before accept (what a gated
         *  gateway actually sends on the wire); 4401/4403 = the server accepted then
         *  closed. The reconnect loop stops on these and the transport re-onboards. */
        val TERMINAL_CREDENTIAL_CODES = setOf(401, 403, 4401, 4403)

        private val UPGRADE_REJECTS = setOf(401, 403)

        /** The code an upgrade failure reports. A native ticket is single-use, lives 30 s and is
         *  minted per attempt, so ONE refused upgrade only says "this ticket" (the gateway's auth
         *  log, 10-06 and 10-20: an expired ticket refused, then a forced sign-in; on 10-20 the
         *  ticket reached the upgrade 56 s after its mint, the phone stalled mid-dial). The first refusal reports no code, so nothing reads
         *  it as terminal and the loop redials with a fresh ticket; a second in a row, before
         *  any socket reached Ready, is the credential itself. */
        fun upgradeRejectCode(code: Int?, priorRejects: Int): Int? =
            if (code in UPGRADE_REJECTS && priorRejects == 0) null else code
    }
}
