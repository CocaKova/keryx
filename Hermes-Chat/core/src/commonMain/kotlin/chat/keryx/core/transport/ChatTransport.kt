package chat.keryx.core.transport

import chat.keryx.core.model.Message
import chat.keryx.core.model.MessageReaction
import chat.keryx.core.model.RoomInvite
import chat.keryx.core.model.RoomProfile
import chat.keryx.core.model.TypingState
import kotlinx.coroutines.flow.Flow

/**
 * The seam between the one UI tree and however messages actually travel.
 *
 * This is what every transport genuinely satisfies: a room list, a message flow, send/reply,
 * attachments, media bytes, typing, read markers, reactions, history-around-an-event. It is
 * deliberately NOT a lowest common denominator of everything one side can do — the Matrix-only
 * verbs (invites, avatars, room creation, membership, redaction) live behind [matrix], and the
 * gateway-only verbs (session lifecycle, server-side search) behind [gateway], so the UI asks
 * "does this transport have invites?" instead of pretending every transport has everything and
 * failing quietly on the one that doesn't.
 *
 * "Room" here is the transport's unit of conversation: a Matrix room on the Matrix path, a
 * gateway session on the direct path. The word "session" is not used — it was freed in 2.x
 * (the vestigial Keryx Session died) and now means only a real gateway session.
 */
interface ChatTransport {
    /** Emits true once the transport is connected and authenticated (logged in or restored). */
    fun isLoggedIn(): Flow<Boolean>

    /** The authenticated identity (Matrix MXID / gateway user), or null when signed out. */
    fun currentUserId(): Flow<String?>

    fun getRooms(): Flow<List<RoomProfile>>

    /** Materialize up to [limit] recent timeline events. Increasing [limit] backfills older history. */
    fun getMessages(roomId: String, limit: Int): Flow<List<Message>>

    /**
     * A one-shot window of history around [eventId] (the Archive's context view): up to [before]
     * events older and [after] newer, anchor included, oldest-first. Gaps are fetched from the
     * server as needed; the call is time-bounded and returns what resolved.
     */
    suspend fun messagesAround(roomId: String, eventId: String, before: Int, after: Int): List<Message>

    suspend fun sendMessage(roomId: String, content: String)

    /** Send a text message that quote-replies to [replyToEventId]. */
    suspend fun sendReply(roomId: String, content: String, replyToEventId: String)

    /** Download bytes for a media message (plaintext or E2EE-encrypted on Matrix; a file URL on direct). */
    suspend fun mediaBytes(roomId: String, eventId: String): ByteArray?

    /** The screenshot a tool call took ([chat.keryx.core.model.ToolCall.imagePath]), as kept
     *  when it landed or fetched from the gateway host; null where the door has no way to it. */
    suspend fun toolShotBytes(toolId: String, path: String): ByteArray? = null

    /** A file a turn wrote ([chat.keryx.core.model.TurnOutput]): its size in bytes as kept on the
     *  phone or as the host has it now; null when it is not there or the door can't say. */
    suspend fun outputSize(toolId: String, path: String): Long? = null

    /** A copy of that file on the phone (its local path), fetched once and kept under [toolId];
     *  null when it can't be had or is over [maxBytes]. */
    suspend fun outputFile(toolId: String, path: String, maxBytes: Long): String? = null

    /** Upload and send a media attachment (image -> image, otherwise file). A non-null [caption]
     *  rides with the media so text + media land as one turn. */
    suspend fun sendAttachment(roomId: String, bytes: ByteArray, fileName: String, contentType: String, caption: String? = null)

    /** Mark the room read up to [eventId]. */
    suspend fun markRead(roomId: String, eventId: String)

    /**
     * Toggle a reaction [emoji] on [eventId]. Tapback semantics on both transports: re-sending
     * the emoji you already left retracts it. (Matrix redacts the annotation event; the gateway
     * enforces one reaction per author per message in its own store.)
     */
    suspend fun react(roomId: String, eventId: String, emoji: String)

