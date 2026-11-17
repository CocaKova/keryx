package chat.keryx.app

import chat.keryx.app.data.remote.HermesStreamClient
import chat.keryx.app.data.remote.HubJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Agent Hub parsers against fixture JSON shaped exactly like the live gateway's answers
 * (hermes-agent 0.18.0, captured 2026-07-06). Synthetic values — the shapes are what's under test,
 * plus the fail-soft rule: missing/retyped fields must degrade to blanks, never throw.
 */
class HubJsonTest {

    private fun obj(s: String) = Json.parseToJsonElement(s).jsonObject

    @Test
    fun `health detailed maps platforms sorted with error message`() {
        val h = HubJson.health(obj("""
            {"status":"ok","platform":"hermes-agent","version":"0.18.0","gateway_state":"running",
             "platforms":{
               "matrix":{"state":"connected","error_code":null,"error_message":null,"updated_at":"2026-07-06T21:25:53.287797+00:00"},
               "homeassistant":{"state":"retrying","error_code":null,"error_message":"failed to reconnect","updated_at":"2026-07-06T22:44:29.070425+00:00"}
             }}
        """))
        assertEquals("running", h.gatewayState)
        assertEquals("0.18.0", h.version)
        assertEquals(listOf("homeassistant", "matrix"), h.platforms.map { it.name })
        assertEquals("failed to reconnect", h.platforms[0].errorMessage)
        assertEquals("connected", h.platforms[1].state)
        assertEquals("", h.platforms[1].errorMessage) // null → blank, not "null"
    }

    @Test
    fun `jobs map schedule and repeat with nullable run fields`() {
        val jobs = HubJson.jobs(obj("""
            {"jobs":[{"id":"00ab82a24317","name":"Calendar","prompt":"…","enabled":true,"state":"scheduled",
              "schedule":{"kind":"cron","expr":"0 7 * * *","display":"0 7 * * *"},"schedule_display":"0 7 * * *",
              "repeat":{"times":null,"completed":44},
              "next_run_at":"2026-07-07T07:00:00-05:00","last_run_at":"2026-07-06T07:04:30.847514-05:00",
              "last_status":"ok","last_error":null,"deliver":"matrix:!room:example.org"},
             {"id":"x","name":"Sparse"}]}
        """))
        assertEquals(2, jobs.size)
        assertEquals("0 7 * * *", jobs[0].scheduleDisplay)
        assertEquals(44, jobs[0].repeatCompleted)
        assertTrue(jobs[0].enabled)
        assertEquals("ok", jobs[0].lastStatus)
        assertNull(jobs[0].lastError)
        // Sparse job: everything degrades quietly.
        assertEquals("Sparse", jobs[1].name)
        assertNull(jobs[1].nextRunAt)
        assertEquals(0, jobs[1].repeatCompleted)
    }

    @Test
    fun `sessions map counts tokens and epoch floats`() {
        val s = HubJson.sessions(obj("""
            {"object":"list","data":[{"id":"20260706_174914_96c35f","source":"cli","model":"qwen3.6-35b",
              "title":null,"started_at":1783376590.7765987,"ended_at":null,"message_count":12,
              "tool_call_count":3,"input_tokens":3067201,"output_tokens":9283,"api_call_count":40,
              "last_active":1783378154.8821032,"preview":"hello"}]}
        """)).single()
        assertEquals("qwen3.6-35b", s.model)
        assertNull(s.title)
        assertEquals(3067201L, s.inputTokens)
        assertEquals(40, s.apiCallCount)
        assertNull(s.endedAt)
        assertTrue(s.lastActive > 1.78e9)
    }

