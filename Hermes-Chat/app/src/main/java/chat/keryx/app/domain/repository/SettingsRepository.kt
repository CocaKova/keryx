package chat.keryx.app.domain.repository

interface SettingsRepository {
    var homeserverUrl: String
    var matrixToken: String
    /** Agent MXIDs Keryx renders as heralds. One id, or several (comma / newline separated) —
     *  the first is the primary herald and keeps the user's own theme accents (2.3 Council). */
    var agentMatrixId: String
    /** Per-herald accent overrides: MXID localpart -> "#RRGGBB". Empty = derived from the palette. */
    var heraldAccents: Map<String, String>
    /** Allow self-signed / invalid TLS certs. Off by default; for local servers only. */
    var allowInsecure: Boolean
    /** Room IDs the user pinned as Quick Rooms, for fast access when there are many rooms. */
    var pinnedRoomIds: Set<String>
    /** Drawer shelves the user folded (RosterGroup names). A fold is a preference, not a state:
     *  it survives the process so "Older" stays put away until you open it again. */
    var collapsedRosterGroups: Set<String>

    /**
     * The Missions board this install looks at on this gateway (3.0), by board slug; null = the
     * gateway's own current board. Keryx's choice only: the gateway's current board, which the CLI
     * and the desktop follow, is never moved by it. Per gateway, like every ledger.
     */
    var missionBoard: String?
        get() = null
        set(@Suppress("UNUSED_PARAMETER") value) {}
    /**
     * The drawer's agent pick (3.1, [chat.keryx.core.model.AgentLens]): a profile name, the
     * gateway's own agent ([chat.keryx.core.model.AgentLens.HOME]), or null for every agent's
     * sessions. Per gateway — another gateway's profiles are other agents.
     */
    var drawerAgent: String?
        get() = null
        set(@Suppress("UNUSED_PARAMETER") value) {}
    /**
     * Auto projects (repos Hermes finds from chats' folders) this install hides from Projects
     * (3.0), by project id. Keryx's own list, per gateway: stock Hermes has no way to remove an
     * auto project, so the gateway and the desktop still show them.
     */
    var hiddenProjects: Set<String>
        get() = emptySet()
        set(@Suppress("UNUSED_PARAMETER") value) {}

    /**
     * Dot mascots picked on this phone for bots without a Bot Mode block (3.1), profile name ->
     * the face's JSON. A managed bot keeps its face in `ui_meta` instead, where every Keryx sees
     * it; writing ui_meta onto an unmanaged profile would switch on bot messaging, so it stays here.
     */
    var botFaces: Map<String, String>
        get() = emptyMap()
        set(@Suppress("UNUSED_PARAMETER") value) {}

    /**
     * Texts (3.1), all off until the user turns them on: the agent may read this phone's texts
     * ([textsRead]), may ask to send one ([textsSend], every send still waits for a tap), and may
     * see one-time codes when it asks for them ([textsCodes]). Per install, not per gateway: it
     * is this phone's messages either way.
     */
    var textsRead: Boolean
        get() = false
        set(@Suppress("UNUSED_PARAMETER") value) {}
    var textsSend: Boolean
        get() = false
        set(@Suppress("UNUSED_PARAMETER") value) {}
    var textsCodes: Boolean
    /** Copy texting-app notifications (RCS chats) as they arrive, and reply through them (3.1). */
    var textsRcs: Boolean
        get() = false
        set(@Suppress("UNUSED_PARAMETER") value) {}
    /** The Texts activity log, newest first, as [chat.keryx.core.model.TextActivity.encode] lines. */
    var textsLog: List<String>
        get() = emptyList()
        set(@Suppress("UNUSED_PARAMETER") value) {}
    var biometricLockEnabled: Boolean
    var e2eeEnabled: Boolean
    var hapticsEnabled: Boolean
    var animationStyle: String
    /** Message bubble style: "Solid" | "Gradient" | "Glass". */
    var bubbleStyle: String
    /** How the transcript crosses rooms (3.0): a [chat.keryx.app.presentation.ui.components.RoomTransition] key. */
    var roomTransition: String
    /** How fast it plays (3.0): a [chat.keryx.app.presentation.ui.components.RoomTransitionSpeed] key. */
    var roomTransitionSpeed: String
    /** Message text size multiplier (1.0 = default). */
    var messageTextScale: Float
    /** Characters per token, measured against the gateway's real output counts (2.16 honest
     *  tok/s); 0 = never calibrated, and the live readout uses TokenRate's default ratio. */
    var charsPerToken: Float
    var syncToken: String?
    var accentColorHex: String
    var accentColor2Hex: String
    /** Light mode's own accents (3.0); null = light uses the pair above, as it did before. The
     *  pair above is then dark mode's (and the only one, until light is given its own). */
    /** Light or dark, as Appearance last chose it: "system" (follow the phone), "light" or
     *  "dark". Device-wide. Defaulted so test fakes need not carry it. */
    var themeMode: String
        get() = "system"
        set(_) {}
    var accentColorHexLight: String?
        get() = null
        set(_) {}
    var accentColor2HexLight: String?
        get() = null
        set(_) {}
    /** Room ID of the last conversation the user had open, restored on next launch. */
    var lastRoomId: String?
    /** That conversation's name, so a cold start can reopen it even when the list doesn't
     *  carry it (a scheduled run, an older page) — 2.19. */
    var lastRoomTitle: String?
    /** Seconds this phone has watched [model]'s compactions take, newest last (2.13.11) —
     *  the banner's "usually ~40 s". See [chat.keryx.core.model.CompactionTimings]. */
    fun compactionSeconds(model: String): List<Int>
    fun recordCompactionSeconds(model: String, seconds: Int)
    /** Reopen that conversation on a cold start (default). Off = every launch begins on the
     *  drawer, the way the Desktop's `display.resume_last_session: false` does. */
    var resumeLastRoom: Boolean
    /** New sessions start on the last model you picked (2.10) — the Desktop's sticky picker.
     *  Off = the gateway's profile default, every time. */
    var stickyModel: Boolean