    /**
     * Live aggregated reactions on [eventId] (emoji -> count + whether the current user reacted).
     * On Matrix this updates the moment anyone reacts; on direct it reflects hydration plus this
     * client's own reacts (the gateway has no reaction push yet).
     */
    fun reactionsFlow(roomId: String, eventId: String): Flow<List<MessageReaction>>

    /** Who's typing in [roomId], split agent vs humans. The agent's typing signal is a reliable
     *  "agent is busy" indicator even through long single tool calls. */
    fun typing(roomId: String): Flow<TypingState>

    /** Broadcast our own typing state into [roomId] so other clients see us composing. */
    suspend fun setTyping(roomId: String, typing: Boolean)

    /** End the current session and clear local transport state. */
    suspend fun logout()

    /** The Matrix-only surface, or null on a transport that doesn't speak Matrix. */
    val matrix: MatrixCapabilities?

    /** The gateway-only surface, or null on a transport whose rooms aren't gateway sessions. */
    val gateway: GatewayCapabilities?
}

/**
 * What only the direct (gateway) transport can do. Its rooms are real gateway sessions, so the
 * lifecycle verbs a homeserver would own — create, rename, delete, archive — go straight to the
 * gateway, and search runs server-side over full message content, which a client can never do
 * for itself (local filtering only sees the titles it already downloaded). Non-null from
 * [ChatTransport.gateway] on the direct path, null on Matrix — the exact mirror of
 * [MatrixCapabilities], so the UI asks the same kind of question in both directions instead of
 * branching on a transport flag.
 */
interface GatewayCapabilities {
    /**
     * Create a fresh gateway session, optionally titled, and return its stored id. [profile]
     * names the agent it runs as (null or the launch profile = the gateway's own); a session
     * on another profile lives in THAT profile's store and every later call names it there.
     */
    suspend fun createSession(title: String?, profile: chat.keryx.core.model.BotProfile? = null): Result<String>

    /** The profile that holds [sessionId] when it is not the launch profile's own, else null. */
    fun sessionProfile(sessionId: String): String?

    /** Retitle a session (the drawer name; the gateway's auto-title stops competing). */
    suspend fun renameSession(sessionId: String, title: String): Result<Unit>

    /** Permanently delete a session and its transcript from the gateway. */
    suspend fun deleteSession(sessionId: String): Result<Unit>

    /** Soft-hide: the session leaves the list but survives on the gateway. */
    suspend fun archiveSession(sessionId: String): Result<Unit>

    /** The reverse: back onto the list, exactly as it was. */
    suspend fun unarchiveSession(sessionId: String): Result<Unit>

    /** The archived conversations (scheduled runs excluded), newest first — the drawer's
     *  Archived shelf reads this on demand; it is never part of the live roster. */
    suspend fun archivedSessions(): Result<List<RoomProfile>>

    /**
     * The gateway's durable pin — the same flag the Desktop sidebar sets. A pinned session is
     * exempt from the auto-archive sweep, so this is "keep", not just "sort first".
     */
    suspend fun pinSession(sessionId: String, pinned: Boolean): Result<Unit>

    /**
     * Move the session's read watermark: [read] = true stamps "read up to now", false marks it
     * explicitly unread. The gateway derives `unread` from this against `last_active`, so a
     * session the agent touches after you looked flips back to unread with no further write.
     */
    suspend fun markSessionRead(sessionId: String, read: Boolean): Result<Unit>

    /**
     * Server-side session search: FTS over message content plus session-id prefix matching,
     * deduped by compression lineage (one logical chat split across stored ids answers once).
     */
    suspend fun searchSessions(query: String, limit: Int = 20): Result<List<SessionSearchHit>>

    /**
     * The gateway's model catalog, with [sessionId]'s live model overlaid on the config
     * default. A slow call on the gateway side (live pricing + endpoint probes) — fetch when
     * the picker opens, never per keystroke.
     */
    suspend fun modelOptions(sessionId: String): Result<chat.keryx.core.model.ModelCatalog>