    @Test
    fun `sessions dedupe a repeated id — every consumer keys rows by it`() {
        // The gateway has served one session twice (compression-lineage projection converging
        // two chains on one tip, 2026-09-01); a repeated id reaching a LazyColumn key is a
        // crash, so id-uniqueness is the parser's contract. First occurrence wins (the list is
        // recency-ordered, so first = the slot the conversation actually earned).
        val s = HubJson.sessions(obj("""
            {"object":"list","data":[
              {"id":"20260825_174116_b04a67","source":"matrix","title":"first","started_at":1.0,"last_active":9.0},
              {"id":"20260825_174116_b04a67","source":"matrix","title":"second","started_at":2.0,"last_active":9.0},
              {"id":"other","source":"cli","started_at":3.0,"last_active":8.0}]}
        """))
        assertEquals(listOf("20260825_174116_b04a67", "other"), s.map { it.id })
        assertEquals("first", s[0].title)
    }

    @Test
    fun `sessions carry the gateway's pin — absent reads as not pinned`() {
        // The api server exposes the Desktop keep flag on every list row (verified live,
        // 2026-09-02). A row from an older gateway that has no such field must parse as
        // unpinned, never fail: the Runs door would otherwise lose the whole page.
        val s = HubJson.sessions(obj("""
            {"object":"list","data":[
              {"id":"a","source":"cron","title":"Daily Brief · Tue","started_at":1.0,"last_active":9.0,"pinned":true},
              {"id":"b","source":"cron","title":"Daily Brief · Mon","started_at":1.0,"last_active":8.0,"pinned":false},
              {"id":"c","source":"cron","title":"Daily Brief · Sun","started_at":1.0,"last_active":7.0}]}
        """))
        assertEquals(listOf(true, false, false), s.map { it.pinned })
    }

    @Test
    fun `messages map role content and tool call count`() {
        val msgs = HubJson.messages(obj("""
            {"object":"list","session_id":"s","data":[
              {"role":"user","content":"do the thing","timestamp":1783376590.0},
              {"role":"assistant","content":"","tool_calls":[{"id":"a"},{"id":"b"}]},
              {"role":"tool","content":"ok","tool_name":"terminal"}]}
        """))
        assertEquals(3, msgs.size)
        assertEquals("do the thing", msgs[0].content)
        assertEquals(2, msgs[1].toolCallCount)
        assertEquals("terminal", msgs[2].toolName)
    }

    @Test
    fun `skills and toolsets map their lists`() {
        val skills = HubJson.skills(obj(
            """{"object":"list","data":[{"name":"android-devops","description":"Build Android on Linux","category":null}]}"""
        ))
        assertEquals("android-devops", skills.single().name)

        // Legacy /v1/toolsets shape: no canToggle/locked fields → read-only view.
        val legacy = HubJson.toolsets(obj("""
            {"object":"list","platform":"api_server","data":[
              {"name":"web","label":"🔍 Web","description":"web_search, web_extract",
               "enabled":true,"configured":true,"tools":["web_extract","web_search"]}]}
        """))
        assertEquals(false, legacy.canToggle)
        val ts = legacy.toolsets.single()
        assertTrue(ts.enabled)
        assertEquals(false, ts.locked)
        assertEquals(listOf("web_extract", "web_search"), ts.tools)

        // /keryx/toolsets shape (plugin 1.16+): toggles allowed, operator pins surface as locked.
        val modern = HubJson.toolsets(obj("""
            {"platform":"matrix","canToggle":true,"data":[
              {"name":"terminal","label":"Terminal","description":"",
               "enabled":true,"configured":true,"locked":true,"tools":["terminal"]}]}
        """))
        assertTrue(modern.canToggle)
        assertTrue(modern.toolsets.single().locked)
    }

    @Test
    fun `iso timestamps parse with and without fractional seconds`() {
        assertNotNull(HubJson.isoToMillis("2026-07-07T07:00:00-05:00"))
        assertNotNull(HubJson.isoToMillis("2026-07-06T07:04:30.847514-05:00"))
        assertNotNull(HubJson.isoToMillis("2026-07-06T21:25:53.287797+00:00"))
        assertNull(HubJson.isoToMillis(null))
        assertNull(HubJson.isoToMillis("not a date"))
        // Offset math is real: 07:00-05:00 == 12:00Z.
        val plain = HubJson.isoToMillis("2026-07-07T12:00:00+00:00")!!
        val offset = HubJson.isoToMillis("2026-07-07T07:00:00-05:00")!!
        assertEquals(plain, offset)
    }