    /** Empty chats offer ways in (2.17.3): the whole starter page, its AI-written prompts, and
     *  its reminder chips — each switchable on its own. The AI prompts default OFF: they cost a
     *  model call, and on a paid cloud model that is the user's money to spend, not ours. */
    var starterSuggestions: Boolean
    var starterAiPrompts: Boolean
    var starterReminders: Boolean
    /** Slash commands the user has used most recently (most-recent first), for the command palette. */
    var recentCommands: List<String>
    /** Whether we've already asked the user to exempt the app from battery optimization (ask once). */
    var batteryPromptShown: Boolean
    /** The first-run welcome (3.0) was answered: connect, or look around first. Device-wide. */
    var welcomeSeen: Boolean
    /** A notice for the next launch to show once (3.0): said across a relaunch, which ends the
     *  process. Blank = none. Device-wide; only the app itself writes it. */
    var pendingNotice: String
    /** The spaces whose first-visit hint (3.0) has shown, by hint id. Device-wide: a space
     *  explained once, in the demo or on a gateway, stays explained. Empty = show them again. */
    var hintsSeen: Set<String>
    /** The release whose "What's new" tour (3.0) has shown, or blank. Device-wide. */
    var whatsNewSeen: String

    // --- Hermes side-channel streaming (tier-1) ---
    /** Base URL of the Hermes gateway API server (e.g. http://your-gateway-host:8642). Blank = disabled. */
    var gatewayUrl: String

    /** Port of the DERIVED Hermes Link default (no URL typed): 8642 is the stock API server,
     *  8646 keryx-stream's own server. Discovered per gateway; never applied to a typed URL. */
    var linkDefaultPort: Int

    /** True while [gatewayUrl] is the derived default, i.e. nothing was typed by hand. */
    val linkUrlIsDerived: Boolean
    /** Bearer key for the gateway API server (API_SERVER_KEY). */
    var gatewayApiKey: String

    /**
     * Which transport carries the chat: "matrix" (the herald's home) or "direct" (straight
     * to a hermes-agent gateway — no homeserver anywhere). Chosen on the login screen;
     * the process builds its transport from this at startup.
     */
    var transportMode: String

    /** The direct door's session flag: a validated gateway credential is a login. Per gateway
     *  (2.11): a gateway whose credential never validated lands on the login screen. */
    var directLoggedIn: Boolean

    // --- The fleet (2.11): every gateway this phone can reach, by name ---
    /** The registry — [chat.keryx.core.model.Fleet]. Empty on a Matrix-only install. Every
     *  direct-door credential and ledger below is read for the ACTIVE gateway. */
    var fleet: chat.keryx.core.model.Fleet
    /** Persist the fleet SYNCHRONOUSLY — a gateway switch relaunches the process on the next
     *  line, for the same race as [commitTransportDoor]. [switchPending] marks that relaunch
     *  as a SWITCH, not a cold start: the next boot lands on the fleet's active gateway
     *  whatever the start-up rule says (a relaunch the app did to itself is not the restart
     *  the Desktop's "at startup" rule is about). */
    fun commitFleet(fleet: chat.keryx.core.model.Fleet, switchPending: Boolean = false)
    /** Read-and-clear the switch mark. True exactly once after a [commitFleet] that set it. */
    fun consumeFleetSwitch(): Boolean
    /** The gateway that was the phone's ONLY one before the fleet existed (the 2.10 → 2.11
     *  migration), or blank. It keeps the pre-fleet archive and saved messages under their
     *  old file name; every later gateway gets its own. */
    val legacyGatewayId: String
    /** A fresh gateway id not on [fleet]. */
    fun newGatewayIdFor(fleet: chat.keryx.core.model.Fleet): String
    /** This repository seen through ONE gateway: its credentials and ledgers whatever the active
     *  gateway is — how a non-active gateway is tested, signed in, or forgotten. */
    fun forGateway(gatewayId: String): SettingsRepository
    /** Drop every credential and ledger the phone holds for a gateway (the fleet row is the
     *  caller's to remove). The gateway itself is untouched. */
    fun forgetGateway(gatewayId: String)

