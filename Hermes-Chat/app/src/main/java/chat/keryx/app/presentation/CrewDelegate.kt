package chat.keryx.app.presentation

import chat.keryx.app.KeryxText
import chat.keryx.app.R
import chat.keryx.core.model.CrewBoard
import chat.keryx.core.model.CrewRosterEntry
import chat.keryx.core.model.CrewSeen
import chat.keryx.core.model.CrewState
import chat.keryx.core.transport.ChatTransport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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
 * - [seen]: every helper the crew reads have named, the landed ones kept a while ([CrewBoard]).
 * - [answers]: what a landed helper came back with, read once from its own saved chat.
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

    private val _seen = MutableStateFlow<Map<String, CrewSeen>>(emptyMap())

    /** Every helper known, by id: the ones out, and the landed ones for as long as [CrewBoard] keeps them. */
    val seen: StateFlow<Map<String, CrewSeen>> = _seen.asStateFlow()

    /** What a landed helper left. Not being able to read it is not the same as it saying nothing. */
    data class Answer(val text: String = "", val reading: Boolean = false, val error: String? = null)

    private val _answers = MutableStateFlow<Map<String, Answer>>(emptyMap())
    val answers: StateFlow<Map<String, Answer>> = _answers.asStateFlow()

    init {
        // `/stop`, `/pause`, `/review`… changed the crew: a view that has read it reads again.
        // Nothing is read for a view that never asked.
        direct?.let { d ->
            scope.launch { d.crewChanged.collect { if (_crews.value.isNotEmpty()) refreshCrews(lastProfiles) } }
            // The gateway forgets a helper the moment it lands. Whenever the set that is out
            // changes, read the crew, so one that lands before the Crew page is ever opened is
            // still there to be read. The roster is only polled while something is out.
            scope.launch {
                d.crewRoster().collect { r ->
                    if (r.values.any { it.helpers > 0 } || _seen.value.values.any { it.flying }) refreshCrews(lastProfiles)
                }
            }
        }
    }

    /** One [CrewState] per profile that answered, the launch profile first. */
    val crews: StateFlow<List<CrewState>> = _crews.asStateFlow()

    /**
     * Read every profile's crew. [profiles] are the profile names to ask besides the launch
     * profile (null), e.g. the bot roster's; a profile that refuses is left out, not an error.
     */
    fun refreshCrews(profiles: Collection<String> = emptyList()) {
        (transport as? chat.keryx.app.transport.demo.DemoTransport)?.let {
            if (_seen.value.isEmpty()) {
                val now = System.currentTimeMillis()
                _crews.value = chat.keryx.app.transport.demo.DemoCrew.crews(now)
                _seen.value = chat.keryx.app.transport.demo.DemoCrew.seen(now)
                _answers.value = chat.keryx.app.transport.demo.DemoCrew.ANSWERS.mapValues { Answer(it.value) }
            }
            return
        }
        val d = direct ?: return
        lastProfiles = profiles.toList()
        scope.launch {
            val asked = listOf<String?>(null) + profiles.filter { it.isNotBlank() && it != "default" }.distinct()
            val crews = asked.mapNotNull { p -> d.crewStatus(p).getOrNull() }
            _crews.value = crews
            _seen.update { CrewBoard.fold(it, crews, System.currentTimeMillis()) }
            // One that flies again will come back with a new answer; one that left takes its own along.
            _answers.update { a -> a.filterKeys { id -> _seen.value[id]?.flying == false } }
        }
    }

    /** Read what a landed helper came back with: once, or again after a failure. [fetch] reads a saved chat's messages. */
    fun readAnswer(id: String, fetch: suspend (id: String, profile: String?) -> Result<List<chat.keryx.app.data.remote.HermesStreamClient.HubMessage>>) {
        val d = direct ?: return
        val s = _seen.value[id]?.takeIf { !it.flying } ?: return
        if (_answers.value[id]?.let { it.error == null } == true) return
        _answers.update { it + (id to Answer(reading = true)) }
        scope.launch {
            val child = s.member.delegation.sessionId.ifBlank { d.childSessionOf(CrewBoard.rootOf(s, _seen.value), id).orEmpty() }
            val said = if (child.isBlank()) Answer(error = KeryxText.get(R.string.agent_sub_no_session_id)) else fetch(child, d.profileForSession(CrewBoard.rootOf(s, _seen.value))).fold(
                onSuccess = { m -> Answer(m.lastOrNull { it.role == "assistant" && it.content.isNotBlank() }?.content?.trim().orEmpty()) },
                onFailure = { Answer(error = it.message?.take(120) ?: KeryxText.get(R.string.agent_unknown_error)) },
            )
            _answers.update { if (id in it) it + (id to said) else it }
        }
    }

    /** Stop one helper, from the chat it all started from: the gateway only takes a stop there. */
    fun stop(id: String, stopOne: (root: String, id: String, onStopped: () -> Unit) -> Unit) {
        // It may have landed while the question was up: then there is nothing to stop.
        val s = _seen.value[id]?.takeIf { it.flying } ?: return
        stopOne(CrewBoard.rootOf(s, _seen.value), id) { markStopped(id) }
        readSoon()
    }

    /** Only once the gateway said it found and stopped it: a stop that missed leaves the row as it is. */
    private fun markStopped(id: String) = _seen.update { m -> m[id]?.let { m + (id to it.copy(stopped = true)) } ?: m }

    /** Stop every helper that is out, the ones that send others first, with one notice for all. */
    fun stopAll() {
        val d = direct ?: return
        val out = _seen.value.values.filter { it.flying }.sortedBy { if (it.member.parentId.isBlank()) 0 else 1 }
        if (out.isEmpty()) return
        scope.launch {
            var error: Throwable? = null
            var stopped = 0
            out.forEach { s ->
                val root = CrewBoard.rootOf(s, _seen.value)
                if (root.isBlank()) return@forEach
                d.stopCrew(root, s.id)
                    .onSuccess { found -> if (found) { stopped++; markStopped(s.id) } }
                    .onFailure { error = it }
            }
            val e = error
            toast(
                when {
                    e != null -> KeryxText.get(R.string.app_stop_failed, e.message?.take(80).orEmpty())
                    stopped < out.size -> KeryxText.get(R.string.h37_crew_stopped_some, stopped, out.size)
                    else -> KeryxText.get(R.string.h37_crew_stopped_all)
                },
            )
            readSoon()
        }
    }

    /** A stop lands at the helper's next step: look again shortly, then once more. */
    private fun readSoon() {
        scope.launch {
            repeat(2) {
                kotlinx.coroutines.delay(STOP_LOOK_MS)
                refreshCrews(lastProfiles)
            }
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

    private companion object {
        const val STOP_LOOK_MS = 2_500L
    }
}
