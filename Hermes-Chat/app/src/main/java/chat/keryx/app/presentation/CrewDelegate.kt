package chat.keryx.app.presentation

import chat.keryx.app.KeryxText
import chat.keryx.app.R
import chat.keryx.core.model.CrewRosterEntry
import chat.keryx.core.model.CrewState
import chat.keryx.core.transport.ChatTransport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The crew (3.2): every helper the agent has out, read from the gateway itself — the data the
 * helper views draw from, whatever they end up looking like. The direct door only; on the
 * Matrix door every flow stays empty and every verb is a no-op.
 *
 * - [roster]: live helper counts per conversation (stored id → entry), for the session list
 *   and the bot faces. The transport keeps it fresh: once the socket is up, on every return to
 *   the screen, shortly after a helper goes out or lands, and every 30 s while any is out.
 * - [crews]: each profile's whole crew, spawn pause and limits — read on demand
 *   ([refreshCrews]), for the Crew panel.
 * - [setPaused], [followUp]: the two crew verbs the gateway has beyond steer/stop/tail
 *   (those stay on [TurnControlDelegate]).
 */
class CrewDelegate(
    deps: GatewayDeps,
    private val transport: ChatTransport,
) {
    private val scope = deps.scope
    private val toast = deps.toast
    private val direct get() = transport as? chat.keryx.app.transport.direct.DirectTransport

    private val emptyRoster = MutableStateFlow<Map<String, CrewRosterEntry>>(emptyMap()).asStateFlow()

    /** Live helpers per conversation, keyed by stored session id. Empty on the Matrix door. */
    val roster: StateFlow<Map<String, CrewRosterEntry>> get() = direct?.crewRoster() ?: emptyRoster

    /** Ask now rather than wait — the drawer opening, a pull to refresh. */
    fun refreshRoster() {
        val d = direct ?: return
        scope.launch { d.refreshCrewRoster() }
    }

    private val _crews = MutableStateFlow<List<CrewState>>(emptyList())

    /** The profiles the Crew view last asked about, so a change can re-read the same set. */
    @Volatile private var lastProfiles: List<String> = emptyList()

    init {
        // `/stop`, `/pause`, `/review`… changed the crew: a view that has read it reads again.
        // Nothing is read for a view that never asked.
        direct?.let { d ->
            scope.launch { d.crewChanged.collect { if (_crews.value.isNotEmpty()) refreshCrews(lastProfiles) } }
        }
    }

    /** One [CrewState] per profile that answered, the launch profile first. */
    val crews: StateFlow<List<CrewState>> = _crews.asStateFlow()

    /**
     * Read every profile's crew. [profiles] are the profile names to ask besides the launch
     * profile (null), e.g. the bot roster's; a profile that refuses is left out, not an error.
     */
    fun refreshCrews(profiles: Collection<String> = emptyList()) {
        val d = direct ?: return
        lastProfiles = profiles.toList()
        scope.launch {
            val asked = listOf<String?>(null) + profiles.filter { it.isNotBlank() && it != "default" }.distinct()
            _crews.value = asked.mapNotNull { p -> d.crewStatus(p).getOrNull() }
        }
    }

    /** Hold (true) or release (false) new helpers for [profile] (null = the launch profile).
     *  The running ones finish either way. The crew list repaints from the gateway's answer. */
    fun setPaused(profile: String?, paused: Boolean) {
        val d = direct ?: return
        scope.launch {
            d.pauseCrew(profile, paused)
                .onSuccess { now ->
                    _crews.value = _crews.value.map { if (it.profile == profile) it.copy(paused = now) else it }
                    toast(KeryxText.get(if (now) R.string.app_crew_paused else R.string.app_crew_unpaused))
                }
                .onFailure { toast(KeryxText.get(R.string.app_send_failed, it.message?.take(80).orEmpty())) }
        }
    }

    /**
     * Ask a FINISHED helper a follow-up. Goes to the chat that sent it ([parentSessionId]),
     * queued, as a plain request that the agent continue that helper — Hermes has no gateway
     * verb for it (see [chat.keryx.app.transport.direct.DirectTransport.continueCrew]). The
     * helper reruns on its own conversation and lands again under the same id, so its wing
     * comes back as "picked up again".
     */
    /** A landed helper's own saved chat, looked up by its id through the chat that sent it. */
    suspend fun childSessionOf(parentSessionId: String, subagentId: String): String? =
        direct?.childSessionOf(parentSessionId, subagentId)

    fun followUp(parentSessionId: String, subagentId: String, goal: String, role: String, message: String) {
        val d = direct ?: return
        if (parentSessionId.isBlank() || subagentId.isBlank() || message.isBlank()) return
        scope.launch {
            d.continueCrew(parentSessionId, subagentId, goal, message)
                .onSuccess { toast(KeryxText.get(R.string.app_crew_followed_up, role)) }
                .onFailure { toast(KeryxText.get(R.string.app_send_failed, it.message?.take(80).orEmpty())) }
        }
    }
}