    /** The cron surface's first-sight baseline (epoch ms; 0 = never seen). Runs that predate
     *  it are history, not a backlog — a fresh install must not open on forty unread briefs. */
    var cronBaseline: Long

    /** Run ids the user has actually opened (or swept with mark-all-read). */
    var cronSeenIds: Set<String>

    /** Reads the gateway refused to record, held on the phone ([chat.keryx.core.model.HeldReads]).
     *  Defaulted so test fakes need not carry it. */
    var heldReads: Set<String>
        get() = emptySet()
        set(_) {}
    /**
     * Scheduled runs the user has SPOKEN IN. A report is machinery and the session list
     * leaves it to the Runs door — but answering one turns it into a conversation, and a
     * conversation belongs in the list. The roster page excludes `source=cron` server side,
     * so this ledger is the app's only memory of that promotion: without it, a run you are
     * mid-conversation with would drop out of the list at the next cold start. Gateway-scoped
     * like every other ledger, and self-limiting — an id the gateway no longer lists among
     * its runs simply publishes no row.
     */
    var joinedCronSessions: Set<String>
    /** Scheduled jobs pinned to the top of the session list, by job name, in pin order. The
     *  gateway pins sessions, not jobs, so this ledger is the phone's — see CronTiles. */
    var pinnedCronJobs: List<String>

    /** Bot Mode (2.8): when each bot's chat was last looked at, by profile name — the phone's
     *  own read mark, since a hidden cross-profile row never reaches the gateway's list call. */
    var botSeenAt: Map<String, Long>

    /** Sessions that live outside the launch profile, stored id → profile name. A relaunch
     *  restores the last open session before any list call has said whose it is — without this
     *  its resume would ask the launch profile's store and find nothing. */
    var sessionProfiles: Map<String, String>

    /** Bots pinned to the top of the session list, in pin order (a phone ledger, like jobs). */
    var pinnedBots: List<String>

    /** Models picked lately, newest first, as `provider|model` keys (the picker's Recent shelf). */
    var recentModels: List<String>

    /** Gateway sessions created as TEMPORARY: they live like any session while the app does,
     *  and the next cold start deletes them from the gateway. Persisted so a killed process
     *  can't strand one — the ledger IS the cleanup order. */
    var temporarySessionIds: Set<String>

    /** The last Matrix username that signed in — a login-form prefill, nothing more. The
     *  password is never stored anywhere: the session token in Trixnity's store is the
     *  durable credential, and it survives every transport toggle on its own. */
    var lastMatrixUsername: String

    /**
     * ⚠️ The direct transport's dashboard address — NOT [gatewayUrl]. Two different services
     * share one host: [gatewayUrl] is Hermes Link (the keryx_stream payload on the messaging
     * gateway), this is the dashboard's WS/REST surface (`hermes dashboard`). Conflating them
     * broke the Hub the moment the direct door lit it (device-caught 2026-08-21: /health
     * against the dashboard answers the SPA's index.html), and a direct login was silently
     * clobbering a Matrix user's Hermes Link URL.
     */
    var directGatewayUrl: String

    /** The dashboard session token the direct transport authenticates with (token mode). */
    var directApiKey: String

    /** How the direct door authenticates: "token" (legacy session token — loopback/ungated
     *  gateways) or "native" (RFC 8252 browser sign-in against a GATED gateway: bearer +
     *  per-connect ws tickets — hermes ≥0.20.5 with auth_required). Decided by the login
     *  probe's `auth_required`, not by the user. */
    var directAuthMode: String

    /** Native mode's 12h access token (sealed). Rotated transparently via the refresh token. */
    var directAccessToken: String

    /** Native mode's 30d refresh token (sealed) — the durable credential of a native login. */
    var directRefreshToken: String

    /** The access token's exp (epoch SECONDS — the server's own unit). */
    var directTokenExpiresAt: Long

    /** Persist a fresh native token pair SYNCHRONOUSLY. Commit, not apply, for the same
     *  relaunch-race reason as [commitTransportDoor]: a login's last write is immediately
     *  followed by a process relaunch, and apply() loses that race. */
    fun commitDirectNativeTokens(access: String, refresh: String, expiresAtSeconds: Long)