    @Test
    fun `event feed maps kinds and keeps the caller cursor when absent`() {
        val page = HubJson.events(obj("""
            {"events":[
              {"id":143,"task_id":"t_93d2b1a4","kind":"completed","payload":{"by":"scout"},"created_at":1783370393},
              {"id":144,"task_id":"t_2e47bdad","kind":"heartbeat","payload":{},"created_at":1783370468}],
             "cursor":144}
        """), since = 100L)
        assertEquals(2, page.events.size)
        assertEquals("completed", page.events[0].kind)
        assertEquals("t_93d2b1a4", page.events[0].taskId)
        assertEquals(144L, page.cursor)
        // No cursor in the answer → keep the caller's, never rewind to 0.
        assertEquals(100L, HubJson.events(obj("""{"events":[]}"""), since = 100L).cursor)
    }

    @Test
    fun `skill detail maps content files and readonly`() {
        val d = HubJson.skillDetail(obj("""
            {"name":"keryx-integration","category":null,
             "content":"---\nname: keryx-integration\n---\n\nBody.",
             "files":["references/protocol.md"],"readonly":false}
        """))
        assertEquals("keryx-integration", d.name)
        assertNull(d.category)
        assertTrue(d.content.startsWith("---"))
        assertEquals(listOf("references/protocol.md"), d.files)
        assertEquals(false, d.readonly)
        // Sparse answer (external-dir skill without files) degrades, never throws.
        val ext = HubJson.skillDetail(obj("""{"name":"vendored","content":"x","readonly":true}"""))
        assertTrue(ext.readonly)
        assertTrue(ext.files.isEmpty())
    }

    @Test
    fun `skill file maps text and the not-text note`() {
        val f = HubJson.skillFile(obj("""
            {"name":"humanizer","path":"references/detector-pass.md","bytes":12,
             "content":"## Measured","note":null}
        """))
        assertEquals("references/detector-pass.md", f.path)
        assertEquals("## Measured", f.content)
        assertNull(f.note)
        val bin = HubJson.skillFile(obj("""{"path":"logo.png","content":null,"note":"binary file"}"""))
        assertNull(bin.content)
        assertEquals("binary file", bin.note)
    }

    @Test
    fun `skill file markdown fences code but leaves markdown alone`() {
        val fm = chat.keryx.app.presentation.ui.components.skillFileMarkdown("references/a.md", "# Hi")
        assertEquals("# Hi", fm)
        val py = chat.keryx.app.presentation.ui.components.skillFileMarkdown("scripts/x.py", "print(1)\n")
        assertEquals("```python\nprint(1)\n```", py)
        // A fence inside the file can't close the block early.
        val sh = chat.keryx.app.presentation.ui.components.skillFileMarkdown("t.sh", "echo ```\n")
        assertTrue(sh.startsWith("````bash\n"))
        assertTrue(sh.endsWith("\n````"))
    }

    @Test
    fun `notify subs map pinned fields and tolerate gaps`() {
        val subs = HubJson.subs(obj("""
            {"subs":[
              {"task_id":"t-1","platform":"matrix","chat_id":"!room:example.org","thread_id":"","created_at":1751830000},
              {"task_id":"t-2","chat_id":"!other:example.org"}
            ]}
        """))
        assertEquals(2, subs.size)
        assertEquals("t-1", subs[0].taskId)
        assertEquals("!room:example.org", subs[0].chatId)
        assertEquals("matrix", subs[0].platform)
        // Missing platform/thread degrade to blanks, never throw.
        assertEquals("", subs[1].platform)
        assertEquals("", subs[1].threadId)
        assertTrue(HubJson.subs(obj("""{"subs":[]}""")).isEmpty())
        assertTrue(HubJson.subs(obj("""{}""")).isEmpty())
    }

