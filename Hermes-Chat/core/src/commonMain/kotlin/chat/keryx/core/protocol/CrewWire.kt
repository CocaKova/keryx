package chat.keryx.core.protocol

import chat.keryx.core.model.CrewFailure
import chat.keryx.core.model.CrewMember
import chat.keryx.core.model.CrewRosterEntry
import chat.keryx.core.model.CrewRosterTask
import chat.keryx.core.model.CrewSnapshot
import chat.keryx.core.model.CrewState
import chat.keryx.core.model.Delegation
import chat.keryx.core.model.DelegationState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * Hermes 1.0's crew reads, parsed: `subagent.list`, `subagent.roster`, `delegation.status`
 * (shapes from `tui_gateway/contracts`: `SubagentSnapshot`, `FailedDelegation`,
 * `SubagentRosterEntry`, `ActiveSubagent`, `DelegationStatusResult`). Everything optional on
 * the wire is optional here: a missing field keeps its default, never fails the read.
 */
object CrewWire {

    private fun JsonObject?.el(k: String): JsonElement? = this?.get(k)?.takeIf { it !is JsonNull }
    private fun JsonObject?.str(k: String): String? = (el(k) as? JsonPrimitive)?.contentOrNull
    private fun JsonObject?.int(k: String): Int? = str(k)?.toDoubleOrNull()?.toInt()
    private fun JsonObject?.bool(k: String): Boolean? = (el(k) as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject?.objs(k: String): List<JsonObject> =
        (el(k) as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

    /** Gateway times are epoch SECONDS (floats); 0 when absent or nonsense. */
    private fun JsonObject?.epochMs(k: String): Long =
        str(k)?.toDoubleOrNull()?.takeIf { it > 0 }?.let { (it * 1000).toLong() } ?: 0L

    /** One live child — a `SubagentSnapshot` or an `ActiveSubagent` (the shared fields). */
    fun liveChild(o: JsonObject): Delegation? {
        val id = o.str("subagent_id")?.takeIf { it.isNotBlank() } ?: return null
        val lastTool = o.str("last_tool").orEmpty()
        return Delegation(
            key = id,
            goal = o.str("goal").orEmpty(),
            model = o.str("model").orEmpty(),
            sessionId = o.str("child_session_id").orEmpty(),
            depth = o.int("depth") ?: 0,
            state = DelegationState.fromLive(o.str("status")),
            // The gateway's clock, not ours (Delegation.startedAtMs says "this client's") —
            // but after a restart it is the only start anybody knows, and a ticking elapsed
            // from it beats none. [mergeLive] keeps our own stamp when we have one.
            startedAtMs = o.epochMs("started_at"),
            toolCount = o.int("tool_count") ?: 0,
            lastTool = lastTool,
            acceptingSteer = o.bool("accepting_steer"),
            activity = lastTool,
            parentId = o.str("parent_id").orEmpty(),
            delegationId = o.str("delegation_id").orEmpty(),
        )
    }

    /** `subagent.list` → the open chat's live helpers and its recent failures. */
    fun snapshot(res: JsonObject?): CrewSnapshot = CrewSnapshot(
        live = res.objs("subagents").mapNotNull(::liveChild),
        failed = res.objs("delegations").mapNotNull(::failure),
    )

    /** One `FailedDelegation`: always FAILED (a row in the failed store failed, whatever word
     *  its `status` uses), with the gateway's error as what it came back with. */
    fun failure(o: JsonObject): CrewFailure? {
        val delegationId = o.str("delegation_id")?.takeIf { it.isNotBlank() } ?: return null
        val index = o.int("task_index") ?: 0
        val dispatched = o.epochMs("dispatched_at")
        val completed = o.epochMs("completed_at")
        return CrewFailure(
            delegation = Delegation(
                // The report's own key vocabulary (`<delegation>#<n>`, see DelegationReport), so
                // a failure and its report row describe the same task the same way.
                key = "$delegationId#${index + 1}",
                goal = o.str("goal").orEmpty(),
                taskIndex = index.coerceAtLeast(0),
                state = DelegationState.FAILED,
                summary = o.str("error").orEmpty().ifBlank { o.str("status").orEmpty() },
                delegationId = delegationId,
                durationSeconds = if (dispatched > 0 && completed >= dispatched) (completed - dispatched) / 1000.0 else null,
            ),
            atMs = completed,
        )
    }

    /** `subagent.roster` → one entry per conversation with helpers out, keyed by stored id. */
    fun roster(res: JsonObject?): Map<String, CrewRosterEntry> =
        res.objs("sessions").mapNotNull { o ->
            val sid = o.str("session_id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            CrewRosterEntry(
                sessionId = sid,
                helpers = o.int("subagents") ?: 0,
                background = o.int("background") ?: 0,
                tasks = o.objs("tasks").mapNotNull { t ->
                    val id = t.str("subagent_id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    CrewRosterTask(
                        subagentId = id,
                        goal = t.str("goal").orEmpty(),
                        state = DelegationState.fromLive(t.str("status")),
                        startedAtMs = t.epochMs("started_at"),
                    )
                },
            )
        }.associateBy { it.sessionId }

    /** `delegation.status` → the profile's whole crew, the pause flag and the limits. */
    fun status(res: JsonObject?, profile: String? = null): CrewState = CrewState(
        active = res.objs("active").mapNotNull { o ->
            val d = liveChild(o) ?: return@mapNotNull null
            CrewMember(
                delegation = d,
                ownerSessionId = o.str("owner_agent_session_id").orEmpty(),
                parentId = o.str("parent_id").orEmpty(),
            )
        },
        paused = res.bool("paused") ?: false,
        maxSpawnDepth = res.int("max_spawn_depth") ?: 0,
        maxConcurrentChildren = res.int("max_concurrent_children") ?: 0,
        profile = profile,
    )

    /**
     * Fold a roster read into the wing we already hold. The roster is the authority on WHAT
     * is running now (state, tool count, last tool, its session); the wing keeps what only
     * the frames carried — the trail, the fan-out position, our own first-sighting stamp.
     */
    fun mergeLive(prev: Delegation?, now: Delegation): Delegation {
        if (prev == null) return now
        return prev.copy(
            goal = now.goal.ifBlank { prev.goal },
            model = now.model.ifBlank { prev.model },
            sessionId = now.sessionId.ifBlank { prev.sessionId },
            depth = if (now.depth != 0) now.depth else prev.depth,
            state = now.state,
            startedAtMs = if (prev.startedAtMs > 0L) prev.startedAtMs else now.startedAtMs,
            toolCount = maxOf(prev.toolCount, now.toolCount),
            lastTool = now.lastTool.ifBlank { prev.lastTool },
            acceptingSteer = now.acceptingSteer ?: prev.acceptingSteer,
            activity = prev.activity.ifBlank { now.activity },
            parentId = now.parentId.ifBlank { prev.parentId },
            delegationId = now.delegationId.ifBlank { prev.delegationId },
        )
    }

    /**
     * What Keryx sends the PARENT chat to follow up a finished helper.
     *
     * Hermes has no gateway method for this: continuing a helper is the agent's own tool call,
     * `delegate_task(action='continue', subagent_id, message)` (`agent/subagents/continuation.py`),
     * which reruns that helper on its own conversation and reports back like a spawn. So the
     * request goes to the agent in plain words, naming the call exactly the way Hermes' own
     * notices do (`auto_resume.gave_up_line`), so the model makes it rather than redoing the work.
     * It is model-facing text, deliberately not localized.
     */
    fun followUpPrompt(subagentId: String, goal: String, message: String): String {
        val about = goal.trim().takeIf { it.isNotBlank() }?.let { " (\"${it.take(120)}\")" }.orEmpty()
        return "Follow up with your finished helper $subagentId$about: call " +
            "delegate_task(action='continue', subagent_id='$subagentId', message=...) with this message, " +
            "then tell me what it says.\n\n${message.trim()}"
    }

    /** A follow-up Keryx sent, read back out of the chat: who it went to and what was asked. */
    data class FollowUp(val subagentId: String, val goal: String, val message: String)

    private val FOLLOW_UP = Regex(
        """^Follow up with your finished helper (\S+?)(?: \("(.*?)"\))?: call delegate_task\(action='continue'.*?then tell me what it says\.\s*\n\n(.*)$""",
        RegexOption.DOT_MATCHES_ALL,
    )

    /**
     * The inverse of [followUpPrompt], so the chat can show the request as a small note
     * ("Asked … : …") rather than as model-facing text in your voice. Null for anything else.
     */
    fun parseFollowUp(text: String): FollowUp? {
        val m = FOLLOW_UP.find(text.trim()) ?: return null
        return FollowUp(m.groupValues[1], m.groupValues[2], m.groupValues[3].trim())
    }
}