    /** Persist the active gateway's Hermes Link address and key SYNCHRONOUSLY (pairing by QR,
     *  3.0): written right after the door commit and right before the relaunch, the same race
     *  [commitDirectNativeTokens] guards. The key is sealed like [gatewayApiKey]. */
    fun commitLink(url: String, apiKey: String)

    /**
     * Persist a door decision SYNCHRONOUSLY (commit, not apply) — the process relaunches the
     * moment this returns, and an async apply() loses that race: the relaunch comes up with
     * default settings and the login screen again (device-caught on the first direct-door
     * walk, 2026-08-21). One commit at the end also flushes any apply()s already queued on
     * the same prefs file. Null [gatewayUrl]/[gatewayApiKey] leave those keys untouched.
     */
    fun commitTransportDoor(gatewayUrl: String?, gatewayApiKey: String?, mode: String, directLoggedIn: Boolean)

    /**
     * The TOGGLE, not a logout: flip which door the next process life boots through, touching
     * neither credential set. The Matrix session stays in Trixnity's store, the sealed direct
     * token stays in prefs — whichever spine comes up resumes what it holds. Synchronous for
     * the same relaunch-race reason as [commitTransportDoor].
     */
    fun commitTransportMode(mode: String)

    /** Trixnity's store exists on disk. ⚠️ Only the NEGATIVE is proof: any matrix-mode boot
     *  creates the (possibly empty) store, so true means "maybe signed in" and the toggle's
     *  hint words it that way; false means the switch definitely lands on the login screen. */
    val matrixSessionOnFile: Boolean
    /** Master switch for the SSE side-channel; off = always use the Matrix fallback tier. */
    var sideChannelEnabled: Boolean
    /** True when the user actually wired a Hermes gateway (explicit URL or API key) — the
     *  structural "this install talks to an agent" signal. [gatewayUrl] can't serve: it
     *  auto-derives from the homeserver host, so it's non-blank for pure-Matrix users too. */
    val gatewayConfigured: Boolean

    // --- Real push (UnifiedPush) ---
    /** Master switch: register with a UnifiedPush distributor + a Matrix pusher. Default off —
     *  the in-process sync notifications remain the fallback tier. */
    var pushEnabled: Boolean
    /** Base URL of the Matrix push gateway (e.g. a self-hosted ntfy server — it serves
     *  /_matrix/push/v1/notify natively). Blank = pusher can't be registered. */
    var pushGatewayUrl: String
    /** The distributor-issued endpoint currently registered as our pushkey ("" = none). */
    var pushEndpoint: String
    /** Private ntfy topic for built-in (distributor-less) push; minted once by PushManager.
     *  Random because a default ntfy server's only auth is topic-name secrecy. */
    var builtinPushTopic: String
    /** Show automated telemetry blocks (runtime footer, cron check-ins) in the chat. */
    var showTelemetry: Boolean

    // --- Voice dictation (universal OpenAI-compatible STT) ---
    /** Base URL of any OpenAI-compatible `/v1/audio/transcriptions` server (self-hosted, OpenAI,
     *  Groq…). Bare host, `/v1` base, or full path all accepted. Blank = mic hidden. */
    var sttUrl: String
    /** Optional bearer key for the STT endpoint. */
    var sttApiKey: String
    /** Optional model name; only needed when the provider requires one (e.g. "whisper-1"). */
    var sttModel: String

    // --- Voice replies (TTS) ---
    /** Speak each finished agent reply in the open chat automatically. Off by default. */
    var ttsAutoSpeak: Boolean
    /** Base URL of any OpenAI-compatible `/v1/audio/speech` server (Kokoro, openedai-speech,
     *  LocalAI, OpenAI…). Bare host, `/v1` base, or full path all accepted. Blank = the
     *  device's built-in voice — spoken replies never require a server. */
    var ttsUrl: String
    /** Optional bearer key for the TTS endpoint. */
    var ttsApiKey: String
    /** Optional voice name (e.g. "alloy", "af_sky"); sent only when non-blank. */
    var ttsVoice: String
    /** Optional model name (e.g. "tts-1", "kokoro"); sent only when non-blank. */
    var ttsModel: String

    // --- Mission alerts (background kanban-event watcher) ---
    /** Opt-in 15-minute background check that notifies on completed/blocked/given-up missions. */
    var missionAlertsEnabled: Boolean
    /** Last task_events rowid the watcher has seen; -1 = baseline on next run without notifying. */
    var missionEventsCursor: Long

    // --- Agent Hub offline cache ---
    /** Last raw JSON the gateway answered for [path], or null when uncached. */
    fun hubSnapshot(path: String): String?
    fun putHubSnapshot(path: String, json: String)

    // --- Composer drafts ---
    /** Unsent composer text for a room ("" when none). */
    fun getDraft(roomId: String): String
    /** Persist (or with "" clear) the unsent composer text for a room. */
    fun setDraft(roomId: String, text: String)
}