    @Test
    fun `prune dry-run and wet answers parse with the sessions-key discriminator`() {
        val dry = HubJson.pruneResult(obj("""
            {"ok":true,"removed":0,"matched":227,
             "oldest_started_at":1747699200.5,"newest_started_at":1749081600.0,
             "sessions":[
               {"id":"abc123","source":"gateway","title":"morning check","model":"home-brain","started_at":1747699200.5,"message_count":14},
               {"id":"def456","source":"gateway","title":null,"model":"home-brain","started_at":1747785600.0,"message_count":2}
             ]}
        """))
        assertEquals(0, dry.removed)
        assertNotNull(dry.preview)
        assertEquals(227, dry.preview!!.matched)
        assertEquals(2, dry.preview!!.sample.size)
        assertEquals("morning check", dry.preview!!.sample[0].title)
        assertNull(dry.preview!!.sample[1].title)
        assertEquals(1747699200.5, dry.preview!!.oldestStartedAt!!, 0.001)

        // Wet answer has no "sessions" key → no preview, just the count.
        val wet = HubJson.pruneResult(obj("""{"ok":true,"removed":227}"""))
        assertEquals(227, wet.removed)
        assertNull(wet.preview)
    }

    @Test
    fun `empty and alien payloads degrade instead of throwing`() {
        assertTrue(HubJson.jobs(obj("""{"weird":true}""")).isEmpty())
        assertTrue(HubJson.sessions(obj("""{"data":"not-a-list"}""")).isEmpty())
        val h = HubJson.health(obj("""{}"""))
        assertEquals("", h.version)
        assertTrue(h.platforms.isEmpty())
    }

    // --- Run Console (1.20) -----------------------------------------------------------------
    // Fixture shapes match gateway/platforms/api_server.py verbatim: _make_run_event_callback +
    // _handle_runs for the /v1/runs dialect, _handle_session_chat_stream for the session dialect.

    @Test
    fun `run events map every lifecycle type`() {
        val delta = HubJson.runEvent(obj("""{"event":"message.delta","run_id":"run_1","timestamp":1.0,"delta":"Hel"}"""))
        assertEquals("Hel", (delta as HermesStreamClient.RunEvent.Delta).text)

        val think = HubJson.runEvent(obj("""{"event":"reasoning.available","run_id":"run_1","timestamp":1.0,"text":"weigh"}"""))
        assertEquals("weigh", (think as HermesStreamClient.RunEvent.Reasoning).text)

        val started = HubJson.runEvent(obj("""{"event":"tool.started","run_id":"run_1","timestamp":1.0,"tool":"terminal","preview":"ls"}"""))
        assertEquals("terminal", (started as HermesStreamClient.RunEvent.ToolStarted).tool)

        val done = HubJson.runEvent(obj("""{"event":"tool.completed","run_id":"run_1","timestamp":1.0,"tool":"terminal","duration":0.21,"error":false}"""))
        assertTrue(done is HermesStreamClient.RunEvent.ToolCompleted && !done.failed)
        val failedTool = HubJson.runEvent(obj("""{"event":"tool.completed","run_id":"run_1","timestamp":1.0,"tool":"terminal","duration":0.2,"error":true}"""))
        assertTrue(failedTool is HermesStreamClient.RunEvent.ToolCompleted && failedTool.failed)

        val completed = HubJson.runEvent(obj("""{"event":"run.completed","run_id":"run_1","timestamp":1.0,"output":"All done.","usage":{"input_tokens":10,"output_tokens":5,"total_tokens":15}}"""))
        assertEquals("All done.", (completed as HermesStreamClient.RunEvent.Completed).output)

        val failed = HubJson.runEvent(obj("""{"event":"run.failed","run_id":"run_1","timestamp":1.0,"error":"boom"}"""))
        assertEquals("boom", (failed as HermesStreamClient.RunEvent.Failed).error)

        assertTrue(HubJson.runEvent(obj("""{"event":"run.cancelled","run_id":"run_1","timestamp":1.0}"""))
            is HermesStreamClient.RunEvent.Cancelled)

        // Unknown event names skip cleanly (forward-compatible), never throw.
        assertNull(HubJson.runEvent(obj("""{"event":"telemetry.future","run_id":"run_1"}""")))
        assertNull(HubJson.runEvent(obj("""{}""")))
    }

