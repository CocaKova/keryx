package chat.keryx.core

import chat.keryx.core.model.Delegation
import chat.keryx.core.model.DelegationBeat
import chat.keryx.core.model.DelegationReport
import chat.keryx.core.model.DelegationState
import chat.keryx.core.model.Message
import chat.keryx.core.model.SenderType
import chat.keryx.core.protocol.CrewWire
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Hermes 1.0's crew reads (`subagent.list`, `subagent.roster`, `delegation.status`). */
class CrewWireTest {
    private fun json(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject

    @Test
    fun a_list_brings_back_live_helpers_and_failed_tasks() {
        val snap = CrewWire.snapshot(json("""
            {"subagents":[
              {"subagent_id":"sa-1","goal":"read the logs","model":"flash","depth":0,"status":"running",
               "started_at":1700000000.5,"tool_count":4,"last_tool":"read_file","accepting_steer":true,
               "child_session_id":"c-1","delegation_id":"d-1","parent_id":null},
              {"subagent_id":"sa-2","status":"queued"},
              {"goal":"no id, not addressable"}
            ],
             "delegations":[
              {"delegation_id":"deleg_7","task_index":1,"status":"timeout","goal":"summarize",
               "error":"ran out of time","dispatched_at":100.0,"completed_at":160.0}
            ]}
        """.trimIndent()))
        assertEquals(listOf("sa-1", "sa-2"), snap.live.map { it.key })
        val one = snap.live[0]
        assertEquals("read the logs", one.goal)
        assertEquals(DelegationState.RUNNING, one.state)
        assertEquals(1_700_000_000_500L, one.startedAtMs)
        assertEquals(4, one.toolCount)
        assertEquals("read_file", one.lastTool)
        assertEquals("read_file", one.activity)
        assertEquals(true, one.acceptingSteer)
        assertEquals("c-1", one.sessionId)
        assertTrue(one.hasGatewayId)
        assertEquals(DelegationState.SPAWNING, snap.live[1].state)
        assertNull(snap.live[1].acceptingSteer)

        val f = snap.failed.single()
        assertEquals("deleg_7#2", f.delegation.key)
        assertEquals(DelegationState.FAILED, f.delegation.state)
        assertEquals("ran out of time", f.delegation.summary)
        assertEquals(60.0, f.delegation.durationSeconds)
        assertEquals(160_000L, f.atMs)
    }

    @Test
    fun live_status_words_never_read_as_finished() {
        assertEquals(DelegationState.RUNNING, DelegationState.fromLive("running"))
        assertEquals(DelegationState.RUNNING, DelegationState.fromLive(null))
        assertEquals(DelegationState.SPAWNING, DelegationState.fromLive("queued"))
        assertEquals(DelegationState.FAILED, DelegationState.fromLive("timeout"))
        assertEquals(DelegationState.DONE, DelegationState.fromLive("completed"))
        assertEquals(DelegationState.INTERRUPTED, DelegationState.fromLive("interrupted"))
    }

    @Test
    fun a_roster_read_keeps_what_only_the_frames_carried() {
        val held = Delegation(
            key = "sa-1", goal = "read the logs", taskIndex = 1, taskCount = 3, startedAtMs = 42L,
            toolCount = 6, activity = "read_file backup.log",
            trail = listOf(DelegationBeat("tool", "read_file", "backup.log")),
        )
        val now = CrewWire.liveChild(json("""{"subagent_id":"sa-1","status":"running","tool_count":5,"last_tool":"grep","started_at":99.0}"""))!!
        val merged = CrewWire.mergeLive(held, now)
        assertEquals(1, merged.taskIndex)
        assertEquals(3, merged.taskCount)
        assertEquals(42L, merged.startedAtMs) // our own stamp wins
        assertEquals(6, merged.toolCount) // never counts backwards
        assertEquals("grep", merged.lastTool)
        assertEquals("read_file backup.log", merged.activity)
        assertEquals(1, merged.trail.size)
        assertEquals("read the logs", merged.goal)
        // Nothing held: the roster's own view, gateway start time and all.
        assertEquals(99_000L, CrewWire.mergeLive(null, now).startedAtMs)
    }

    @Test
    fun a_roster_counts_helpers_per_stored_session() {
        val roster = CrewWire.roster(json("""
            {"sessions":[
              {"session_id":"s-1","subagents":2,"background":1,"tasks":[
                {"subagent_id":"a","goal":"one","status":"running","started_at":10.0},
                {"subagent_id":"b","goal":"two","status":"queued","started_at":11.0}]},
              {"session_id":"","subagents":9}
            ]}
        """.trimIndent()))
        assertEquals(setOf("s-1"), roster.keys)
        val e = roster.getValue("s-1")
        assertEquals(2, e.helpers)
        assertEquals(1, e.background)
        assertEquals(listOf("a", "b"), e.tasks.map { it.subagentId })
        assertEquals(DelegationState.SPAWNING, e.tasks[1].state)
        assertEquals(10_000L, e.tasks[0].startedAtMs)
        assertTrue(CrewWire.roster(json("{}")).isEmpty())
    }

    @Test
    fun status_reads_the_crew_the_pause_and_the_limits() {
        val st = CrewWire.status(json("""
            {"active":[{"subagent_id":"x","goal":"g","status":"running","owner_agent_session_id":"s-9","parent_id":"p"}],
             "paused":true,"max_spawn_depth":2,"max_concurrent_children":3}
        """.trimIndent()), profile = "coder")
        assertEquals(true, st.paused)
        assertEquals(2, st.maxSpawnDepth)
        assertEquals(3, st.maxConcurrentChildren)
        assertEquals("coder", st.profile)
        val m = st.active.single()
        assertEquals("x", m.delegation.key)
        assertEquals("s-9", m.ownerSessionId)
        assertEquals("p", m.parentId)
        assertEquals(false, CrewWire.status(null).paused)
    }

    @Test
    fun a_follow_up_names_the_continue_call_and_carries_the_words() {
        val p = CrewWire.followUpPrompt("sa-1", "read the logs", "  does it retry?  ")
        assertTrue("delegate_task(action='continue', subagent_id='sa-1'" in p)
        assertTrue("(\"read the logs\")" in p)
        assertTrue(p.endsWith("does it retry?"))
        assertTrue("()" !in CrewWire.followUpPrompt("sa-2", "", "x"))
    }

    @Test
    fun the_notice_counts_reports_since_your_last_message() {
        fun m(id: String, sender: SenderType, vararg d: Delegation) =
            Message(id = id, roomId = "r", sender = sender, content = "", timestamp = 0, delegations = d.toList())
        val ok = Delegation(key = "d#1", state = DelegationState.DONE)
        val bad = Delegation(key = "d#2", state = DelegationState.FAILED)
        val msgs = listOf(
            m("${DelegationReport.ROW_ID_PREFIX}1", SenderType.HERMES, ok), // before you spoke: old news
            m("u", SenderType.ME),
            m("${DelegationReport.ROW_ID_PREFIX}2", SenderType.HERMES, ok, bad),
            m("wing-x", SenderType.HERMES, ok), // a live landing is not a report
            m("reply", SenderType.HERMES),
        )
        val since = DelegationReport.reportedSinceLastAsk(msgs)
        assertEquals(listOf("d#1", "d#2"), since.map { it.key })
        assertEquals(1, since.count { it.state == DelegationState.FAILED })
    }

    @Test
    fun a_follow_up_reads_back_out_of_the_chat() {
        val p = CrewWire.followUpPrompt("sa-1", "read the logs", "does it\nretry?")
        val f = CrewWire.parseFollowUp(p)!!
        assertEquals("sa-1", f.subagentId)
        assertEquals("read the logs", f.goal)
        assertEquals("does it\nretry?", f.message)
        val bare = CrewWire.parseFollowUp(CrewWire.followUpPrompt("sa-2", "", "x"))!!
        assertEquals("", bare.goal)
        assertEquals("x", bare.message)
        assertEquals(null, CrewWire.parseFollowUp("Follow up with me later"))
    }
}