    /**
     * Route [sessionId] to [model] on [provider] for the rest of the session (`/model … --session`
     * grammar), or — [global] — make it the gateway's default for every session (`--global`,
     * written to config.yaml; every client of that gateway follows it, not just this phone).
     * [confirm] answers a prior [chat.keryx.core.model.ModelSwitchOutcome.confirmRequired].
     */
    suspend fun selectModel(
        sessionId: String,
        model: String,
        provider: String?,
        confirm: Boolean = false,
        global: Boolean = false,
    ): Result<chat.keryx.core.model.ModelSwitchOutcome>

    // ---- Projects: the gateway's native workspace grouping (`projects.*`). Membership is
    // cwd-derived — a session belongs to whichever project claims its working directory, so
    // "moving into a project" re-homes the workspace and "new chat here" is a session born
    // with that cwd. The whole surface is direct-door: Matrix rooms are profiles, not folders.

    suspend fun projectsTree(): Result<chat.keryx.core.model.ProjectsTree>
    suspend fun projectSessions(projectId: String): Result<chat.keryx.core.model.ProjectTreeNode?>
    suspend fun projectsCatalog(): Result<chat.keryx.core.model.ProjectsCatalog>
    suspend fun createProject(name: String, folderPath: String?): Result<chat.keryx.core.model.ProjectInfo>
    suspend fun deleteProject(projectId: String): Result<Unit>
    suspend fun archiveProject(projectId: String, restore: Boolean = false): Result<Unit>
    /** Child folders of [query] on the gateway (`complete.path`, `@folder:` mode). */
    suspend fun listFolders(query: String): Result<chat.keryx.core.model.FolderPage>
    suspend fun folderExists(path: String): Result<Boolean>
    /** Create the folder [path] (and its parents) on the gateway's machine, for a new project. */
    suspend fun makeFolder(path: String): Result<Unit> = Result.failure(UnsupportedOperationException("this connection can't create folders"))
    suspend fun moveSessionToProject(sessionId: String, cwd: String): Result<Unit>
    /** A session born inside [cwd]; returns its stored id. */
    suspend fun createSessionIn(title: String?, cwd: String): Result<String>
    /** Make a session the list does not carry (another machine's, a project's) openable by
     *  id — it joins the local roster under [title] until the server lists it. */
    fun adoptSession(sessionId: String, title: String)

    // ---- Bot Mode (2.8): a Bot is a profile; its one forever conversation is the session on
    // that profile titled exactly "Bot Chat". The gateway serves every local profile from one
    // socket (`profile` on the session RPCs), so the roster, the registry lookup and the
    // create-if-missing all ride the connection this transport already holds. Direct-door
    // only by nature: a Matrix room already IS a profile there, so the door has no roster.

    /** `profiles.list`: every profile as a roster row, with its canonical chat when it exists. */
    suspend fun botRoster(): Result<chat.keryx.core.model.BotRosterSnapshot>

    /**
     * Find or create [bot]'s canonical chat and make it openable by id: the registry lookup
     * (exact title, hidden rows included) first, and only on a genuine miss a fresh hidden
     * session that follows the profile's live config, titled eagerly so a second tap adopts
     * it instead of minting a twin. [kickoff] sends the intro prompt (a newborn bot only).
     * Fails CLOSED: a lookup error is an error, never "no chat yet".
     */
    suspend fun openBotChat(bot: chat.keryx.core.model.BotProfile, kickoff: Boolean = false): Result<chat.keryx.core.model.BotChatRef>

    /**
     * Retire [bot]'s Bot Chat (2.17.3): renamed off the canonical title and archived, history
     * kept. The next [openBotChat] then mints a fresh one — the desktop's "archive retires it".
     */
    suspend fun retireBotChat(bot: chat.keryx.core.model.BotProfile): Result<Unit>

    /** [bot]'s other conversations, newest first, and the Bot Chats it has retired. */
    suspend fun botSessions(bot: chat.keryx.core.model.BotProfile): Result<chat.keryx.core.model.BotSessions>

