package chat.keryx.app.transport.direct

import chat.keryx.core.model.HeldReads
import chat.keryx.core.protocol.MessageRow
import chat.keryx.core.model.MediaTags
import chat.keryx.core.model.Message
import chat.keryx.core.model.MessageReaction
import chat.keryx.core.model.RoomInvite
import chat.keryx.core.model.SenderType
import chat.keryx.core.model.ToolCall
import chat.keryx.core.model.ToolStatus
import chat.keryx.core.model.TypingState
import chat.keryx.core.protocol.ToolText
import chat.keryx.core.protocol.SessionCreate
import chat.keryx.core.model.MessageReactions
import chat.keryx.core.model.RawReaction
import chat.keryx.core.transport.ChatTransport
import chat.keryx.core.transport.GatewayCapabilities
import chat.keryx.core.transport.MatrixCapabilities
import chat.keryx.core.transport.SessionSearchHit
import chat.keryx.app.domain.repository.SettingsRepository
import chat.keryx.core.model.RoomProfile
import chat.keryx.core.model.RosterOrder
import chat.keryx.core.model.RoomType
import chat.keryx.core.protocol.ForeignFollow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.net.URI

/** A wire field as a primitive, or null when Hermes sent an object, array or nothing (a
 *  `.jsonPrimitive` on those throws, and one throw mid-event left a turn half-handled). */
private val kotlinx.serialization.json.JsonElement.primitiveOrNull: JsonPrimitive?
    get() = this as? JsonPrimitive

/**
 * ChatRepository over a stock hermes-agent gateway (TALARIA-PROTOCOL.md) instead of Matrix.
 *
 * The interface is still Keryx-shaped (rooms/events); the mapping is deliberate scaffolding
 * so every screen keeps compiling while the spine swaps — the domain reshape is a Phase 2
 * item, not a Phase 1 one:
 *   - one pseudo-room ("gateway") represents the connected gateway; profiles→rooms later
 *   - Session = gateway stored session; "eventId" = transcript row id (stringified)
 *   - live turns stream through [GatewayRpc.events] into a per-session overlay message
 *   - typing.agentTyping = a turn is running (message.start .. message.complete)
 *
 * Session ids are DUAL on the wire (protocol §6.1): the durable stored id (REST, session
 * lists) vs the ephemeral live sid (all RPCs, stamped on events). UI only ever sees stored
 * ids; [attach] resolves and caches the mapping via `session.resume`.
 */
