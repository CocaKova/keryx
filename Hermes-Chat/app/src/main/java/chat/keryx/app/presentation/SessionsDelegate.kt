package chat.keryx.app.presentation

import chat.keryx.app.R
import chat.keryx.app.KeryxText
import chat.keryx.app.domain.repository.SettingsRepository
import chat.keryx.core.model.RoomProfile
import chat.keryx.core.transport.ChatTransport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** How long a first message waits for its new session to take the model you picked. */
private const val MODEL_PIN_WAIT_MS = 8_000L

/** Two taps on New chat closer than this are one. */
private const val NEW_CHAT_TAP_GAP_MS = 1_500L

/** Lets one tap through, then none until [gapMs] after it. */
internal class TapGate(private val gapMs: Long) {
    private var last: Long? = null
    fun tap(nowMs: Long): Boolean {
        val since = last?.let { nowMs - it }
        if (since != null && since in 0 until gapMs) return false
        last = nowMs
        return true
    }
}

/**
 * The session list's verbs (split out of [ChatViewModel] in 3.0): pin, mark unread, create
 * (temporary, sticky model), rename, archive and restore, delete, older pages, search, and
 * the drawer's Needs-you / Running sets. Mostly the direct door's; pins work on both.
 */
class SessionsDelegate(
    deps: GatewayDeps,
    private val transport: ChatTransport,
    private val rooms: StateFlow<List<RoomProfile>>,
    private val models: ModelDelegate,
    private val openRoomById: (String) -> Unit,
    /** Leave [roomId] if it is the open one: the next room, or none. */
    private val moveOffRoom: (roomId: String) -> Unit,
) {
    private val scope = deps.scope
    private val settings: SettingsRepository = deps.settings
    private val toast = deps.toast
    private val notice = deps.notice
    private val gateway get() = transport.gateway
    private val direct get() = transport as? chat.keryx.app.transport.direct.DirectTransport

    // Two pin ledgers, one per door, and the UI reads one set. Matrix rooms pin into the
    // phone's own ledger (a homeserver has no such flag). Gateway sessions pin ON THE GATEWAY —
    // the Desktop sidebar's durable "keep" flag, which also exempts the session from the
    // auto-archive sweep — so on the direct door the set is read straight off the roster
    // rows, and the phone's ledger is not consulted at all (it would drift from the truth the
    // moment Desktop pinned something).
    private val _localPinnedRoomIds = MutableStateFlow(settings.pinnedRoomIds)
    val pinnedRoomIds: StateFlow<Set<String>> =
        combine(_localPinnedRoomIds, rooms) { local, rooms ->
            if (transport.matrix == null) rooms.filter { it.pinned }.mapTo(LinkedHashSet()) { it.id }
            else local
        }.stateIn(scope, SharingStarted.Eagerly, if (transport.matrix == null) emptySet() else settings.pinnedRoomIds)

    /** [undoable]: say what happened with an Undo (2.16). The Undo itself flips back quietly —
     *  an undo that offers to undo itself is a loop, not a safety net. */
    fun togglePin(roomId: String, undoable: Boolean = true) {
        val gw = gateway
        val name = rooms.value.firstOrNull { it.id == roomId }?.name?.takeIf { it.isNotBlank() }
        fun undo(pinnedNow: Boolean) {
            if (!undoable) return
            val what = if (name != null) KeryxText.get(if (pinnedNow) R.string.app_pinned_named else R.string.app_unpinned_named, name.take(40))
            else KeryxText.get(if (pinnedNow) R.string.app_pinned else R.string.app_unpinned)
            notice(KeryxNotice.undo(what) { togglePin(roomId, undoable = false) })
        }
        if (gw != null) {
            val nowPinned = roomId in pinnedRoomIds.value
            scope.launch {
                gw.pinSession(roomId, pinned = !nowPinned)
                    .onSuccess { undo(pinnedNow = !nowPinned) }
                    .onFailure { toast(KeryxText.get(if (nowPinned) R.string.app_unpin_failed else R.string.app_pin_failed, it.message?.take(80).orEmpty())) }
            }
            return
        }
        val updated = _localPinnedRoomIds.value.toMutableSet()
        val pinnedNow = updated.add(roomId)
        if (!pinnedNow) updated.remove(roomId)
        _localPinnedRoomIds.value = updated
        settings.pinnedRoomIds = updated
        undo(pinnedNow)
    }

    /** Direct door: flip the gateway's read watermark to "explicitly unread" — the Desktop
     *  sidebar's Mark as unread. The row reads unread until it is opened again. */
    fun markSessionUnread(sessionId: String) {
        val gw = gateway ?: return
        scope.launch {
            gw.markSessionRead(sessionId, read = false)
                .onSuccess {
                    notice(KeryxNotice.undo(KeryxText.get(R.string.app_marked_unread)) {
                        scope.launch {
                            gw.markSessionRead(sessionId, read = true)
                                .onFailure { toast(KeryxText.get(R.string.app_mark_read_failed, it.message?.take(80).orEmpty())) }
                        }
                    })
                }
                .onFailure { toast(KeryxText.get(R.string.app_mark_unread_failed, it.message?.take(80).orEmpty())) }
        }
    }

    // --- Gateway sessions (direct door): the lifecycle the homeserver would otherwise own -------
    // The mirror of the ViewModel's Matrix membership block — same shapes, the other capability.

    /** Sessions the user asked to be TEMPORARY — normal rooms until the next cold start,
     *  which deletes them from the gateway (see [sweepTemporarySessions]). */
    private val _temporarySessionIds = MutableStateFlow(settings.temporarySessionIds)
    val temporarySessionIds: StateFlow<Set<String>> = _temporarySessionIds.asStateFlow()

    private fun markTemporary(sessionId: String) {
        settings.temporarySessionIds = settings.temporarySessionIds + sessionId
        _temporarySessionIds.value = settings.temporarySessionIds
    }

    private fun unmarkTemporary(sessionId: String) {
        settings.temporarySessionIds = settings.temporarySessionIds - sessionId
        _temporarySessionIds.value = settings.temporarySessionIds
    }

    /**
     * The temporary contract, kept at launch: every ledgered session is deleted from the
     * gateway. Cold-start-only on purpose — deleting the moment you switch rooms would eat a
     * conversation you meant to hop back to, and hooking app-background would kill the chat
     * you are IN the moment you check a text. An id whose delete fails (offline, gateway
     * down) stays ledgered and dies at the next launch instead; one already gone elsewhere
     * comes off the ledger regardless, or it would be retried forever.
     */
    fun sweepTemporarySessions() {
        val doomed = settings.temporarySessionIds
        if (doomed.isEmpty()) return
        // Before the room restore runs: last night's temp must not greet you as today's room.
        if (settings.lastRoomId in doomed) settings.lastRoomId = null
        scope.launch {
            val gw = gateway ?: return@launch
            // Off the ledger: deleted now, or the gateway says it is already gone. Not "missing
            // from the roster": the roster is one page, and a failed delete of an older temp
            // dropped off it was forgotten, never swept.
            val done = doomed.filterTo(mutableSetOf()) { id ->
                val r = gw.deleteSession(id)
                r.isSuccess || deleteSaysGone(r.exceptionOrNull())
            }
            // Minus what was swept, not overwritten: a temp marked while the sweep ran stays.
            settings.temporarySessionIds = settings.temporarySessionIds - done
            _temporarySessionIds.value = settings.temporarySessionIds
        }
    }

    private val _stickyModel = MutableStateFlow(settings.stickyModel)
    val stickyModel: StateFlow<Boolean> = _stickyModel.asStateFlow()
    fun setStickyModel(on: Boolean) {
        _stickyModel.value = on
        settings.stickyModel = on
    }

    /**
     * A new session starts on the last model you picked (2.10) — the Desktop's rule ("pick a
     * model once and the next new chat opens on it"), and the missing "default model for
     * Keryx". Applies straight to the session, never to the profile default; the pick that
     * needs confirming (an expensive model) is left to the picker, with a word.
     */
    fun applyStickyModel(sessionId: String): kotlinx.coroutines.Job? {
        if (!settings.stickyModel) return null
        val recents = settings.recentModels
        if (recents.isEmpty()) return null
        val gw = gateway ?: return null
        return scope.launch {
            // Resolve the ledger against what the gateway serves NOW. A remembered route the
            // brain no longer carries (the local model was swapped under the same endpoint)
            // is skipped, not pinned: the gateway accepts any name for a custom endpoint and the
            // first turn dies on it later — and every new chat would reopen on the ghost.
            // Every way out below says so: a silent skip read as "sticky model doesn't work".
            val catalog = gw.modelOptions(sessionId).getOrElse {
                android.util.Log.w("KeryxModel", "sticky model: catalog unavailable: ${it.message}")
                toast(KeryxText.get(R.string.app_sticky_no_catalog))
                return@launch
            }
            val lastName = recents.first().substringAfter('|')
            val choice = chat.keryx.core.model.ModelPicker.stickyChoice(recents, catalog) ?: run {
                toast(KeryxText.get(R.string.app_sticky_not_served, lastName))
                return@launch
            }
            // The ledger fell through to an older pick: say the newest one is gone, not "your last pick".
            val fellBack = chat.keryx.core.model.ModelPicker.recentKey(choice) != recents.first()
            // Already this session's route: nothing to switch, and no "model changed" notice
            // to inject into a chat that has not started.
            if (catalog.isCurrent(choice)) {
                if (fellBack) toast(KeryxText.get(R.string.app_sticky_not_served, lastName))
                return@launch
            }
            val model = choice.name
            gw.selectModel(sessionId, model, choice.provider)
                .onSuccess { out ->
                    if (out.confirmRequired) toast(KeryxText.get(R.string.app_sticky_needs_confirm, model))
                    else {
                        // The pill and the reasoning dial read the route it switched to now,
                        // not the profile default a chat without a first message reports.
                        models.adopt(sessionId, catalog, out.model.ifBlank { model }, choice.provider)
                        // Never silent: a chat that opens on a model other than the gateway's
                        // says so, and says why, so a surprise on the first turn is impossible.
                        toast(
                            if (fellBack) KeryxText.get(R.string.app_sticky_opened_fallback, model, lastName)
                            else KeryxText.get(R.string.app_sticky_opened, model),
                        )
                    }
                }
                .onFailure {
                    android.util.Log.w("KeryxModel", "sticky model refused: ${it.message}")
                    toast(KeryxText.get(R.string.app_sticky_refused, model))
                }
        }
    }

    private val newChatTaps = TapGate(NEW_CHAT_TAP_GAP_MS)

    /** Whether a tap on a New chat button counts: the second half of a double tap doesn't. Asked in
     *  the tap itself, because a button drawn disabled is only disabled from the next frame on. */
    fun newChatTap(): Boolean = newChatTaps.tap(android.os.SystemClock.uptimeMillis())

    private val _creating = MutableStateFlow(false)
    /** A new session is on its way from the gateway. */
    val creating: StateFlow<Boolean> = _creating.asStateFlow()

    /**
     * A fresh gateway session, opened. [profile] picks the agent it runs as (2.17.3); null or
     * the launch profile is the gateway's own. Another agent's session runs on that agent's
     * own model, so the "last model picked" pin is for the launch profile's sessions only.
     */
    fun createSession(
        title: String,
        temporary: Boolean = false,
        profile: chat.keryx.core.model.BotProfile? = null,
        /** The new session's id once its model is settled, so a first message sent from here runs
         *  on the model you picked. Its room may not be on screen yet. */
        onReady: (String) -> Unit = {},
        onDone: (String?) -> Unit,
    ) {
        scope.launch {
            _creating.value = true
            val made = try {
                gateway?.createSession(title.trim().ifBlank { null }, profile)
            } finally {
                _creating.value = false
            }
            made
                ?.onSuccess { sessionId ->
                    if (temporary) markTemporary(sessionId)
                    val pin = if (profile == null || profile.isDefault) applyStickyModel(sessionId) else null
                    openRoomById(sessionId); onDone(null)
                    kotlinx.coroutines.withTimeoutOrNull(MODEL_PIN_WAIT_MS) { pin?.join() }
                    onReady(sessionId)
                }
                ?.onFailure { onDone(it.message?.take(120) ?: KeryxText.get(R.string.app_create_session_failed)) }
        }
    }

    fun renameSession(sessionId: String, title: String) {
        scope.launch {
            gateway?.renameSession(sessionId, title)
                ?.onFailure { toast(KeryxText.get(R.string.app_rename_failed, it.message?.take(80).orEmpty())) }
        }
    }

    /**
     * Archive (2.10): the row leaves the list and stays resumable — the gateway's soft-hide,
     * the Desktop's "Archive". The open session stays open; you are in it, and the next
     * message would put it straight back anyway. Never a move-off, never a toast of success:
     * the row leaving is the feedback.
     *
     * Archive and its reverse each say so with an Undo that is the other (2.16); the Undo
     * runs quietly ([undoable] false) so the two never volley.
     */
    fun archiveSession(sessionId: String, undoable: Boolean = true) {
        val name = rooms.value.firstOrNull { it.id == sessionId }?.name?.takeIf { it.isNotBlank() }
        scope.launch {
            gateway?.archiveSession(sessionId)
                ?.onFailure { toast(KeryxText.get(R.string.app_archive_failed, it.message?.take(80).orEmpty())) }
                ?.onSuccess {
                    _archivedRooms.value = _archivedRooms.value.filterNot { it.id == sessionId }
                    if (undoable) notice(
                        KeryxNotice.undo(if (name != null) KeryxText.get(R.string.app_archived_named, name.take(40)) else KeryxText.get(R.string.app_archived)) {
                            unarchiveSession(sessionId, undoable = false)
                        }
                    )
                }
        }
    }

    fun unarchiveSession(sessionId: String, undoable: Boolean = true) {
        val name = _archivedRooms.value.firstOrNull { it.id == sessionId }?.name?.takeIf { it.isNotBlank() }
        scope.launch {
            gateway?.unarchiveSession(sessionId)
                ?.onFailure { toast(KeryxText.get(R.string.app_restore_failed, it.message?.take(80).orEmpty())) }
                ?.onSuccess {
                    _archivedRooms.value = _archivedRooms.value.filterNot { it.id == sessionId }
                    if (undoable) notice(
                        KeryxNotice.undo(if (name != null) KeryxText.get(R.string.app_restored_named, name.take(40)) else KeryxText.get(R.string.app_restored)) {
                            archiveSession(sessionId, undoable = false)
                        }
                    )
                }
        }
    }

    /** The Archived shelf's rows — fetched when the shelf is opened, never part of the roster. */
    private val _archivedRooms = MutableStateFlow<List<RoomProfile>>(emptyList())
    val archivedRooms: StateFlow<List<RoomProfile>> = _archivedRooms.asStateFlow()

    fun loadArchivedSessions() {
        scope.launch {
            gateway?.archivedSessions()
                ?.onSuccess { _archivedRooms.value = it }
                ?.onFailure { toast(KeryxText.get(R.string.app_archive_read_failed, it.message?.take(80).orEmpty())) }
        }
    }

    /** The roster's next page (2.10) — the drawer's "show older" row. */
    val hasMoreSessions: StateFlow<Boolean> =
        (direct?.hasMoreSessions() ?: flowOf(false)).stateIn(scope, SharingStarted.Eagerly, false)
    val loadingMoreSessions: StateFlow<Boolean> =
        (direct?.loadingMoreSessions() ?: flowOf(false)).stateIn(scope, SharingStarted.Eagerly, false)
    fun loadMoreSessions() {
        val d = direct ?: return
        scope.launch {
            d.loadMoreSessions().onFailure { toast(KeryxText.get(R.string.app_older_sessions_failed, it.message?.take(80).orEmpty())) }
        }
    }

    /** Stored ids with a decision waiting on you — an approval, a clarify, a secret, a sudo.
     *  The drawer's "Needs you" filter; the shade already keeps this map for notifications. */
    val needsYouIds: StateFlow<Set<String>> =
        (direct?.shadePending() ?: flowOf(emptyMap()))
            .map { it.keys }
            .stateIn(scope, SharingStarted.Eagerly, emptySet())

    /** Stored ids with a turn in flight — the drawer's "Running" filter and its working mark.
     *  Turns from other doors count too (3.1.0-beta.4): a session the agent was working from
     *  the terminal or a cron run sat in the drawer looking idle, because only this phone's
     *  own turns were in the set. */
    val busySessionIds: StateFlow<Set<String>> =
        gateway?.let { g -> combine(g.busySessionIds(), g.foreignLiveIds()) { mine, elsewhere -> mine + elsewhere } }
            ?.stateIn(scope, SharingStarted.Eagerly, emptySet())
            ?: MutableStateFlow<Set<String>>(emptySet()).asStateFlow()

    fun deleteSession(sessionId: String) {
        scope.launch {
            gateway?.deleteSession(sessionId)
                ?.onSuccess {
                    toast(KeryxText.get(R.string.app_session_deleted))
                    unmarkTemporary(sessionId) // a hand-deleted temp owes the sweep nothing
                    if (settings.lastRoomId == sessionId) settings.lastRoomId = null
                    // Move off the dead session so the chat pane never points at a transcript
                    // that's gone (same shape as leaveRoom's move-off).
                    moveOffRoom(sessionId)
                }
                ?.onFailure { toast(KeryxText.get(R.string.app_delete_failed, it.message?.take(80).orEmpty())) }
        }
    }

    /**
     * Many at once (3.1, the drawer's Select mode). One after another, never in parallel —
     * the gateway handles each the same way the single verbs do — and ONE line at the end
     * instead of a toast per row. Archive and restore carry a single Undo that reverses the
     * whole batch quietly; delete has its confirm dialog in front and no undo, same as one.
     */
    fun archiveSessions(ids: Collection<String>, undoable: Boolean = true): Unit =
        bulk(ids, { gateway?.archiveSession(it) }, R.string.app_archive_failed) { done ->
            _archivedRooms.value = _archivedRooms.value.filterNot { it.id in done }
            if (undoable) notice(KeryxNotice.undo(KeryxText.get(R.string.app_bulk_archived, done.size)) {
                unarchiveSessions(done, undoable = false)
            })
        }

    fun unarchiveSessions(ids: Collection<String>, undoable: Boolean = true): Unit =
        bulk(ids, { gateway?.unarchiveSession(it) }, R.string.app_restore_failed) { done ->
            _archivedRooms.value = _archivedRooms.value.filterNot { it.id in done }
            if (undoable) notice(KeryxNotice.undo(KeryxText.get(R.string.app_bulk_restored, done.size)) {
                archiveSessions(done, undoable = false)
            })
        }

    fun deleteSessions(ids: Collection<String>): Unit =
        bulk(ids, { gateway?.deleteSession(it) }, R.string.app_delete_failed) { done ->
            done.forEach { id ->
                unmarkTemporary(id)
                if (settings.lastRoomId == id) settings.lastRoomId = null
                moveOffRoom(id)
            }
            toast(KeryxText.get(R.string.app_bulk_deleted, done.size))
        }

    /** Runs [op] over [ids] in order. [onDone] gets the ids that went through (it says so
     *  itself); a failure count, with the first error, follows as its own toast. */
    private fun bulk(
        ids: Collection<String>,
        op: suspend (String) -> Result<Unit>?,
        failRes: Int,
        onDone: (List<String>) -> Unit,
    ) {
        val todo = ids.distinct()
        if (todo.isEmpty()) return
        scope.launch {
            val done = mutableListOf<String>()
            var failed = 0
            var firstError: String? = null
            for (id in todo) {
                val r = op(id) ?: Result.failure(IllegalStateException(KeryxText.get(R.string.agent_link_off_short)))
                r.onSuccess { done += id }.onFailure {
                    failed++
                    if (firstError == null) firstError = it.message?.take(80).orEmpty()
                }
            }
            if (done.isNotEmpty()) onDone(done)
            if (failed > 0) toast(
                KeryxText.get(R.string.app_bulk_failed, failed, KeryxText.get(failRes, firstError.orEmpty())),
            )
        }
    }

    /** Server-side transcript search (drawer deep search). Empty off the direct door. */
    suspend fun searchGatewaySessions(query: String): List<chat.keryx.core.transport.SessionSearchHit> =
        gateway?.searchSessions(query)?.getOrNull() ?: emptyList()
}

/**
 * A delete that failed because the session is already gone (deleted elsewhere, or by an earlier
 * sweep whose answer was lost): the gateway's "session not found" fence, or a 404/410 on the
 * delete itself. Anything else (offline, a 5xx) is worth another try at the next launch.
 */
internal fun deleteSaysGone(error: Throwable?): Boolean {
    val m = error?.message ?: return false
    return m.startsWith("session not found") || m.startsWith("HTTP 404 ") || m.startsWith("HTTP 410 ")
}