    /** Make a session on [profile]'s store (null = the launch profile's) openable by id under
     *  [title] — [adoptSession] that also remembers whose store to ask. */
    fun adoptProfileSession(sessionId: String, profile: String?, title: String)

    // ---- Group chats (2.18): rooms of 2–6 bots hosted by this gateway (`groups.*`) ----------

    suspend fun groupRooms(): Result<List<chat.keryx.core.model.GroupRoom>>
    suspend fun createGroup(name: String, bots: List<chat.keryx.core.model.BotProfile>): Result<chat.keryx.core.model.GroupRoom>
    /** The room and its driver: who is working, what waits on the user. */
    suspend fun groupState(roomId: String): Result<Pair<chat.keryx.core.model.GroupRoom, chat.keryx.core.model.GroupDriver>>
    /** Room log events after [sinceSeq], oldest first. */
    suspend fun groupLog(roomId: String, sinceSeq: Long, limit: Int = 200): Result<chat.keryx.core.model.GroupLogPage>
    /** Post the user's message into [threadId]; [clientEventId] makes a retry idempotent. */
    suspend fun sendToGroup(roomId: String, text: String, threadId: String, clientEventId: String): Result<Unit>
    suspend fun renameGroup(roomId: String, name: String): Result<Unit>
    suspend fun stopGroup(roomId: String): Result<Unit>
    suspend fun disbandGroup(roomId: String): Result<Unit>
    suspend fun approveInGroup(roomId: String, approval: chat.keryx.core.model.GroupApproval, choice: String): Result<Unit>
    suspend fun retryInGroup(roomId: String, taskId: String): Result<Unit>

    /** `profiles.configure`: the `hermes-bots` ui_meta block (whole, see [chat.keryx.core.model.BotProfile.meta]) and/or the description. */
    suspend fun configureBot(name: String, meta: kotlinx.serialization.json.JsonObject?, description: String?): Result<Unit>

    /** `profiles.create`: a new profile, fresh or cloned from [cloneFrom]. */
    suspend fun createBot(name: String, description: String?, cloneFrom: String?): Result<Unit>

    /** The profile's uploaded avatar bytes, or null when it has none. */
    suspend fun botAvatar(name: String): Result<ByteArray?>

    /** `profiles.set_asset`: store [image] (PNG/JPEG/WebP, under 2 MB) as the profile's avatar; null clears it (3.1). */
    suspend fun setBotAvatar(name: String, image: ByteArray?): Result<Unit> =
        Result.failure(UnsupportedOperationException("avatars"))

    /** `pet.gallery`: the gateway's pet gallery with what is installed here (3.1). */
    suspend fun petGallery(): Result<List<chat.keryx.core.model.PetEntry>> =
        Result.failure(UnsupportedOperationException("pets"))

    /** `pet.thumb`: one pet's still frame as PNG bytes, or null when the gateway has none. */
    suspend fun petThumb(slug: String, url: String): Result<ByteArray?> =
        Result.failure(UnsupportedOperationException("pets"))

    /**
     * Bot chats are hidden rows in OTHER profiles' stores — the session list never carries
     * them. The delegate that owns the roster publishes them as rooms so they can be
     * selected, restored after a relaunch and watched for notifications like any row.
     */
    fun publishBotRows(rows: List<RoomProfile>)

    /** Stored ids with a turn in flight right now — the "active now" signal for the roster. */
    fun busySessionIds(): Flow<Set<String>>

    /**
     * Stored ids some OTHER door (the terminal, cron, another device) is working right now, as
     * far as the gateway's session rows say (3.1.0-beta.4). Kept apart from [busySessionIds],
     * which means "a turn THIS client runs"; the roster shows the two together. Empty where the
     * door cannot tell.
     */
    fun foreignLiveIds(): Flow<Set<String>> = kotlinx.coroutines.flow.flowOf(emptySet())

    // The Shipyard is NOT on this seam: its git routes live on the keryx payload surface
    // (Hermes Link base), which both doors reach the same way — see ShipyardRest. Routing
    // it through the transport left Matrix silently empty and aimed direct at a server
    // that never mounts the routes (the 2.6.0 device walk, 08-31).
}