    @Test
    fun `approval request carries redacted command and gateway choice verbs`() {
        val ev = HubJson.runEvent(obj("""
            {"event":"approval.request","run_id":"run_1","timestamp":1.0,
             "tool":"terminal","command":"rm -rf build/","choices":["once","session","always","deny"]}
        """)) as HermesStreamClient.RunEvent.ApprovalRequest
        assertEquals("rm -rf build/", ev.command)
        assertEquals("terminal", ev.tool)
        assertEquals(listOf("once", "session", "always", "deny"), ev.choices)

        // A gateway that omits choices still yields an answerable gate.
        val bare = HubJson.runEvent(obj("""{"event":"approval.request","run_id":"run_1"}"""))
            as HermesStreamClient.RunEvent.ApprovalRequest
        assertEquals(listOf("once", "deny"), bare.choices)

        val responded = HubJson.runEvent(obj("""{"event":"approval.responded","run_id":"run_1","timestamp":1.0,"choice":"once","resolved":1}"""))
        assertEquals("once", (responded as HermesStreamClient.RunEvent.ApprovalResponded).choice)
    }

    @Test
    fun `session stream dialect normalizes into the same run events`() {
        val delta = HubJson.sessionEvent("assistant.delta",
            obj("""{"message_id":"msg_1","delta":"to","session_id":"s","run_id":"r","seq":3,"ts":1.0}"""))
        assertEquals("to", (delta as HermesStreamClient.RunEvent.Delta).text)

        val think = HubJson.sessionEvent("tool.progress",
            obj("""{"message_id":"msg_1","tool_name":"_thinking","delta":"hmm"}"""))
        assertEquals("hmm", (think as HermesStreamClient.RunEvent.Reasoning).text)

        val started = HubJson.sessionEvent("tool.started",
            obj("""{"message_id":"msg_1","tool_name":"web_search","preview":"cats","args":null}"""))
        assertEquals("web_search", (started as HermesStreamClient.RunEvent.ToolStarted).tool)

        val failed = HubJson.sessionEvent("tool.failed", obj("""{"tool_name":"patch"}"""))
        assertTrue(failed is HermesStreamClient.RunEvent.ToolCompleted && failed.failed)

        val completed = HubJson.sessionEvent("assistant.completed",
            obj("""{"session_id":"s","message_id":"msg_1","content":"Final answer.","completed":true,"partial":false,"interrupted":false}"""))
        assertEquals("Final answer.", (completed as HermesStreamClient.RunEvent.Completed).output)

        val error = HubJson.sessionEvent("error", obj("""{"message":"agent exploded"}"""))
        assertEquals("agent exploded", (error as HermesStreamClient.RunEvent.Failed).error)

        // Structural framing events carry nothing renderable — skipped, not errored.
        assertNull(HubJson.sessionEvent("run.started", obj("""{"user_message":{"role":"user","content":"q"}}""")))
        assertNull(HubJson.sessionEvent("message.started", obj("""{"message":{"id":"msg_1","role":"assistant"}}""")))
        assertNull(HubJson.sessionEvent("run.completed", obj("""{"usage":{}}""")))
        assertNull(HubJson.sessionEvent("done", obj("""{}""")))
        assertNull(HubJson.sessionEvent(null, obj("""{}""")))
    }