class DirectTransport(
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
    /** Where the last page of each transcript sleeps between process lives (2.10) — the
     *  app's cache dir, evictable by the system, never a source of truth. Null = no cache. */
    private val cacheDir: java.io.File? = null,
    /** Whether Keryx is on screen (KeryxApp's activity count). Off screen, work nobody can
     *  see waits: the follow poll pauses and roster refreshes are spaced out (2.13.10).
     *  Defaults to "always on screen" so plain-JVM tests behave as before. */
    private val foreground: StateFlow<Boolean> = MutableStateFlow(true),
) : ChatTransport, GatewayCapabilities, chat.keryx.core.transport.SessionMetaSource,
    chat.keryx.core.transport.AgentInstruments {

    /** No Matrix here — the UI's Matrix affordances gate themselves off on exactly this. */
    override val matrix: MatrixCapabilities? get() = null

    /** Rooms ARE gateway sessions here, so the session verbs are live. */
    override val gateway: GatewayCapabilities get() = this

    companion object {
        /** One roster read this long after a helper goes out or lands, however many frames say so. */
        private const val CREW_NUDGE_MS = 1_500L
        /** Roster re-read while helpers are out and Keryx is on screen. */
        private const val CREW_POLL_MS = 30_000L
        const val GATEWAY_ROOM_ID = "gateway"

        /** What [sessionStatus] says while our own compression request runs unnarrated. */
        private val OWN_COMPRESSION = chat.keryx.core.model.SessionStatus(
            "compacting", chat.keryx.core.model.SessionStatus.COMPACTING_LINE,
        )

        /** How often the open room re-reads its usage while a turn runs there (2.13.11). */
        private const val USAGE_POLL_MS = 15_000L

        /** The floor between event-driven usage reads: one per model response is plenty. */
        private const val USAGE_NUDGE_MS = 3_000L

        /** After a send, when the gateway's preflight has seeded a fresh session's reading. */
        private const val USAGE_AFTER_SEND_MS = 2_500L

        private const val RATE_PUBLISH_MS = 250L
        private const val BRANCH_MAX_PAGES = 60
        private const val TURN_RATES_KEPT = 240
/** How long a Stop waits for the gateway's own `message.complete` before sealing the stream itself. */
private const val INTERRUPT_SEAL_MS = 4_000L
/**
 * A turn can die with no sealing frame: a local model's rejected `reasoning_effort` aborts with
 * only a `❌` status.update — no `error`, no `message.complete` (see the status.update handler).
 * Nothing then clears the run, so its notice, the drawer's busy dot and the keep-alive service
 * stay up until the next turn on that session. If a run sees no gateway frame AND has no tool
 * still out for this long, seal it ourselves, the way an un-acked Stop is sealed. Matched to the
 * in-chat trust window (ChatViewModel.QUIET_LONG_MS = 240 s) so a long silent think is never cut
 * short — and a tool that is still out is exempt regardless, since a long tool call is silent.
 */
private const val RUN_IDLE_SEAL_MS = 240_000L
/** How often the janitor looks for a stalled run, and only while one is live. */
private const val RUN_IDLE_SWEEP_MS = 20_000L

/** How long a new chat waits for a link that is down before it says so. */
private const val CREATE_LINK_WAIT_MS = 5_000L

        /**
         * Transcript rows per history page. Well under the server's 500 cap on purpose:
         * opening a session is the most latency-visible thing the app does, and a deep
         * session's older turns are one tap away rather than paid for up front.
         *
         * 120 matches the tail page Hermes Desktop settled on, and a phone has the
         * stronger case for it: every row costs a TranscriptBuilder pass, markdown and
         * syntax-highlight work, and tool-card construction before anything paints.
         */
        private const val HISTORY_PAGE = 120
        /** Pages one scroll-back may walk looking for a message to draw (12 × 120 rows). */
        private const val SCROLL_BACK_MAX_PAGES = 12
        /** How long a profile's `compression` config is trusted before it is read again. */
        private const val COMPRESSION_CONFIG_TTL_MS = 10 * 60_000L
                /** `session.create` refusals that can mean "unknown key `client`" on an older owner. */
        private val CREATE_KEY_REFUSALS = setOf(4000, 4001, -32602)

        /** Floors between roster refreshes driven by `sessions.changed` (2.13.10). A running
         *  turn anywhere moves the store every ~2 s; on screen the drawer keeps that pace,
         *  off screen the roster only feeds notifications, which can wait half a minute. */
        private const val LIST_REFRESH_FLOOR_FG_MS = 4_000L
        private const val LIST_REFRESH_FLOOR_BG_MS = 30_000L
        /** Rows a `sessions.changed` refresh asks for (2.17.1). What moved is by definition the
         *  most recently active, and `order=recent` puts it on top, so a short page merged into
         *  the held roster is the whole change. */
        private const val QUICK_PAGE = 8
        /** A foreign turn that grew the session by more than this re-reads the whole page. */
        private const val TAIL_REREAD_MAX = 60L
        /** Rows of overlap a tail read asks for, so a gap is detectable rather than silent. */
        private const val TAIL_OVERLAP = 4L
        /** A full roster read at most this often while changes stream in: it is what catches
         *  deletions, archives and rows that fell out of the top few. */
        private const val FULL_REFRESH_EVERY_MS = 90_000L
        /** The roster's page — the REST cap is 100; fifty keeps the first pull light. */
        private const val SESSION_PAGE = 50

        /**
         * The gateway's `source` for a scheduled run. Cron is the one source that is
         * automated BY DEFINITION on every gateway, so it is the only one hard-coded here —
         * everything else (a chat platform, a client, a plugin) is treated as a place a
         * person might be talking, because hiding a real conversation is a far worse
         * failure than listing a machine one.
         */
        const val CRON_SOURCE = "cron"

        /**
         * Sources that are machinery rather than conversation, beyond cron. Deliberately a
         * SHORT known list: an unrecognized source is assumed to be a human somewhere.
         */
        val QUIET_SOURCES = setOf("api_server", "kanban", "hermes_browser")

        /** The `source` the gateway stamps on a session an app (Keryx, the desktop) minted. */
        const val APP_SOURCE = "tui"

        /**
         * The cross-profile page minus the launch profile's own rows: the launch list already
         * carries those, keyed by id, and the gateway's launch profile is whatever ITS rows are
         * tagged — not necessarily `default` (a fleet gateway can run as any profile).
         */
        internal fun foreignRows(
            all: List<GatewayRest.SessionRow>,
            launch: List<GatewayRest.SessionRow>,
        ): List<GatewayRest.SessionRow> {
            val launchProfile = launch.firstOrNull { it.profile.isNotBlank() }?.profile ?: "default"
            val launchIds = launch.mapTo(HashSet()) { it.id }
            return all.filter {
                it.profile.isNotBlank() && it.profile != launchProfile && it.id !in launchIds && !it.archived
            }
        }
    }

    private var rpc: GatewayRpc? = null
    private var rest: GatewayRest? = null
    private val gatewayCalls = GatewayCalls { rpc }
    private val projects = ProjectOps(
        gatewayCalls,
        anchorSession = {
            _sessionRows.value.firstOrNull { !chat.keryx.core.model.CronContinuation.isCronSource(it.source) }?.id
                ?: storedToLive.keys.firstOrNull()
        },
    ) { refreshSessions() }
    private val groupOps = GroupOps(gatewayCalls)
    private val profileOps = ProfileOps(gatewayCalls)
    private val asks = PendingAsks { rpc }
    private var pumpJob: Job? = null
    /** Collector for the backend's questions to us (clarify / approval / sudo / secret). */
    private var requestJob: Job? = null
    private val attachMutex = Mutex()

    private val _loggedIn = MutableStateFlow(settings.directLoggedIn)
    private val storedToLive = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val liveToStored = java.util.concurrent.ConcurrentHashMap<String, String>()
    /**
     * The ids the last socket's sessions were live under, kept from its close to the next
     * `gateway.ready` — whose catch-up asks for exactly those — and never sent on meanwhile.
     */
    private val liveBeforeDrop = java.util.concurrent.ConcurrentHashMap<String, String>()

    private val stores = java.util.concurrent.ConcurrentHashMap<String, SessionStore>()

    /**
     * Bot Mode (2.8): stored id → the profile whose state.db holds it. Only sessions that
     * live OUTSIDE the launch profile are registered (a Bot Chat opened from the roster);
     * every session-scoped call — resume, hydrate, page, PATCH, DELETE — reads its profile
     * here and names it on the wire, so a bot's forever-chat resolves in the right store.
     * (2.17.3) Plain sessions made on another profile register here too, and the map is
     * persisted: a relaunch restores the last open session before any list has said whose it is.
     */
    private val profileOf = java.util.concurrent.ConcurrentHashMap<String, String>(settings.sessionProfiles)
    private fun profileFor(storedId: String): String? = profileOf[storedId]

    private fun rememberProfile(storedId: String, profile: String) {
        if (profileOf.put(storedId, profile) != profile) settings.sessionProfiles = profileOf.toMap()
    }

    private fun forgetProfile(storedId: String) {
        if (profileOf.remove(storedId) != null) settings.sessionProfiles = profileOf.toMap()
    }

    override fun sessionProfile(sessionId: String): String? = profileFor(forwarded(sessionId))

    /** Plain sessions on OTHER profiles that this install's apps made (`tui`), newest first. */
    private val _profileRows = MutableStateFlow<List<GatewayRest.SessionRow>>(emptyList())

    /**
     * The profile that holds [storedId] on the wire, or null for the launch profile's own — for
     * the collaborators outside this class that make session-scoped REST calls of their own (the
     * archive sweep). A Bot Chat lives in ITS profile's store; a call that does not name it asks
     * the wrong store and is answered, truthfully, with nothing.
     */
    internal fun profileForSession(storedId: String): String? = profileFor(storedId)

    /** Roster rows the Bots delegate publishes: canonical chats the session list never carries. */
    private val _botRows = MutableStateFlow<List<RoomProfile>>(emptyList())


    // ---- connection lifecycle -------------------------------------------------------

    /** (Re)build clients from current settings and open the WS. Idempotent. */
    suspend fun awaitConnected(timeoutMs: Long): Boolean {
        // Only dial when NO client exists — an existing GatewayRpc self-heals (its own
        // backoff + the network callback), and rebuilding it here would drop every live
        // session lease this process holds, including the one a respond is aimed at.
        if (rpc == null) connectIfConfigured()
        if (rpc == null) return false // not configured
        return kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
            _linkState.first { it == chat.keryx.core.model.LinkState.CONNECTED }
            true
        } ?: (_linkState.value == chat.keryx.core.model.LinkState.CONNECTED)
    }

    // Synchronized: the app, a notification worker and a network nudge can all ask at once,
    // and two GatewayRpc builds left an orphan socket redialling forever.
    @Synchronized
    fun connectIfConfigured() {
        if (!settings.directLoggedIn) return
        val url = settings.directGatewayUrl
        val token = settings.directApiKey
        if (url.isBlank()) return
        rpc?.close()
        pumpJob?.cancel()
        requestJob?.cancel()
        stateJob?.cancel()
        storedToLive.clear(); liveToStored.clear(); liveBeforeDrop.clear()
        _redirectAvailable.value = true // a rebuilt client asks its gateway afresh
        // One DirectAuth for both halves: REST bearer rotation and per-connect WS tickets
        // share a refresh mutex, so one expiry rotates once for everyone.
        val auth = DirectAuth(settings, settings.allowInsecure)
        rest = GatewayRest(url, token, settings.allowInsecure, auth)
        rpc = GatewayRpc(
            url, { auth.wsCredentialQuery(url) }, settings.allowInsecure, idle = { !foreground.value },
            // Hermes 1.0: say who we are (attribution only; it grants nothing).
            clientIdentity = chat.keryx.core.protocol.ClientHandshake.identity(chat.keryx.app.BuildConfig.VERSION_NAME),
        ).also { r ->
            r.profileOfSession = { live -> profileFor(liveToStored[live] ?: live) }
            r.connect(scope)
            pumpJob = scope.launch { r.events.collect(::onEvent) }
            requestJob = scope.launch { r.serverRequests.collect(::onServerRequest) }
            ensureRunJanitor()
            // A capabilities answer that allows presence: say what is on screen right away.
            activityJob?.cancel()
            // And again on every trip to and from the background.
            activityJob = scope.launch {
                combine(r.capabilities, foreground) { caps, _ -> caps.clientActivity }
                    .collect { allowed -> if (allowed) reportActivity() }
            }
            // The crew roster (3.2): read once the socket is up and on every return to the
            // screen; while helpers are out it re-reads itself (see [scheduleCrewPoll]).
            crewJob?.cancel()
            crewJob = scope.launch {
                combine(r.state, foreground) { st, fg -> st is GatewayRpc.ConnState.Ready && fg }
                    .distinctUntilChanged()
                    .collect { up -> if (up) refreshCrewRoster() }
            }
            stateJob = scope.launch {
                r.state.collect { st ->
                    _linkState.value = when (st) {
                        is GatewayRpc.ConnState.Ready -> chat.keryx.core.model.LinkState.CONNECTED
                        is GatewayRpc.ConnState.Connecting -> chat.keryx.core.model.LinkState.CONNECTING
                        else -> chat.keryx.core.model.LinkState.DISCONNECTED
                    }
                    if (st is GatewayRpc.ConnState.Failed &&
                        st.wsCloseCode in GatewayRpc.TERMINAL_CREDENTIAL_CODES
                    ) onCredentialRejected()
                }
            }
        }
        scope.launch { refreshSessions() }
    }

    /**
     * The gateway rejected our credential TERMINALLY (an HTTP 401/403 upgrade reject — the
     * shape a gated gateway actually sends, measured on the wire — or a post-accept
     * 4401/4403 close): the reconnect loop has already stopped, and no retry can heal it — a GATED gateway rejects the
     * legacy token by design (hermes ≥0.20.5), and a native refresh the server won't rotate
     * is a dead sign-in. Sign the door out so HermesApp falls back to the login screen,
     * whose Connect speaks BOTH dialects (the probe picks; gated fires the browser sign-in).
     * Without this a door that walked in on the token dialect sat "logged in" forever
     * showing disconnected, with the browser sign-in unreachable — device-caught 2026-08-24,
     * the first gated gateway this app met. URL and sealed credentials stay: the login
     * screen prefills from them, and a fresh sign-in overwrites what matters.
     */
    private fun onCredentialRejected() {
        if (!settings.directLoggedIn) return
        android.util.Log.w("KeryxGw", "gateway credential rejected — signing the door out to re-onboard")
        settings.directLoggedIn = false
        dropLiveState()
        _loggedIn.value = false
    }

    private var stateJob: Job? = null
    private var activityJob: Job? = null
    // The crew roster (3.2) — declared up here, ahead of anything construction may run.
    private val _crewRoster = MutableStateFlow<Map<String, chat.keryx.core.model.CrewRosterEntry>>(emptyMap())
    @Volatile private var crewJob: Job? = null
    @Volatile private var crewPollJob: Job? = null
    private val crewNudged = java.util.concurrent.atomic.AtomicBoolean(false)
    /** `/bg` side agents in flight: task id → the chat that asked and what it asked, so the
     *  answer (`background.complete`) lands on the right wing even after a reconnect. */
    private val sideTasks = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()
    /** The current Mixture-of-Agents turn per chat (stored id → its first reference's time),
     *  so each turn's reference models are their own wings. Cleared when the turn ends. */
    private val moaRuns = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val _crewChanged = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Something just changed who is out or whether new helpers may start (`/stop`, `/pause`,
     *  `/review`…): a Crew view that has read [crewStatus] should read it again. */
    val crewChanged: kotlinx.coroutines.flow.SharedFlow<Unit> = _crewChanged
    private val _linkState = MutableStateFlow(chat.keryx.core.model.LinkState.DISCONNECTED)
    fun linkState(): Flow<chat.keryx.core.model.LinkState> = _linkState

    fun reconnect() = connectIfConfigured()

    /**
     * The route may have changed — stop waiting out the backoff and try now.
     *
     * Distinct from [reconnect], which tears the client down and rebuilds it from settings.
     * This is the cheap "the network came back" nudge: if a socket is already up it costs
     * nothing, and if one is pending it skips up to 30 s of dead waiting.
     */
    fun networkMayHaveChanged() {
        val r = rpc
        if (r == null) { connectIfConfigured(); return }
        if (r.state.value !is GatewayRpc.ConnState.Ready) r.retryNow()
    }

    val connectionState: StateFlow<GatewayRpc.ConnState>?
        get() = rpc?.state

    /**
     * Every frame off the socket passes the replay ledger first (2.16): a session catching up
     * after a drop holds its live frames until the missed ones are in, so the transcript never
     * applies a frame twice or out of order. The lock is the one the catch-up applies its replay
     * under — one writer at a time, socket and replay alike.
     */
    private fun onEvent(ev: GatewayRpc.GatewayEvent) = synchronized(pumpLock) {
        replay.live(ev).forEach(::applyEvent)
    }

    private fun applyEvent(ev: GatewayRpc.GatewayEvent) = runCatching { handleEvent(ev) }
        .onFailure { android.util.Log.e("KeryxGw", "event ${ev.type} mishandled", it) }
        .let { }

    /** Per-session seq watermarks and catch-up holds; touched only under [pumpLock]. */
    private val replay = ReplayLedger()
    private val pumpLock = Any()

    // A malformed or unexpected payload shape must never escape the event pump — the pump
    // runs in appScope, and the stream must survive whatever a future gateway emits.
    private fun handleEvent(ev: GatewayRpc.GatewayEvent) {
        // Global broadcasts carry no session id.
        if (ev.type == "sessions.changed") { onSessionsChanged(ev.payload); return }
        if (ev.type == "projects.changed") { onProjectsChanged(ev.payload); return }
        // The socket is gone (GatewayRpc's own marker, after that socket's last frame).
        if (ev.type == GatewayRpc.SOCKET_CLOSED) { onSocketClosed(); return }
        // A fresh socket. Everything we know may be stale, so this is the resync point.
        if (ev.type == "gateway.ready") {
            onGatewayReady(ev.payload?.get("replay_epoch")?.primitiveOrNull?.contentOrNull)
            return
        }
        // ⚠ The gateway can take a live session BACK — idle TTL, LRU eviction, or the
        // WS-orphan reaper after a network blip (server.py `_RECLAIM_END_REASONS`). This is
        // a GLOBAL broadcast (frame session_id is empty; the ids are in the payload),
        // precisely because the orphan case has already lost the transport it would target.
        //
        // Caught live: a reclaimed session goes SILENT — event routing keys off
        // `_sessions[sid].transport`, so once the entry is gone no session event reaches us
        // again, and the next prompt.submit fails 4007 against an id the backend forgot.
        // Phones background constantly, so mobile meets the orphan reaper far more than
        // desktop does. Dropping the cached sid is the whole fix: the next send re-resumes.
        if (ev.type == "session.reclaimed") { onSessionReclaimed(ev.payload); return }
        // Pending approvals dropped by an interrupt, reap or teardown (hermes #106678): they
        // resolved as deny, not by anyone's hand. Also GLOBAL, ids in the payload. Without
        // this the card stayed up after the turn that asked had already gone (2.19).
        if (ev.type == "approval.cancelled") { onApprovalsCancelled(ev.payload); return }
        // Compaction forks the stored session (protocol: /compress ends the parent and
        // continues under a NEW stored id, same live sid). session.info carries the
        // authoritative stored id as `stored_session_id` (server-side that's the
        // session_key) — re-anchor the moment it changes, or every later event lands in
        // the dead parent while the UI highlights nothing.
        if (ev.type == "session.info") {
            val newStored = ev.payload?.get("stored_session_id")?.primitiveOrNull?.contentOrNull
            if (!newStored.isNullOrBlank()) maybeRotateStored(ev.sessionId, newStored)
        }
        val storedId = liveToStored[ev.sessionId] ?: return
        noteGeneration(storedId, ev.payload)
        if (ev.type == "session.info") noteQueueHeld(storedId, ev.payload)
        val store = stores[storedId] ?: return
        if (ev.type == "session.info") echoForeignInputs(store, ev.payload)
        // Every handled frame is proof the turn is still alive. The janitor seals a run that
        // stops producing frames with no tool out (RUN_IDLE_SEAL_MS) — reasoning deltas count,
        // so a long silent think keeps refreshing this and is never mistaken for a dead turn.
        lastFrameAt[storedId] = System.currentTimeMillis()
        val p = ev.payload
        fun pStr(key: String) = p?.get(key)?.primitiveOrNull?.contentOrNull
        // A failed turn's descriptor (2.10): `error_surface` {layer, code, retryable} beside the
        // failure's words. A gateway without it yields a layer-less failure — still a card.
        fun pFailure(): chat.keryx.core.model.TurnFailure? {
            if (pStr("status") != "error" && ev.type != "error") return null
            // Hermes 1.0 sends the full surface (provider, model, resets_at, auth_kind, …); the
            // core reader keeps every field and maps the code to a kind and a fix.
            val surface = p?.get("error_surface") as? kotlinx.serialization.json.JsonObject
            val words = pStr("error") ?: pStr("message") ?: pStr("text").orEmpty()
            return chat.keryx.core.model.ErrorSurfaces.parse(surface, words)
        }
        // One writer per turn (3.2): the Link is drawing this turn from its start, and since Hermes
        // 1.0 the socket carries the same frames to every viewer. Both used to append, so a chat
        // opened while another door's agent was thinking showed every word of the thought twice.
        if (chat.keryx.core.protocol.ForeignStream.linkDraws(
                store.foreignStreamTurn, store.foreignStreamJob?.isActive == true, storedId in _busyStored.value, ev.type,
            )
        ) {
            if (ev.type.startsWith("message.") || ev.type.startsWith("tool.")) {
                asks.setApproval(storedId, null)
                touchSession(storedId)
            }
            if (ev.type == "message.complete") asks.setBlocking(storedId, null)
            return
        }
        // The gateway only continues the turn once an approval resolves (any client, or
        // timeout), so ANY further turn traffic for this session means the card is stale.
        if (ev.type.startsWith("message.") || ev.type.startsWith("tool.")) {
            asks.setApproval(storedId, null)
            // Any turn traffic proves a turn is in flight — not just message.start. This is
            // what re-marks a session busy after a reconnect that happened mid-turn (start
            // fired before the socket died; the deltas are the only signal left).
            markBusy(storedId, true)
            touchSession(storedId) // the agent is speaking here: newest activity, locally known
        }
        when (ev.type) {
            // ---- blocking requests: the agent is STOPPED until one of these is answered ----
            // The backend withdrew a question it asked as a JSON-RPC request (timeout, the turn
            // was interrupted, the session closed, or another surface answered it). Only the
            // card wearing THAT id comes down — never a newer question asked in its place.
            "request.cancel" -> {
                val rid = pStr("id") ?: return
                asks.withdraw(storedId, rid)
            }
            // ---- legacy blocking events (gateways before hermes ebe8cda8, 2026-09-13) ----
            // Current gateways ask these as server→client requests; see onServerRequest.
            in PendingAsks.LEGACY_EVENTS -> asks.onLegacyEvent(ev.type, storedId, p)
            "message.start" -> { store.streamStart(); rateTurnStart(store); noteRun(storedId, ev.type) }
            "message.delta" -> {
                val t = pStr("text") ?: ""
                store.streamDelta(t)
                noteRate(store, t.length)
                noteRun(storedId, ev.type)
                _turnEvents.tryEmit(chat.keryx.core.model.TurnEvent.Delta(storedId, t))
            }
            // The model's thinking, streamed before (and between) answer tokens. `.available`
            // is NOT thinking: it previews what the agent said (see SessionStore
            // .reasoningAvailable), so it never touches the thought. ⚠️ `thinking.delta` is NOT a second spelling of this: it carries the
            // KawaiiSpinner status tick ("(¬_¬) pondering...") the agent emits before EVERY
            // API call (conversation_loop.py → gateway thinking_callback). Desktop ignores it
            // outright (gateway-event.ts) — folding it in here stamped a kaomoji into the
            // reasoning disclosure once per call (the owner's live-caught report, 08-15).
            "reasoning.delta" -> {
                val t = pStr("text") ?: ""
                store.streamReasoning(t)
                noteRate(store, t.length)
                noteRun(storedId, ev.type)
            }
            "thinking.delta" -> { /* spinner status, not thought — working chip covers it */ }
            "reasoning.available" -> store.reasoningAvailable(pStr("text") ?: "")
            "message.interim" -> {
                val t = pStr("text") ?: ""
                val streamed = (p?.get("already_streamed") as? JsonPrimitive)?.contentOrNull == "true"
                store.interim(text = t, alreadyStreamed = streamed)
                // A segment the stream never carried (tier-2 provider) is new words for a
                // listener; a sealed already-streamed segment is a boundary between prose runs.
                if (!streamed && t.isNotBlank()) _turnEvents.tryEmit(chat.keryx.core.model.TurnEvent.Delta(storedId, t))
                _turnEvents.tryEmit(chat.keryx.core.model.TurnEvent.Break(storedId))
            }
            "message.complete" -> {
                // The turn is over — anything it was waiting on is answered, expired or moot.
                markBusy(storedId, false)
                moaRuns.remove(storedId)
                asks.setBlocking(storedId, null)
                // Status lines are transient and only `ready` used to clear them, so one that
                // never got its `ready` (a heartbeat, a goal verdict, a done edge) outlived the
                // turn and headlined Tap-In for every turn after it.
                statusFlow(storedId).value = null
                val settledId = store.streamComplete(
                    finalText = pStr("text") ?: "",
                    error = pStr("status") == "error",
                    // complete carries the turn's reasoning too — authoritative over our
                    // accumulation when present (protocol §3: message.complete {…, reasoning?}).
                    finalReasoning = pStr("reasoning"),
                    failure = pFailure(),
                )
                // A turn you stopped ends mid-sentence; Hermes saves it as an ordinary reply, so
                // without a mark the cut-off read as the agent trailing off (device, 10-09).
                // Re-read rather than draw it locally: the persisted row carries the flag, and one
                // source keeps the live view and history the same.
                if (pStr("status") == "interrupted") {
                    scope.launch { delay(500); runCatching { rehydrate(storedId, store) } }
                }
                // After the fold, not before: the shade's end-of-turn alert re-reads the
                // transcript on this event and must find the finished message there.
                _turnEvents.tryEmit(chat.keryx.core.model.TurnEvent.End(
                    storedId, pStr("text") ?: "", error = pStr("status") == "error",
                ))
                applyMeta(storedId, p) // usage (incl. context_percent) rides on complete
                // After the usage fold: the turn's real output count is the counter's move.
                settleRate(store, settledId, pStr("text").orEmpty())
                // A turn that died on a refused reasoning level lands here too, with
                // status:"error" and the model's own words (measured live: "HTTP 400:
                // Unexpected reasoning effort max. Supported types are xhigh (default),
                // medium, and low."). Most reliable of the three carriers — cloud providers
                // that DO emit `error` and local ones that only manage this both hit it.
                if (pStr("status") == "error") {
                    val why = pStr("error") ?: pStr("text").orEmpty()
                    if (chat.keryx.core.model.ReasoningEffort.isLevelRejection(why)) {
                        _reasoningRejections.tryEmit(why)
                    }
                }
                // Auto-compaction may have forked the session during this turn without
                // announcing it — reconcile now so the next turn doesn't address a
                // session that no longer exists.
                scope.launch { reconcileStoredId(ev.sessionId) }
            }
            "session.info" -> applyMeta(storedId, p)
            // Standing orders changed (2.16): goal / loop / heartbeat, the exact snapshot.
            "session.control.update" ->
                controlFlow(storedId).value = chat.keryx.core.model.SessionControls.parse(p?.get("control"))
            // A `/bg` side agent answered: its wing lands with the answer as what it came back
            // with. Hermes reports a failure as text starting "error: " (`_spawn_side_agent`).
            "background.complete" -> pStr("task_id")?.takeIf { it.isNotBlank() }?.let { taskId ->
                val (owner, asked) = sideTasks.remove(taskId) ?: (storedId to "")
                val text = pStr("text").orEmpty().trim()
                store(owner).delegation("bg-$taskId") {
                    it.copy(
                        goal = it.goal.ifBlank { asked.take(160) },
                        origin = chat.keryx.core.model.HelperOrigin.BACKGROUND,
                        state = if (text.startsWith("error:")) chat.keryx.core.model.DelegationState.FAILED
                        else chat.keryx.core.model.DelegationState.DONE,
                        summary = text.removePrefix("error:").trim(),
                        durationSeconds = it.startedAtMs.takeIf { t -> t > 0 }
                            ?.let { t -> (System.currentTimeMillis() - t) / 1000.0 },
                    )
                }
            }
            // One Mixture-of-Agents reference model answered (`/moa`, or a MoA model): each is a
            // landed helper under the turn, named by its slot label. Hermes only sends these
            // with reasoning shown (`tool_progress._progress_moa_reference`).
            "moa.reference" -> pStr("label")?.takeIf { it.isNotBlank() }?.let { label ->
                val run = moaRuns.getOrPut(storedId) { System.currentTimeMillis() }
                val index = (p?.get("index") as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
                val count = (p?.get("count") as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
                store.delegation("moa-$run-${index ?: label}") {
                    it.copy(
                        goal = label,
                        model = label,
                        origin = chat.keryx.core.model.HelperOrigin.MOA,
                        state = chat.keryx.core.model.DelegationState.DONE,
                        summary = pStr("text").orEmpty().trim(),
                        taskIndex = index ?: it.taskIndex,
                        taskCount = count ?: it.taskCount,
                    )
                }
            }
            // An aside answered (2.16 prompt.btw): never part of the transcript.
            "btw.complete" -> _asideAnswers.tryEmit(
                AsideAnswer(storedId, pStr("task_id").orEmpty(), pStr("question").orEmpty(), pStr("text").orEmpty())
            )
            // The gateway's own mid-turn usage tick (~1 s, only while the counters move;
            // `_start_usage_ticker`). Unhandled until 2.16, so the ring and the run numbers sat
            // still for a whole turn unless the 15 s poll happened to ask.
            "session.usage" -> { applyMeta(storedId, p); store.usageReported() }
            // One model call of the run begins. Back at 1 inside a turn, it is a second reply.
            "agent.step" -> if (store.agentStep(pStr("iteration")?.toIntOrNull() ?: 0)) {
                _turnEvents.tryEmit(chat.keryx.core.model.TurnEvent.Break(storedId))
            }
            // The gateway narrates long lifecycle work here — notably compaction
            // ("compressing"/"compacting" with its own progress text). "ready" clears.
            "status.update" -> {
                val kind = pStr("kind").orEmpty()
                val text = pStr("text").orEmpty()
                // `of`, not the constructor: the gateway re-tags only the one line carrying its
                // COMPACTION marker; a pre-API / preflight compression arrives as plain
                // "lifecycle" and used to be invisible here too (2.5.7).
                statusFlow(storedId).value =
                    if (kind == "ready" || text.isBlank()) null
                    else chat.keryx.core.model.SessionStatus.of(kind, text)
                // A compaction just finished: the ring still shows the reading that triggered it
                // (a full ring) until someone asks. The gateway has its post-compaction estimate
                // from this moment (a patched gateway's post-compaction estimate); ask now.
                if (kind == "compacted") nudgeUsage(storedId, minGapMs = 0L)
                // Failure-shaped status lines are the agent's OWN error report ("❌
                // Non-retryable error (HTTP 400): …" — run_agent buffers retry chatter and
                // replays it via status_callback("lifecycle", …) only when the turn actually
                // failed) and often the ONLY signal a dying turn sends: the dedicated
                // `error` event doesn't fire on that path (live-caught 2026-08-15: a vision
                // session hit vLLM's image cap and the phone showed dead air). Persist them
                // as a quiet SYSTEM row; benign statuses (⏳ spinners, compaction — its own
                // kind) stay off the transcript.
                // A ❌ under a compaction tag is the compaction failing, and still a failure. A
                // ⚠ there is not: the gateway tags the session-start "compression model …
                // auto-lowered" notice `compacting`, and that is config advice repeating on
                // every new session, not a turn's failure.
                val generic = kind in setOf("lifecycle", "status")
                val compaction = kind in setOf("compacting", "compressing")
                if ((generic || compaction) && text.startsWith("❌") ||
                    generic && (text.startsWith("⚠️") || text.startsWith("⚠"))
                ) {
                    store.localSystemMessage(text)
                    // ⚠️ This is the ONLY channel a refused reasoning level travels on for a
                    // local model: measured live — `reasoning_effort: max` → HTTP 400 from the
                    // chat template → "Non-retryable error … Aborting" → NO `error` event, no
                    // message.complete, the turn just stops. run_agent BUFFERS the line, so it
                    // lands here (often on the next turn). Republish it so the level that
                    // killed the turn can be walked back.
                    if (chat.keryx.core.model.ReasoningEffort.isLevelRejection(text)) {
                        _reasoningRejections.tryEmit(text)
                    }
                }
            }
            // The post-turn background review saved something to memory or skills and says so
            // ("💾 Self-improvement review: 📝 Skill 'x' patched: … · Memory ➕ …"). The CLI
            // prints this; the messaging gateway sends it as an ordinary message row, which is
            // why it has always been visible in Keryx. On THIS transport it is event-only
            // (tui_gateway/server.py `_emit("review.summary", …)`) — so without this branch the
            // skill/memory write happens silently and the parser that turns those items into
            // pills never sees a thing. Desktop surfaces it the same way, as a persistent
            // transcript row rather than a toast that can be missed.
            //
            // ⚠️ The leading 💾 is LOAD-BEARING and must survive verbatim: it is what
            // MessageParser.REVIEW_PREFIX anchors on (and what classifies the row as telemetry
            // at all). Desktop strips its own leading glyph because its row draws a fresh one;
            // copying that here would silently demote the review to plain prose.
            "review.summary" -> pStr("text")?.trim()?.takeIf { it.isNotEmpty() }
                ?.let {
                    store.localReviewSummary(it)
                    // A `/refine` we started has answered: the summary row is its result.
                    store.standDown { d -> d.origin == chat.keryx.core.model.HelperOrigin.REFINE }
                }
            // The plan as application data (tui_gateway/tool_progress.py): a full snapshot
            // whatever the todo tool is called this month, so it outlives the next rename.
            "todo.updated" -> chat.keryx.core.model.TodoPlanParser.parse(p?.toString().orEmpty())
                ?.let { store.todoPlan.value = it }
            // Hermes' scanner found a prompt injection or a secret in a tool's output
            // (agent/tool_executor.py, after the completion). Advisory; the row says so.
            "tool.output_risk" -> pStr("tool_id")?.takeIf { it.isNotBlank() }?.let { id ->
                store.toolRisk(
                    id,
                    pStr("risk").orEmpty(),
                    (p?.get("findings") as? kotlinx.serialization.json.JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                )
            }
            "tool.generating" -> {
                store.turnUsedTools = true
                store.toolGenerating(pStr("name") ?: "tool")
                noteRun(storedId, ev.type, toolName = pStr("name") ?: "tool")
            }
            "tool.start" -> {
                // A tool only starts after the model response that called it has landed, and
                // that response is what moves the gateway's context reading.
                nudgeUsage(storedId)
                store.turnUsedTools = true
                val call = chat.keryx.core.protocol.ToolFrames.started(p, "tool-${System.nanoTime()}")
                noteRun(storedId, ev.type, pStr("tool_id").orEmpty(), call.name, call.context)
                store.toolStart(call)
                // The agent pointing at the phone (keryx_tour): the call id and the full
                // arguments ride this event, and the app answers over Hermes Link.
                chat.keryx.core.tour.AgentTourCall.of(
                    storedId, pStr("tool_id"), pStr("name"), p?.get("args") as? kotlinx.serialization.json.JsonObject,
                )?.let { tourCall ->
                    openTourCalls += tourCall.callId
                    _tourCalls.tryEmit(tourCall)
                }
                // Texts (3.1, keryx-stream 0.8): the phone reads or drafts, then answers over Link.
                chat.keryx.core.model.TextCall.of(
                    storedId, pStr("tool_id"), pStr("name"), p?.get("args") as? kotlinx.serialization.json.JsonObject,
                )?.let { textCall ->
                    openTourCalls += textCall.callId
                    _textCalls.tryEmit(textCall)
                }
            }
            "tool.complete" -> {
                pStr("tool_id")?.let(openTourCalls::remove)
                // The blocking bridges live INSIDE a tool call (clarify, terminal sudo, a
                // skill's secret capture): that tool returning means the question resolved,
                // here or on another client. Interactive tools are dispatch barriers on the
                // gateway, so no unrelated tool can complete while one is waiting.
                asks.setBlocking(storedId, null) // the shade too: its "needs you" notice outlived an answer given elsewhere
                val rawName = pStr("name") ?: "tool"
                val call = chat.keryx.core.protocol.ToolFrames.completed(p, "tool-${System.nanoTime()}")
                store.toolComplete(call)
                // A screenshot is kept the moment its call lands: the browser harness writes the
                // next capture over the same file, so later is too late.
                if (call.hasShot) captureToolShot(call.toolId, call.imagePath)
                // The agent updated its plan — every `todo` result is the full list, so
                // the Flight Plan strip repaints from this alone. A gateway that also sends
                // `todo.updated` repaints it again from that, identically.
                if (chat.keryx.core.model.TodoPlanParser.isTodoTool(rawName) ||
                    chat.keryx.core.model.TodoPlanParser.isTodoTool(call.name)
                ) {
                    chat.keryx.core.model.TodoPlanParser.parse(call.result)
                        ?.let { store.todoPlan.value = it }
                }
                // After the plan: the tally moving is what makes the run notice re-read it.
                noteRun(storedId, ev.type, pStr("tool_id").orEmpty(), call.name)
            }
            // ---- delegation: folded by core DelegationFrames ------------------------------
            in chat.keryx.core.protocol.DelegationFrames.TYPES -> {
                chat.keryx.core.protocol.DelegationFrames.childSession(p)?.let { child ->
                    if (ev.type == "subagent.complete") {
                        flyingChildren.remove(child)
                        if (releaseOnLanding.remove(child)) releaseWatch(child)
                    } else {
                        flyingChildren.add(child)
                    }
                }
                store.delegation(chat.keryx.core.protocol.DelegationFrames.key(p)) { prev ->
                    chat.keryx.core.protocol.DelegationFrames.fold(prev, ev.type, p, System.currentTimeMillis())
                }
                // A helper going out or coming back changes the counts the session list shows.
                if (ev.type == "subagent.spawn_requested" || ev.type == "subagent.complete") nudgeCrewRoster()
            }
            "error" -> {
                markBusy(storedId, false)
                moaRuns.remove(storedId)
                val text = pStr("message") ?: ""
                // The turn ended, however it ended: a listener that only hears `message.complete`
                // waits forever on the turns that die (the Call's channel never closes).
                store.streamComplete(finalText = text, error = true, failure = pFailure()); settleRate(store, null, "")
                _turnEvents.tryEmit(chat.keryx.core.model.TurnEvent.End(storedId, text, error = true))
                // A turn can die because the MODEL refused the reasoning level (a local
                // template's supported set is narrower than Hermes' scale, and nothing knows
                // that until a real turn runs). Republish those so the level that killed the
                // turn can be walked back instead of killing the next one too.
                if (chat.keryx.core.model.ReasoningEffort.isLevelRejection(text)) {
                    _reasoningRejections.tryEmit(text)
                }
            }
        }
    }

    /** `sessions.changed` → one roster refresh per floor; see [RefreshCoalescer]. */
    private val listRefresh = RefreshCoalescer(
        scope, foreground, LIST_REFRESH_FLOOR_FG_MS, LIST_REFRESH_FLOOR_BG_MS,
    ) { refreshSessionsQuick(); reconcileRuntimes() }

    private var lastFullRefreshAt = 0L

    /**
     * The change-driven roster read (2.17.1). Every `sessions.changed` used to re-read fifty
     * conversations AND a hundred scheduled runs — about a quarter of a megabyte — and a turn
     * running anywhere fires one every couple of seconds, so a phone with Keryx open while the agent
     * worked pulled megabytes a minute (device, 10-03: 10–20 MB per two hours on screen).
     * Now: the top few of each, merged into what is held; the full read only every
     * [FULL_REFRESH_EVERY_MS], or when nothing is held yet. Off screen the full read waits for
     * the user to come back (3.0): an agent working all night kept it running every 90 s, about
     * 240 KB/h to 1.8 MB/h of background download (device, 10-13/14), for a drawer nobody had
     * open. The top rows still arrive, so the notification watcher sees a turn end.
     */
    private suspend fun refreshSessionsQuick() {
        val now = System.currentTimeMillis()
        if (_sessionRows.value.isEmpty() ||
            (foreground.value && now - lastFullRefreshAt >= FULL_REFRESH_EVERY_MS)
        ) {
            refreshSessions()
            return
        }
        val r = rest ?: return
        r.sessions(limit = QUICK_PAGE, excludeSources = listOf(CRON_SOURCE)).onSuccess { rows ->
            learnLineage(rows)
            _sessionRows.value = mergeRecent(_sessionRows.value, rows)
        }
        r.sessions(limit = QUICK_PAGE, sources = listOf(CRON_SOURCE)).onSuccess { rows ->
            _cronRows.value = mergeRecent(_cronRows.value, rows).take(100)
        }
    }

    /**
     * `sessions.changed` (Hermes 1.0 names what moved). A broadcast already seen (its per-profile
     * `seq` is not newer) is skipped; deleted chats leave the lists at once with no read; a pure
     * delete costs nothing more. Anything else pokes the coalesced quick read, whose list routes
     * answer 304 when nothing really moved. The legacy empty `{}` is a full refresh, as before.
     * [changedSessions] tells listeners which chats changed (empty set = unknown, assume any).
     */
    private val listSeqs = chat.keryx.core.protocol.ListChanges.SeqWatch()
    private val _changedSessions = MutableSharedFlow<Set<String>>(extraBufferCapacity = 16)

    /** Chats a `sessions.changed` named (empty = the gateway could not say; treat as all). */
    val changedSessions: kotlinx.coroutines.flow.SharedFlow<Set<String>> = _changedSessions

    private val _projectsChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 4)

    /** Fires on each new `projects.changed`: the Projects surface re-reads its tree. */
    val projectsChanged: kotlinx.coroutines.flow.SharedFlow<Unit> = _projectsChanged

    private fun onSessionsChanged(payload: kotlinx.serialization.json.JsonObject?) {
        val change = chat.keryx.core.protocol.ListChanges.sessions(payload)
        if (!listSeqs.isNew(change)) return
        if (change.deleted.isNotEmpty()) {
            _sessionRows.value = _sessionRows.value.filterNot { it.id in change.deleted }
            _cronRows.value = _cronRows.value.filterNot { it.id in change.deleted }
        }
        _changedSessions.tryEmit(if (change.fullRefresh) emptySet() else change.changed + change.deleted)
        if (change.deletesOnly) return
        listRefresh.poke()
    }

    private fun onProjectsChanged(payload: kotlinx.serialization.json.JsonObject?) {
        if (listSeqs.isNew(chat.keryx.core.protocol.ListChanges.projects(payload).let {
                // Projects number their own seq per profile: keep them apart from the sessions'.
                it.copy(seqs = it.seqs.mapKeys { (k, _) -> "projects:$k" })
            })) _projectsChanged.tryEmit(Unit)
    }

    /**
     * A socket ended. Its live ids are dropped NOW, not at the next ready: a send made while the
     * phone redials used to resolve its chat to the dead socket's id and go out with it on the
     * new socket. With the cache empty it resumes the chat instead, which waits for the new
     * socket's handshake (GatewayRpc gates it). In the pump, after the socket's last frame, so no
     * frame it carried loses the mapping it is applied by.
     */
    private fun onSocketClosed() {
        liveBeforeDrop.putAll(storedToLive)
        storedToLive.clear()
        liveToStored.clear()
    }

    /**
     * A socket just went live. Re-sync everything, because a reconnect is the one moment
     * where what we hold is guaranteed suspect.
     *
     * The morning case this exists for: the phone slept, the VPN was down at launch, so the
     * session list fetch failed and the drawer came up EMPTY. Reconnecting later fixed the
     * socket and nothing else — no list, no transcript, no live events — because the only
     * `refreshSessions()` ran at client construction. The app looked broken until it was
     * force-reopened, which rebuilt the client and did the fetch that was missing.
     *
     * Live session ids do not survive this boundary either: a gateway that restarted (or
     * reaped us as an orphan while we were away) has forgotten every sid we cached, so
     * holding them means the next send addresses a session that no longer exists.
     *
     * Runs inside the event pump (under [pumpLock]), which is what lets the catch-up holds
     * below be in place before the new socket can deliver a single frame for those sessions.
     */
    private fun onGatewayReady(replayEpoch: String?) {
        // Taken before the busy marks are wiped below: a turn that was running when the
        // socket dropped is one whose end still has to reach the notification watcher.
        val wasBusy = _busyStored.value
        // The live ids held before the drop. A session the gateway kept running answers its
        // resume with the SAME id, and that id's numbered frames are what let it catch up.
        val priorLive = HashMap(liveBeforeDrop).apply { putAll(storedToLive) }
        liveBeforeDrop.clear()
        val gen = replay.onReady(replayEpoch)
        createTakesClient = true // a new socket may be a newer gateway
        createTakesSource = true
        listSeqs.reset() // a restarted gateway counts its broadcasts from 1 again
        storedToLive.clear()
        liveToStored.clear()
        // The ids are reset: a request that waited out the reconnect may go (unless a folded
        // client.hello is still to be answered, which opens the way itself).
        rpc?.readyHandled()
        // It didn't blink (2.16): an open or mid-turn session the gateway can replay catches up
        // frame by frame instead of re-reading its transcript; see [catchUp].
        val seamless = HashMap<String, String>()
        stores.entries.toList().forEach { (storedId, st) ->
            if (st.followers == 0 && storedId !in wasBusy) return@forEach
            val live = priorLive[storedId] ?: return@forEach
            if (replay.canReplay(live)) {
                replay.hold(live)
                seamless[storedId] = live
            }
        }
        // Wings in flight stand down — except where the replay will say how they landed.
        stores.entries.toList().forEach { (storedId, st) ->
            if (storedId !in seamless) st.releaseFlyingWings()
        }
        // Busy marks don't survive the boundary: a turn that ended while we were away will
        // never send its message.complete, and one still running re-marks itself with its
        // next delta (the blanket turn-traffic rule above). Shade entries stay — a pending
        // approval may still be inside its server-side wait, and its notification carries
        // its own honest timeout.
        _runs.value = emptyMap()
        _busyStored.value = emptySet()
        lastFrameAt.clear()
        scope.launch { refreshSessions() }
        scope.launch {
            // Hermes 1.0 (`gateway.ready.resumed_handshake`): ONE `client.hello` carries the
            // capabilities and every caught-up session's replay window, instead of a
            // client.capabilities call plus one session.events.since per session. A refusal
            // (older owner, -32601) falls back to the old sequence on the same socket.
            val hello = try {
                helloOnReady(replayEpoch, seamless.values.toList())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("KeryxGw", "client.hello answer unreadable, using the per-session catch-up", e)
                null
            }
            // Re-open what the user actually has open. Sessions are only in `stores` once
            // something opened them, so this is bounded by what this run has touched.
            val visited = stores.entries.toList()
            visited.forEach { (storedId, st) ->
                // Only what someone is reading, or whose turn was in flight (2.13.10). Every
                // other store just forgets it was hydrated: reopening it re-reads one page —
                // painted from the store it already holds — instead of this reconnect pulling
                // the transcript of every chat touched since launch. A session held above is
                // caught up regardless: the reader may have left during the hello, but its
                // live frames are waiting on that catch-up and nothing else would let them go.
                val held = seamless[storedId]
                if (held == null && st.followers == 0 && storedId !in wasBusy) {
                    st.hydrated = false
                    return@forEach
                }
                // Each on its own: a held session's frames wait for ITS catch-up, never for
                // another session's re-read.
                launch {
                    try {
                        if (held != null && catchUp(storedId, st, held, gen, wasBusy = storedId in wasBusy, hello = hello)) {
                            return@launch
                        }
                    } finally {
                        // Never leave a hold behind, whatever happened above: a forgotten hold
                        // buffers the chat's live frames until the next reconnect. A no-op once
                        // the catch-up released or abandoned it, or a newer socket took over.
                        if (held != null) synchronized(pumpLock) { replay.abandon(held, gen).forEach(::applyEvent) }
                    }
                    // A catch-up that chose the re-read already dropped the stale turn, and its
                    // re-lease lets live frames in from then on: abandoning again after the page
                    // trip would wipe the turn those frames are drawing.
                    runCatching { rehydrate(storedId, st, abandonTurn = held == null) }
                        .onFailure { android.util.Log.w("KeryxGw", "resync failed for $storedId", it) }
                    // Re-lease so live events flow again without waiting for the user to type.
                    runCatching { attach(storedId) }
                }
            }
            // Held sessions whose store went away during the hello (deleted, or moved by a
            // compaction): their frames apply as they came, wherever the session lives now.
            val seen = visited.mapTo(HashSet()) { it.key }
            seamless.filterKeys { it !in seen }.values.forEach { live ->
                synchronized(pumpLock) { replay.abandon(live, gen).forEach(::applyEvent) }
            }
        }
    }

    /**
     * Catch one session up after a drop by replaying what it missed (2.16): re-lease it, ask
     * the gateway's ring for every frame after the last one applied, and run them through the
     * same pump as if they had never been missed — the turn that streamed through the drop
     * keeps its overlay, its row names and its read-mark, and folds as ONE reply.
     *
     * True when the session is whole again without a re-read, or when a newer socket has
     * already taken it over. False = re-read the transcript, as this door always did: the
     * session came back as a new runtime, the ring overflowed or forgot it, the gateway
     * restarted, or it is too old to replay at all.
     */
    /**
     * The folded reconnect (Hermes 1.0 `client.hello`), sent only when this socket's ready said
     * `resumed_handshake`. Null = the old path: the socket did not offer it, or the hello was
     * refused — in which case the capabilities are declared the old way right here, so a refused
     * hello never leaves the connection without `server_requests`.
     */
    private suspend fun helloOnReady(
        replayEpoch: String?,
        liveIds: List<String>,
    ): chat.keryx.core.protocol.ClientHandshake.Hello? {
        val r = rpc ?: return null
        if (!r.resumedHandshake) return null
        val watermarks = synchronized(pumpLock) {
            liveIds.mapNotNull { sid -> replay.watermark(sid)?.let { sid to it } }.toMap()
        }
        val res = runCatching {
            r.request(
                "client.hello",
                chat.keryx.core.protocol.ClientHandshake.helloParams(r.capabilitiesParams(), replayEpoch, watermarks),
                timeoutMs = 20_000,
            )
        }.getOrElse { e ->
            android.util.Log.w("KeryxGw", "client.hello refused, using the per-session catch-up: ${e.message}")
            r.advertiseCapabilities()
            return null
        }
        r.noteCapabilities(res["capabilities_result"] as? kotlinx.serialization.json.JsonObject)
        val hello = chat.keryx.core.protocol.ClientHandshake.hello(res)
        // Questions for sessions this phone is not replaying: no replayed frame can clear them,
        // so they go to their handlers now (the replayed sessions get theirs after their frames).
        hello.openRequests
            .filter { req -> (req["params"] as? kotlinx.serialization.json.JsonObject)?.get("session_id")
                ?.primitiveOrNull?.contentOrNull !in hello.windows.keys }
            .let { ReplayLedger.openRequests(kotlinx.serialization.json.JsonArray(it)) }
            .forEach(::onServerRequest)
        android.util.Log.w("KeryxGw", "client.hello: ${hello.windows.size} replay windows, ${hello.openRequests.size} open requests")
        return hello
    }

    private suspend fun catchUp(
        storedId: String,
        st: SessionStore,
        priorLive: String,
        gen: Long,
        wasBusy: Boolean,
        /** The `client.hello` answer when this reconnect was folded; null = ask per session. */
        hello: chat.keryx.core.protocol.ClientHandshake.Hello? = null,
    ): Boolean {
        // A session resumed as a NEW runtime is not held: its frames may start a turn before the
        // plan is read, and that turn is not the stale one dropped below.
        val turnBefore = synchronized(pumpLock) { st.turnNumber }
        val planned = try {
            val rpc = rpc ?: error("gateway not connected")
            val live = attach(storedId)
            if (live != priorLive) {
                ReplayLedger.Plan.Reload("resumed as a new runtime")
            } else if (hello != null) {
                // The window the hello already carried, read by the same planner.
                val (epoch, since) = synchronized(pumpLock) { replay.epoch to replay.watermark(live) }
                val w = hello.windows[live]
                when {
                    w == null -> ReplayLedger.Plan.Reload("client.hello carried no window")
                    w.error != null -> ReplayLedger.Plan.Reload("client.hello: ${w.error}")
                    else -> ReplayLedger.plan(epoch, since, Result.success(w.window))
                }
            } else {
                val (epoch, since) = synchronized(pumpLock) { replay.epoch to replay.watermark(live) }
                val res = runCatching {
                    rpc.request("session.events.since", buildJsonObject {
                        put("session_id", JsonPrimitive(live))
                        put("last_seen", JsonPrimitive(since ?: 0L))
                    }, timeoutMs = 15_000)
                }
                ReplayLedger.plan(epoch, since, res)
            }
        } catch (e: Exception) {
            ReplayLedger.Plan.Reload("resume failed: ${e.message}")
        }
        val outcome = synchronized(pumpLock) {
            if (!replay.isCurrent(gen)) return true // a newer socket owns this session now
            // The hold overflowed while the catch-up was out ([ReplayLedger.MAX_HELD]): its frames
            // already applied as they came, so the gap can no longer be merged in order.
            val plan = if (planned is ReplayLedger.Plan.Replay && !replay.isHeld(priorLive)) {
                ReplayLedger.Plan.Reload("too many frames arrived during the catch-up")
            } else planned
            when (plan) {
                is ReplayLedger.Plan.Replay -> {
                    val frames = replay.release(priorLive, gen, plan.events)
                    _turnEvents.batched { frames.forEach(::applyEvent) }
                    // After the frames, not before: replayed turn traffic clears an approval
                    // card, and these are the questions still open NOW.
                    plan.openRequests.forEach(::onServerRequest)
                    st.republish()
                    // Still mid-turn with nothing missed: the drop wiped the mark, nothing else will
                    // restore it until the next frame.
                    if (wasBusy && st.isStreaming) markBusy(storedId, true)
                    android.util.Log.w("KeryxGw", "caught up ${storedId.take(8)} by replay: ${frames.size} frames")
                }
                is ReplayLedger.Plan.Reload -> {
                    // The turn drawn from before the drop gets no complete for the frames that
                    // were missed: drop it NOW, before the frames held since the re-lease apply
                    // (they start the overlay afresh) — not after the page trip, by which time
                    // live frames have been drawing into it (the re-read is told not to).
                    if (st.turnNumber == turnBefore) st.abandonTurnQuietly()
                    replay.abandon(priorLive, gen).forEach(::applyEvent)
                    st.releaseFlyingWings()
                    android.util.Log.w("KeryxGw", "re-reading ${storedId.take(8)} after reconnect: ${plan.why}")
                }
            }
            plan
        }
        return outcome is ReplayLedger.Plan.Replay
    }

    /**
     * Re-fetch a session's transcript after a reconnect, keeping roughly as much history as
     * the user had already paged in — dropping them back to one page would silently undo a
     * deliberate scroll into the past.
     */
    /**
     * A foreign turn grew the session by [grownBy] rows: read just that tail plus a little
     * overlap and append it (2.17.1). Re-reading the whole page — 120 rows and every tool
     * output in them — on each growth made watching a session the agent drove from elsewhere pull the
     * same transcript every few seconds. Falls back to the full re-read when nothing is held
     * yet, the jump is large, or the tail doesn't reach back to what is held (a gap).
     */
    private suspend fun rehydrateTail(storedId: String, st: SessionStore, grownBy: Long) {
        val rest = rest ?: return
        val heldNewest = st.newestRowId()
        if (!st.hydrated || heldNewest == null || grownBy !in 1..TAIL_REREAD_MAX) {
            rehydrate(storedId, st); return
        }
        val want = (grownBy + TAIL_OVERLAP).toInt()
        val rows = rest.parseMessages(rest.messagesRaw(storedId, limit = want, profile = profileFor(storedId)).getOrThrow())
        val overlaps = rows.any { it.id <= heldNewest }
        if (!overlaps && rows.size >= want) { rehydrate(storedId, st); return }
        synchronized(pumpLock) {
            // The tail reaches past this phone's own last turn: it is persisted now.
            if (!st.isStreaming) st.dropPersistedTwinsQuietly()
            st.appendHistory(rows.filter { it.id > heldNewest })
        }
    }

    /** [abandonTurn]: the link dropped, so a turn still drawn as streaming gets no complete. */
    private suspend fun rehydrate(storedId: String, st: SessionStore, abandonTurn: Boolean = false) {
        val rest = rest ?: return
        val want = st.history.value.loaded.coerceIn(HISTORY_PAGE, 500)
        // A turn that STARTS while the page is out is live, not the stale one being abandoned.
        val turnBefore = synchronized(pumpLock) { st.turnNumber }
        val body = rest.messagesRaw(storedId, limit = want, profile = profileFor(storedId)).getOrThrow()
        val page = rest.parsePage(body)
        val rows = page.rows
        // The persisted page supersedes the folded live rows; swapped in the same publish so
        // the timeline never paints the gap between dropping one and drawing the other. Under
        // the pump's lock: a frame landing mid-swap must not see half of it.
        synchronized(pumpLock) {
            if (abandonTurn && st.turnNumber == turnBefore) st.abandonTurnQuietly()
            if (!st.isStreaming) st.dropPersistedTwinsQuietly()
            st.setHistory(rows, more = pageHasMore(page, want))
            st.notePage(page)
        }
        st.hydrated = true
        // The re-read is the freshest page there is; it is what the next cold open should paint.
        if (want == HISTORY_PAGE) writeCachedPage(storedId, body)
    }

    /**
     * Forget a live session the backend reclaimed. The stored session itself is untouched —
     * its transcript is on disk and reopening it is just another `session.resume` — so this
     * only invalidates the ephemeral sid, plus the live state that was describing a turn
     * which is now definitively over.
     */
    private fun onSessionReclaimed(p: kotlinx.serialization.json.JsonObject?) {
        val live = p?.get("session_id")?.primitiveOrNull?.contentOrNull.orEmpty()
        // Trust our own mapping over the payload's stored id: ours is what the UI keys on.
        val stored = liveToStored[live]
            ?: p?.get("stored_session_id")?.primitiveOrNull?.contentOrNull.orEmpty()
        if (live.isBlank() && stored.isBlank()) return
        // Read before the busy mark is cleared below: a turn in flight here is worth a lease.
        val wasBusy = stored.isNotBlank() && stored in _busyStored.value
        if (live.isNotBlank()) liveToStored.remove(live)
        if (stored.isNotBlank()) {
            // Only drop the forward mapping if it still points at the reclaimed sid — a
            // reclaim notice arriving after we already re-resumed must not undo that.
            if (live.isBlank() || storedToLive[stored] == live) storedToLive.remove(stored)
            stores[stored]?.let { st ->
                st.agentTyping.value = false
                st.releaseFlyingWings()
            }
            statusFlows[stored]?.value = null
            asks.setApproval(stored, null)
            asks.setBlocking(stored, null)
            markBusy(stored, false)
        }
        android.util.Log.i(
            "KeryxGw",
            "session reclaimed by gateway (${p?.get("reason")?.primitiveOrNull?.contentOrNull}): $stored",
        )
        // A session we have OPEN must not sit deaf until the user happens to type: take a
        // fresh lease now so live events resume on their own. Sessions we merely know about
        // stay unresumed — re-leasing every reclaimed session would fight the very reaper
        // that just freed it.
        // `stores` holds every session touched since launch, so test what is open on screen.
        if (stored.isNotBlank() && ((stores[stored]?.followers ?: 0) > 0 || wasBusy)) {
            scope.launch { runCatching { attach(stored) } }
        }
    }

    // Raw REST rows kept alongside the domain list: the drawer's meta line (msgs · source)
    // and the live shimmer read facts the slim Session model deliberately doesn't carry.
    private val _sessionRows = MutableStateFlow<List<GatewayRest.SessionRow>>(emptyList())

    // Back on screen with a full read overdue (it is skipped off screen): catch the drawer up.
    // And back on screen at all (3.1.0-beta.4): a quick read of the top rows, so the drawer's
    // working marks and order catch up with whatever ran elsewhere while the phone was away —
    // one coalesced read per return, never a poll. (The full read rides the same poke when due.)
    private val fullReadOnReturn = scope.launch {
        foreground.collect { fg ->
            if (fg && _sessionRows.value.isNotEmpty()) listRefresh.poke()
        }
    }

    // ---- presence (Hermes 1.0 `client.activity`) ------------------------------------------
    /**
     * Tell the gateway which chats are on this phone's screen, so a plugin (or Hermes itself)
     * can skip a push for a chat the user is already reading. Sent only on a connection whose
     * capabilities answer said `client_activity: true`; each report replaces the last. Called on
     * foreground/background and whenever an open chat gains or loses its last reader.
     */
    private fun reportActivity() {
        val r = rpc ?: return
        if (!r.capabilities.value.clientActivity) return
        val away = !foreground.value
        val open = stores.entries.filter { it.value.followers > 0 }.map { storedToLive[it.key] ?: it.key }
        scope.launch {
            runCatching {
                r.request("client.activity", chat.keryx.core.protocol.ClientHandshake.activityParams(open, 0.0, away), timeoutMs = 10_000)
            }.onFailure { android.util.Log.w("KeryxGw", "client.activity refused: ${it.message}") }
        }
    }

    /** Cron sessions, kept apart from the conversation list (see [CRON_SOURCE]). */
    private val _cronRows = MutableStateFlow<List<GatewayRest.SessionRow>>(emptyList())

    /**
     * The runs you have answered ([SettingsRepository.joinedCronSessions], read once per
     * process — a fleet switch relaunches the app). A report you typed into stops being
     * machinery: [serverRooms] publishes it as a conversation, so the session list carries
     * it like any other, and keeps carrying it across cold starts.
     */
    private val _joinedCron = MutableStateFlow(settings.joinedCronSessions)

    suspend fun refreshSessionList() {
        refreshSessions()
    }

    /** More pages behind the roster (2.10): the last page the list holds came back full. */
    private val _hasMoreSessions = MutableStateFlow(false)
    fun hasMoreSessions(): Flow<Boolean> = _hasMoreSessions
    private val _loadingMore = MutableStateFlow(false)
    fun loadingMoreSessions(): Flow<Boolean> = _loadingMore

    /**
     * The next page of the roster, appended (2.10). The drawer's "show older" row: the first
     * page is fifty, and a phone that talks to one gateway for weeks has hundreds — a list
     * that stopped at fifty made every older session unreachable except by search.
     */
    suspend fun loadMoreSessions(): Result<Int> {
        val r = rest ?: return Result.failure(IllegalStateException("gateway not connected"))
        if (_loadingMore.value) return Result.success(0)
        _loadingMore.value = true
        try {
            val have = _sessionRows.value
            return r.sessions(limit = SESSION_PAGE, offset = have.size, excludeSources = listOf(CRON_SOURCE))
                .map { rows ->
                    val known = have.mapTo(HashSet()) { it.id }
                    val fresh = rows.filter { !it.archived && it.id !in known }
                    learnLineage(fresh)
                    _sessionRows.value = dropSuperseded(have + fresh)
                    _hasMoreSessions.value = rows.size >= SESSION_PAGE
                    fresh.size
                }
        } finally {
            _loadingMore.value = false
        }
    }

    /**
     * A session's runtime can change under us without a `session.reclaimed`: an interrupted
     * turn that Hermes auto-continues comes back as a NEW live sid on the same stored id
     * (device-caught 2026-09-06 — the phone kept listening on the old sid and its transcript
     * froze at the last event it had received). `sessions.changed` is the gateway's only
     * word on it, so on every one we compare what `session.active_list` says a stored session
     * is running under with what we hold; a mismatch drops the stale lease, re-attaches, and
     * re-hydrates so the rows that streamed while we were deaf land in the timeline.
     */
    private suspend fun reconcileRuntimes() {
        val rpc = rpc ?: return
        if (storedToLive.isEmpty()) return
        val res = runCatching {
            rpc.request("session.active_list", buildJsonObject { }, timeoutMs = 15_000)
        }.getOrNull() ?: return
        val rows = res["sessions"] as? kotlinx.serialization.json.JsonArray ?: return
        val current = HashMap<String, String>()
        for (el in rows) {
            val o = el as? kotlinx.serialization.json.JsonObject ?: continue
            val stored = o.strOrNull("session_key") ?: continue
            val live = o.strOrNull("id") ?: continue
            current[stored] = live
        }
        for ((stored, held) in storedToLive.entries.toList()) {
            val now = current[stored] ?: continue // gone entirely: the reclaim path owns that
            if (now == held) continue
            android.util.Log.w("KeryxGw", "runtime rotated for $stored: $held -> $now — re-attaching")
            storedToLive.remove(stored)
            liveToStored.remove(held)
            val st = stores[stored]
            runCatching { attach(stored) }
                .onFailure { android.util.Log.w("KeryxGw", "re-attach after rotation failed for $stored", it) }
            if (st != null) runCatching { rehydrate(stored, st) }
                .onFailure { android.util.Log.w("KeryxGw", "re-hydrate after rotation failed for $stored", it) }
        }
    }

    private suspend fun refreshSessions() {
        val r = rest ?: return
        lastFullRefreshAt = System.currentTimeMillis()
        // Two fetches, not one filtered locally: scheduled runs can outnumber conversations
        // several to one, so a single page would be mostly machinery either way.
        r.sessions(limit = SESSION_PAGE, excludeSources = listOf(CRON_SOURCE)).onSuccess { rows ->
            val live = rows.filter { !it.archived }
            // A refresh re-reads the first page; pages the drawer already walked past stay
            // (2.10) — a `sessions.changed` must not fold the list back to fifty under you.
            val liveIds = live.mapTo(HashSet()) { it.id }
            val oldest = live.minOfOrNull { it.lastActive } ?: 0L
            val tail = _sessionRows.value.filter { it.id !in liveIds && it.lastActive < oldest }
            learnLineage(live)
            _sessionRows.value = dropSuperseded(live + tail)
            if (tail.isEmpty()) _hasMoreSessions.value = rows.size >= SESSION_PAGE
            // A chat the list now carries needs its placeholder no longer (3.0, [unlistedPending]).
            val listed = live.flatMapTo(HashSet()) { it.lineage + it.id }
            val pending = _pendingNew.value
            val unlisted = unlistedPending(pending, listed, ::forwarded)
            if (unlisted.size != pending.size) _pendingNew.value = unlisted
        }
        // Sessions started from an app on ANOTHER profile (2.17.3): the launch list cannot
        // carry them, so they come from the cross-profile page — `tui` only, which is what
        // Keryx and the desktop mint; a bot's Discord threads, cron and kanban stay out. Bot
        // Chats are hidden rows and never appear here. An older gateway without the route
        // just keeps the list it had.
        r.profileSessions(limit = SESSION_PAGE, sources = listOf(APP_SOURCE)).onSuccess { rows ->
            val foreign = foreignRows(rows, _sessionRows.value)
            foreign.forEach { rememberProfile(it.id, it.profile) }
            _profileRows.value = foreign
        }
        r.sessions(limit = 100, sources = listOf(CRON_SOURCE)).onSuccess { rows ->
            _cronRows.value = rows.filter { !it.archived }
            // Late recognition: a run adopted before this page landed (a cold start that
            // opens straight into a report, a run adopted the minute it was written) was
            // stamped as a conversation. Now that the gateway has named it, the row is
            // corrected in place — the source is the drawer's whole basis for leaving
            // machinery out of the session list, and it must not depend on call order.
            val cronIds = rows.mapTo(HashSet()) { it.id }
            cronIds -= _joinedCron.value // a run you answered is a conversation, not machinery
            val pending = _pendingNew.value
            if (pending.any { it.id in cronIds && it.source != CRON_SOURCE }) {
                _pendingNew.value = pending.map {
                    if (it.id in cronIds && it.source != CRON_SOURCE) it.copy(source = CRON_SOURCE) else it
                }
            }
        }
    }

    fun observeCronSessions(): Flow<List<RoomProfile>> =
        _cronRows.map { rows -> rows.map(::toProfile) }
            .onStart { scope.launch { refreshSessions() } }

    private fun toProfile(r: GatewayRest.SessionRow) = RoomProfile(
        id = r.id,
        name = rowName(r),
        type = RoomType.DIRECT_MESSAGE,
        timestamp = r.lastActive,
        messageCount = r.messageCount,
        source = r.source,
        isActive = r.isActive,
        preview = r.preview,
        pinned = r.pinned,
        unread = r.unread && !HeldReads.covers(heldReads, r.id, r.lastActive),
        forkOf = r.forkOf?.let(::forwarded)?.takeIf { it != r.id },
    )

    /**
     * The list names every id a compacted conversation has worn; each old one forwards to the
     * tip (2.19). A pin, a notification or a widget that still holds the root then opens the
     * live conversation instead of resuming a sealed one, without waiting for this process to
     * watch the rotation happen. A rotation seen live has already written the same entry.
     */
    private fun learnLineage(rows: List<GatewayRest.SessionRow>) {
        for (r in rows) for (old in r.lineage) if (old != r.id) rotationForward.putIfAbsent(old, r.id)
    }

    /**
     * The drawer's second line, at zero gateway cost. A row you have opened this process life
     * already holds its transcript, so its newest line is the honest "last thing said"; a row
     * you have not opened answers with the gateway's own recognition preview (the session's
     * first user line, from the list call that already happened). What this never does is
     * hydrate: the old path fetched a transcript page AND `session.resume`d every row the
     * drawer laid out — a drawer of fifty sessions was fifty live agents on the gateway.
     */
    fun peekPreview(sessionId: String): Message? =
        stores[sessionId]?.takeIf { it.hydrated }?.messages?.value?.lastOrNull()

    /** Resolve stored id → live sid, resuming the session on the gateway if needed. */
    private suspend fun attach(requestedId: String): String {
        // A parent compaction rotated out is not a session any more; its continuation is.
        val storedId = forwarded(requestedId)
        storedToLive[storedId]?.let { return it }
        return attachMutex.withLock {
            storedToLive[storedId]?.let { return it }
            val rpc = rpc ?: error("gateway not connected")
            val res = rpc.request("session.resume", buildJsonObject {
                put("session_id", JsonPrimitive(storedId))
                put("cols", JsonPrimitive(100))
                put("omit_messages", JsonPrimitive(true))
                profileFor(storedId)?.let { put("profile", JsonPrimitive(it)) }
            })
            val live = res["session_id"]?.primitiveOrNull?.contentOrNull ?: error("resume returned no sid")
            storedToLive[storedId] = live
            liveToStored[live] = storedId
            noteGeneration(storedId, res)
            noteQueueHeld(storedId, res)
            showReasoningOn(live)
            // Resuming a session compaction rotated out resumes its TIP: the gateway follows
            // the lineage (tui_gateway `_resume_follow_tip`) and says where it landed in
            // `session_key` / `resumed`. Mapped under the id we asked for, this phone read
            // the dead parent's transcript while the turn streamed into the tip — the message
            // you sent vanished on the next re-read and came back only when the turn ended
            // (device, 2026-09-25). Rotate now, the same handoff a mid-turn compaction gets.
            chat.keryx.core.model.CompactionLineage.rotatedTip(
                asked = storedId,
                sessionKey = res["session_key"]?.primitiveOrNull?.contentOrNull,
                resumed = res["resumed"]?.primitiveOrNull?.contentOrNull,
            )?.let { tip -> maybeRotateStored(live, tip) }
            // Questions the backend is still waiting on for this session (asked while we were
            // away, or before this process existed). The ack lists them as sent, plus the batch
            // answers it already holds, so the card comes back exactly where it was.
            (res["open_requests"] as? kotlinx.serialization.json.JsonArray)
                ?.mapNotNull { it as? kotlinx.serialization.json.JsonObject }
                ?.forEach { o ->
                    val id = o["id"]?.primitiveOrNull?.contentOrNull ?: return@forEach
                    val method = o["method"]?.primitiveOrNull?.contentOrNull ?: return@forEach
                    val params = o["params"] as? kotlinx.serialization.json.JsonObject ?: return@forEach
                    onServerRequest(GatewayRpc.ServerRequest(id, method, params))
                }
            // Hermes 1.0 lists the prompts still waiting on a person (clarify / approval) the same
            // way: the card comes back on a reopened chat, answerable with its prompt id.
            (res["prompts"] as? kotlinx.serialization.json.JsonArray)
                ?.mapNotNull { it as? kotlinx.serialization.json.JsonObject }
                ?.forEach { o -> asks.onLegacyEvent("${o["kind"]?.primitiveOrNull?.contentOrNull}.request", liveToStored[live] ?: storedId, o) }
            // The ack's `info` IS a session.info for a session the gateway holds live — its
            // `usage` is the ring's reading. Only session.info EVENTS fed the meta before, and
            // those arrive at turn end: a room opened in a fresh process sat dark until the
            // next turn completed (device: "the context ring sometimes disappears", 2026-09-15).
            // The lazy shape (`lazy: true`, no agent) names the gateway's default model, not
            // this session's — it carries no usage either, so it is skipped whole.
            val info = res["info"] as? kotlinx.serialization.json.JsonObject
            if (info?.get("lazy")?.primitiveOrNull?.booleanOrNull != true) applyMeta(liveToStored[live] ?: storedId, info)
            // Seed the model NOW: session.info only arrives after a turn completes, so an
            // untouched session had a blank model — which is why the composer's model pill
            // never appeared on a freshly opened chat.
            val current = liveToStored[live] ?: storedId
            // Side by side (makeover): the breakdown is the slow one — it rebuilds the prompt and
            // counts the transcript — so the ring must not also wait out the model lookup first.
            scope.launch { seedModelFromActiveList(live, current) }
            scope.launch { seedGaugeFromBreakdown(live, current) }
            // Its helpers, from the gateway's own roster (3.2): what brings flying wings back
            // after a reconnect or a restart, and shows a background failure we never heard.
            scope.launch { rehydrateCrew(live, current) }
            live
        }
    }

    /**
     * Light a ring the resume left dark. A cold-resumed agent (gateway restarted since) has no
     * prompt-token measurement until its first API call, so its session.info carries no
     * `context_used` at all — but the gateway's anchored figure (`session.context_breakdown`,
     * the payload the ring's tap sheet already reads) knows the window from the stored usage
     * anchor. One call, once per attach, only when nothing else lit the gauge first.
     */
    private suspend fun seedGaugeFromBreakdown(liveSid: String, storedId: String) {
        val known = meta(storedId).value
        if (known.contextGauge != null && known.compactAt > 0L) return
        val rpc = rpc ?: return
        val res = runCatching {
            rpc.request("session.context_breakdown", buildJsonObject {
                put("session_id", JsonPrimitive(liveSid))
            }, timeoutMs = 15_000)
        }.getOrNull() ?: return
        val flow = meta(storedId)
        flow.value = flow.value.seedGauge(
            used = res["context_used"]?.primitiveOrNull?.longOrNull ?: 0L,
            max = res["context_max"]?.primitiveOrNull?.longOrNull ?: 0L,
            percent = res["context_percent"]?.primitiveOrNull?.intOrNull ?: 0,
            model = res.strOrNull("model").orEmpty(),
            compactAt = res["compact_at"]?.primitiveOrNull?.longOrNull ?: 0L,
        )
        fillCompactAt(storedId)
    }

    /** Fill in a session's model from `session.active_list` (its rows carry `model`). */
    private suspend fun seedModelFromActiveList(liveSid: String, storedId: String) {
        if (meta(storedId).value.model.isNotBlank()) return
        val rpc = rpc ?: return
        val res = runCatching {
            rpc.request("session.active_list", buildJsonObject { }, timeoutMs = 15_000)
        }.getOrNull() ?: return
        val rows = res["sessions"] as? kotlinx.serialization.json.JsonArray ?: return
        for (el in rows) {
            val o = el as? kotlinx.serialization.json.JsonObject ?: continue
            if (o.strOrNull("id") != liveSid) continue
            o.strOrNull("model")?.takeIf { it.isNotBlank() }?.let { model ->
                val flow = meta(storedId)
                if (flow.value.model.isBlank()) flow.value = flow.value.copy(model = model)
            }
            return
        }
    }

    private fun store(storedId: String): SessionStore =
        stores.getOrPut(storedId) {
            SessionStore(
                storedId,
                later = { ms, block -> scope.launch { delay(ms); synchronized(pumpLock) { block() } } },
                expandMediaTags = ::expandMediaTags,
            )
        }

    private suspend fun hydrate(storedId: String) {
        val st = store(storedId)
        if (st.hydrated) return
        // Whatever the wire says, or doesn't, the open is over: offline opens on what there is.
        try { hydrateFromWire(storedId, st) } finally { st.known.value = true }
    }

    private suspend fun hydrateFromWire(storedId: String, st: SessionStore) {
        val rest = rest ?: return
        // The open's clock (2.10): `adb logcat -s KeryxPerf` reads it on a release build —
        // Log.w survives R8 where Log.i does not. "Chat load time" is these two lines.
        val t0 = android.os.SystemClock.uptimeMillis()
        // Paint first (2.10): the page this phone saw last time, off disk, before the wire
        // answers — a session opens on its words, not on a blank. The Desktop's transcript-tail
        // cache ("bot wakes paint at ~0 ms"). The wire's page replaces it the moment it lands,
        // so a message undone or archived elsewhere shows for one round trip, then goes.
        if (!st.painted) readCachedPage(storedId)?.let { rows ->
            synchronized(pumpLock) {
                st.setHistory(rows, more = true)
                st.forgetPaging()
            }
            st.painted = true
            android.util.Log.w("KeryxPerf", "open ${storedId.take(8)}: painted ${rows.size} rows from cache in ${android.os.SystemClock.uptimeMillis() - t0} ms")
        }
        rest.messagesRaw(storedId, limit = HISTORY_PAGE, profile = profileFor(storedId)).onSuccess { body ->
            // A body that isn't the messages JSON (a proxy's login page) keeps what's painted.
            val page = runCatching { rest.parsePage(body) }.getOrElse {
                android.util.Log.w("KeryxPerf", "open ${storedId.take(8)}: unreadable page: ${it.message}")
                return@onSuccess
            }
            val rows = page.rows
            // A full page means there is almost certainly more behind it. Being wrong here is
            // cheap and self-correcting: the next page comes back empty and the affordance
            // retires itself. Hermes 1.0 says so itself (`has_more`); a "no" with a cursor still
            // in hand is not trusted over the full-page rule.
            synchronized(pumpLock) {
                st.setHistory(rows, more = pageHasMore(page, HISTORY_PAGE))
                st.notePage(page)
            }
            st.hydrated = true
            android.util.Log.w("KeryxPerf", "open ${storedId.take(8)}: wire page ${rows.size} rows in ${android.os.SystemClock.uptimeMillis() - t0} ms" +
                (if (st.painted) " (cache painted first)" else " (no cache — first open on this phone)"))
            writeCachedPage(storedId, body)
        }.onFailure {
            android.util.Log.w("KeryxPerf", "open ${storedId.take(8)}: wire page failed after ${android.os.SystemClock.uptimeMillis() - t0} ms: ${it.message}")
        }
    }

    private fun cacheFile(storedId: String): java.io.File? =
        cacheDir?.resolve(storedId.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("") + ".json")

    private suspend fun readCachedPage(storedId: String): List<MessageRow>? {
        val f = cacheFile(storedId) ?: return null
        val rest = rest ?: return null
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { if (f.isFile) rest.parseMessages(f.readText()).takeIf { it.isNotEmpty() } else null }.getOrNull()
        }
    }

    private suspend fun writeCachedPage(storedId: String, body: String) {
        val f = cacheFile(storedId) ?: return
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                f.parentFile?.mkdirs()
                val tmp = java.io.File(f.path + ".tmp")
                tmp.writeText(body)
                if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            }.onFailure { android.util.Log.w("KeryxGw", "transcript cache write failed for $storedId: ${it.message}") }
        }
    }

    fun historyState(sessionId: String): Flow<chat.keryx.core.model.HistoryState> =
        store(sessionId).history

    /**
     * Walk one page further into the past. Offset counts BACKWARDS from the newest message
     * (`order=latest`), so the offset for the next page is simply "how many rows we hold".
     */
    suspend fun loadEarlier(sessionId: String): Result<Unit> = runCatching {
        val st = store(sessionId)
        if (st.history.value.loading || !st.history.value.hasMore) return@runCatching
        val rest = rest ?: error("gateway not connected")
        synchronized(pumpLock) { st.historyLoading(true) }
        // Hermes 1.0: by `before_cursor` (durable row ids, stable across a compaction or a
        // set-aside tail); an older gateway, or a cache-painted page, by offset as before.
        val cursor = st.olderCursor?.takeIf { st.cursorPaging }
        val page = try {
            if (cursor != null) {
                rest.parsePage(rest.messagesRaw(sessionId, limit = HISTORY_PAGE, beforeCursor = cursor, profile = profileFor(sessionId)).getOrThrow())
            } else {
                rest.parsePage(rest.messagesRaw(sessionId, limit = HISTORY_PAGE, offset = st.historyOffset(), profile = profileFor(sessionId)).getOrThrow())
            }
        } catch (e: Exception) {
            synchronized(pumpLock) { st.historyLoading(false) }
            throw e
        }
        synchronized(pumpLock) {
            st.prependHistory(page.rows, more = pageHasMore(page, HISTORY_PAGE))
            // An offset page's cursor is just as good: from here on the walk goes by cursor.
            st.notePage(page)
        }
    }

    /**
     * Scroll-back (3.2.0-beta.27): page into the past until the chat DRAWS at least one more
     * message, or the start is reached. One page is not enough to judge by: in a chat that is one
     * long agent run, an older page of tool rows folds into the run already on screen and adds no
     * message, and the timeline read that as "the start" and stopped, short of the first prompt.
     * Returns whether more history may remain — the server's word, not a timer's.
     */
    suspend fun loadEarlierUntilDrawn(sessionId: String): Boolean {
        val st = store(sessionId)
        val before = st.drawnCount()
        var pages = 0
        while (st.history.value.hasMore && st.drawnCount() <= before && pages < SCROLL_BACK_MAX_PAGES) {
            // A page another caller already asked for: wait for it rather than skip it.
            if (st.history.value.loading) {
                withTimeoutOrNull(15_000L) { st.history.first { !it.loading } } ?: return true
                continue
            }
            pages++
            if (loadEarlier(sessionId).isFailure) return true
        }
        return st.history.value.hasMore || st.drawnCount() > before
    }

    /** More history behind [page]? The server's `has_more` when it pages by cursor and still
     *  hands one back; otherwise the full-page rule (beta.19 keeps walking until a short page). */
    private fun pageHasMore(page: chat.keryx.core.protocol.MessagePage, asked: Int): Boolean = when {
        page.cursorPaging && page.nextCursor == null -> page.hasMore == true && page.rows.size >= asked
        page.cursorPaging && page.hasMore != null -> page.hasMore == true
        else -> page.rows.size >= asked
    }

    // ---- ChatRepository -------------------------------------------------------------

    override fun isLoggedIn(): Flow<Boolean> = _loggedIn

    override fun currentUserId(): Flow<String?> = _loggedIn.map { ok ->
        if (!ok) null else "you@" + (runCatching { URI(settings.directGatewayUrl).host }.getOrNull() ?: "gateway")
    }

    // Sessions ARE the top-level items: the gateway has no rooms, so each gateway session
    // surfaces as one drawer row. The UI's Session(room.id, ...) convention then hands real
    // session ids to attach/hydrate — the old single pseudo-room fed its own id into
    // session.resume, which the gateway rightly 4007'd.
    // A session with zero messages is NOT in /api/sessions (verified live: the gateway
    // only lists sessions that have history). A brand-new chat therefore has no row to
    // select or highlight until its first turn — so we carry it locally until the
    // server list catches up. Without this, "New chat" silently went nowhere.
    private val _pendingNew = MutableStateFlow<List<RoomProfile>>(emptyList())

    /**
     * The phone's own activity stamps, by stored id: the moment you send into a session or
     * the agent's turn traffic arrives in one. The server's `last_active` catches up on the
     * next list pull (`sessions.changed` is floored to one broadcast per 2 s, then a REST
     * round trip), and a pull can be missed outright while the phone is backgrounded — so the
     * roster orders by the newest stamp EITHER side knows (see [RosterOrder]) rather than
     * waiting on the wire to say what the phone just did.
     */
    private val _localStamps = MutableStateFlow<Map<String, Long>>(emptyMap())

    private fun touchSession(storedId: String) {
        val next = RosterOrder.stamp(_localStamps.value, storedId, System.currentTimeMillis())
        if (next !== _localStamps.value) _localStamps.value = next
    }

    override fun getRooms(): Flow<List<RoomProfile>> =
        combine(serverRooms(), _pendingNew, _botRows, _localStamps) { server, pending, bots, stamps ->
            // A Bot Chat row wins over a server row with the same id (the default profile's
            // forever-chat can be a visible row when it predates the hidden-at-birth rule):
            // one id, one row, and it wears the bot's name rather than "Bot Chat".
            val botIds = bots.mapTo(HashSet()) { it.id }
            val known = server.map { it.id }.toSet() + botIds
            // Bots keep the roster's head (the Bots door orders them itself); everything else
            // is one list, newest activity first — a chat minted here and not yet listed, a
            // row just spoken into, and the gateway's page, in the one order that matters.
            val conversations = unlistedPending(pending, known, ::forwarded) + server.filterNot { it.id in botIds }
            bots + RosterOrder.byActivity(RosterOrder.withLocalStamps(conversations, stamps))
        }

    override fun publishBotRows(rows: List<RoomProfile>) {
        _botRows.value = rows
    }

    override fun busySessionIds(): Flow<Set<String>> = _busyStored

    private fun serverRooms(): Flow<List<RoomProfile>> =
        combine(_loggedIn, _sessionRows, _cronRows, _joinedCron, _profileRows) { ok, rows, cron, joined, foreign ->
            if (!ok) emptyList()
            else {
                // The roster page is cron-free by construction (`exclude_sources`), so a run
                // you have answered has to be published from the cron page instead — with
                // the source cleared, because that source is precisely what the session list
                // filters on. Same row, same id, now a conversation.
                val listed = rows.mapTo(HashSet()) { it.id }
                val promoted = cron
                    .filter { it.id in joined && it.id !in listed }
                    .map { toProfile(it).copy(source = "") }
                // Another profile's session wears that agent's sigil, as its Bot Chat does.
                val others = foreign
                    .filter { it.id !in listed }
                    .map { toProfile(it).copy(heraldIds = listOf(it.profile)) }
                rows.map(::toProfile) + promoted + others
            }
        }.onStart { scope.launch { refreshSessions() } }

    override fun getMessages(sessionId: String, limit: Int): Flow<List<Message>> {
        // Legacy guard: installs from the pseudo-room era may still have "gateway" persisted as
        // the last-open id. It is not a session; hand back a finite empty flow, never resume it.
        if (sessionId == GATEWAY_ROOM_ID) return flowOf(emptyList())
        val st = store(sessionId)
        return st.transcript()
            .onStart {
                startFollowing(sessionId, st)
                scope.launch {
                    hydrate(sessionId)
                    // Attach eagerly so live events for a turn started elsewhere still render.
                    runCatching { attach(sessionId) }
                    // Keryx's timeline pages by growing `limit`; each growth past what's loaded
                    // pulls ONE more page — the ViewModel's own grew/timeout logic does the rest.
                    // `limit` counts messages, so it is compared with the messages drawn, not the
                    // rows held: a tool-heavy chat folds 120 rows into ~40 messages, and comparing
                    // with rows never fetched the older page, so the chat stopped mid-history.
                    val h = st.history.value
                    if (limit > st.drawnCount() && h.hasMore && !h.loading) {
                        loadEarlier(sessionId)
                    }
                }
            }
            .onCompletion { stopFollowing(st) }
    }

    /**
     * Follow a turn another door started (2.11.1). `attach` only streams what the runtime THIS
     * phone attached produces; a turn that came in through the browser extension, the terminal
     * or cron runs in the gateway process and lands rows in the session store with nothing
     * pushing them here. So while a room is open, its session row is polled — one small GET —
     * and when the row count grows past what the transcript reflects, with no local turn to
     * explain it, the newest page is re-read. The timeline then lights the working banner on
     * its own, exactly as it does for a run it opened onto mid-flight.
     */
    /**
     * A helper's watch window (2.13): the child's own session, resumed so the gateway mirrors
     * its frames onto it. The resume is let go when the last reader stops — the sheet closed,
     * or the helper landed and the sheet switched to its transcript. Held forever, every helper
     * ever watched stayed a live session on the gateway for the life of the process, the same
     * one-live-session-per-row cost [peekPreview] exists to avoid.
     */
    fun watchChild(childSessionId: String, limit: Int = 200): Flow<List<Message>> =
        getMessages(childSessionId, limit).onCompletion { releaseWatch(childSessionId) }

    /** Child sessions whose helper has not landed, and the watches waiting on that landing. */
    private val flyingChildren = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val releaseOnLanding = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun releaseWatch(childSessionId: String) {
        // Never while it flies: `session.close` finalizes the session this phone resumed —
        // it ends the stored row and interrupts delegations filed under it — and the helper
        // is still writing there. A sheet closed mid-flight lets go when the helper lands.
        if (childSessionId in flyingChildren) {
            releaseOnLanding.add(childSessionId)
            return
        }
        scope.launch {
            // Past any resume still in flight, so there is a mapping to let go of.
            val live = attachMutex.withLock {
                // Something else still reads it (the room itself, a second sheet): keep it.
                if ((stores[childSessionId]?.followers ?: 0) > 0) return@launch
                storedToLive.remove(childSessionId)?.also { liveToStored.remove(it) }
            } ?: return@launch
            stores.remove(childSessionId)
            statusFlows.remove(childSessionId)
            val rpc = rpc ?: return@launch
            runCatching {
                rpc.request("session.close", buildJsonObject { put("session_id", JsonPrimitive(live)) }, timeoutMs = 10_000)
            }.onFailure { android.util.Log.w("KeryxGw", "closing watch window for $childSessionId failed", it) }
        }
    }

    private fun startFollowing(storedId: String, st: SessionStore) {
        st.followers++
        if (st.followers == 1) reportActivity()
        if (st.followJob?.isActive == true) return
        st.followJob = scope.launch { followElsewhere(storedId, st) }
    }

    private fun stopFollowing(st: SessionStore) {
        st.followers = (st.followers - 1).coerceAtLeast(0)
        if (st.followers == 0) {
            reportActivity()
            st.followJob?.cancel()
            st.followJob = null
            // Nobody follows it now, so nothing would ever clear the words: the next open
            // reads a fresh pulse at once (3.1.0-beta.4) rather than showing an old one.
            st.foreignActivity.value = null
            // Nor reads the foreign turn's live frames (3.1.0-beta.5): close the stream, and settle
            // a turn it was drawing from the saved rows, so a reopen finds the transcript whole.
            if (st.foreignStreamJob != null || st.foreignStreamTurn) {
                scope.launch { closeForeignStream(st.storedId, st) }
            }
        }
    }

    private suspend fun followElsewhere(storedId: String, st: SessionStore) {
        var state = ForeignFollow.State()
        // The first read is immediate (3.1.0-beta.4): the loop slept WARM_POLL_MS (8 s) BEFORE
        // its first pulse, so opening or switching to a session another door was driving
        // showed no banner and no new rows for eight seconds and read as idle.
        var delayMs = ForeignFollow.firstDelayMs()
        while (currentCoroutineContext().isActive) {
            // The wait between reads ends early when the app comes back on screen: a room left
            // open behind the launcher was mid-way through a 20 s cold wait and came back stale.
            if (delayMs > 0) kotlinx.coroutines.withTimeoutOrNull(delayMs) {
                foreground.first { !it }
                foreground.first { it }
            }
            // Off screen nobody reads the banner or the transcript (2.13.10): the room stays
            // open in the ViewModel, so without this the poll ran every 20 s all night —
            // each pulse the full session record, system prompt and all. Back on screen it
            // polls at once, so a foreign turn that moved meanwhile shows on the first frame.
            if (!foreground.value) foreground.first { it }
            // The open's first page failed (a timeout, the link down): try it again here, or the
            // room stayed blank until it was left and reopened.
            if (!st.hydrated) runCatching { hydrate(storedId) }
            val rest = rest
            val busy = storedId in _busyStored.value
            val pulse = if (rest == null || busy) null
                else rest.sessionPulse(storedId, profileFor(storedId)).getOrNull()
            val seenBefore = state.seenCount
            // Live frames for the foreign turn, when the Link can follow it (3.1.0-beta.5).
            manageForeignStream(storedId, st, pulse, busy, System.currentTimeMillis())
            // While the stream draws the turn (or is about to), its saved rows are not re-read
            // one by one: the overlay already shows them, and a re-read mid-turn would draw each
            // twice. The turn's stop re-reads the page once; the next quiet pulse re-baselines.
            val streamHolds = st.foreignStreamTurn || st.foreignStreamJob?.isActive == true
            val (next, action) = ForeignFollow.step(state, pulse, busyLocally = busy || streamHolds)
            state = next
            val now = System.currentTimeMillis()
            // The typing signal is the banner's authoritative "busy". A local turn owns it
            // while it runs; between local turns the gateway's own mid-turn label drives it,
            // so a foreign turn's long silent tool call keeps the banner lit — and a session
            // that ended (or a label gone stale) lets it settle. A turn the stream is drawing
            // owns it like a local one (its start and stop set it).
            if (!busy && !st.foreignStreamTurn && pulse != null) st.agentTyping.value = ForeignFollow.isLive(pulse, now)
            // And what it is doing, in words (3.1.0-beta.4): the gateway's own label, since no
            // live frames exist for a turn another door runs. A local turn owns the banner
            // outright; a failed read keeps the last words rather than blinking them out.
            if (busy) st.foreignActivity.value = null
            else if (pulse != null) st.foreignActivity.value =
                if (ForeignFollow.isLive(pulse, now)) ForeignFollow.activityLabel(pulse.activity) ?: "Working" else null
            // The drawer hears it too, from this same read — no second poller (3.1.0-beta.4).
            if (pulse != null) notePulseInRoster(storedId, pulse)
            // The ring's reading arrives at turn END — a forty-minute agent run showed the
            // number it started with the whole way through, and the compaction in the middle
            // came from nowhere (2.13.11). While a turn runs here, ask for it.
            if (busy) nudgeUsage(storedId, minGapMs = USAGE_POLL_MS)
            if (action == ForeignFollow.Action.REHYDRATE) {
                android.util.Log.w("KeryxGw", "follow ${storedId.take(8)}: gateway holds ${pulse?.messageCount} rows, re-reading")
                val grown = (pulse?.messageCount ?: 0L) - seenBefore
                runCatching { rehydrateTail(storedId, st, grown) }
                    .onFailure { android.util.Log.w("KeryxGw", "follow ${storedId.take(8)}: re-read failed", it) }
                // New rows from elsewhere: the drawer's preview line is behind too. One coalesced
                // quick read (the top few rows), floored like every other roster refresh.
                listRefresh.poke()
            }
            delayMs = ForeignFollow.nextDelayMs(pulse, now, action)
        }
    }

    // ---- live frames for a turn another door runs (3.1.0-beta.5) --------------------------

    private data class LinkFeatures(val url: String, val at: Long, val features: Set<String>?)

    /** The Link's /keryx/health features, per Link URL; null features = the probe failed. */
    @Volatile private var linkFeatures: LinkFeatures? = null

    private fun linkClient(url: String) = chat.keryx.app.data.remote.HermesStreamClient(
        url, settings.gatewayApiKey, settings.allowInsecure,
    )

    /**
     * Whether the Link can follow a session another door runs (keryx-stream 0.9 `stream.follow`).
     * Off when Hermes Link is off. The answer is held [ForeignStream.FEATURES_TTL_MS] (a failed
     * probe [ForeignStream.FEATURES_RETRY_MS]), so a pulse never waits on it twice in a row.
     */
    private suspend fun linkCanFollow(): Boolean {
        if (!settings.sideChannelEnabled) return false
        val url = settings.gatewayUrl.trim().takeIf { it.isNotBlank() } ?: return false
        val now = System.currentTimeMillis()
        val held = linkFeatures?.takeIf { it.url == url }
        val ttl = if (held?.features != null) chat.keryx.core.protocol.ForeignStream.FEATURES_TTL_MS
            else chat.keryx.core.protocol.ForeignStream.FEATURES_RETRY_MS
        if (held != null && now - held.at < ttl) return chat.keryx.core.protocol.ForeignStream.supported(held.features)
        val got = linkClient(url).linkFeatures().getOrNull()
        linkFeatures = LinkFeatures(url, now, got)
        return chat.keryx.core.protocol.ForeignStream.supported(got)
    }

    /**
     * One pulse's say on the foreign turn's stream: open it while someone else's turn runs and
     * the room is on screen, close it when the work is over, give up on one that never carried
     * a frame, and settle a drawn turn whose stop never came. Everything else stays with the
     * poll, which is also the whole story on a Link without `stream.follow`.
     */
    private suspend fun manageForeignStream(
        storedId: String, st: SessionStore, pulse: chat.keryx.core.protocol.SessionPulse?, busy: Boolean, now: Long,
    ) {
        val fs = chat.keryx.core.protocol.ForeignStream
        if (pulse != null) {
            st.foreignQuietSince = if (ForeignFollow.isLive(pulse, now)) null else (st.foreignQuietSince ?: now)
        }
        if (st.foreignStreamJob?.isActive == true) {
            val silent = fs.silent(st.foreignStreamOpenedAt, st.foreignStreamLastFrameAt, now)
            if (silent) {
                st.foreignStreamCooldownUntil = now + fs.SILENT_COOLDOWN_MS
                android.util.Log.w("KeryxGw", "follow ${storedId.take(8)}: the Link's stream carried nothing; polling for a while")
            }
            if (silent || fs.stale(st.foreignStreamTurn, st.foreignQuietSince, now) ||
                fs.shouldClose(st.foreignStreamTurn, foreground.value, busy, pulse, now)
            ) closeForeignStream(storedId, st)
            return
        }
        // The stream ended (a drop, the app left the screen) with a turn still drawn: if that turn
        // is over, its stop is lost — settle it from the saved rows. Still running: reopen below.
        if (st.foreignStreamTurn && (busy || (pulse != null && !ForeignFollow.isLive(pulse, now)))) {
            closeForeignStream(storedId, st)
            return
        }
        if (now < st.foreignStreamCooldownUntil) return
        if (!fs.wanted(true, foreground.value, busy, pulse, now)) return
        if (!linkCanFollow()) return
        startForeignStream(storedId, st)
    }

    private fun startForeignStream(storedId: String, st: SessionStore) {
        if (st.foreignStreamJob?.isActive == true) return
        val url = settings.gatewayUrl.trim()
        st.foreignStreamOpenedAt = System.currentTimeMillis()
        st.foreignStreamLastFrameAt = 0L
        st.foreignStreamJob = scope.launch {
            val tools = chat.keryx.core.protocol.ForeignToolPairing()
            var stopped = false
            runCatching {
                kotlinx.coroutines.coroutineScope {
                    // Off screen nobody watches: the stream closes with the screen, not a pulse later.
                    val offScreen = launch { foreground.first { !it }; this@coroutineScope.cancel() }
                    linkClient(url).streamLocal(storedId, profileFor(storedId)).collect { ev ->
                        when (ev) {
                            is chat.keryx.app.data.remote.HermesStreamClient.Event.Opened -> Unit
                            is chat.keryx.app.data.remote.HermesStreamClient.Event.Failed ->
                                android.util.Log.w("KeryxGw", "follow ${storedId.take(8)}: stream ended (${ev.reason})")
                            else -> {
                                st.foreignStreamLastFrameAt = System.currentTimeMillis()
                                synchronized(pumpLock) { applyForeignFrame(storedId, st, tools, ev) }
                                if (ev is chat.keryx.app.data.remote.HermesStreamClient.Event.Stop) stopped = true
                            }
                        }
                    }
                    offScreen.cancel()
                }
            }
            if (stopped) {
                // The turn folded from its live frames; the saved rows now hold it. Swap them in
                // (dropPersistedTwinsQuietly inside the re-read), once, a beat after the stop so
                // the final row has landed.
                delay(400)
                runCatching { rehydrate(storedId, st) }
                    .onFailure { android.util.Log.w("KeryxGw", "follow ${storedId.take(8)}: re-read after the turn failed", it) }
                listRefresh.poke()
            }
        }
    }

    /** Close the stream; a turn it was drawing settles from the saved rows. */
    private suspend fun closeForeignStream(storedId: String, st: SessionStore) {
        st.foreignStreamJob?.cancel()
        st.foreignStreamJob = null
        st.foreignStreamOpenedAt = 0L
        if (!st.foreignStreamTurn) return
        synchronized(pumpLock) {
            st.foreignStreamTurn = false
            st.abandonTurnQuietly()
            st.republish()
        }
        runCatching { rehydrate(storedId, st) }
    }

    /** One side-channel frame of a foreign turn into the room's live overlay. Under [pumpLock]. */
    private fun applyForeignFrame(
        storedId: String, st: SessionStore, tools: chat.keryx.core.protocol.ForeignToolPairing,
        ev: chat.keryx.app.data.remote.HermesStreamClient.Event,
    ) {
        // This phone's own turn owns the overlay; the gateway socket is drawing it.
        if (storedId in _busyStored.value) return
        fun begin() {
            if (st.foreignStreamTurn) return
            st.foreignStreamTurn = true
            if (!st.isStreaming) st.streamStart()
        }
        when (ev) {
            is chat.keryx.app.data.remote.HermesStreamClient.Event.Start -> {
                // A follower opening the turn replays it from its start: draw it over, with the
                // rows the turn already saved stepped aside. A bare start (a hook's, once per API
                // call) changes nothing.
                if (ev.marker != chat.keryx.core.protocol.ForeignStream.START_MARKER) return
                if (st.isStreaming) st.abandonTurnQuietly()
                tools.reset()
                st.setAsideLiveTurnRows(System.currentTimeMillis())
                st.foreignStreamTurn = true
                st.streamStart()
            }
            is chat.keryx.app.data.remote.HermesStreamClient.Event.Delta -> { begin(); st.streamDelta(ev.text) }
            is chat.keryx.app.data.remote.HermesStreamClient.Event.Reasoning -> { begin(); st.streamReasoning(ev.text) }
            is chat.keryx.app.data.remote.HermesStreamClient.Event.Interim -> { begin(); st.interim(ev.text, alreadyStreamed = false) }
            // The words before a tool are done: seal them, as an already-streamed interim does.
            is chat.keryx.app.data.remote.HermesStreamClient.Event.SegmentBreak ->
                if (st.isStreaming) st.interim("", alreadyStreamed = true)
            is chat.keryx.app.data.remote.HermesStreamClient.Event.Tool -> {
                begin()
                when (ev.event.phase) {
                    "start" -> st.toolStart(tools.start(ev.event))
                    "end" -> st.toolComplete(tools.end(ev.event))
                    "diff" -> tools.diff(ev.event)?.let(st::toolComplete)
                }
            }
            is chat.keryx.app.data.remote.HermesStreamClient.Event.Status -> statusFlow(storedId).value = ev.status
            is chat.keryx.app.data.remote.HermesStreamClient.Event.Usage -> nudgeUsage(storedId)
            is chat.keryx.app.data.remote.HermesStreamClient.Event.Stop -> {
                statusFlow(storedId).value = null
                if (st.foreignStreamTurn || st.isStreaming) {
                    st.streamComplete(finalText = ev.finalText.orEmpty(), error = false)
                }
                st.foreignStreamTurn = false
            }
            is chat.keryx.app.data.remote.HermesStreamClient.Event.Opened,
            is chat.keryx.app.data.remote.HermesStreamClient.Event.Failed -> Unit
        }
    }

    /**
     * The open room's pulse, written into the roster row it describes (3.1.0-beta.4): the
     * drawer's working mark, message count and activity order move with the follower's read
     * instead of waiting for the next list refresh — a turn from another door fires no
     * `sessions.changed` at this phone, so that refresh could be a minute and a half away.
     * Only a row already held is touched, and only when something it shows changed.
     */
    private fun notePulseInRoster(storedId: String, pulse: chat.keryx.core.protocol.SessionPulse) {
        val rows = _sessionRows.value
        val i = rows.indexOfFirst { it.id == storedId }
        if (i < 0) return
        val row = rows[i]
        val next = row.copy(
            messageCount = maxOf(row.messageCount, pulse.messageCount),
            lastActive = maxOf(row.lastActive, pulse.lastActiveMs),
            activity = pulse.activity,
            ended = pulse.ended,
        )
        if (next != row) _sessionRows.value = rows.toMutableList().also { it[i] = next }
    }

    /**
     * Sessions some OTHER door is working right now, by the gateway's own mid-turn label on
     * the list rows (3.1.0-beta.4) — see [chat.keryx.core.protocol.ForeignFollow.isLive] for
     * why a label alone is not enough (a crashed run leaves one behind). The drawer joins this
     * to [busySessionIds]; it is not mixed into that set itself, which also drives the run
     * notice and the keep-alive service, neither of which has any business with a turn this
     * phone is not running. Fresh as the rows: each list read, and the open room's pulse.
     */
    override fun foreignLiveIds(): Flow<Set<String>> = _sessionRows.map { rows ->
        val now = System.currentTimeMillis()
        rows.filter { r ->
            ForeignFollow.isLive(
                chat.keryx.core.protocol.SessionPulse(
                    messageCount = r.messageCount, lastActiveMs = r.lastActive, ended = r.ended,
                    working = r.activity != null, activity = r.activity,
                ),
                now,
            )
        }.mapTo(HashSet()) { it.id }
    }.distinctUntilChanged()

    /** What a turn from another door is doing in [sessionId], in the banner's words; null when
     *  nothing foreign is running there (3.1.0-beta.4). */
    fun foreignActivity(sessionId: String): Flow<String?> = store(sessionId).foreignActivity

    /** When each session's usage was last asked for — the throttle every usage read shares. */
    private val lastUsageReadAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Re-read [storedId]'s usage because something just moved it (2.13.11): a model response
     * landed, a compaction ended, a message went out. Only for a room someone is looking at,
     * and at most once per [minGapMs] — a timer alone left the ring a whole model call plus
     * up to 23 s behind (device, 09-25).
     */
    private fun nudgeUsage(storedId: String, minGapMs: Long = USAGE_NUDGE_MS) {
        val st = stores[storedId] ?: return
        if (st.followers <= 0 || !foreground.value) return
        val now = System.currentTimeMillis()
        val last = lastUsageReadAt[storedId] ?: 0L
        if (now - last < minGapMs) return
        lastUsageReadAt[storedId] = now
        scope.launch { pollUsage(storedId) }
    }

    /**
     * The live session's usage, mid-turn (`session.usage` — the same `_get_usage` payload
     * `message.complete` carries, cheap: no prompt rebuild). Feeds the ring through
     * [applyMeta] exactly as a finished turn would.
     */
    private suspend fun pollUsage(storedId: String) {
        val live = storedToLive[storedId] ?: return
        val rpc = rpc ?: return
        val usage = (if (usageViaStats) statsAsUsage(rpc, live) else runCatching {
            rpc.request("session.usage", buildJsonObject {
                put("session_id", JsonPrimitive(live))
            }, timeoutMs = 10_000)
        }.getOrElse { e ->
            // Hermes 1.0 removed session.usage; session.stats carries the same numbers.
            if (!e.methodGone) return
            usageViaStats = true
            statsAsUsage(rpc, live)
        }) ?: return
        applyMeta(liveToStored[live] ?: storedId, buildJsonObject { put("usage", usage) })
    }

    @Volatile private var usageViaStats = false

    /** `session.stats` (Hermes 1.0) in the usage shape the ring reads; null when it has no reading. */
    private suspend fun statsAsUsage(rpc: GatewayRpc, live: String): kotlinx.serialization.json.JsonObject? {
        val s = runCatching {
            rpc.request("session.stats", buildJsonObject { put("session_id", JsonPrimitive(live)) }, timeoutMs = 10_000)
        }.getOrNull() ?: return null
        val used = s["context_tokens"]?.primitiveOrNull?.longOrNull ?: 0L
        val max = s["context_length"]?.primitiveOrNull?.longOrNull ?: 0L
        if (used <= 0L || max <= 0L) return null
        return buildJsonObject {
            put("context_used", JsonPrimitive(used))
            put("context_max", JsonPrimitive(max))
            put("context_percent", JsonPrimitive(((used * 100) / max).toInt()))
            s.strOrNull("model")?.let { put("model", JsonPrimitive(it)) }
        }
    }

    /** The REST client while the door is open — the Archive's producer reads through it. */
    internal val restClient: GatewayRest? get() = rest

    /** One request on the live socket for [plainHermes]. */
    internal suspend fun plainRpc(method: String, params: JsonObject): JsonObject =
        (rpc ?: throw java.io.IOException("gateway not connected")).request(method, params)

    /**
     * The newest [n] messages of a session WITHOUT opening it: a REST page, built through the
     * same transcript rules the timeline uses, no store, no `session.resume`. What the
     * notification watcher reads — it must never cost the gateway a live agent per row. A
     * store that is already hydrated answers from memory instead.
     */
    // ---- scheduled-job chats (3.2 "Continue in a new chat") ------------------------------

    /**
     * Is [sessionId] a scheduled job's run (source `cron`)? Such a chat only runs its job — a
     * typed message is refused `cron_session_read_only` — so the UI offers "Continue in a new
     * chat" instead of the composer. Read from the rows this phone holds; false when unknown.
     */
    fun isCronChat(sessionId: String): Boolean {
        val id = forwarded(sessionId)
        return _cronRows.value.any { it.id == id } ||
            _sessionRows.value.any { it.id == id && chat.keryx.core.model.CronContinuation.isCronSource(it.source) }
    }

    /** [isCronChat] as a flow, for a screen that opens before the lists land. */
    fun cronChat(sessionId: String): Flow<Boolean> =
        combine(_cronRows, _sessionRows) { _, _ -> isCronChat(sessionId) }.distinctUntilChanged()

    /**
     * Start a new chat whose first message quotes the run's final report (and [note], the user's
     * own words, if any), and send it. Returns the new chat's id. Fails when the run has no
     * report to quote.
     */
    suspend fun continueCronInNewChat(sessionId: String, note: String? = null): Result<String> = runCatching {
        val id = forwarded(sessionId)
        val held = peekLatest(id, 40)
        val report = chat.keryx.core.model.CronContinuation.finalReport(held)
            ?: error("this run has no report to continue from")
        val row = (_cronRows.value + _sessionRows.value).firstOrNull { it.id == id }
        val job = row?.title?.takeIf { it.isNotBlank() }
        val newId = createSession(title = job?.let { "Re: $it" }, cwd = null).getOrThrow()
        sendMessage(newId, chat.keryx.core.model.CronContinuation.firstMessage(report, job, note))
        newId
    }

    /** config.yaml problems for [profile] (Hermes 1.0 `GET /api/config/issues`); see [configIssues]. */
    suspend fun configIssues(profile: String? = null): chat.keryx.core.model.Routed<List<chat.keryx.core.model.ConfigIssue>> =
        rest?.configIssues(profile) ?: chat.keryx.core.model.Routed.Failed("The gateway isn't connected.")

    suspend fun peekLatest(sessionId: String, n: Int): List<Message> {
        stores[sessionId]?.takeIf { it.hydrated }?.messages?.value?.let { held ->
            if (held.isNotEmpty()) return held.takeLast(n)
        }
        val client = rest ?: return emptyList()
        val rows = client.messages(sessionId, limit = (n * 4).coerceAtLeast(8), profile = profileFor(sessionId))
            .getOrNull() ?: return emptyList()
        return chat.keryx.core.protocol.TranscriptBuilder.build(sessionId, rows).takeLast(n)
    }

    /**
     * The helpers that reported back since you last spoke in [sessionId] — what a turn-end
     * notice counts as "3 helpers finished · 1 failed" (3.2). A background batch report lands
     * as a row the live store never sees (it is written straight to the transcript and wakes
     * the agent), so the held transcript can't answer alone: when this chat has had helpers out
     * lately, one small transcript read settles it. A chat with no helpers costs nothing.
     */
    suspend fun crewReportedSinceLastAsk(sessionId: String): List<chat.keryx.core.model.Delegation> {
        val held = stores[sessionId]?.takeIf { it.hydrated }?.messages?.value.orEmpty()
        chat.keryx.core.model.DelegationReport.reportedSinceLastAsk(held).takeIf { it.isNotEmpty() }?.let { return it }
        val hadHelpers = held.takeLast(40).any { it.delegations.isNotEmpty() } ||
            stores[sessionId]?.hasFlyingWings == true ||
            (_crewRoster.value[sessionId]?.helpers ?: 0) > 0
        if (!hadHelpers) return emptyList()
        val client = rest ?: return emptyList()
        val rows = client.messages(sessionId, limit = 24, profile = profileFor(sessionId)).getOrNull() ?: return emptyList()
        return chat.keryx.core.model.DelegationReport.reportedSinceLastAsk(
            chat.keryx.core.protocol.TranscriptBuilder.build(sessionId, rows),
        )
    }

    /**
     * The Archive's context view: the transcript around one row. Pages newest-first until the
     * row is in hand with [before] rows of ground beneath it, builds the whole stretch through
     * [TranscriptBuilder] so calls re-pair with their results across page seams, then cuts the
     * window. A row id that never turns up (deleted, compacted away) yields an empty view.
     */
    override suspend fun messagesAround(sessionId: String, eventId: String, before: Int, after: Int): List<Message> {
        val client = rest ?: return emptyList()
        val target = TranscriptPages.rowIdOf(eventId) ?: return emptyList()
        val walk = TranscriptPages.pageUntil(
            pageSize = HISTORY_PAGE,
            fetch = { offset -> client.messages(sessionId, limit = HISTORY_PAGE, offset = offset, profile = profileFor(sessionId)).getOrThrow() },
            // Enough once the target is in hand and there is at least a page of older rows
            // beneath it to draw the "before" side from.
            enough = { rows ->
                val i = rows.indexOfFirst { it.id == target }
                i >= 0 && i >= before
            },
        )
        val built = chat.keryx.core.protocol.TranscriptBuilder.build(sessionId, walk.rows)
        val at = built.indexOfFirst { it.id == eventId }
            .takeIf { it >= 0 }
            ?: built.indexOfFirst { TranscriptPages.rowIdOf(it.id) == target }
        return TranscriptPages.window(built, at, before, after)
    }

    override suspend fun sendMessage(sessionId: String, content: String) {
        val live = attach(sessionId)
        touchSession(sessionId) // you spoke here: this row is the newest thing you know of
        joinCronRun(sessionId)  // ... and if this was a report, it is a conversation now
        // Slash commands are CONSOLE verbs, not conversation — the TUI and desktop both
        // intercept them client-side and run slash.exec. Shipping "/compress" to the model
        // as chat text just gets a polite paragraph about compression. Long timeout:
        // /compress on a deep session legitimately takes a while.
        val trimmed = content.trim()
        // Compaction gets its own RPC — slash.exec would compact fine but only announces
        // the new session id through an event we might miss; session.compress returns it.
        val compressVerb = trimmed.substringBefore(' ')
        if (compressVerb == "/compress" || compressVerb == "/compact") {
            // Store writes off the pump go under its lock (SessionStore is not thread-safe);
            // never across a suspend call, so the pump waits for a list swap, never the network.
            synchronized(pumpLock) { store(liveToStored[live] ?: sessionId).localUserMessage(content) }
            // A refusal (busy, folder gone) is an answer to the command, said in the chat.
            val note = runCatching { compressSession(sessionId, trimmed.substringAfter(' ', "").trim()) }
                .getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; it.message ?: it.toString() }
            synchronized(pumpLock) { store(liveToStored[live] ?: sessionId).localSystemMessage(note) }
            return
        }
        // `/model <name> [--provider p]` and `/model reset`: Hermes 1.0 runs neither through
        // slash.exec nor command.dispatch (4001 unsupported_command); a pick is the client's
        // fenced session.mutate. The picker's own path does that, and falls back to the old
        // config.set on an older Hermes. A bare `/model` (show the current one) stays below.
        val modelArgs = trimmed.removePrefix("/model").takeIf { compressVerb == "/model" }?.trim().orEmpty()
        if (modelArgs.isNotEmpty()) {
            val target = store(liveToStored[live] ?: sessionId)
            synchronized(pumpLock) { target.localUserMessage(content) }
            val words = modelArgs.split(Regex("\\s+"))
            val provider = words.indexOf("--provider").takeIf { it >= 0 }?.let { words.getOrNull(it + 1) }
            val pick = words.filterIndexed { i, w -> !w.startsWith("--") && (i == 0 || words[i - 1] != "--provider") }
                .firstOrNull()
            if (pick == null) {
                synchronized(pumpLock) { target.localSystemMessage("Usage: /model <name> [--provider <name>], or /model reset") }
                return
            }
            val out = selectModel(sessionId, pick, provider, confirm = false, global = "--global" in words).getOrThrow()
            val said =
                when {
                    out.confirmRequired -> (out.message.ifBlank { "This model needs a confirmation." }) +
                        "\n\nPick it in the model picker to confirm."
                    pick.equals("reset", ignoreCase = true) -> "✓ Model reset to the default" +
                        out.model.takeIf { it.isNotBlank() && !it.equals("reset", true) }?.let { ": $it" }.orEmpty()
                    else -> "✓ This chat now uses ${out.model.ifBlank { pick }}"
                }
            synchronized(pumpLock) { target.localSystemMessage(said) }
            return
        }
        // `/bg <prompt>`: Hermes runs a side agent on a fresh session and answers on THIS
        // session with `background.complete`. Through slash.exec the console worker would start
        // it on its own session and print the answer where no phone reads it, so it goes
        // straight to `prompt.background`, and the task follows as a helper until it answers.
        val bgPrompt = trimmed.substringAfter(' ', "").trim()
            .takeIf { compressVerb == "/bg" || compressVerb == "/background" }.orEmpty()
        if (bgPrompt.isNotEmpty()) {
            val rpc = rpc ?: error("gateway not connected")
            val stored = liveToStored[live] ?: sessionId
            val echo = synchronized(pumpLock) { store(stored).localUserMessage(content) }
            val res = try {
                rpc.request("prompt.background", buildJsonObject {
                    put("session_id", JsonPrimitive(live))
                    put("text", JsonPrimitive(bgPrompt))
                }, timeoutMs = 30_000)
            } catch (e: Exception) {
                synchronized(pumpLock) { store(stored).dropLocal(echo) }
                throw e
            }
            val taskId = (res["task_id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            if (taskId.isNotBlank()) {
                sideTasks[taskId] = stored to bgPrompt
                synchronized(pumpLock) {
                    store(stored).delegation("bg-$taskId") {
                        it.copy(
                            goal = bgPrompt.take(160),
                            state = chat.keryx.core.model.DelegationState.RUNNING,
                            origin = chat.keryx.core.model.HelperOrigin.BACKGROUND,
                            startedAtMs = System.currentTimeMillis(),
                        )
                    }
                }
            }
            return
        }
        if (trimmed.startsWith("/") && trimmed.length > 1 && !trimmed.startsWith("//")) {
            val rpc = rpc ?: error("gateway not connected")
            synchronized(pumpLock) { store(liveToStored[live] ?: sessionId).localUserMessage(content) }
            // Compression runs the model over the whole context — on a deep session with a
            // local brain that is legitimately many minutes, not a hang.
            val slashTimeout =
                if (trimmed.startsWith("/compress") || trimmed.startsWith("/compact")) 600_000L
                else 180_000L
            val res = try {
                rpc.request("slash.exec", buildJsonObject {
                    put("session_id", JsonPrimitive(live))
                    put("command", JsonPrimitive(trimmed))
                }, timeoutMs = slashTimeout)
            } catch (e: GatewayRpc.RpcException) {
                // Hermes 1.0 doesn't run a bare `/model` for a client: say what this chat uses.
                if (trimmed == "/model" && "unsupported_command" in e.message.orEmpty()) {
                    val now = meta(liveToStored[live] ?: sessionId).value.model.ifBlank { "the profile's default model" }
                    synchronized(pumpLock) {
                        store(liveToStored[live] ?: sessionId).localSystemMessage(
                            "This chat uses $now.\n\nSwitch with /model <name> [--provider <name>], /model reset, or the model picker.")
                    }
                    return
                }
                // Skills and skill bundles never run in the slash worker: Hermes answers 4018
                // "use command.dispatch", which returns what to do with the command instead.
                if (e.code != 4018 || "command.dispatch" !in e.message.orEmpty()) throw e
                rpc.request("command.dispatch", buildJsonObject {
                    put("session_id", JsonPrimitive(live))
                    put("name", JsonPrimitive(trimmed.removePrefix("/").substringBefore(' ')))
                    put("arg", JsonPrimitive(trimmed.substringAfter(' ', "").trim()))
                }, timeoutMs = slashTimeout)
            }
            fun field(key: String) = (res[key] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
            // Several console verbs END this session and continue under a new stored id —
            // /new, /reset, /clear, /handoff all do. Nothing announces that, so reconcile
            // before echoing, or the output (and every later turn) addresses a dead session.
            reconcileStoredId(live)
            val target = store(liveToStored[live] ?: sessionId)
            when (field("type")) {
                // A skill, /queue, /prompt and friends hand back the turn to send.
                "send", "skill" -> {
                    field("notice").takeIf { it.isNotBlank() }?.let { synchronized(pumpLock) { target.localSystemMessage(it) } }
                    val message = field("message")
                    if (message.isBlank()) synchronized(pumpLock) { target.localSystemMessage("✓ $trimmed") }
                    else rpc.request("prompt.submit", buildJsonObject {
                        put("session_id", JsonPrimitive(live))
                        put("text", JsonPrimitive(message))
                    })
                }
                // /undo: the text to edit and resend. The composer isn't ours here; show it.
                "prefill" -> synchronized(pumpLock) {
                    target.localSystemMessage(
                        listOf(field("notice"), field("message")).filter { it.isNotBlank() }
                            .joinToString("\n\n").ifBlank { "✓ $trimmed" },
                    )
                }
                "alias" -> synchronized(pumpLock) {
                    target.localSystemMessage(
                        field("target").takeIf { it.isNotBlank() }?.let { "→ $it" } ?: "✓ $trimmed",
                    )
                }
                else -> synchronized(pumpLock) { target.localSystemMessage(field("output").ifBlank { "✓ $trimmed" }) }
            }
            afterCrewCommand(compressVerb.removePrefix("/").lowercase(), live, liveToStored[live] ?: sessionId, field("output"))
            return
        }
        // The live session's stored id, not the one the room asked with: attach may have just
        // learned the room's session was compacted into a continuation (2.13.11).
        val stored = liveToStored[live] ?: sessionId
        val echo = synchronized(pumpLock) { store(stored).localUserMessage(content) }
        try {
            rpc?.request("prompt.submit", buildJsonObject {
                put("session_id", JsonPrimitive(live))
                put("text", JsonPrimitive(content))
            }) ?: error("gateway not connected")
            applyPendingTitle(stored)
        } catch (e: Exception) {
            // Not sent (link down, session busy elsewhere): no bubble that looks delivered.
            synchronized(pumpLock) { store(stored).dropLocal(echo) }
            throw e
        }
        // The gateway's preflight seeds a fresh session's reading before its first model call
        // answers; without this the ring stayed dark (or on last turn's number) until then.
        scope.launch {
            delay(USAGE_AFTER_SEND_MS)
            nudgeUsage(liveToStored[live] ?: stored, minGapMs = 0L)
        }
    }

    override suspend fun sendReply(sessionId: String, content: String, replyToEventId: String) {
        // The gateway has no quote-reply concept; prepend context like the TUI does.
        sendMessage(sessionId, content)
    }

    // Uploaded-image bytes by local message id — serves the echo bubble's loader. A reloaded
    // session has no bytes; its user photos come back as `@image:<path>` lines, which
    // expandMediaTags lifts into media rows fetched over /api/files/download like MEDIA: files.
    private val localMediaBytes = chat.keryx.app.util.BoundedByteCache(32L * 1024 * 1024) // every photo sent stayed in memory for the life of the process

    // ---- Tool screenshots (3.1) ----------------------------------------------------------
    // Shown under the call that took them, with nothing asked of the agent: the capture tools
    // name their file in the result (core ToolShots). Kept on the phone by call id when the
    // call lands; a session opened later shows what was kept, or fetches a capture whose file
    // is never written over (Hermes' media cache), and otherwise shows none.
    private val toolShotStore = ToolShotStore(cacheDir?.let { java.io.File(it, "toolshots") })
    private val toolShotsInFlight = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<ByteArray?>>()

    private fun captureToolShot(toolId: String, path: String): kotlinx.coroutines.Deferred<ByteArray?> =
        toolShotsInFlight.getOrPut(toolId) {
            scope.async(kotlinx.coroutines.Dispatchers.IO) {
                val r = rest ?: return@async null
                val raw = r.downloadFile(path).getOrElse { e ->
                    android.util.Log.w("KeryxGw", "tool screenshot fetch failed for $path: ${e.message}"); null
                } ?: return@async null
                toolShotStore.save(toolId, raw)
            }.also { d -> d.invokeOnCompletion { toolShotsInFlight.remove(toolId, d) } }
        }

    override suspend fun toolShotBytes(toolId: String, path: String): ByteArray? {
        toolShotsInFlight[toolId]?.let { return it.await() }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { toolShotStore.read(toolId) }?.let { return it }
        if (!chat.keryx.core.protocol.ToolShots.isDurable(path)) return null
        return captureToolShot(toolId, path).await()
    }

    // ---- Turn outputs (3.2) ----------------------------------------------------------------
    // What a turn's tools wrote, shown at the end of the turn with nothing asked of the agent
    // (core TurnOutputs finds them; expandMediaTags attaches the row). Asked about only when a
    // row is drawn: first its size (cheap, and the file may never have existed), then, for what
    // the chat draws itself, the bytes, streamed to disk and kept by the call that wrote them.
    private val outputStore = OutputStore(cacheDir?.let { java.io.File(it, "outputs") })
    private val outputsInFlight = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<java.io.File?>>()
    private val outputSizes = java.util.concurrent.ConcurrentHashMap<String, Long>()

    override suspend fun outputSize(toolId: String, path: String): Long? {
        val key = "$toolId\u0000$path"
        outputSizes[key]?.let { return it }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { outputStore.existing(toolId, path) }
            ?.let { return it.length().also { n -> outputSizes[key] = n } }
        val r = rest ?: return null
        return r.fileSize(path).getOrElse { e ->
            android.util.Log.w("KeryxGw", "output stat failed for $path: ${e.message}"); null
        }?.also { outputSizes[key] = it }
    }

    override suspend fun outputFile(toolId: String, path: String, maxBytes: Long): String? {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { outputStore.existing(toolId, path) }
            ?.let { return it.takeIf { f -> f.length() <= maxBytes }?.path }
        val key = "$toolId\u0000$path"
        val job = outputsInFlight.getOrPut(key) {
            scope.async(kotlinx.coroutines.Dispatchers.IO) {
                val r = rest ?: return@async null
                val dest = outputStore.fileOf(toolId, path) ?: return@async null
                val kind = chat.keryx.core.protocol.TurnOutputs.kindOf(path)
                val media = kind == chat.keryx.core.model.OutputKind.AUDIO || kind == chat.keryx.core.model.OutputKind.VIDEO
                r.downloadToFile(path, dest, maxBytes, media).fold(
                    onSuccess = { n ->
                        outputSizes[key] = n
                        outputStore.trim(keep = dest)
                        dest
                    },
                    onFailure = { e -> android.util.Log.w("KeryxGw", "output fetch failed for $path: ${e.message}"); null },
                )
            }.also { d -> d.invokeOnCompletion { outputsInFlight.remove(key, d) } }
        }
        return job.await()?.takeIf { it.length() <= maxBytes }?.path
    }

    override suspend fun mediaBytes(sessionId: String, eventId: String): ByteArray? {
        localMediaBytes.get(eventId)?.let { return it }
        val path = remoteMediaPaths[eventId] ?: recoverRemoteMediaPath(sessionId, eventId) ?: return null
        val r = rest ?: return null
        // A MEDIA: value is either a path on the gateway host or an absolute URL the agent
        // linked. They are fetched two different ways, and asking the file endpoint for a URL
        // is an HTTP error, not a file.
        val fetch = if (isAbsoluteUrl(path)) r.downloadUrl(path) else r.downloadFile(path)
        return fetch.getOrElse { e ->
            android.util.Log.w("KeryxGw", "media download failed for $path: ${e.message}"); null
        }
    }

    /**
     * The path table is in-memory; a kept media bubble opened from the Archive after a
     * process restart arrives with a `<row>#media:<n>` id and no path. Re-read that
     * session's transcript, re-split, and the table fills back in — the same derivation the
     * live path made, so the id resolves to the same file.
     */
    private suspend fun recoverRemoteMediaPath(sessionId: String, eventId: String): String? {
        if (!eventId.contains(MEDIA_ID_SEP)) return null
        val rows = rest?.messages(sessionId, limit = HISTORY_PAGE)?.getOrNull() ?: return null
        expandMediaTags(chat.keryx.core.protocol.TranscriptBuilder.build(sessionId, rows))
        return remoteMediaPaths[eventId]
    }

    // ---- MEDIA:<path> hand-offs ------------------------------------------------------
    // The agent's way of handing over a file it wrote (a PDF, a rendered chart, an audio
    // clip): a `MEDIA:<path>` line in its prose. Desktop renders it as a download link; we
    // lift it out of the text into a media bubble of its own, keyed by a synthetic id whose
    // path is remembered here so mediaBytes() can fetch it over /api/files/download.
    private val remoteMediaPaths = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val MEDIA_ID_SEP = MediaTags.MEDIA_ID_SEP

    /** `http://` or `https://` — anything else is a path on the gateway host. */
    private fun isAbsoluteUrl(v: String): Boolean =
        v.startsWith("http://", ignoreCase = true) || v.startsWith("https://", ignoreCase = true)

    /** The transcript row a (possibly synthetic media) id belongs to — what the gateway knows. */
    private fun rowIdOf(eventId: String): String = eventId.substringBefore(MEDIA_ID_SEP)

    /**
     * Split every message that carries a file reference into its prose plus one media message
     * per file: a finished agent message's `MEDIA:<path>` tags, and a user message's
     * `@image:<path>` lines — the form the gateway persists a composer photo in, so a reloaded
     * session used to show the caption with an absolute path under it where the picture had
     * been (device, 2026-09-24). Streaming text is left alone (a half-typed path is not a
     * file yet). Ids are stable per (message, index) so Compose keys survive re-publishes and
     * the bitmap cache hits; the media rows keep the sender so a user photo stays on the
     * user's side.
     */
    private fun expandMediaTags(list: List<Message>): List<Message> =
        // Then the files each settled turn's tools wrote (3.2), as one row at the turn's end,
        // minus what the agent just handed over above: the two passes share the media rows.
        chat.keryx.core.protocol.TurnOutputs.attach(
            MediaTags.expand(list) { id, path -> remoteMediaPaths[id] = path },
        )

    /**
     * Image upload, desktop's remote-client path: `image.attach_bytes` queues the image on
     * the session, then `prompt.submit` fires the turn that carries it. A blank caption
     * submits empty text (an image-only turn is legitimate vision input); if the gateway
     * rejects that, the attach note ("[User attached image: …]") goes instead.
     */
    /**
     * Several attachments, one turn (2.16): every image is staged with `image.attach_bytes` and
     * every file with `file.attach`, then ONE `prompt.submit` carries the caption and the file
     * refs — the staged images ride along with it. A single file takes the one-file path.
     */
    suspend fun sendAttachments(sessionId: String, files: List<chat.keryx.app.presentation.OutgoingFile>, caption: String?) {
        if (files.size == 1) {
            val f = files.single()
            return sendAttachment(sessionId, f.bytes, f.name, f.contentType, caption)
        }
        val rpc = rpc ?: error("gateway not connected")
        val live = attach(sessionId)
        val refs = ArrayList<String>()
        val notes = ArrayList<String>()
        files.forEachIndexed { i, f ->
            val b64 = android.util.Base64.encodeToString(f.bytes, android.util.Base64.NO_WRAP)
            val echoCaption = if (i == 0) caption.orEmpty() else ""
            if (f.contentType.startsWith("image/")) {
                val res = rpc.request("image.attach_bytes", buildJsonObject {
                    put("session_id", JsonPrimitive(live))
                    put("content_base64", JsonPrimitive(b64))
                    if (f.name.isNotBlank()) put("filename", JsonPrimitive(f.name))
                }, timeoutMs = 60_000)
                notes += res["text"]?.primitiveOrNull?.contentOrNull ?: "[image attached]"
                val echoId = synchronized(pumpLock) { store(sessionId).localUserImage(echoCaption, f.name) }
                localMediaBytes.put(echoId, f.bytes)
            } else {
                val res = rpc.request("file.attach", buildJsonObject {
                    put("session_id", JsonPrimitive(live))
                    put("data_url", JsonPrimitive("data:${f.contentType};base64,$b64"))
                    if (f.name.isNotBlank()) put("name", JsonPrimitive(f.name))
                }, timeoutMs = 120_000)
                refs += res["ref_text"]?.primitiveOrNull?.contentOrNull ?: error("file.attach answered without a ref")
                val shown = f.name.ifBlank { res["name"]?.primitiveOrNull?.contentOrNull ?: "file" }
                synchronized(pumpLock) { store(sessionId).localUserFile(echoCaption, shown) }
            }
        }
        val text = (listOfNotNull(caption?.takeIf { it.isNotBlank() }) + refs).joinToString("\n\n")
        rpc.request("prompt.submit", buildJsonObject {
            put("session_id", JsonPrimitive(live))
            // Images only and no caption: the gateway's own attach note stands in, so the turn
            // is never an empty prompt.
            put("text", JsonPrimitive(text.ifBlank { notes.joinToString("\n") }))
        })
    }

    override suspend fun sendAttachment(sessionId: String, bytes: ByteArray, fileName: String, contentType: String, caption: String?) {
        val rpc = rpc ?: error("gateway not connected")
        val live = attach(sessionId)
        val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        if (contentType.startsWith("image/")) {
            val res = rpc.request("image.attach_bytes", buildJsonObject {
                put("session_id", JsonPrimitive(live))
                put("content_base64", JsonPrimitive(b64))
                if (fileName.isNotBlank()) put("filename", JsonPrimitive(fileName))
            }, timeoutMs = 60_000)
            val attachNote = res["text"]?.primitiveOrNull?.contentOrNull ?: "[image attached]"
            val echoId = synchronized(pumpLock) { store(sessionId).localUserImage(caption.orEmpty(), fileName) }
            localMediaBytes.put(echoId, bytes)
            val text = caption?.takeIf { it.isNotBlank() } ?: ""
            try {
                rpc.request("prompt.submit", buildJsonObject {
                    put("session_id", JsonPrimitive(live))
                    put("text", JsonPrimitive(text))
                })
            } catch (e: GatewayRpc.RpcException) {
                // Only a refusal falls back: the gateway answered, so nothing was admitted. A
                // timeout or a dropped socket may have admitted the turn already, and a second
                // submit there was the same photo asked about twice; a cancel is a cancel.
                if (text.isEmpty()) rpc.request("prompt.submit", buildJsonObject {
                    put("session_id", JsonPrimitive(live))
                    put("text", JsonPrimitive(attachNote))
                }) else throw e
            }
        } else {
            // Non-image files (C5): `file.attach` stages the bytes into the session
            // workspace and answers with a `@file:` ref the agent's file tools can read —
            // the prompt carries that ref (plus any caption) so the turn knows the file
            // exists. This branch used to be a bare require() that ESCAPED the launch and
            // took the process down when someone picked a PDF.
            val res = rpc.request("file.attach", buildJsonObject {
                put("session_id", JsonPrimitive(live))
                put("data_url", JsonPrimitive("data:$contentType;base64,$b64"))
                if (fileName.isNotBlank()) put("name", JsonPrimitive(fileName))
            }, timeoutMs = 120_000)
            val refText = res["ref_text"]?.primitiveOrNull?.contentOrNull
                ?: error("file.attach answered without a ref")
            val shown = fileName.ifBlank { res["name"]?.primitiveOrNull?.contentOrNull ?: "file" }
            synchronized(pumpLock) { store(sessionId).localUserFile(caption.orEmpty(), shown) }
            rpc.request("prompt.submit", buildJsonObject {
                put("session_id", JsonPrimitive(live))
                put(
                    "text",
                    JsonPrimitive(
                        listOfNotNull(caption?.takeIf { it.isNotBlank() }, refText)
                            .joinToString("\n\n"),
                    ),
                )
            })
        }
    }

    // The gateway's read state is a watermark (`last_read_at`), not a per-event receipt: one
    // stamp says "read up to now". The chat screen asks once per newest message while a
    // session is open, so this is one small PATCH per turn — and it is what makes a session
    // the agent touches later (a cron continuation, another client) read as unread in the
    // drawer. Optimistic on the local row: the list call that confirms it is not worth the
    // round trip for a flag we just set.
    override suspend fun markRead(sessionId: String, eventId: String) {
        // One stamp per newest message: the screen re-asks on every recomposition of the
        // same tail, and the gateway's answer to a repeat is a write that changes nothing.
        // Unless the gateway still calls the row unread — then the last stamp did not hold
        // (activity landed after it without a new tail id), and opening the session is
        // exactly the moment to write it again.
        val gatewayUnread = _sessionRows.value.firstOrNull { it.id == sessionId }
            ?.let { it.unread && !HeldReads.covers(heldReads, it.id, it.lastActive) } == true
        if (readStamps[sessionId] == eventId && !gatewayUnread) return
        readStamps[sessionId] = eventId
        // A refused stamp is not a stamp: forget it, so the next ask writes again instead of
        // the screen believing a mark the gateway never took (10-23: 0.22.4's fence refused
        // every unfenced edit, and the stamp kept the phone from ever asking twice).
        markSessionRead(sessionId, read = true).onFailure { readStamps.remove(sessionId, eventId) }
    }

    private val readStamps = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Reads the gateway refused (3.2): id → the activity time the user saw. See [HeldReads]. */
    private val heldReads = java.util.concurrent.ConcurrentHashMap(HeldReads.decode(settings.heldReads))

    /** Whether the phone holds a read of [sessionId] the gateway refused, still covering [lastActiveMs]. */
    fun isReadHeld(sessionId: String, lastActiveMs: Long): Boolean =
        HeldReads.covers(heldReads, sessionId, lastActiveMs)

    private fun setHeld(sessionId: String, activityMs: Long?) {
        val changed = if (activityMs == null) heldReads.remove(sessionId) != null
            else heldReads.put(sessionId, activityMs) != activityMs
        if (changed) settings.heldReads = HeldReads.encode(heldReads)
    }

    override suspend fun markSessionRead(sessionId: String, read: Boolean): Result<Unit> {
        val rest = rest ?: return Result.failure(IllegalStateException("gateway not connected"))
        val row = _sessionRows.value.firstOrNull { it.id == sessionId }
        if (!read) {
            readStamps.remove(sessionId) // an explicit unread mark re-arms the next stamp
            setHeld(sessionId, null) // and the user's "unread" beats a read the phone was holding
        }
        if (row != null) {
            _sessionRows.value = _sessionRows.value.map { if (it.id == sessionId) it.copy(unread = !read) else it }
        }
        return rest.patchSession(sessionId, unread = !read, profile = profileFor(sessionId))
            .onSuccess { if (read) setHeld(sessionId, null) }
            .onFailure {
                android.util.Log.w("KeryxGw", "read mark failed for $sessionId: ${it.message}")
                // The gateway said no (a compressed kanban chat answers 409 admission_conflict to
                // every sidebar edit): hold the read here, or the row comes back unread on the
                // next refresh and every open after. New activity still reads as news.
                if (read && HeldReads.isRefusal(it.message)) {
                    setHeld(sessionId, row?.lastActive ?: System.currentTimeMillis())
                }
            }
    }

    override suspend fun pinSession(sessionId: String, pinned: Boolean): Result<Unit> {
        val rest = rest ?: return Result.failure(IllegalStateException("gateway not connected"))
        // Optimistic: the row moves NOW; the refresh that follows is the gateway agreeing.
        _sessionRows.value = _sessionRows.value.map { if (it.id == sessionId) it.copy(pinned = pinned) else it }
        return rest.patchSession(sessionId, pinned = pinned, profile = profileFor(sessionId))
            .onSuccess { refreshSessions() }
            .onFailure {
                android.util.Log.e("KeryxGw", "pin failed for $sessionId", it)
                refreshSessions() // the gateway's answer wins back over the optimistic row
            }
    }

    override suspend fun react(sessionId: String, eventId: String, emoji: String) {
        val rpc = rpc ?: return
        runCatching {
            val live = attach(sessionId)
            val key = rowIdOf(eventId)
            val rowId = key.toLongOrNull()
            val res = rpc.request("message.react", buildJsonObject {
                put("session_id", JsonPrimitive(live))
                put("emoji", JsonPrimitive(emoji))
                if (rowId != null) put("row_id", JsonPrimitive(rowId))
                // A live message hasn't round-tripped through hydration, so it has no durable
                // row id yet — name the role whose newest row we mean instead (the wire's own
                // fallback for exactly this case; local-* ids are this user's sends).
                else put("newest_role", JsonPrimitive(if (key.startsWith("local-")) "user" else "assistant"))
            })
            val raw = (res["reactions"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { r ->
                val o = r as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                val e = o["emoji"]?.primitiveOrNull?.contentOrNull ?: return@mapNotNull null
                RawReaction(e, o["author"]?.primitiveOrNull?.contentOrNull ?: "user")
            } ?: emptyList()
            // Write under the key the bubble subscribed with AND the durable id the message
            // will wear after its next hydration, so the state survives the id handover.
            val landed = res["row_id"]?.primitiveOrNull?.contentOrNull
            synchronized(pumpLock) {
                store(sessionId).setReactions(
                    listOfNotNull(key, landed).distinct(),
                    MessageReactions.aggregate(raw),
                )
            }
        }.onFailure { android.util.Log.w("KeryxGw", "react failed for $eventId", it) }
    }

    override fun reactionsFlow(sessionId: String, eventId: String): Flow<List<MessageReaction>> {
        val key = rowIdOf(eventId)
        return store(sessionId).reactions
            .map { it[key] ?: emptyList() }
            .distinctUntilChanged()
    }

    override fun typing(sessionId: String): Flow<TypingState> =
        store(sessionId).agentTyping.map { TypingState(agentTyping = it) }

    override fun todoPlan(sessionId: String): Flow<chat.keryx.core.model.TodoPlan?> =
        store(sessionId).todoPlan

    // "Leaving" a session = archiving it: it drops out of the list but stays recoverable
    // (and searchable) on the gateway. Deletion (below) is the real, destructive verb.
    override suspend fun archiveSession(sessionId: String): Result<Unit> {
        // Drop the local pending row FIRST. A session created this run but never messaged
        // exists only here (the gateway doesn't list message-less sessions), so archiving it
        // server-side removed nothing while this list kept re-showing the row — the archive
        // looked like it silently failed.
        val wasPending = _pendingNew.value.any { it.id == sessionId }
        _pendingNew.value = _pendingNew.value.filterNot { it.id == sessionId }
        if (wasPending && _sessionRows.value.none { it.id == sessionId }) {
            // Never persisted: nothing to archive on the gateway. Local removal IS the archive.
            return Result.success(Unit)
        }
        val rest = rest ?: return Result.failure(IllegalStateException("gateway not connected"))
        // Every session-scoped call names its profile (2.8): a Bot Chat lives in ITS profile's
        // store, and a PATCH without the name edits the launch profile's store instead.
        return rest.patchSession(sessionId, archived = true, profile = profileFor(sessionId))
            .onSuccess { refreshSessions() }
            .onFailure { android.util.Log.e("KeryxGw", "archive failed for $sessionId", it) }
    }

    override suspend fun unarchiveSession(sessionId: String): Result<Unit> {
        val rest = rest ?: return Result.failure(IllegalStateException("gateway not connected"))
        return rest.patchSession(sessionId, archived = false, profile = profileFor(sessionId))
            .onSuccess { refreshSessions() }
            .onFailure { android.util.Log.e("KeryxGw", "unarchive failed for $sessionId", it) }
    }

    override suspend fun archivedSessions(): Result<List<RoomProfile>> {
        val rest = rest ?: return Result.failure(IllegalStateException("gateway not connected"))
        return rest.sessions(limit = 100, excludeSources = listOf(CRON_SOURCE), archived = "only")
            .map { rows -> rows.map(::toProfile) }
    }

    override suspend fun renameSession(sessionId: String, title: String): Result<Unit> =
        (rest?.patchSession(sessionId, title = title, profile = profileFor(sessionId)) ?: Result.failure(IllegalStateException("gateway not connected")))
            .onSuccess { refreshSessions() }

    override suspend fun deleteSession(sessionId: String): Result<Unit> = runCatching {
        val rest = rest ?: error("gateway not connected")
        rest.deleteSession(sessionId, profile = profileFor(sessionId)).getOrThrow()
        // Drop any live mapping + store; then re-pull the list so the row leaves the drawer.
        _pendingNew.value = _pendingNew.value.filterNot { it.id == sessionId }
        forgetProfile(sessionId)
        storedToLive.remove(sessionId)?.let { liveToStored.remove(it) }
        stores.remove(sessionId)
        refreshSessions()
    }

    override suspend fun searchSessions(query: String, limit: Int): Result<List<SessionSearchHit>> =
        (rest?.searchSessions(query, limit) ?: Result.failure(IllegalStateException("gateway not connected")))
            .map { hits ->
                hits.map { SessionSearchHit(it.sessionId, it.title, it.snippet, it.role, it.lastActive) }
            }

    // ---- busy-turn inputs (C6: steer / queue) ---------------------------------------

    override suspend fun modelOptions(sessionId: String): Result<chat.keryx.core.model.ModelCatalog> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val live = attach(sessionId)
        // Long-handler pool on the gateway (pricing, tier, custom-endpoint probes): seconds.
        // explicit_only is the desktop picker's dialect: rows the user signed into or
        // configured in Hermes. Without it the gateway also lists providers it borrows
        // ambient credentials for (a `gh` CLI token seeding Copilot) — routes nobody chose.
        val res = rpc.request("model.options", buildJsonObject {
            put("session_id", JsonPrimitive(live))
            put("explicit_only", JsonPrimitive(true))
            put("include_unconfigured", JsonPrimitive(false))
            put("refresh", JsonPrimitive(false))
        }, timeoutMs = 45_000)
        chat.keryx.core.model.ModelCatalog.parse(res)
    }

    override suspend fun selectModel(
        sessionId: String,
        model: String,
        provider: String?,
        confirm: Boolean,
        global: Boolean,
    ): Result<chat.keryx.core.model.ModelSwitchOutcome> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val live = attach(sessionId)
        // There is no model.set — the setter is config.set with the raw /model grammar.
        // `--global` writes config.yaml AND switches this live session in the same call (the
        // gateway's one durable authority for a global pick); `--session` touches neither.
        val value = buildString {
            append(model)
            if (!provider.isNullOrBlank()) append(" --provider ").append(provider)
            append(if (global) " --global" else " --session")
        }
        val out = try {
            chat.keryx.core.model.ModelSwitchOutcome.parse(rpc.request("config.set", buildJsonObject {
                put("key", JsonPrimitive("model"))
                put("value", JsonPrimitive(value))
                put("session_id", JsonPrimitive(live))
                put("confirm_expensive_model", JsonPrimitive(confirm))
            }, timeoutMs = 60_000))
        } catch (e: GatewayRpc.RpcException) {
            // Hermes 1.0 refuses a model write for the chats it owns: the pick is the fenced
            // `session.mutate {operation: model}`, which applies to this chat only.
            if ("use_session_mutation_model" !in e.message.orEmpty()) throw e
            mutateModel(rpc, sessionId, live, model, provider, confirm)
        }
        // The pill reads this session's meta, and the meta was seeded from the resume — the
        // model the session had BEFORE this switch. Nothing rewrote it on an applied switch,
        // so a fresh chat carried on wearing the gateway default while the sticky pick ran
        // its turns (device, 2026-09-23: "it showed qwen, then used grok"). A deferred switch
        // is still the next turn's model, so it counts; only a refusal-pending-confirm does not.
        if (!out.confirmRequired) {
            val flow = meta(sessionId)
            flow.value = flow.value.copy(model = out.model.ifBlank { model })
        }
        out
    }

    /**
     * Hermes 1.0 history and settings edits: one fenced `session.mutate` (branch, rewind,
     * compress, workspace). The fence is read over REST first; one revision conflict is answered
     * with a fresh read. Used where 1.0 removed the old method (-32601 unknown_method).
     */
    private suspend fun fencedMutate(
        sessionId: String,
        operation: String,
        payload: kotlinx.serialization.json.JsonObject,
        timeoutMs: Long = 60_000,
    ): kotlinx.serialization.json.JsonObject {
        val rpc = rpc ?: error("gateway not connected")
        val client = rest ?: error("gateway not connected")
        val stored = forwarded(sessionId)
        val live = attach(stored)
        var attempt = 0
        while (true) {
            val id = client.mutationIdentity(stored, profileFor(stored)).getOrThrow()
                ?: error("this Hermes gave no fence for session.mutate")
            try {
                return rpc.request("session.mutate", buildJsonObject {
                    put("session_id", JsonPrimitive(live))
                    put("request_id", JsonPrimitive(id.requestId))
                    put("expected_revision", JsonPrimitive(id.revision))
                    id.generation?.let { put("expected_generation", JsonPrimitive(it)) }
                    put("operation", JsonPrimitive(operation))
                    put("payload", payload)
                }, timeoutMs = timeoutMs)
            } catch (e: GatewayRpc.RpcException) {
                val m = e.message.orEmpty()
                if (attempt++ == 0 && ("revision_conflict" in m || "stale_generation" in m)) continue
                // The chat's folder was moved or deleted: say so in the words a failed turn uses.
                if ("workspace_unavailable" in m) error(
                    chat.keryx.app.KeryxText.get(chat.keryx.app.R.string.h1_err_workspace_missing_title) + ". " +
                        chat.keryx.app.KeryxText.get(chat.keryx.app.R.string.h1_err_workspace_missing_body))
                throw e
            }
        }
    }

    /** Hermes 1.0 removed this method: answer it with the 1.0 way instead. */
    private val Throwable.methodGone: Boolean
        get() = this is GatewayRpc.RpcException && code == -32601

    /** Hermes 1.0's confirm tokens for an expensive pick, keyed by chat, model and provider. */
    private val modelConfirmTokens = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * Hermes 1.0 model pick: `session.mutate` fenced by the chat's revision and generation. An
     * expensive model is refused once with a `confirm` token bound to that exact switch; the
     * picker's confirm sends it back. One revision conflict is answered by a fresh snapshot.
     */
    private suspend fun mutateModel(
        rpc: GatewayRpc,
        sessionId: String,
        live: String,
        model: String,
        provider: String?,
        confirm: Boolean,
    ): chat.keryx.core.model.ModelSwitchOutcome {
        val stored = forwarded(sessionId)
        val client = rest ?: error("gateway not connected")
        val key = "$stored|$model|${provider.orEmpty()}"
        var attempt = 0
        var autoConfirm = false
        while (true) {
            val id = client.mutationIdentity(stored, profileFor(stored)).getOrThrow()
                ?: error("this Hermes switches models only through session.mutate, and gave no fence for it")
            val res = try {
                rpc.request("session.mutate", buildJsonObject {
                    put("session_id", JsonPrimitive(live))
                    put("request_id", JsonPrimitive(id.requestId))
                    put("expected_revision", JsonPrimitive(id.revision))
                    id.generation?.let { put("expected_generation", JsonPrimitive(it)) }
                    put("operation", JsonPrimitive("model"))
                    put("payload", buildJsonObject {
                        put("model", JsonPrimitive(model))
                        provider?.takeIf { it.isNotBlank() }?.let { put("provider", JsonPrimitive(it)) }
                        if (confirm || autoConfirm) modelConfirmTokens[key]?.let { put("confirm", JsonPrimitive(it)) }
                    })
                }, timeoutMs = 60_000)
            } catch (e: GatewayRpc.RpcException) {
                val m = e.message.orEmpty()
                if (attempt++ == 0 && ("revision_conflict" in m || "stale_generation" in m)) continue
                throw e
            }
            fun s(k: String) = res[k]?.primitiveOrNull?.contentOrNull.orEmpty()
            if (res["confirm_required"]?.primitiveOrNull?.booleanOrNull == true) {
                s("confirm").takeIf { it.isNotBlank() }?.let { modelConfirmTokens[key] = it }
                // Only a switch in a chat already past Hermes's context threshold
                // (model.switch_context_confirm_tokens: the whole chat is re-read uncached on the
                // new model) is worth a question. Cost and data-policy notes are confirmed here:
                // picking the model is the decision.
                val kinds = (res["warnings"] as? kotlinx.serialization.json.JsonArray).orEmpty()
                    .mapNotNull { (it as? kotlinx.serialization.json.JsonObject)?.get("kind")?.primitiveOrNull?.contentOrNull }
                if (!confirm && !autoConfirm && "context_cache" !in kinds && modelConfirmTokens[key] != null) {
                    autoConfirm = true
                    continue
                }
                return chat.keryx.core.model.ModelSwitchOutcome(
                    model = s("target_model").ifBlank { model }, scope = "session", deferred = false,
                    confirmRequired = true, message = s("confirm_message"),
                )
            }
            modelConfirmTokens.remove(key)
            return chat.keryx.core.model.ModelSwitchOutcome(
                model = s("model").ifBlank { model }, scope = "session", deferred = false,
                confirmRequired = false, message = "",
            )
        }
    }

    // The Shipyard moved off this seam to ShipyardRest (Hermes Link base) — this door's
    // REST base never mounts the git routes (2.6.0 device walk, 08-31).

    // ---- Projects (harvested from Talaria 08-28; shapes fixture-captured live 08-15) ----
    // A mid-turn session refuses a move server-side (4009) rather than yanking the
    // workspace out from under its tools.

    override suspend fun projectsTree() = projects.tree()
    override suspend fun projectSessions(projectId: String) = projects.sessions(projectId)
    override suspend fun projectsCatalog() = projects.catalog()
    override suspend fun createProject(name: String, folderPath: String?) = projects.create(name, folderPath)
    override suspend fun deleteProject(projectId: String) = projects.delete(projectId)
    override suspend fun archiveProject(projectId: String, restore: Boolean) = projects.archive(projectId, restore)
    override suspend fun listFolders(query: String) = projects.listFolders(query)
    override suspend fun folderExists(path: String) = projects.folderExists(path)

    /** Stock `POST /api/files/mkdir` (parents too; an existing folder is fine). */
    override suspend fun makeFolder(path: String): Result<Unit> = runCatching {
        val client = rest ?: error("gateway not connected")
        val body = buildJsonObject { put("path", JsonPrimitive(path.trim())) }.toString()
        client.call("POST", "/api/files/mkdir", body).getOrThrow()
        Unit
    }
    override suspend fun moveSessionToProject(sessionId: String, cwd: String): Result<Unit> =
        projects.moveSession(sessionId, cwd).recoverCatching { e ->
            // Hermes 1.0 removed session.workspace.move: the move is a fenced workspace edit.
            if (!e.methodGone) throw e
            fencedMutate(sessionId, "workspace", buildJsonObject { put("cwd", JsonPrimitive(cwd)) })
            refreshSessions()
        }

    override suspend fun createSessionIn(title: String?, cwd: String): Result<String> =
        createSession(title?.ifBlank { null }, cwd)

    /** Whether the gateway still has [sessionId] (one small row; any failure reads as no). */
    suspend fun sessionExists(sessionId: String): Boolean =
        rest?.sessionPulse(sessionId, profileFor(sessionId))?.isSuccess == true

    override fun adoptSession(sessionId: String, title: String) {
        if (_pendingNew.value.any { it.id == sessionId }) return
        _pendingNew.value = _pendingNew.value + RoomProfile(
            id = sessionId,
            name = title.ifBlank { "Session" },
            type = RoomType.DIRECT_MESSAGE,
            timestamp = System.currentTimeMillis(),
            // An adopted row wears the source the GATEWAY gave the session, not a blank one.
            // The roster's own page is already cron-free ([CRON_SOURCE] is excluded server
            // side), so a scheduled run only ever reaches the drawer by being adopted — and
            // a row with no source reads as a conversation, which is how reading one report
            // put it in the session list and left it there for the rest of the process life.
            source = adoptedSource(sessionId),
        )
    }

    /**
     * What the gateway calls the session being adopted, as far as this transport can tell.
     * The cron page ([_cronRows], server truth) is the only thing asked: every door into a
     * run — the drawer's tile, the Runs place, a notification tap, a project drill-in —
     * adopts through here, so recognising the run once beats stamping it at four call sites.
     * A miss (the cron page has not landed yet on a cold start, or the run is newer than the
     * last pull) is corrected by the next [refreshSessions].
     */
    private fun adoptedSource(sessionId: String): String =
        if (sessionId !in _joinedCron.value && _cronRows.value.any { it.id == sessionId }) CRON_SOURCE
        else ""

    /**
     * You sent into [sessionId]: if the gateway calls it a scheduled run, the session list
     * carries it from now on — you are talking to it, and the reason a run is kept out of
     * that list (a report is machinery you read in the Runs door) stopped being true the
     * moment you answered.
     *
     * Asked of the same oracle [adoptedSource] uses — the cron page — so the promotion covers
     * exactly the rows the hiding covers: a run too old to be on that page was never stamped
     * cron and was never hidden, and must not be written into the ledger either.
     *
     * Whether a slash verb counts is deliberate: it does. `/compress` or `/model` in a run is
     * work you are doing in that session, not a report you glanced at.
     */
    private fun joinCronRun(sessionId: String) {
        if (sessionId in _joinedCron.value) return
        if (_cronRows.value.none { it.id == sessionId }) return
        val next = _joinedCron.value + sessionId
        _joinedCron.value = next
        settings.joinedCronSessions = next
        // The adopted row is a conversation row as of now — the list must not wait on a pull.
        _pendingNew.value = _pendingNew.value.map {
            if (it.id == sessionId && it.source == CRON_SOURCE) it.copy(source = "") else it
        }
    }

    // ---- Bot Mode (2.8) -----------------------------------------------------------------

    override suspend fun botRoster(): Result<chat.keryx.core.model.BotRosterSnapshot> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        // Per-profile skill walks on the gateway side — a slow-ish call, so callers poll it
        // on a place's cadence, never per keystroke.
        val res = rpc.request("profiles.list", buildJsonObject {}, timeoutMs = 45_000)
        chat.keryx.core.model.BotsJson.snapshot(res, System.currentTimeMillis()).also { snap ->
            _agents.value = snap.bots
            // Every known Bot Chat names its store from here on, relaunch included — not
            // only the ones this process happened to open by tapping a bot.
            snap.bots.forEach { bot ->
                bot.canonical?.let { c -> registerProfile(c.id, bot); registerProfile(c.openId, bot) }
            }
        }
    }

    /** The last roster anyone fetched — the shade names a session's agent from it. */
    private val _agents = MutableStateFlow<List<chat.keryx.core.model.BotProfile>>(emptyList())
    fun agents(): StateFlow<List<chat.keryx.core.model.BotProfile>> = _agents

    /** The profile agent behind [storedId] as this install named it, or null if not known yet. */
    fun agentFor(storedId: String): chat.keryx.core.model.BotProfile? =
        chat.keryx.core.model.BotRoster.agentFor(_agents.value, profileFor(storedId))

    /** Name the profile on the wire only when it is not the launch profile's own. */
    private fun JsonObjectBuilder.putProfile(bot: chat.keryx.core.model.BotProfile) {
        if (!bot.isDefault) put("profile", JsonPrimitive(bot.name))
    }

    /** Remember which store holds [storedId] so every later call names it. */
    private fun registerProfile(storedId: String, bot: chat.keryx.core.model.BotProfile) {
        if (!bot.isDefault) rememberProfile(storedId, bot.name)
    }

    override suspend fun openBotChat(
        bot: chat.keryx.core.model.BotProfile,
        kickoff: Boolean,
    ): Result<chat.keryx.core.model.BotChatRef> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        // THE identity lookup: the profile's session titled exactly "Bot Chat", hidden rows
        // included (canonical chats are born hidden). The gateway answers this with an
        // indexed WHERE title = ? — window-free, so a busy profile cannot push its
        // forever-chat past a recency window. A failure here is an ERROR: a swallowed miss
        // would mint a second Bot Chat while the real one (data intact, hidden) still held
        // the title — the "my bot lost all context" report, avoided by construction.
        val listed = rpc.request("session.list", buildJsonObject {
            putProfile(bot)
            put("title", JsonPrimitive(chat.keryx.core.model.BotRoster.CANONICAL_TITLE))
            put("include_hidden", JsonPrimitive(true))
            put("limit", JsonPrimitive(50))
        })
        if (listed["sessions"] !is kotlinx.serialization.json.JsonArray) {
            error("could not check ${bot.label}'s Bot Chat registry — not starting a new chat")
        }
        chat.keryx.core.model.BotsJson.canonicalFromList(listed)?.let { found ->
            registerProfile(found.id, bot)
            registerProfile(found.openId, bot)
            return@runCatching found
        }
        // A genuine miss: mint the ONE forever chat. Hidden from the global list at birth;
        // follow_profile_config so a resume never restores a stale model pin from the row.
        val created = createSessionNamed(rpc, buildJsonObject {
            putProfile(bot)
            put("title", JsonPrimitive(chat.keryx.core.model.BotRoster.CANONICAL_TITLE))
            put("hidden", JsonPrimitive(true))
            put("follow_profile_config", JsonPrimitive(true))
            // No `cols`: Hermes 1.0's create refuses it (4001 invalid_params). Resume still takes it.
        })
        val live = created["session_id"]?.primitiveOrNull?.contentOrNull ?: error("create returned no sid")
        val stored = created["stored_session_id"]?.primitiveOrNull?.contentOrNull ?: live
        storedToLive[stored] = live
        liveToStored[live] = stored
        showReasoningOn(live)
        registerProfile(stored, bot)
        // session.create is lazy — no DB row until the first prompt — and the auto-titler can
        // beat the deferred title. Writing the title NOW materializes the row under the
        // canonical name, so a second tap during the intro turn adopts it instead of
        // minting a twin. "already in use" means another writer won the race: adopt theirs.
        val titled = runCatching {
            rpc.request("session.title", buildJsonObject {
                put("session_id", JsonPrimitive(live))
                put("title", JsonPrimitive(chat.keryx.core.model.BotRoster.CANONICAL_TITLE))
            })
        }
        titled.exceptionOrNull()?.let { e ->
            if (e.message?.contains("already in use", ignoreCase = true) == true) {
                val again = rpc.request("session.list", buildJsonObject {
                    putProfile(bot)
                    put("title", JsonPrimitive(chat.keryx.core.model.BotRoster.CANONICAL_TITLE))
                    put("include_hidden", JsonPrimitive(true))
                })
                chat.keryx.core.model.BotsJson.canonicalFromList(again)?.let { winner ->
                    registerProfile(winner.id, bot); registerProfile(winner.openId, bot)
                    return@runCatching winner
                }
            }
        }
        store(stored).hydrated = true // nothing to hydrate yet; the intro turn streams in live
        // Only a bot just made says hello. Opening a bot's chat from its face never sends
        // anything (owner, 12-11): a failed title write used to fire the hello too, so a tap
        // on a bot with no chat yet spoke for you. Hermes 1.0 keeps the row from the create's
        // own title, so the hello isn't needed to hold it.
        if (kickoff) {
            // A refused hello takes its bubble with it: left behind, it read as the bot
            // working on an answer that was never coming.
            val echo = synchronized(pumpLock) { store(stored).localUserMessage(chat.keryx.core.model.BotRoster.KICKOFF) }
            runCatching {
                rpc.request("prompt.submit", buildJsonObject {
                    put("session_id", JsonPrimitive(live))
                    put("text", JsonPrimitive(chat.keryx.core.model.BotRoster.KICKOFF))
                })
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                synchronized(pumpLock) { store(stored).dropLocal(echo) }
            }
        }
        chat.keryx.core.model.BotChatRef(id = stored, resolvedId = stored, lastActive = System.currentTimeMillis())
    }

    override suspend fun retireBotChat(bot: chat.keryx.core.model.BotProfile): Result<Unit> = runCatching {
        val rest = rest ?: error("gateway not connected")
        val ref = bot.canonical ?: error("${bot.label} has no Bot Chat yet")
        val profile = bot.name.takeIf { !bot.isDefault }
        // The gateway refuses to rename a HIDDEN canonical chat (its title is its identity), so
        // it is shown first, then renamed and archived in one PATCH (title applies before the
        // flags). Renamed rather than only archived: an archive is undone on the next lookup
        // when the chat's last end reads as an accident, which a long-lived Bot Chat's often does.
        rest.patchSession(ref.id, hidden = false, profile = profile).getOrThrow()
        // Titles are unique on the gateway. Stamped to the minute, a second fresh start inside
        // that minute asked for a title already taken and got a 400 (2.18 review); seconds make
        // that rare, and a numbered retry makes it impossible.
        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        var renamed: Result<Unit> = Result.failure(IllegalStateException("not tried"))
        for (suffix in listOf("", " (2)", " (3)")) {
            renamed = rest.patchSession(
                ref.id, title = chat.keryx.core.model.BotRoster.retiredTitle(stamp) + suffix, archived = true,
                profile = profile,
            ).map { }
            if (renamed.isSuccess) break
        }
        renamed.onFailure {
            // Put it back the way it was rather than leave the forever-chat visible in lists.
            rest.patchSession(ref.id, hidden = true, profile = profile)
        }.getOrThrow()
        refreshSessions()
    }

    override suspend fun botSessions(bot: chat.keryx.core.model.BotProfile): Result<chat.keryx.core.model.BotSessions> =
        runCatching {
            val rest = rest ?: error("gateway not connected")
            val profile = bot.name.takeIf { !bot.isDefault }
            // The listing hides hidden rows, so the Bot Chat itself never appears in [recent].
            val recent = rest.sessions(limit = 20, profile = profile).getOrThrow()
            val past = rest.sessions(limit = 50, profile = profile, archived = "only").getOrThrow()
                .filter { chat.keryx.core.model.BotRoster.isRetiredTitle(it.title) }
            chat.keryx.core.model.BotSessions(
                recent = recent.filter { !it.archived }.map(::toProfile),
                past = past.map(::toProfile),
            )
        }

    override fun adoptProfileSession(sessionId: String, profile: String?, title: String) {
        profile?.let { rememberProfile(sessionId, it) }
        adoptSession(sessionId, title)
    }

    // ---- Group chats (2.18) and bot profiles: see [GroupOps], [ProfileOps] ----------------

    override suspend fun groupRooms() = groupOps.rooms()
    override suspend fun createGroup(name: String, bots: List<chat.keryx.core.model.BotProfile>) =
        groupOps.create(name, bots)
    override suspend fun groupState(roomId: String) = groupOps.state(roomId)
    override suspend fun groupLog(roomId: String, sinceSeq: Long, limit: Int) = groupOps.log(roomId, sinceSeq, limit)
    override suspend fun sendToGroup(roomId: String, text: String, threadId: String, clientEventId: String) =
        groupOps.send(roomId, text, threadId, clientEventId)
    override suspend fun renameGroup(roomId: String, name: String) = groupOps.rename(roomId, name)
    override suspend fun stopGroup(roomId: String) = groupOps.stop(roomId)
    override suspend fun disbandGroup(roomId: String) = groupOps.disband(roomId)
    override suspend fun approveInGroup(roomId: String, approval: chat.keryx.core.model.GroupApproval, choice: String) =
        groupOps.approve(roomId, approval, choice)
    override suspend fun retryInGroup(roomId: String, taskId: String) = groupOps.retry(roomId, taskId)

    override suspend fun configureBot(name: String, meta: kotlinx.serialization.json.JsonObject?, description: String?) =
        profileOps.configure(name, meta, description)
    override suspend fun createBot(name: String, description: String?, cloneFrom: String?) =
        profileOps.create(name, description, cloneFrom)
    override suspend fun botAvatar(name: String) = profileOps.avatar(name)
    override suspend fun setBotAvatar(name: String, image: ByteArray?) = profileOps.setAvatar(name, image)
    override suspend fun petGallery() = profileOps.petGallery()
    override suspend fun petThumb(slug: String, url: String) = profileOps.petThumb(slug, url)

    suspend fun steerTurn(sessionId: String, text: String): Result<Boolean> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val live = attach(sessionId)
        // session.steer lands the text on the LAST tool result of the next tool batch —
        // no interrupt, no new turn, no alternation violation (mirrors AIAgent.steer()).
        val res = withGeneration(sessionId) { gen ->
            rpc.request("session.steer", buildJsonObject {
                put("session_id", JsonPrimitive(live))
                put("text", JsonPrimitive(text))
                gen?.let { put("execution_generation", JsonPrimitive(it)) }
            })
        }
        val accepted = res.strOrNull("status") == "queued"
        if (accepted) {
            // The gateway records the correction on the inflight turn server-side; echo it
            // locally the same way slash sends do, so the user sees their words land NOW.
            // Under the pump's lock, like every other store write: a delta publishing at the
            // same moment threw ConcurrentModification, and a steer the gateway had queued
            // reported failure (so it was sent again).
            synchronized(pumpLock) { store(sessionId).steered(text) }
        }
        accepted
    }

    /** False once this gateway has said it cannot redirect a live turn (2.16): the toggle goes. */
    private val _redirectAvailable = MutableStateFlow(true)
    fun redirectAvailable(): StateFlow<Boolean> = _redirectAvailable

    /**
     * Redirect the running turn (2.16): cancel the model call in flight and re-ask it with
     * [text] appended, keeping the work already done — where [steerTurn] waits for the next
     * tool result. 4010 / an unknown method answers [RedirectOutcome.UNSUPPORTED] and retires
     * the option for this gateway; the caller decides what the correction does instead.
     */
    suspend fun redirectTurn(sessionId: String, text: String): Result<chat.keryx.core.model.RedirectOutcome> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val live = attach(sessionId)
        val res = try {
            withGeneration(sessionId) { gen ->
                rpc.request("session.redirect", buildJsonObject {
                    put("session_id", JsonPrimitive(live))
                    put("text", JsonPrimitive(text))
                    gen?.let { put("execution_generation", JsonPrimitive(it)) }
                })
            }
        } catch (e: GatewayRpc.RpcException) {
            val never = chat.keryx.core.model.RedirectOutcome.ofErrorCode(e.code) ?: throw e
            _redirectAvailable.value = false
            return@runCatching never
        }
        val outcome = chat.keryx.core.model.RedirectOutcome.ofStatus(res.strOrNull("status"))
        // Under the pump lock: the re-asked call's first words may already be on the socket,
        // and the live turn's items are the pump's to touch.
        if (outcome == chat.keryx.core.model.RedirectOutcome.REDIRECTED) {
            synchronized(pumpLock) { store(sessionId).correction(text) }
        }
        outcome
    }

    suspend fun queuePrompt(sessionId: String, text: String): Result<Unit> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val live = attach(sessionId)
        // queued=true is load-bearing: a mid-turn prompt.submit WITHOUT it interrupts the
        // live turn by default (verified in methods_prompt.py) — the exact silent damage
        // this path exists to prevent.
        rpc.request("prompt.submit", buildJsonObject {
            put("session_id", JsonPrimitive(live))
            put("text", JsonPrimitive(text))
            put("queued", JsonPrimitive(true))
        }, timeoutMs = 30_000)
        Unit
    }

    // --- the crew (2.13): one helper at a time ---------------------------------------
    // The subagent RPCs are keyed by the PARENT's live sid plus the child's `subagent_id`
    // (the `Delegation.key` every subagent.* frame already carries). Authority is the
    // parent session's live transport slot at check time (`_subagent_transport_matches`):
    // a phone that resumed the parent holds it; a helper spawned by a turn another door
    // still owns answers `rejected`, and the UI says so rather than pretending.

    /**
     * The stored session a helper wrote, found through its parent: `session.transcript` with the
     * helper's `subagent_id` answers its `child_session_id` (Hermes 1.0). A helper rebuilt from
     * the background report after the chat was reopened carries its id but not its session, and
     * this is how its sheet still opens onto what it did (device, beta.38).
     */
    suspend fun childSessionOf(parentStoredId: String, subagentId: String): String? =
        askChildSession(parentStoredId, subagentId)
            // The gateway answers only for a chat it holds open (a child read never opens one), and
            // the Crew page asks about chats this phone may not have touched: open it, ask again.
            ?: runCatching { attach(parentStoredId) }.getOrNull()?.let { askChildSession(parentStoredId, subagentId) }

    private suspend fun askChildSession(parentStoredId: String, subagentId: String): String? = runCatching {
        val rpc = rpc ?: return null
        val res = rpc.request("session.transcript", buildJsonObject {
            put("session_id", JsonPrimitive(parentStoredId))
            put("subagent_id", JsonPrimitive(subagentId))
            put("limit", JsonPrimitive(1))
        }, timeoutMs = 20_000)
        (res["child_session_id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /** Queue a note into one flying helper. `true` = queued (not "delivered": a child past
     *  its last tool batch never reads it — the gateway flags `missed_steer` on the parent). */
    suspend fun steerCrew(sessionId: String, subagentId: String, text: String): Result<Boolean> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val live = attach(sessionId)
        val res = rpc.request("subagent.steer", buildJsonObject {
            put("session_id", JsonPrimitive(live))
            put("subagent_id", JsonPrimitive(subagentId))
            put("text", JsonPrimitive(text))
        })
        res.strOrNull("status") == "queued"
    }

    /** Stop ONE helper (cooperative hard interrupt of that child alone; the parent turn and
     *  its other helpers go on). `true` = the gateway found a live agent to stop. */
    suspend fun stopCrew(sessionId: String, subagentId: String): Result<Boolean> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val live = attach(sessionId)
        val res = rpc.request("subagent.interrupt", buildJsonObject {
            put("session_id", JsonPrimitive(live))
            put("subagent_id", JsonPrimitive(subagentId))
        })
        res["found"]?.primitiveOrNull?.booleanOrNull == true
    }

    /** The last 16 KiB of a helper's live transcript — what it did before this window
     *  opened. Empty when the gateway has no file for it (a child that just started, or
     *  one that already cleaned up). */
    suspend fun crewTail(sessionId: String, subagentId: String): Result<String> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val live = attach(sessionId)
        val res = rpc.request("subagent.tail", buildJsonObject {
            put("session_id", JsonPrimitive(live))
            put("subagent_id", JsonPrimitive(subagentId))
        })
        if (res["available"]?.primitiveOrNull?.booleanOrNull == true) res.strOrNull("text").orEmpty() else ""
    }

    // --- the crew, read from the gateway (3.2) --------------------------------------------
    // Until 3.2 a helper existed on this phone only if its `subagent.*` frames arrived here.
    // Hermes 1.0 answers for itself: `subagent.list` (one attached chat), `subagent.roster`
    // (every conversation of a profile, nothing attached) and `delegation.status` (a profile's
    // whole crew, the spawn pause and the limits).

    /** Fold the gateway's account of [storedId]'s helpers into its store. Quiet on failure:
     *  an older gateway without `subagent.list`, or a chat another door holds, just keeps the
     *  wings the frames built. */
    private suspend fun rehydrateCrew(live: String, storedId: String) {
        val rpc = rpc ?: return
        val res = runCatching {
            rpc.request("subagent.list", buildJsonObject { put("session_id", JsonPrimitive(live)) }, timeoutMs = 10_000)
        }.getOrElse { e ->
            android.util.Log.i("KeryxGw", "subagent.list skipped for ${storedId.take(8)}: ${e.message?.take(80)}")
            return
        }
        val snap = chat.keryx.core.protocol.CrewWire.snapshot(res)
        if (snap.live.isEmpty() && snap.failed.isEmpty() && stores[storedId]?.hasFlyingWings != true) return
        synchronized(pumpLock) { store(storedId).rehydrateCrew(snap.live, snap.failed) }
        if (snap.live.isNotEmpty()) scheduleCrewPoll()
    }

    /** Live helpers per conversation, keyed by STORED session id; only conversations with
     *  something out appear. Across every profile this install knows. */
    fun crewRoster(): StateFlow<Map<String, chat.keryx.core.model.CrewRosterEntry>> = _crewRoster

    /** The launch profile (null) plus every other profile a known session or bot lives on. */
    private fun crewProfiles(): Set<String?> = buildSet {
        add(null)
        addAll(profileOf.values)
        _agents.value.filterNot { it.isDefault }.forEach { add(it.name) }
    }


    /**
     * Re-read the roster for every profile. One small read per profile; a profile that refuses
     * (an older gateway, a profile this socket may not see) is skipped, not fatal. While any
     * helper is out it schedules the next read itself — and only then, so a quiet install
     * polls nothing at all.
     */
    suspend fun refreshCrewRoster(): Result<Map<String, chat.keryx.core.model.CrewRosterEntry>> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val merged = HashMap<String, chat.keryx.core.model.CrewRosterEntry>()
        var answered = false
        for (profile in crewProfiles()) {
            val res = runCatching {
                rpc.request("subagent.roster", buildJsonObject {
                    profile?.let { put("profile", JsonPrimitive(it)) }
                }, timeoutMs = 10_000)
            }.getOrNull() ?: continue
            answered = true
            chat.keryx.core.protocol.CrewWire.roster(res).values.forEach { e ->
                val id = forwarded(e.sessionId)
                merged[id] = e.copy(sessionId = id)
            }
        }
        if (answered) _crewRoster.value = merged
        if (merged.values.any { it.helpers > 0 } || stores.values.any { it.hasFlyingWings }) scheduleCrewPoll()
        merged
    }

    /** A helper went out or came back: one roster read shortly, however many frames said so. */
    private fun nudgeCrewRoster() {
        if (!foreground.value || !crewNudged.compareAndSet(false, true)) return
        scope.launch {
            delay(CREW_NUDGE_MS)
            crewNudged.set(false)
            refreshCrewRoster()
        }
    }

    /** The next roster read while helpers are out: every [CREW_POLL_MS], on screen only. Off
     *  screen it waits for the user to come back rather than reading for nobody. */
    private fun scheduleCrewPoll() {
        if (crewPollJob?.isActive == true) return
        crewPollJob = scope.launch {
            delay(CREW_POLL_MS)
            foreground.first { it }
            crewPollJob = null
            refreshCrewRoster()
        }
    }

    /** A profile's whole crew (`delegation.status`): who is out, the pause, the limits.
     *  [profile] null = the launch profile. */
    suspend fun crewStatus(profile: String?): Result<chat.keryx.core.model.CrewState> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val res = rpc.request("delegation.status", buildJsonObject {
            profile?.let { put("profile", JsonPrimitive(it)) }
        }, timeoutMs = 10_000)
        chat.keryx.core.protocol.CrewWire.status(res, profile)
    }

    /** Hold (or release) NEW helpers for a profile; the running ones finish their work. The
     *  gateway's answer is the new state. */
    suspend fun pauseCrew(profile: String?, paused: Boolean): Result<Boolean> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val res = rpc.request("delegation.pause", buildJsonObject {
            put("paused", JsonPrimitive(paused))
            profile?.let { put("profile", JsonPrimitive(it)) }
        }, timeoutMs = 10_000)
        res["paused"]?.primitiveOrNull?.booleanOrNull ?: paused
    }

    /**
     * Follow up a FINISHED helper. Hermes has no gateway verb for it — continuing is the
     * agent's own `delegate_task(action='continue')` — so the parent chat is asked in words
     * ([chat.keryx.core.protocol.CrewWire.followUpPrompt]) and the helper reruns on its own
     * conversation, landing again under its own id. Queued, so a turn already running there is
     * never interrupted by it; like any queued message it shows in the chat when it runs.
     */
    suspend fun continueCrew(
        sessionId: String, subagentId: String, goal: String, message: String,
    ): Result<Unit> =
        queuePrompt(sessionId, chat.keryx.core.protocol.CrewWire.followUpPrompt(subagentId, goal, message))
            .onSuccess {
                val stored = liveToStored[sessionId] ?: sessionId
                synchronized(pumpLock) { store(stored).markFollowUp(subagentId) }
            }

    /**
     * What a console verb means for the crew, after slash.exec has answered it.
     *
     * Live `subagent.*` frames reach this session off-turn too (`tool_progress._progress_subagent`
     * emits on the parent sid with or without a turn), so a `/review` reviewer flies on its own.
     * This is the insurance and the bookkeeping around that:
     * - `review`: read the chat's helpers back once (the reviewer is owner-bound, so
     *   `subagent.list` names it) and the roster, in case a frame was missed.
     * - `stop`: Hermes stopped this chat's background helpers — the list says who is left.
     * - `pause`: Hermes' global emergency stop (`agent.estop`), NOT `delegation.pause`: it holds
     *   new turns everywhere, so the counts are re-read and the Crew view is told.
     * - `agents`: its text already printed; the counts are refreshed so the views agree with it.
     * - `refine`: the background memory/skills review — followed as a helper until its
     *   `review.summary` arrives (unless Hermes refused to start it).
     */
    private fun afterCrewCommand(verb: String, live: String, storedId: String, output: String) {
        when (verb) {
            "refine" -> {
                // Started is the one answer that begins "⚗ Reviewing this conversation in the
                // background" (`methods_slash._format_live_refine_output`); every refusal is
                // plain words. A compute-host session's answer is passed through as is.
                if (output.trimStart().startsWith("⚗")) synchronized(pumpLock) {
                    store(storedId).delegation("refine-${System.currentTimeMillis()}") {
                        it.copy(
                            goal = chat.keryx.app.KeryxText.get(chat.keryx.app.R.string.app_helper_refine_goal),
                            state = chat.keryx.core.model.DelegationState.RUNNING,
                            origin = chat.keryx.core.model.HelperOrigin.REFINE,
                            startedAtMs = System.currentTimeMillis(),
                        )
                    }
                }
            }
            "review", "stop", "pause", "agents" -> scope.launch {
                if (verb != "pause") rehydrateCrew(live, storedId)
                refreshCrewRoster()
                _crewChanged.tryEmit(Unit)
            }
        }
    }

    /**
     * Raw JSON-RPC passthrough for the wake lease (`wake.start/stop/pause/resume/status/feed`).
     * The lease is TRANSPORT-bound on the server (owner = this socket), which is why the ear
     * controller must ride the repository's one socket rather than dial its own: a second
     * socket would be a second owner. Throws when the socket is down.
     */
    suspend fun gatewayRequest(
        method: String,
        params: kotlinx.serialization.json.JsonObject = kotlinx.serialization.json.JsonObject(emptyMap()),
        timeoutMs: Long = 30_000,
    ): kotlinx.serialization.json.JsonObject {
        val rpc = rpc ?: error("gateway not connected")
        return rpc.request(method, params, timeoutMs)
    }

    // Reasoning effort (config key `reasoning`) — desktop's model-menu wire, probed live:
    // `config.get` answers {value, display} and resolves the SESSION's override before the
    // profile default when a session_id rides along; `config.set` echoes the authoritative
    // value and rejects an unknown level with 4002 rather than landing it silently.
    //
    // ⚠️ The session id on this wire is the LIVE sid (`_sessions[…]` on the gateway), not the
    // stored one — so it goes through attach() like every other session-scoped call.
    /**
     * Ask the gateway to stream this chat's thinking (3.2). Hermes 1.0 streams `reasoning.delta`
     * only for a chat whose own display flag is set, or one launched from its own TUI or desktop
     * app (`gateway/local_viewer_events.py` `launch_shows_reasoning`); a chat Keryx opens is
     * neither, so the thinking was saved but never reached the phone while the agent worked.
     * This is the stock per-chat `/reasoning show` (`config.set` key `show_reasoning`). Older
     * gateways answer it with an error or ignore it; either way nothing else changes.
     */
    /** Titles for chats made untitled (see [createSession]), applied by the fenced rename once the
     *  first message has made the row real: Hermes 1.0 has no `session.title`, and its rename
     *  needs a stored row and revision to fence against. */
    private val pendingTitles = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun applyPendingTitle(stored: String) {
        val title = pendingTitles.remove(stored) ?: return
        scope.launch {
            // The row lands with the prompt; give the store a beat before fencing on it.
            for (attempt in 0 until 3) {
                delay(1_500L * (attempt + 1))
                if (renameSession(stored, title).isSuccess) return@launch
            }
        }
    }

    private fun showReasoningOn(live: String) {
        val rpc = rpc ?: return
        scope.launch {
            runCatching {
                rpc.request("config.set", buildJsonObject {
                    put("session_id", JsonPrimitive(live))
                    put("key", JsonPrimitive("show_reasoning"))
                    put("value", JsonPrimitive("on"))
                }, timeoutMs = 10_000)
            }
        }
    }

    suspend fun reasoningEffort(sessionId: String?): Result<String> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val res = rpc.request("config.get", buildJsonObject {
            put("key", JsonPrimitive("reasoning"))
            sessionId?.takeIf { it.isNotBlank() }?.let { put("session_id", JsonPrimitive(attach(it))) }
        })
        res.strOrNull("value").orEmpty().trim().lowercase()
    }

    suspend fun setReasoningEffort(
        sessionId: String?,
        effort: String,
        global: Boolean,
    ): Result<String> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val res = rpc.request("config.set", buildJsonObject {
            put("key", JsonPrimitive("reasoning"))
            put("value", JsonPrimitive(effort))
            // Scope is decided by what we send: a session id makes it session-scoped, and
            // `scope: global` overrides that to write config.yaml. Sending the session id even
            // for a global write is what desktop does — the live agent adopts the level in the
            // same call instead of waiting for the next session.
            sessionId?.takeIf { it.isNotBlank() }?.let { put("session_id", JsonPrimitive(attach(it))) }
            if (global) put("scope", JsonPrimitive("global"))
        })
        res.strOrNull("value").orEmpty().trim().lowercase()
    }

    /** String-ish field reader: JSON booleans/numbers arrive as primitives too. */
    private fun kotlinx.serialization.json.JsonObject.strOrNull(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    // --- session rotation (compaction fork) ------------------------------------------

    /** Turn-fatal errors whose text says the model refused the reasoning level. */
    private val _reasoningRejections = MutableSharedFlow<String>(extraBufferCapacity = 4)

    fun reasoningRejections(): Flow<String> = _reasoningRejections

    // A sink, not a bare SharedFlow: a reconnect replay emits a ring's worth at once and must
    // not drop the turn's End off a full buffer (see TurnEventSink).
    private val _turnEvents = TurnEventSink(capacity = 256)

    fun turnEvents(): Flow<chat.keryx.core.model.TurnEvent> = _turnEvents.events

    override fun turnEnds(): Flow<String> =
        turnEvents().filterIsInstance<chat.keryx.core.model.TurnEvent.End>().map { it.sessionId }

    // ---- Standing orders, asides, branches (2.16) -------------------------------------------

    private val controlFlows = java.util.concurrent.ConcurrentHashMap<String, MutableStateFlow<chat.keryx.core.model.SessionControl?>>()
    private fun controlFlow(id: String) = controlFlows.getOrPut(id) { MutableStateFlow(null) }

    /** The session's goal / loop / heartbeat, as the gateway last said; null = none or unknown. */
    fun sessionControl(sessionId: String): StateFlow<chat.keryx.core.model.SessionControl?> = controlFlow(sessionId)

    /** False once this gateway has said it has no `session.control.*` (the strip stays away). */
    @Volatile private var controlSupported = true

    /** Read the standing orders now (on open; the update event keeps them after that). */
    suspend fun readControl(sessionId: String): Result<Unit> = runCatching {
        if (!controlSupported) return@runCatching
        val rpc = rpc ?: return@runCatching
        val live = attach(sessionId)
        val res = try {
            rpc.request("session.control.read", buildJsonObject { put("session_id", JsonPrimitive(live)) })
        } catch (e: GatewayRpc.RpcException) {
            if (e.code == -32601) { controlSupported = false; return@runCatching }
            throw e
        }
        controlFlow(forwarded(sessionId)).value = chat.keryx.core.model.SessionControls.parse(res["control"])
    }

    /** One allowlisted `session.control` action ("goal.pause", "goal.clear", …). */
    suspend fun controlAction(sessionId: String, action: String): Result<Unit> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val live = attach(sessionId)
        val res = rpc.request("session.control", buildJsonObject {
            put("session_id", JsonPrimitive(live))
            put("action", JsonPrimitive(action))
        })
        (res["control"] as? kotlinx.serialization.json.JsonObject)?.let {
            controlFlow(forwarded(sessionId)).value = chat.keryx.core.model.SessionControls.parse(it)
        }
    }

    /**
     * One question to the agent behind [sessionId], in a hidden session of its own that is
     * closed and deleted once it answers ([OneShotAsk]): the chat's own history, list and
     * prompt cache are untouched. Returns the agent's reply text.
     */
    suspend fun askOnce(sessionId: String, text: String, timeoutMs: Long, readOnly: Set<String>): Result<String> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        OneShotAsk.ask(
            rpc, rest, profileFor(forwarded(sessionId)), text, timeoutMs, readOnly,
            title = "Keryx button draft " + java.util.UUID.randomUUID().toString().take(8),
        )
    }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }

    /** An aside's answer: [text] is the side agent's reply (or "error: …"). */
    data class AsideAnswer(val sessionId: String, val taskId: String, val question: String, val text: String)

    private val _asideAnswers = kotlinx.coroutines.flow.MutableSharedFlow<AsideAnswer>(extraBufferCapacity = 16)
    fun asideAnswers(): Flow<AsideAnswer> = _asideAnswers

    /**
     * Ask aside (`prompt.btw`): a side agent answers over a snapshot of the conversation; the
     * history, the turn in flight and the prompt cache are untouched. Returns the task id the
     * answer (`btw.complete`) will carry.
     */
    suspend fun askAside(sessionId: String, text: String): Result<String> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val live = attach(sessionId)
        val res = rpc.request("prompt.btw", buildJsonObject {
            put("session_id", JsonPrimitive(live))
            put("text", JsonPrimitive(text))
        })
        res.strOrNull("task_id") ?: error("no task id")
    }

    /**
     * Branch from a message (`session.branch {count}`): a new session holding the history up to
     * and including it. The whole history is paged in first, because the count runs from the
     * start. Returns (new stored id, title); the new live session is mapped so opening it does
     * not resume a second one.
     */
    suspend fun branchFrom(sessionId: String, messageId: String, content: String, mine: Boolean): Result<Pair<String, String>> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val storedId = forwarded(sessionId)
        val st = store(storedId)
        var pages = 0
        while (st.history.value.hasMore && pages++ < BRANCH_MAX_PAGES) {
            if (st.history.value.loading) { delay(150); continue }
            loadEarlier(storedId).getOrThrow()
        }
        var count = chat.keryx.core.model.BranchPoint.count(st.rowsSnapshot(), messageId, content, mine)
        if (count == null && messageId.startsWith("live-")) {
            // A row this process streamed: its persisted twin arrives with a re-read.
            synchronized(pumpLock) { st.clearLocal() }
            rehydrate(storedId, st)
            count = chat.keryx.core.model.BranchPoint.count(st.rowsSnapshot(), messageId, content, mine)
        }
        count ?: error("that message isn't saved yet — try again in a moment")
        val live = attach(storedId)
        val res = try {
            rpc.request("session.branch", buildJsonObject {
                put("session_id", JsonPrimitive(live))
                put("count", JsonPrimitive(count))
            })
        } catch (e: GatewayRpc.RpcException) {
            if (!e.methodGone) throw e
            // Hermes 1.0: a branch names the last row it keeps, not a count.
            val through = st.rowsSnapshot().filter(chat.keryx.core.model.BranchPoint::visible)
                .getOrNull(count - 1)?.id ?: error("that message isn't saved yet — try again in a moment")
            return@runCatching branchMutated(storedId, buildJsonObject {
                put("through_message_id", JsonPrimitive(through))
            })
        }
        val newLive = res.strOrNull("session_id") ?: error("branch returned no session")
        val newStored = res.strOrNull("stored_session_id") ?: error("branch returned no stored id")
        storedToLive[newStored] = newLive
        liveToStored[newLive] = newStored
        showReasoningOn(newLive)
        newStored to (res.strOrNull("title") ?: "Branch")
    }

    /** The whole conversation as a new session (`session.branch` with no count) — a typed
     *  `/branch [name]` (2.19). Returns (new stored id, title). */
    suspend fun branchWhole(sessionId: String, name: String): Result<Pair<String, String>> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val live = attach(forwarded(sessionId))
        val res = try {
            rpc.request("session.branch", buildJsonObject {
                put("session_id", JsonPrimitive(live))
                if (name.isNotBlank()) put("name", JsonPrimitive(name))
            })
        } catch (e: GatewayRpc.RpcException) {
            if (!e.methodGone) throw e
            return@runCatching branchMutated(forwarded(sessionId), buildJsonObject {
                if (name.isNotBlank()) put("title", JsonPrimitive(name))
            })
        }
        val newLive = res.strOrNull("session_id") ?: error("branch returned no session")
        val newStored = res.strOrNull("stored_session_id") ?: error("branch returned no stored id")
        storedToLive[newStored] = newLive
        liveToStored[newLive] = newStored
        showReasoningOn(newLive)
        newStored to (res.strOrNull("title") ?: "Branch")
    }

    /** A Hermes 1.0 branch (`session.mutate {operation: branch}`): (new stored id, title). */
    private suspend fun branchMutated(storedId: String, payload: kotlinx.serialization.json.JsonObject): Pair<String, String> {
        val res = fencedMutate(storedId, "branch", payload)
        val newId = res.strOrNull("branched_session_id") ?: error("branch returned no session")
        listRefresh.poke()
        return newId to (payload.strOrNull("title") ?: "Branch")
    }

    // ---- Honest tok/s (2.16) ---------------------------------------------------------------
    // Live: the streamed character rate, read with a chars-per-token ratio measured against the
    // gateway's own output counter on an earlier single-call turn (0 until then, and the live
    // label uses TokenRate's default ratio). Settled: the counter's move over the turn, over the time the
    // characters were flowing — real tokens, no estimate. See core TokenRate.

    @Volatile private var charsPerToken: Float = settings.charsPerToken
    private val liveRateFlows = java.util.concurrent.ConcurrentHashMap<String, MutableStateFlow<chat.keryx.core.model.LiveRate?>>()
    private fun liveRateFlow(id: String) = liveRateFlows.getOrPut(id) { MutableStateFlow(null) }

    /** The session's live rate while a turn streams; null between turns. */
    fun liveRate(sessionId: String): Flow<chat.keryx.core.model.LiveRate?> =
        rateWhileBusy(liveRateFlow(sessionId), _busyStored, sessionId)

    private val _turnRates = MutableStateFlow<Map<String, Double>>(emptyMap())
    /** Settled real tok/s by finished-turn message id and by [TokenRate.answerKey]. */
    val turnRates: StateFlow<Map<String, Double>> = _turnRates

    private fun rateTurnStart(store: SessionStore) {
        store.meter.reset()
        val m = meta(store.storedId).value
        store.baseOutput = m.outputTokens
        store.baseCalls = m.apiCalls
        store.turnUsedTools = false
        store.lastRatePublishAt = 0L
        liveRateFlow(store.storedId).value = null
    }

    private fun noteRate(store: SessionStore, chars: Int) {
        if (chars <= 0) return
        val now = System.currentTimeMillis()
        store.meter.onChars(chars, now)
        // A quarter second is plenty for a number read by eye, and keeps the flow quiet.
        if (now - store.lastRatePublishAt >= RATE_PUBLISH_MS) {
            store.lastRatePublishAt = now
            liveRateFlow(store.storedId).value = store.meter.sample(charsPerToken)
        }
    }

    private fun settleRate(store: SessionStore, messageId: String?, answer: String) {
        liveRateFlow(store.storedId).value = null
        val m = meta(store.storedId).value
        val base = store.baseOutput
        val out = m.outputTokens
        val tokens = if (base != null && out != null && out >= base) out - base else null
        val calls = store.baseCalls?.let { b -> m.apiCalls?.let { it - b } }
        // Calibrate and rate only a turn that was one model call: a tool loop's output count
        // includes tool-call arguments the stream never carried as text, which skews the ratio
        // and inflates the rate (3.0: ~140 tok/s shown for a ~48 tok/s brain).
        val single = chat.keryx.core.model.TokenRate.singleCall(calls, store.turnUsedTools)
        if (tokens != null && single) {
            val next = chat.keryx.core.model.TokenRate.calibrate(charsPerToken, store.meter.chars, tokens)
            if (next != charsPerToken) { charsPerToken = next; settings.charsPerToken = next }
        }
        (if (single) chat.keryx.core.model.TokenRate.settled(tokens, store.meter.activeMs) else null)?.let { tps ->
            val add = buildMap {
                messageId?.let { put(it, tps) }
                answer.takeIf { it.isNotBlank() }?.let {
                    put(chat.keryx.core.model.TokenRate.answerKey(store.storedId, it), tps)
                }
            }
            if (add.isNotEmpty()) _turnRates.value = (_turnRates.value + add).let { all ->
                if (all.size <= TURN_RATES_KEPT) all else all.entries.drop(all.size - TURN_RATES_KEPT).associate { it.toPair() }
            }
        }
        store.meter.reset(); store.baseOutput = null; store.baseCalls = null; store.turnUsedTools = false
    }

        /** (oldStoredId, newStoredId) each time compaction re-anchors a live session. */
    private val _sessionRotations = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 8)

    fun sessionRotations(): Flow<Pair<String, String>> = _sessionRotations

    /** new stored id → the parent it was forked from (notification baseline inheritance). */
    private val rotationOrigins = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun rotationOrigin(sessionId: String): String? = rotationOrigins[sessionId]

    /** Parent -> continuation, the reverse of [rotationOrigins]: where a rotated-out id went. */
    private val rotationForward = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** The session [sessionId] continues as today — itself unless compaction rotated it out. */
    fun forwarded(sessionId: String): String =
        chat.keryx.core.model.CompactionLineage.follow(sessionId) { rotationForward[it] }

    private fun maybeRotateStored(liveSid: String, newStored: String) {
        val old = liveToStored[liveSid] ?: return
        if (old == newStored) return
        liveToStored[liveSid] = newStored
        showReasoningOn(liveSid)
        storedToLive.remove(old)
        storedToLive[newStored] = liveSid
        rotationOrigins[newStored] = old
        rotationForward[old] = newStored
        // The continuation lives in the SAME profile's store. Without this a bot's chat that
        // compacted re-hydrated its tip from the launch profile's store — and found nothing.
        profileOf[old]?.let { rememberProfile(newStored, it) }
        // Carry live runtime state across; the transcript re-hydrates fresh under the new
        // id (REST serves the compaction summary + carried turns — exactly what happened).
        metaFlows[old]?.let { metaFlows.putIfAbsent(newStored, it) }
        // The cards, shade entry and busy mark follow the fork: a respond keyed to the dead
        // parent would resume a session the gateway forgot.
        asks.rotate(old, newStored)
        _runs.update { runs ->
            runs[old]?.let { run -> runs - old + (newStored to run.copy(sessionId = newStored)) } ?: runs
        }
        _busyStored.update { if (old in it) it - old + newStored else it }
        val oldStore = stores.remove(old)
        // Auto-compaction fires MID-TURN: the continuation store must know the agent is
        // still working, or the typing/working animation dies at the fork (device-caught).
        if (oldStore?.agentTyping?.value == true) store(newStored).agentTyping.value = true
        scope.launch { refreshSessions() }
        _sessionRotations.tryEmit(old to newStored)
        android.util.Log.i("KeryxGw", "session rotated (compaction): $old -> $newStored")
    }

    /**
     * Re-resolve a live sid's CURRENT stored id from `session.active_list` (rows carry
     * `id` = live sid, `session_key` = stored id).
     *
     * Auto-compaction inside a turn rotates the stored session and — unlike manual
     * /compress — emits NO `session.info`, so the client is never told (verified against
     * 0.20.1: the post-turn call site re-anchors then goes straight to message.complete).
     * Reconciling after each completed turn is the only honest way to notice.
     */
    private suspend fun reconcileStoredId(liveSid: String) {
        val rpc = rpc ?: return
        val res = runCatching {
            rpc.request("session.active_list", buildJsonObject { }, timeoutMs = 15_000)
        }.getOrNull() ?: return
        val rows = res["sessions"] as? kotlinx.serialization.json.JsonArray ?: return
        for (el in rows) {
            val o = el as? kotlinx.serialization.json.JsonObject ?: continue
            if (o.strOrNull("id") != liveSid) continue
            o.strOrNull("session_key")?.takeIf { it.isNotBlank() }
                ?.let { maybeRotateStored(liveSid, it) }
            return
        }
    }

    /**
     * Manual compaction, the deterministic path: `session.compress` returns the new
     * `info.stored_session_id` in its OWN response, so the handoff never depends on
     * catching an event. Returns the human summary line for the transcript.
     */
    /** The window itemised (2.10) — `session.context_breakdown` on the live session. */
    suspend fun contextBreakdown(sessionId: String): Result<chat.keryx.core.model.ContextBreakdown> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val live = attach(sessionId)
        val res = rpc.request("session.context_breakdown", buildJsonObject {
            put("session_id", JsonPrimitive(live))
        })
        val cats = (res["categories"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            chat.keryx.core.model.ContextCategory(
                id = o.strOrNull("id").orEmpty(),
                label = o.strOrNull("label") ?: o.strOrNull("id").orEmpty(),
                tokens = o["tokens"]?.primitiveOrNull?.longOrNull ?: 0L,
            )
        }
        chat.keryx.core.model.ContextBreakdown(
            categories = cats,
            used = res["context_used"]?.primitiveOrNull?.longOrNull ?: 0L,
            max = res["context_max"]?.primitiveOrNull?.longOrNull ?: 0L,
            percent = res["context_percent"]?.primitiveOrNull?.intOrNull ?: 0,
            model = res.strOrNull("model").orEmpty(),
        )
    }

    /**
     * Take back the last exchange (2.10): `session.undo` drops the last user turn and
     * everything after it from the gateway's history. The gateway refuses under a running
     * turn (4009) — the caller reads that as the answer, never retries. Returns how many
     * messages left; the transcript is re-read so the phone shows what the gateway now holds.
     */
    suspend fun undoLastTurn(sessionId: String): Result<Int> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val live = attach(sessionId)
        val st = store(sessionId)
        val removed = try {
            rpc.request("session.undo", buildJsonObject {
                put("session_id", JsonPrimitive(live))
            })["removed"]?.primitiveOrNull?.intOrNull ?: 0
        } catch (e: GatewayRpc.RpcException) {
            if (!e.methodGone) throw e
            // Hermes 1.0: rewind to the last message of yours (it and everything after go).
            val lastMine = st.rowsSnapshot().lastOrNull { it.role == "user" }?.id
                ?: error("nothing to take back yet")
            fencedMutate(sessionId, "rewind", buildJsonObject {
                put("target_message_id", JsonPrimitive(lastMine))
            })["rewound_count"]?.primitiveOrNull?.intOrNull ?: 0
        }
        synchronized(pumpLock) { st.clearLocal() }
        rehydrate(sessionId, st)
        removed
    }

    /**
     * The chat reads as compacting for as long as THIS request runs. Hermes 1.0's
     * `session.mutate {compress}` blocks for minutes and need not narrate a thing on the way (and
     * a line it does send can be cleared by a reclaim or a turn's end long before the request
     * returns), so the only sure sign was the turn banner — which a room switch settles. Keyed by
     * the id the screen opens the chat under, so leaving and coming back finds the line still drawn.
     */
    private suspend fun compressSession(sessionId: String, focusTopic: String): String {
        ownCompressions.update { it + sessionId }
        try {
            return compressRequest(sessionId, focusTopic)
        } finally {
            ownCompressions.update { it - sessionId }
        }
    }

    private suspend fun compressRequest(sessionId: String, focusTopic: String): String {
        val rpc = rpc ?: error("gateway not connected")
        val live = attach(sessionId)
        val res = try {
            rpc.request("session.compress", buildJsonObject {
                put("session_id", JsonPrimitive(live))
                if (focusTopic.isNotBlank()) put("focus_topic", JsonPrimitive(focusTopic))
            }, timeoutMs = 600_000)
        } catch (e: GatewayRpc.RpcException) {
            if (!e.methodGone) throw e
            return compressMutated(sessionId, focusTopic)
        }
        (res["info"] as? kotlinx.serialization.json.JsonObject)
            ?.strOrNull("stored_session_id")
            ?.takeIf { it.isNotBlank() }
            ?.let { maybeRotateStored(live, it) }
        val status = res.strOrNull("status") ?: "compressed"
        val removed = res.strOrNull("removed")?.toIntOrNull() ?: 0
        val before = res.strOrNull("before_tokens")?.toIntOrNull()
        val after = res.strOrNull("after_tokens")?.toIntOrNull()
        return when {
            status == "aborted" -> "Compression aborted — history unchanged."
            removed <= 0 -> "Nothing to compress yet."
            before != null && after != null ->
                "Compacted $removed messages · ~${before / 1000}k → ~${after / 1000}k tokens."
            else -> "Compacted $removed messages."
        }
    }

    /** Hermes 1.0 compaction (`session.mutate {operation: compress}`): in place, same chat. */
    private suspend fun compressMutated(sessionId: String, focusTopic: String): String {
        val args = chat.keryx.core.model.CompressArgs.parse(focusTopic)
        val res = fencedMutate(sessionId, "compress", buildJsonObject {
            if (args.focus.isNotBlank()) put("focus", JsonPrimitive(args.focus))
            if (args.preview) put("preview", JsonPrimitive(true))
            if (args.partial) put("partial", JsonPrimitive(true))
            args.keepLast?.let { put("keep_last", JsonPrimitive(it)) }
        }, timeoutMs = 600_000)
        val summary = res["summary"] as? kotlinx.serialization.json.JsonObject
        val status = res.strOrNull("status").orEmpty()
        if (status == "preview") {
            return (res["lines"] as? kotlinx.serialization.json.JsonArray)
                ?.mapNotNull { it.primitiveOrNull?.contentOrNull }?.joinToString("\n")
                ?.ifBlank { null } ?: "Preview: nothing would change."
        }
        if (status == "noop" || summary?.get("noop")?.primitiveOrNull?.booleanOrNull == true)
            return "Nothing to compress yet: Hermes keeps the start of a chat and its most recent messages as they are, so a short chat has nothing to fold."
        if (summary?.get("aborted")?.primitiveOrNull?.booleanOrNull == true) return "Compression aborted — history unchanged."
        val st = store(forwarded(sessionId))
        synchronized(pumpLock) { st.clearLocal() }
        rehydrate(forwarded(sessionId), st)
        return listOfNotNull(summary?.strOrNull("headline"), summary?.strOrNull("token_line"))
            .joinToString(" · ").ifBlank { "Compacted." }
    }

    // --- lifecycle status (compaction progress) ---------------------------------------
    private val statusFlows =
        java.util.concurrent.ConcurrentHashMap<String, MutableStateFlow<chat.keryx.core.model.SessionStatus?>>()

    private fun statusFlow(storedId: String) =
        statusFlows.getOrPut(storedId) { MutableStateFlow(null) }

    /** Chats this client is compressing right now ([compressSession]), by the id it was asked under. */
    private val ownCompressions = MutableStateFlow<Set<String>>(emptySet())

    /**
     * The gateway's line, or — while our own compression request is out and the gateway has said
     * nothing about it — a compacting line of our own. The gateway's own compacting line (an
     * auto-compaction it started itself) wins, and its other lines (a heartbeat, a `ready`) can't
     * clear a request that is still running.
     */
    fun sessionStatus(sessionId: String): Flow<chat.keryx.core.model.SessionStatus?> =
        combine(statusFlow(sessionId), ownCompressions) { status, own ->
            if (sessionId in own && status?.isCompacting != true) OWN_COMPRESSION else status
        }.distinctUntilChanged()

    // --- approvals and blocking questions: see [PendingAsks] -------------------------------
    override fun pendingApproval(sessionId: String): Flow<chat.keryx.core.model.ApprovalRequest?> = asks.approval(sessionId)

    // ---- the agent's tour (keryx_tour, keryx-stream 0.6) ------------------------------------
    private val _tourCalls = kotlinx.coroutines.flow.MutableSharedFlow<chat.keryx.core.tour.AgentTourCall>(extraBufferCapacity = 8)

    /** Each `keryx_tour` call as its tool.start arrives; the app runs it and answers over Link. */
    val tourCalls: kotlinx.coroutines.flow.SharedFlow<chat.keryx.core.tour.AgentTourCall> = _tourCalls

    /** Calls started and not yet complete. A call replayed after it finished (a reconnect's
     *  catch-up delivers its start and its end together) is closed by the time it is acted on. */
    private val openTourCalls: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    fun tourCallOpen(callId: String): Boolean = callId in openTourCalls

    private val _textCalls = kotlinx.coroutines.flow.MutableSharedFlow<chat.keryx.core.model.TextCall>(extraBufferCapacity = 8)

    /** Each text tool call as its tool.start arrives (3.1); [chat.keryx.app.texts.TextsCoordinator] answers it. */
    val textCalls: kotlinx.coroutines.flow.SharedFlow<chat.keryx.core.model.TextCall> = _textCalls

    /** Still waiting: a call replayed after it finished is not acted on (shares the tour's open set). */
    fun textCallOpen(callId: String): Boolean = callId in openTourCalls

    fun shadePending(): Flow<Map<String, chat.keryx.core.model.ShadePendingEntry>> = asks.shade()

    private fun onApprovalsCancelled(p: kotlinx.serialization.json.JsonObject?) {
        p ?: return
        val ids = (p["request_ids"] as? kotlinx.serialization.json.JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
            ?.toSet().orEmpty()
        val stored = p["stored_session_id"]?.primitiveOrNull?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: p["session_id"]?.primitiveOrNull?.contentOrNull?.let { liveToStored[it] }
        asks.approvalsCancelled(stored, ids)
    }

    // --- any-turn-in-flight (drives the background keep-alive) -------------------------
    private val _busyStored = MutableStateFlow<Set<String>>(emptySet())

    fun anyAgentBusy(): Flow<Boolean> = _busyStored.map { it.isNotEmpty() }

    private fun markBusy(storedId: String, busy: Boolean) {
        if (busy == storedId in _busyStored.value) return // already in the right state; runs per delta
        // The run's activity is born and dies with the busy mark, activity first: a reader that
        // wakes on the busy set must already find what the session is doing. `update`, not a
        // read then a write: the pump, a Stop's seal and the janitor all get here, and a plain
        // write from one undid a mark another had just made.
        _runs.update {
            if (busy) it + (storedId to chat.keryx.core.model.RunActivity(storedId, System.currentTimeMillis()))
            else it - storedId
        }
        _busyStored.update { if (busy) it + storedId else it - storedId }
        if (!busy) lastFrameAt.remove(storedId)
    }

    // --- stalled-run janitor ----------------------------------------------------------
    // The last gateway frame seen per run, stamped in handleEvent; the seal is measured from it.
    private val lastFrameAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private var runJanitorJob: Job? = null

    /** A turn legitimately paused on the user (a bare approval gate with no tool out); never seal it. */
    private fun awaitingUser(storedId: String): Boolean =
        asks.approval(storedId).value != null || asks.blocking(storedId).value != null

    /**
     * Start the one sweep loop, if it isn't already running. Tied to the connection lifecycle.
     * It only ticks while a turn is live: with no run in flight it sits parked on [_runs] and
     * never wakes, so an idle phone pays nothing for it.
     */
    private fun ensureRunJanitor() {
        if (runJanitorJob?.isActive == true) return
        runJanitorJob = scope.launch {
            _runs.map { it.isNotEmpty() }.distinctUntilChanged().collectLatest { live ->
                while (live) {
                    delay(RUN_IDLE_SWEEP_MS)
                    val now = System.currentTimeMillis()
                    // A turn waiting on the user is never cut. Everything else silent past the
                    // window gets the gateway asked about it, a tool out or not: a tool whose
                    // return was lost along with the turn's end used to stay "running" for good.
                    val quiet = _runs.value.values
                        .filter {
                            chat.keryx.core.model.RunActivities.isQuiet(
                                now, lastFrameAt[it.sessionId] ?: it.startedAt,
                                RUN_IDLE_SEAL_MS, awaitingUser(it.sessionId),
                            )
                        }
                    for (run in quiet) {
                        val storedId = run.sessionId
                        // Ask before sealing. Still at work on the gateway: look again a window
                        // from now. Couldn't ask (an older gateway, the link mid-drop): silence
                        // decides, but only with nothing out (RunActivities.sealQuiet).
                        val status = gatewayLiveStatus(storedId)
                        if (chat.keryx.core.model.RunActivities.sealQuiet(run, status)) {
                            sealStalledRun(storedId, gatewayStatus = status)
                        } else {
                            lastFrameAt[storedId] = System.currentTimeMillis()
                        }
                    }
                }
            }
        }
    }

    /**
     * The gateway's live status for [storedId]'s session (`session.active_list`: working, waiting,
     * starting, idle), "" when it isn't live there any more, null when it couldn't be asked.
     * One small call, made only for a run already quiet past the window.
     */
    private suspend fun gatewayLiveStatus(storedId: String): String? {
        // No live id on this side: nothing to look up. A run with nothing out is over ("");
        // one with a tool out is not judged on a missing mapping, which a resume in flight
        // also looks like (null = not asked).
        val live = storedToLive[storedId]
            ?: return if (_runs.value[storedId]?.running.isNullOrEmpty()) "" else null
        val r = rpc ?: return null
        val res = runCatching { r.request("session.active_list", timeoutMs = 10_000) }.getOrNull() ?: return null
        val rows = res["sessions"] as? kotlinx.serialization.json.JsonArray ?: return null
        val row = rows.firstOrNull {
            (it as? kotlinx.serialization.json.JsonObject)?.get("id")?.primitiveOrNull?.contentOrNull == live
        } as? kotlinx.serialization.json.JsonObject ?: return ""
        return row["status"]?.primitiveOrNull?.contentOrNull.orEmpty()
    }

    /** Seal a run that stopped producing frames — the same close [interruptTurn] does after a Stop. */
    private fun sealStalledRun(storedId: String, gatewayStatus: String?) {
        synchronized(pumpLock) {
            // A frame may have landed, a tool gone out, or an ask been raised between the sweep's
            // snapshot and here.
            val run = _runs.value[storedId] ?: return
            if (!chat.keryx.core.model.RunActivities.isQuiet(
                    System.currentTimeMillis(), lastFrameAt[storedId] ?: run.startedAt,
                    RUN_IDLE_SEAL_MS, awaitingUser(storedId),
                ) || !chat.keryx.core.model.RunActivities.sealQuiet(run, gatewayStatus)
            ) return
            android.util.Log.w("KeryxGw", "run ${storedId.take(8)}: no frame for $RUN_IDLE_SEAL_MS ms, gateway says '${gatewayStatus ?: "(not asked)"}', ${run.running.size} tool(s) out, sealing locally")
            stores[storedId]?.let { st ->
                if (st.isStreaming) { st.streamComplete(finalText = "", error = false); settleRate(st, null, "") }
            }
        }
        markBusy(storedId, false)
        asks.setBlocking(storedId, null)
        statusFlow(storedId).value = null
        _turnEvents.tryEmit(chat.keryx.core.model.TurnEvent.End(storedId, "", error = false))
    }

    // --- what each running turn is doing (drives the shade's run notice) ---------------
    private val _runs = MutableStateFlow<Map<String, chat.keryx.core.model.RunActivity>>(emptyMap())

    /** Every turn in flight on this socket, by stored id: phase, the tool that is out, the tally. */
    fun runActivities(): StateFlow<Map<String, chat.keryx.core.model.RunActivity>> = _runs

    /** The agent's own plan for [storedId], if it has written one — the run notice's progress. */
    fun todoPlanOf(storedId: String): chat.keryx.core.model.TodoPlan? = stores[storedId]?.todoPlan?.value

    private fun noteRun(storedId: String, eventType: String, toolId: String = "", toolName: String = "", toolContext: String = "") {
        _runs.update { runs ->
            val prev = runs[storedId] ?: return@update runs
            val next = chat.keryx.core.model.RunActivities.reduce(prev, eventType, toolId, toolName, toolContext)
            if (next !== prev) runs + (storedId to next) else runs
        }
    }

    /**
     * The gateway's OWN command registry (`commands.catalog`, stock Hermes): built-ins, quick
     * commands, plugin commands AND every skill, each with its description. The "/" palette
     * read only keryx-stream's list, which has no skills (2.19.1). Scoped to [sessionId]'s
     * live session when there is one, else to its profile: skills are per profile.
     * A registry description carries "(usage: …)" for commands that take arguments.
     */
    suspend fun commandCatalog(sessionId: String? = null): Result<List<chat.keryx.app.data.remote.HermesStreamClient.GatewayCommand>> =
        runCatching {
            val rpc = rpc ?: error("gateway not connected")
            val stored = sessionId?.let(::forwarded)
            val res = rpc.request("commands.catalog", buildJsonObject {
                val live = stored?.let { storedToLive[it] }
                if (live != null) put("session_id", JsonPrimitive(live))
                else stored?.let(::profileFor)?.let { put("profile", JsonPrimitive(it)) }
            }, timeoutMs = 30_000)
            CommandCatalog.parse(res)
        }

    // --- Hermes 1.0 execution generations ------------------------------------------------
    // Every control on a running turn (Stop, steer, redirect, prompt answers) names the turn's
    // `execution_generation`, or the gateway refuses it: `stale_generation` for Stop, steer and
    // redirect, `4001 invalid_params` for an answer. Keryx sent none, so on Hermes 1.0 Stop failed
    // "stale generation" and a reply to the agent's question failed "invalid_params" (12-09).
    // The number rides on session.resume and on session events; the largest seen is current.
    private val generations = java.util.concurrent.ConcurrentHashMap<String, Int>()

    private fun noteGeneration(storedId: String, o: kotlinx.serialization.json.JsonObject?) {
        val g = o?.get("execution_generation")?.primitiveOrNull?.contentOrNull?.toIntOrNull() ?: return
        generations.merge(storedId, g) { a, b -> maxOf(a, b) }
    }

    /** Re-read the generation from the gateway (a resume of the session already attached). */
    private suspend fun refreshGeneration(storedId: String): Int? {
        val rpc = rpc ?: return null
        val res = runCatching {
            rpc.request("session.resume", buildJsonObject {
                put("session_id", JsonPrimitive(storedId))
                put("omit_messages", JsonPrimitive(true))
                profileFor(storedId)?.let { put("profile", JsonPrimitive(it)) }
            })
        }.getOrNull() ?: return null
        res["execution_generation"]?.primitiveOrNull?.contentOrNull?.toIntOrNull()?.let { generations[storedId] = it }
        return generations[storedId]
    }

    /** [call] with the session's generation; one re-read and retry when the gateway says stale. */
    private suspend fun <T> withGeneration(sessionId: String, call: suspend (Int?) -> T): T {
        val storedId = forwarded(sessionId)
        val known = generations[storedId] ?: refreshGeneration(storedId)
        return try {
            call(known)
        } catch (e: GatewayRpc.RpcException) {
            if (e.message?.contains("stale_generation") != true) throw e
            call(refreshGeneration(storedId) ?: throw e)
        }
    }

    // ---- Stop holds the queue (Hermes 1.0 `hold_queue`) -----------------------------------
    // A person's Stop keeps the messages queued behind the turn queued, until Resume or their next
    // send. Only an owner whose snapshot carries `queue_held` (even false) knows the key; an older
    // one refuses it, so it is sent only to sessions that have shown it.
    private val queueHoldSupported: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val queueHeldFlows = java.util.concurrent.ConcurrentHashMap<String, MutableStateFlow<Boolean>>()
    private fun queueHeldFlow(storedId: String) = queueHeldFlows.getOrPut(storedId) { MutableStateFlow(false) }

    private val echoedAdmissions: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * A message another client sent into a chat this phone has open (Hermes 1.0). No frame
     * carries the user's words, so the chat showed only the reply, marked "unprompted", until it
     * was reopened. `session.info.pending` lists each admitted input with its text; when one this
     * connection didn't send starts its turn, its words are echoed above the reply. Automation
     * inputs (jobs, tasks) are not someone typing and stay out.
     */
    private fun echoForeignInputs(store: SessionStore, o: kotlinx.serialization.json.JsonObject?) {
        val rows = o?.get("pending") as? kotlinx.serialization.json.JsonArray ?: return
        val rpc = rpc ?: return
        for (r in rows) {
            val row = r as? kotlinx.serialization.json.JsonObject ?: continue
            if (row.strOrNull("status") != "started") continue
            if (row["automation"]?.primitiveOrNull?.booleanOrNull == true) continue
            val admission = row.strOrNull("admission_id") ?: continue
            val text = row.strOrNull("text")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            if (row.strOrNull("input_id")?.let(rpc::sentHere) == true) continue
            if (!echoedAdmissions.add(admission)) continue
            if (store.alreadyShowsUserText(text)) continue
            store.localUserMessage(text)
        }
    }

    private fun noteQueueHeld(storedId: String, o: kotlinx.serialization.json.JsonObject?) {
        val p = o?.get("queue_held") as? JsonPrimitive ?: return
        if (p is kotlinx.serialization.json.JsonNull) return
        queueHoldSupported += storedId
        queueHeldFlow(storedId).value = p.booleanOrNull == true
    }

    /** True while a Stop is holding this chat's queued messages (resume with [resumeQueue]). */
    fun queueHeld(sessionId: String): StateFlow<Boolean> = queueHeldFlow(forwarded(sessionId))

    /** Whether this chat's gateway holds the queue on Stop (it has said `queue_held` at least once). */
    fun queueHoldSupported(sessionId: String): Boolean = forwarded(sessionId) in queueHoldSupported

    /** Release the messages a Stop held and let them run (`prompt.resume_queue`; a no-op when
     *  nothing is held). Fails on a gateway without the hold. */
    suspend fun resumeQueue(sessionId: String): Result<Unit> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val storedId = forwarded(sessionId)
        check(storedId in queueHoldSupported) { "this gateway does not hold the queue" }
        val live = attach(sessionId)
        rpc.request("prompt.resume_queue", buildJsonObject {
            put("session_id", JsonPrimitive(live))
            profileFor(storedId)?.let { put("profile", JsonPrimitive(it)) }
        })
        queueHeldFlow(storedId).value = false
    }

    /** [holdQueue]: a person's Stop (the default) keeps queued messages waiting where the gateway
     *  supports it; pass false for an interrupt that exists to reach the queue. */
    /**
     * `session.create` naming this app (Hermes 1.0 `client`, owners advertising
     * `session-client-v1`) and saying it's a phone chat (`source`, see [SessionCreate]: without it
     * Hermes 1.0 makes a terminal chat whose agent is told markdown doesn't render). An older
     * owner refuses an unknown key — the create is sent again without it, and once one goes
     * through, this connection stops sending what was refused. A refused create made nothing, so
     * a retry never doubles a chat.
     */
    @Volatile private var createTakesClient = true
    @Volatile private var createTakesSource = true

    private suspend fun createSessionNamed(rpc: GatewayRpc, params: kotlinx.serialization.json.JsonObject): kotlinx.serialization.json.JsonObject {
        val tries = SessionCreate.attempts(params, rpc.identity(), createTakesSource, createTakesClient)
        var refused: GatewayRpc.RpcException? = null
        for (attempt in tries) {
            try {
                val created = rpc.request("session.create", attempt.params)
                if (refused != null) {
                    if (tries.first().source) createTakesSource = attempt.source
                    if (tries.first().client) createTakesClient = attempt.client
                }
                return created
            } catch (e: GatewayRpc.RpcException) {
                if (e.code !in CREATE_KEY_REFUSALS) throw e
                refused = e
            }
        }
        throw refused ?: IllegalStateException("no session.create to try")
    }

    suspend fun interruptTurn(sessionId: String, holdQueue: Boolean = true): Result<Unit> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        // The turn this Stop is for, taken before anything goes out: the seal below may only
        // fold THAT turn (see [SessionStore.turnNumber]).
        val stopped = synchronized(pumpLock) { stores[forwarded(sessionId)]?.let { it to it.turnNumber } }
        val live = attach(sessionId)
        val hold = holdQueue && forwarded(sessionId) in queueHoldSupported
        withGeneration(sessionId) { gen ->
            rpc.request("session.interrupt", buildJsonObject {
                put("session_id", JsonPrimitive(live))
                gen?.let { put("execution_generation", JsonPrimitive(it)) }
                if (hold) put("hold_queue", JsonPrimitive(true))
            })
        }
        // The stop is cooperative and the turn's own `message.complete` is what seals the
        // stream — usually within a second. A turn interrupted in its build window (running,
        // no agent yet) ends with no completion at all, and the thought kept streaming on the
        // phone with nothing left to seal it. Give the gateway its say, then seal ourselves.
        scope.launch {
            delay(INTERRUPT_SEAL_MS)
            // The session may have compacted into a continuation meanwhile: seal where it lives.
            val storedId = forwarded(sessionId)
            synchronized(pumpLock) {
                val st = stores[storedId] ?: return@launch
                if (!st.isStreaming) return@launch
                // Only the turn that was stopped. Its own complete can land, and a new send start
                // the next turn, inside the wait: sealing that one folded its first words as the
                // whole reply, cleared its busy mark and ended it for every listener mid-stream.
                // A store that changed hands meanwhile (a compaction's continuation) is sealed as
                // before; one that did not exist at the Stop had no turn of this Stop's on screen.
                if (stopped == null || (stopped.first === st && stopped.second != st.turnNumber)) return@launch
                android.util.Log.w("KeryxGw", "stop ${storedId.take(8)}: no message.complete after ${INTERRUPT_SEAL_MS} ms, sealing locally")
                st.streamComplete(finalText = "", error = false); settleRate(st, null, "")
            }
            markBusy(storedId, false)
            asks.setBlocking(storedId, null)
            statusFlow(storedId).value = null
            _turnEvents.tryEmit(chat.keryx.core.model.TurnEvent.End(storedId, "", error = false))
        }
        Unit
    }

    fun pendingBlocking(sessionId: String): Flow<chat.keryx.core.model.BlockingRequest?> = asks.blocking(sessionId)

    // --- server→client requests: the backend asking US (see [PendingAsks]) -----------------
    private fun onServerRequest(req: GatewayRpc.ServerRequest) = runCatching { handleServerRequest(req) }
        .onFailure { android.util.Log.e("KeryxGw", "server request ${req.method} mishandled", it) }
        .let { }

    private fun handleServerRequest(req: GatewayRpc.ServerRequest) {
        val live = req.params["session_id"]?.primitiveOrNull?.contentOrNull.orEmpty()
        val storedId = liveToStored[live]
        if (storedId == null) {
            // A session this process never opened (another surface's), or one whose live id we
            // lost. Leave the request open: the backend keeps waiting for whichever client can
            // answer, and our own reconnect replays it once the session is attached again.
            android.util.Log.w("KeryxGw", "server request ${req.method} for unknown live session $live")
            return
        }
        asks.onServerRequest(req, storedId)
    }

    /** Answer whatever the agent is blocked on; see [PendingAsks.respondBlocking]. */
    suspend fun respondBlocking(
        sessionId: String,
        requestId: String,
        kind: chat.keryx.core.model.BlockingKind,
        answer: String,
    ): Result<Unit> {
        val generation = asks.promptGeneration(requestId)
            ?: return asks.respondBlocking(sessionId, requestId, kind, answer)
        // A Hermes 1.0 prompt: `clarify.respond` with exactly these four keys (see PendingAsks.prompts).
        return runCatching {
            val rpc = rpc ?: error("gateway not connected")
            val live = attach(sessionId)
            rpc.request("clarify.respond", buildJsonObject {
                put("session_id", JsonPrimitive(live))
                put("execution_generation", JsonPrimitive(generation))
                put("prompt_id", JsonPrimitive(requestId))
                put("answer", JsonPrimitive(answer))
            })
            asks.promptAnswered(forwarded(sessionId), requestId)
        }
    }

    /** [expectedRequestId]: the request a notification was posted for. When the pending one is
     *  a different request (the first expired, the agent asked again), nothing is answered:
     *  a retried shade tap must not approve a command its notice never showed. */
    override suspend fun respondApproval(sessionId: String, choice: String, expectedRequestId: String?, reason: String?): Result<Boolean> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val live = attach(sessionId)
        if (!expectedRequestId.isNullOrBlank() && asks.approval(sessionId).value?.requestId != expectedRequestId) {
            return@runCatching false
        }
        // `approval.respond` outlived the protocol change on purpose: the approval queue owns
        // the wait (timeout, /approve all, coalescing) and settling the entry withdraws the
        // server request. `request_id` pins the exact entry when the gateway asked as a request;
        // the notification path has only the session and relies on the queue's own lookup.
        val pending = asks.approval(sessionId).value?.requestId?.takeIf { it.isNotBlank() }
        val generation = pending?.let(asks::promptGeneration)
        if (pending != null && generation != null) {
            // A Hermes 1.0 prompt: exactly {session_id, execution_generation, prompt_id, choice}.
            val r = rpc.request("approval.respond", buildJsonObject {
                put("session_id", JsonPrimitive(live))
                put("execution_generation", JsonPrimitive(generation))
                put("prompt_id", JsonPrimitive(pending))
                put("choice", JsonPrimitive(choice))
            })
            asks.promptAnswered(forwarded(sessionId), pending)
            return@runCatching r.strOrNull("status") == "resolved"
        }
        val card = asks.approval(sessionId).value
        val res = rpc.request("approval.respond", buildJsonObject {
            put("session_id", JsonPrimitive(live))
            put("choice", JsonPrimitive(choice))
            card?.requestId?.takeIf { it.isNotBlank() }
                ?.let { put("request_id", JsonPrimitive(it)) }
            // Hermes 1.0: a deny on a folder or site card may say why. Only on those cards, so a
            // gateway that predates them (whose cards are all commands) never sees the key.
            if (choice == "deny" && card?.takesReason == true) {
                reason?.trim()?.takeIf { it.isNotEmpty() }?.let { put("reason", JsonPrimitive(it)) }
            }
        })
        asks.setApproval(sessionId, null)
        // resolved=0 means the wait already failed closed (approvals.timeout) — the caller
        // must say "expired", not "approved".
        (res["resolved"]?.primitiveOrNull?.contentOrNull?.toIntOrNull() ?: 0) > 0
    }

    suspend fun runSlash(sessionId: String, command: String): Result<String> = runCatching {
        val rpc = rpc ?: error("gateway not connected")
        val live = attach(sessionId)
        val res = rpc.request("slash.exec", buildJsonObject {
            put("session_id", JsonPrimitive(live))
            put("command", JsonPrimitive(command))
        })
        res["output"]?.primitiveOrNull?.contentOrNull ?: ""
    }

    // --- per-session runtime meta (model, context meter) -----------------------------
    private val metaFlows = java.util.concurrent.ConcurrentHashMap<String, MutableStateFlow<chat.keryx.core.model.SessionMeta>>()
    private fun meta(storedId: String) =
        metaFlows.getOrPut(storedId) { MutableStateFlow(chat.keryx.core.model.SessionMeta()) }

    override fun sessionMeta(sessionId: String): Flow<chat.keryx.core.model.SessionMeta> = meta(sessionId)

    /** Fold a `session.info` / `message.complete` payload's runtime facts into the meta flow.
     *  Absent fields keep their last value — events carry different subsets. */
    private fun applyMeta(storedId: String, p: kotlinx.serialization.json.JsonObject?) {
        p ?: return
        val usage = p["usage"] as? kotlinx.serialization.json.JsonObject
        val flow = meta(storedId)
        val cur = flow.value
        flow.value = cur.copy(
            model = (p["model"] ?: usage?.get("model"))?.primitiveOrNull?.contentOrNull
                ?.takeIf { it.isNotBlank() } ?: cur.model,
            contextPercent = usage?.get("context_percent")?.primitiveOrNull?.contentOrNull
                ?.toDoubleOrNull()?.toInt() ?: cur.contextPercent,
            contextUsed = usage?.get("context_used")?.primitiveOrNull?.contentOrNull
                ?.toDoubleOrNull()?.toLong() ?: cur.contextUsed,
            contextMax = usage?.get("context_max")?.primitiveOrNull?.contentOrNull
                ?.toDoubleOrNull()?.toLong() ?: cur.contextMax,
            // The auto-compaction trigger (a local gateway patch, 2026-09-25): absent on a
            // stock gateway, and then the ring reads against the window as it always did.
            compactAt = usage?.get("compact_at")?.primitiveOrNull?.contentOrNull
                ?.toDoubleOrNull()?.toLong() ?: cur.compactAt,
            // A level picked on ANY surface (desktop's model menu, the TUI's /reasoning) rides
            // home on session.info — so the pill tells the truth about a session this app
            // didn't configure. Blank means "the gateway didn't say", which must not erase a
            // level we already know.
            reasoningEffort = p["reasoning_effort"]?.primitiveOrNull?.contentOrNull
                ?.takeIf { it.isNotBlank() } ?: cur.reasoningEffort,
        ).let {
            // The run numbers riding the same payload (2.16): cache hit, speed, latency,
            // compactions, the session's token totals — read for the context sheet.
            chat.keryx.core.model.SessionUsage.fold(it, usage, System.currentTimeMillis())
        }
        fillCompactAt(storedId)
    }

    // ---- the compaction marker without `compact_at` (Hermes 1.0) --------------------------
    // `compact_at` only ever came from keryx-stream's side routes; on Hermes 1.0 the socket is
    // relayed to the gateway, which never sends it, and the ring's marker went dark. Stock
    // fallback: the profile's `compression` config (GET /api/config), turned into the trigger the
    // way Hermes computes it ([chat.keryx.core.model.CompactionTrigger]). Cached per profile.
    private val compressionConfigs = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, chat.keryx.core.model.CompressionConfig>>()
    private val compactFill = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private suspend fun compressionConfig(profile: String?): chat.keryx.core.model.CompressionConfig? {
        val key = profile.orEmpty()
        val now = System.currentTimeMillis()
        compressionConfigs[key]?.takeIf { now - it.first < COMPRESSION_CONFIG_TTL_MS }?.let { return it.second }
        val r = rest ?: return null
        val body = when (val got = r.routed("GET", "/api/config" + (profile?.takeIf { it.isNotBlank() }
            ?.let { "?profile=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""))) {
            is chat.keryx.core.model.Routed.Ok -> got.value
            else -> return null
        }
        val cfg = runCatching {
            chat.keryx.core.model.CompactionTrigger.config(kotlinx.serialization.json.Json.parseToJsonElement(body))
        }.getOrNull() ?: return null
        compressionConfigs[key] = now to cfg
        return cfg
    }

    /** Derive [chat.keryx.core.model.SessionMeta.compactAt] when the gateway gave none but the
     *  window is known. One read in flight per session; the config read is cached per profile. */
    private fun fillCompactAt(storedId: String) {
        val m = meta(storedId).value
        if (m.compactAt > 0L || m.contextMax <= 0L) return
        if (!compactFill.add(storedId)) return
        scope.launch {
            try {
                val cfg = compressionConfig(profileFor(storedId)) ?: return@launch
                val flow = meta(storedId)
                val cur = flow.value
                if (cur.compactAt > 0L || cur.contextMax <= 0L) return@launch
                val at = chat.keryx.core.model.CompactionTrigger.tokens(cfg, cur.contextMax, cur.model)
                if (at > 0L) flow.value = cur.copy(compactAt = at)
            } finally {
                compactFill.remove(storedId)
            }
        }
    }

    override suspend fun setTyping(sessionId: String, typing: Boolean) { /* not surfaced */ }

    /**
     * Gateway "login": credentials already live in settings (LoginScreen writes them);
     * validate the token against an authed endpoint, then bring the WS up.
     */
    /** Gateway "login": credentials already live in settings (the login screen's direct door
     *  writes them); validate the token against an authed endpoint, then bring the WS up. */
    suspend fun login(): Result<Unit> {
        val probe = GatewayRest(
            settings.directGatewayUrl, settings.directApiKey, settings.allowInsecure,
            // Native mode authenticates this probe with the rotating bearer; without it a
            // gated gateway 401s the health check and the door looks dead while fine.
            DirectAuth(settings, settings.allowInsecure),
        )
        return probe.validateToken()
            .onSuccess {
                settings.directLoggedIn = true
                _loggedIn.value = true
                connectIfConfigured()
            }
            .map { }
    }

    override suspend fun logout() {
        rpc?.close(); rpc = null
        pumpJob?.cancel()
        requestJob?.cancel()
        stateJob?.cancel()
        activityJob?.cancel()
        dropLiveState()
        rest = null
        _linkState.value = chat.keryx.core.model.LinkState.DISCONNECTED
        settings.directLoggedIn = false
        _loggedIn.value = false
    }

    /** Everything that described a turn or a request on the gateway we just left. Without it a
     *  logout mid-turn kept the "agent running" notice and Gate notifications up for good, and
     *  each open room's follower kept polling (2.19.1). */
    private fun dropLiveState() {
        stores.values.forEach { st ->
            st.followJob?.cancel(); st.followJob = null
            st.agentTyping.value = false; st.foreignActivity.value = null
        }
        _runs.value = emptyMap()
        _busyStored.value = emptySet()
        lastFrameAt.clear()
        asks.clear()
        statusFlows.values.forEach { it.value = null }
    }

    override suspend fun createSession(title: String?, profile: chat.keryx.core.model.BotProfile?): Result<String> =
        createSession(title, null, profile)

    /** Create a fresh gateway session and return its stored id (used by New Chat UI).
     *  [cwd] anchors the session in a workspace (a project's folder); absent = the gateway's
     *  launch directory, i.e. the Home bucket. Kept as a separate overload so the seam stays
     *  workspace-free until the Projects surface lands and gives cwd a real picker. */
    suspend fun createSession(
        title: String?,
        cwd: String?,
        profile: chat.keryx.core.model.BotProfile? = null,
    ): Result<String> = runCatching {
        // A request made offline waits for the link; New session then sat there saying nothing.
        if (!awaitConnected(CREATE_LINK_WAIT_MS)) error("gateway not connected")
        val rpc = rpc ?: error("gateway not connected")
        val onProfile = profile?.takeIf { !it.isDefault }
        val res = createSessionNamed(rpc, buildJsonObject {
            // No `cols`: Hermes 1.0's create refuses it as an unknown key (4001 invalid_params,
            // nothing created), so every new chat failed. Older gateways default it anyway.
            // No `title` either: on Hermes 1.0 a create's title is its IDENTITY. The same title
            // hands back the chat already minted under it, even one since closed, and the first
            // message then failed 4001 ("Continue in a new chat" twice on one run did exactly
            // that). The chat is made untitled and takes its name after its first message; see
            // [pendingTitles].
            if (!cwd.isNullOrBlank()) put("cwd", JsonPrimitive(cwd))
            // Another agent's session runs as that agent: its store, and its config live —
            // the same create a Bot Chat gets, minus the canonical title and the hiding.
            if (onProfile != null) {
                putProfile(onProfile)
                put("follow_profile_config", JsonPrimitive(true))
            }
        })
        val live = res["session_id"]?.primitiveOrNull?.contentOrNull ?: error("create returned no sid")
        val stored = res["stored_session_id"]?.primitiveOrNull?.contentOrNull ?: live
        storedToLive[stored] = live
        liveToStored[live] = stored
        showReasoningOn(live)
        if (onProfile != null) registerProfile(stored, onProfile)
        if (!title.isNullOrBlank()) pendingTitles[stored] = title
        // Carry it locally so it's selectable and visible before its first message.
        _pendingNew.value = _pendingNew.value.filterNot { it.id == stored } + RoomProfile(
            id = stored,
            name = title?.takeIf { it.isNotBlank() } ?: "New session",
            type = RoomType.DIRECT_MESSAGE,
            timestamp = System.currentTimeMillis(),
            messageCount = 0,
            source = "",
            isActive = true,
            heraldIds = listOfNotNull(onProfile?.name),
        )
        store(stored).hydrated = true // nothing to hydrate; skip the REST round trip
        // The placeholder above already lists and opens the chat. Waiting here on the full roster
        // read (three pages, one across every profile: ~0.8 s on the gateway plus three phone
        // round trips) made the new-session tap a two-second wait for a list nobody was looking at.
        listRefresh.poke()
        stored
    }
}

/**
 * A rate counts only while its turn runs. The meter's last reading outlives the turn when the end
 * never reached [DirectTransport] (the socket was down for it) or a late thinking frame lands after
 * it, and the top bar takes any rate as work: it stood on "Working · 0:00" over a finished turn.
 */
internal fun rateWhileBusy(
    rate: Flow<chat.keryx.core.model.LiveRate?>, busy: Flow<Set<String>>, sessionId: String,
): Flow<chat.keryx.core.model.LiveRate?> =
    kotlinx.coroutines.flow.combine(rate, busy) { r, ids -> r?.takeIf { sessionId in ids } }.distinctUntilChanged()