/** One hit from the gateway's session search: the session, plus the line that matched. */
data class SessionSearchHit(
    val sessionId: String,
    val title: String,
    /** The matching message text, with the query wrapped in `>>>…<<<` by the server. */
    val snippet: String,
    val role: String,
    val lastActive: Long,
)

/**
 * What only a Matrix transport can do. Non-null from [ChatTransport.matrix] on Matrix, null on
 * the direct path — the UI gates each affordance on its presence instead of catching failures.
 */
interface MatrixCapabilities {
    /** Password login against the configured homeserver. Url + insecure flag come from settings. */
    suspend fun login(username: String, password: String): Result<Unit>

    /** Redact (delete) a message. Own messages always work; others need room power. */
    suspend fun redactMessage(roomId: String, eventId: String): Result<Unit>

    /** Pull the full member list for [roomId] (lazy-loaded members otherwise stay raw MXIDs). */
    suspend fun ensureMembersLoaded(roomId: String)

    /** Download bytes for an mxc:// content URI (e.g. a room avatar), or null on failure. */
    suspend fun avatarBytes(mxc: String): ByteArray?

    /** Upload [bytes] and set it as the room's avatar (server-side m.room.avatar state event). */
    suspend fun setRoomAvatar(roomId: String, bytes: ByteArray, contentType: String): Result<Unit>

    /** Rooms this account is invited to but hasn't joined (live — updates on sync). */
    fun getInvites(): Flow<List<RoomInvite>>

    /** Accept an invite: join the room. It enters the room list on the next sync. */
    suspend fun acceptInvite(roomId: String): Result<Unit>

    /** Open (or create) a direct-message room with [userId]. Returns the room id. */
    suspend fun startDirectMessage(userId: String): Result<String>

    /** Create a private room named [name], optionally inviting [inviteUserIds]. Returns room id. */
    suspend fun createRoom(name: String, inviteUserIds: List<String>): Result<String>

    /** Join a room by `#alias:server` or `!roomid:server`. Returns the joined room id. */
    suspend fun joinRoomByAddress(address: String): Result<String>

    /** Invite [userId] into [roomId] (needs invite power in the room). */
    suspend fun inviteUser(roomId: String, userId: String): Result<Unit>

    /** Leave a room — also how an invite is declined (same Matrix call). */
    suspend fun leaveRoom(roomId: String): Result<Unit>
}

/**
 * A transport that knows each session's runtime facts (its model, how full its context is)
 * without asking Hermes Link: the direct door from the gateway's own events, the demo from its
 * script. The composer's model pill and context ring read this.
 */
interface SessionMetaSource {
    fun sessionMeta(sessionId: String): Flow<chat.keryx.core.model.SessionMeta>
}

/**
 * A transport whose sessions carry the agent's own instruments: the Flight Plan it is ticking
 * off and the approval it stopped on. The direct door reads them off the gateway's events, the
 * demo plays them from its script, so the strip and the card above the composer are the same
 * on both.
 */
interface AgentInstruments {
    fun todoPlan(sessionId: String): Flow<chat.keryx.core.model.TodoPlan?>

    fun pendingApproval(sessionId: String): Flow<chat.keryx.core.model.ApprovalRequest?>

    /** Answers the open approval with one of its choices. False = it had already gone (expired,
     *  answered elsewhere, or not the [expectedRequestId] any more). */
    suspend fun respondApproval(
        sessionId: String,
        choice: String,
        expectedRequestId: String? = null,
        /** Why the user denied an ACCESS / NETWORK card (Hermes 1.0); ignored for commands. */
        reason: String? = null,
    ): Result<Boolean>

    /** Each session whose turn just ended, as it ends: the authoritative "done", ahead of any
     *  quiet window (the gateway's `message.complete`; the demo's last word). */
    fun turnEnds(): Flow<String> = kotlinx.coroutines.flow.emptyFlow()
}
