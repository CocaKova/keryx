package chat.keryx.core.model

/**
 * The crew (3.2): every helper the agent has out, read from the gateway rather than pieced
 * together from the frames this phone happened to hear.
 *
 * Hermes 1.0 answers three questions about helpers, each from a different place:
 * - `subagent.list` — one open chat's live helpers and its recently failed background tasks
 *   ([CrewSnapshot]). Needs that chat attached; it is what brings a chat's wings back after a
 *   restart or a reconnect.
 * - `subagent.roster` — how many helpers each conversation of a profile has out, with no
 *   chat open ([CrewRosterEntry]). What the session list and the bot faces read.
 * - `delegation.status` — everything flying in a profile, plus the spawn pause and the
 *   limits ([CrewState]). What the Crew panel reads.
 */
data class CrewSnapshot(
    /** Helpers still running, as [Delegation]s keyed by `subagent_id`. */
    val live: List<Delegation> = emptyList(),
    /** Background tasks that failed recently, newest first, from Hermes' durable store. */
    val failed: List<CrewFailure> = emptyList(),
)

/** One failed background task, with when it ended (epoch ms; 0 when the gateway didn't say). */
data class CrewFailure(val delegation: Delegation, val atMs: Long = 0L)

/** One conversation's live helpers, from `subagent.roster`. Keyed by its STORED session id. */
data class CrewRosterEntry(
    val sessionId: String,
    /** Top-level helpers running for it. */
    val helpers: Int = 0,
    /** Background processes (not helpers) it has running — the same feed counts both. */
    val background: Int = 0,
    val tasks: List<CrewRosterTask> = emptyList(),
)

data class CrewRosterTask(
    val subagentId: String,
    val goal: String = "",
    val state: DelegationState = DelegationState.RUNNING,
    /** Gateway start time, epoch ms; 0 when absent. */
    val startedAtMs: Long = 0L,
)

/** A profile's whole crew, from `delegation.status`. */
data class CrewState(
    val active: List<CrewMember> = emptyList(),
    /** New helpers are held (`delegation.pause`); the running ones finish their work. */
    val paused: Boolean = false,
    val maxSpawnDepth: Int = 0,
    val maxConcurrentChildren: Int = 0,
    /** The profile this was read for; null = the gateway's launch profile. */
    val profile: String? = null,
)

/** One running helper in a [CrewState], with the conversation that owns it. */
data class CrewMember(
    val delegation: Delegation,
    /** The owner agent's session id — the stored id a chat row carries. Blank when unknown. */
    val ownerSessionId: String = "",
    /** The helper that spawned this one, for a nested helper; blank at the top level. */
    val parentId: String = "",
)