    @Test
    fun `run status maps the pollable shape`() {
        val s = HubJson.runStatus(obj("""
            {"object":"hermes.run","run_id":"run_abc","status":"waiting_for_approval",
             "created_at":1.0,"updated_at":2.0,"session_id":"run_abc","model":"hermes-agent",
             "last_event":"approval.request"}
        """))
        assertEquals("run_abc", s.runId)
        assertEquals("waiting_for_approval", s.status)
        assertEquals("approval.request", s.lastEvent)
        assertEquals("", s.output) // absent until completed — blank, not a crash
    }

    @Test
    fun `models list maps id and alias resolution`() {
        val models = HubJson.models(obj("""
            {"object":"list","data":[
              {"id":"hermes-agent","object":"model","created":1,"owned_by":"hermes","permission":[],"root":"hermes-agent","parent":null},
              {"id":"fast","object":"model","created":1,"owned_by":"hermes","permission":[],"root":"qwen-flash","parent":"hermes-agent"}]}
        """))
        assertEquals(2, models.size)
        assertEquals("hermes-agent", models[0].id)
        assertEquals("qwen-flash", models[1].resolvesTo)
    }

    @Test
    fun `console run registry round-trips through its snapshot json`() {
        val runs = listOf(
            HermesStreamClient.ConsoleRun("run_1", "run", "check the deploy", 1000L, "completed", "done ✓", ""),
            HermesStreamClient.ConsoleRun("session:api_2", "session", "resume q", 2000L, "lost", "", "connection failed"),
        )
        assertEquals(runs, HubJson.consoleRuns(HubJson.buildConsoleRuns(runs)))
        assertTrue(HubJson.consoleRuns(obj("""{}""")).isEmpty())
    }

    @Test
    fun `config knobs map every kind with lock and applies`() {
        val knobs = HubJson.configKnobs(obj("""
            {"knobs":[
              {"key":"busy_input_mode","label":"Busy input","description":"…","kind":"enum",
               "value":"queue","choices":["queue","steer","interrupt"],"min":null,"max":null,
               "applies":"gateway restart","locked":false},
              {"key":"show_reasoning","label":"Reasoning blocks","description":"…","kind":"bool",
               "value":true,"choices":[],"min":null,"max":null,"applies":"next turn","locked":true},
              {"key":"max_turns","label":"Max turns","description":"…","kind":"int",
               "value":90,"choices":[],"min":1,"max":500,"applies":"next session","locked":false}]}
        """))
        assertEquals(3, knobs.size)
        assertEquals(listOf("queue", "steer", "interrupt"), knobs[0].choices)
        assertTrue(knobs[1].boolValue)
        assertTrue(knobs[1].locked)
        assertEquals(90, knobs[2].intValue)
        assertEquals(1, knobs[2].min)
        assertEquals(500, knobs[2].max)
        assertNull(knobs[0].min) // JSON null → absent bound, not zero
        // Pre-1.23 gateway: no "group" field → the legacy Gateway cluster.
        assertEquals("Gateway", knobs[0].group)
        // Fail-soft on an empty payload.
        assertTrue(HubJson.configKnobs(obj("""{}""")).isEmpty())
    }

    @Test
    fun `config knobs map float kind with fractional bounds and group`() {
        val knobs = HubJson.configKnobs(obj("""
            {"knobs":[
              {"key":"compression_threshold","label":"Compress at","description":"…","kind":"float",
               "value":0.7,"choices":[],"min":0.3,"max":0.9,
               "applies":"next turn","locked":false,"group":"Compression"},
              {"key":"missions_default_assignee","label":"Default assignee","description":"…","kind":"enum",
               "value":"","choices":["","default","rook"],"min":null,"max":null,
               "applies":"next dispatch tick","locked":false,"group":"Missions"}]}
        """))
        assertEquals("Compression", knobs[0].group)
        assertEquals(0.7, knobs[0].floatValue!!, 1e-9)
        // Int accessors round-trip the same JSON fields; float bounds keep the fraction.
        assertEquals(0.3, knobs[0].minF!!, 1e-9)
        assertEquals(0.9, knobs[0].maxF!!, 1e-9)
        // A blank enum choice is a real value (profile knobs: unset).
        assertTrue("" in knobs[1].choices)
        assertEquals("Missions", knobs[1].group)
        assertEquals("", knobs[1].value)
    }

    @Test
    fun `brains map active model and picker entries`() {
        val b = HubJson.brains(obj("""
            {"active":"qwen3.6-35b-nvfp4","brains":[
              {"name":"qwen 35b","description":"daily driver"},
              {"name":"mistral 4","description":""}]}
        """))
        assertEquals("qwen3.6-35b-nvfp4", b.active)
        assertEquals(2, b.brains.size)
        assertEquals("daily driver", b.brains[0].description)
        // Unconfigured gateway → empty list, clients hide the panel.
        assertTrue(HubJson.brains(obj("""{"active":"x","brains":[]}""")).brains.isEmpty())
    }

    @Test
    fun `health carries activity fields and jobs carry prompt`() {
        val h = HubJson.health(obj("""{"status":"ok","active_agents":2,"gateway_busy":true,"pid":4242}"""))
        assertEquals(2, h.activeAgents)
        assertTrue(h.busy)
        assertEquals(4242L, h.pid)

        val jobs = HubJson.jobs(obj("""{"jobs":[{"id":"j","name":"n","prompt":"do the thing"}]}"""))
        assertEquals("do the thing", jobs.single().prompt)
    }

    // --- 1.25: skill trash + raw config (fixtures captured from the live gateway 2026-07-31) ----

    @Test
    fun `skill trash entries map id name category and restorable`() {
        val t = HubJson.trashedSkills(obj("""
            {"entries":[
              {"name":"doomed-skill","category":"ops","origin":"/home/u/.hermes/skills/ops/doomed-skill",
               "deleted_at":"2026-07-31T16-47-43Z","id":"doomed-skill-2026-07-31T16-47-43Z","restorable":true},
              {"name":"returning-skill","category":null,"origin":"/home/u/.hermes/skills/returning-skill",
               "deleted_at":"2026-07-30T09-00-00Z","id":"returning-skill-2026-07-30T09-00-00Z","restorable":false}]}
        """))
        assertEquals(2, t.size)
        assertEquals("doomed-skill-2026-07-31T16-47-43Z", t[0].id)
        assertEquals("ops", t[0].category)
        assertTrue(t[0].restorable)
        // A skill by that name exists again — the app offers Purge only.
        assertNull(t[1].category)
        assertFalse(t[1].restorable)
    }

    @Test
    fun `empty trash parses to an empty list`() {
        assertTrue(HubJson.trashedSkills(obj("""{"entries":[]}""")).isEmpty())
        // Older gateway with no trash route answer at all → still no throw.
        assertTrue(HubJson.trashedSkills(obj("""{}""")).isEmpty())
    }

    @Test
    fun `trash entry from a gateway without the restorable flag defaults to restorable`() {
        // Fail-soft: assume it can be restored and let the server be the one to refuse,
        // rather than hiding the only recovery affordance the user has.
        val t = HubJson.trashedSkills(obj("""
            {"entries":[{"name":"old","deleted_at":"2026-07-01T00-00-00Z","id":"old-2026-07-01T00-00-00Z"}]}
        """))
        assertTrue(t.single().restorable)
        assertNull(t.single().category)
    }

    @Test
    fun `raw config maps content hash path and size`() {
        val c = HubJson.rawConfig(obj("""
            {"content":"model:\n  default: test\n","hash":"29d96c80a9ad57cc",
             "path":"/home/u/.hermes/config.yaml","bytes":26}
        """))
        assertEquals("model:\n  default: test\n", c.content)
        assertEquals("29d96c80a9ad57cc", c.hash)
        assertEquals("/home/u/.hermes/config.yaml", c.path)
        assertEquals(26, c.bytes)
    }
}
