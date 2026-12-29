package chat.keryx.core

import chat.keryx.core.model.ApprovalKind
import chat.keryx.core.model.ApprovalRequest
import chat.keryx.core.model.CompactionTrigger
import chat.keryx.core.model.CompressionConfig
import chat.keryx.core.model.ConfigIssues
import chat.keryx.core.model.CronContinuation
import chat.keryx.core.model.Message
import chat.keryx.core.model.SenderType
import chat.keryx.core.model.TimelineMark
import chat.keryx.core.model.ToolCall
import chat.keryx.core.model.ToolStatus
import chat.keryx.core.model.TurnFailure
import chat.keryx.core.model.TurnFolds
import chat.keryx.core.protocol.ClientHandshake
import chat.keryx.core.protocol.ListChanges
import chat.keryx.core.protocol.sessionMessagesQuery
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Hermes 1.0 data layer: approvals, handshake, list deltas, paging, config, cron, folds. */
class HermesOneDataTest {

    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject

    // ---- approvals ------------------------------------------------------------------------

    @Test
    fun approvalKindsAreRead() {
        val cmd = ApprovalRequest.fromParams(obj("""{"request_id":"r","command":"rm -rf build","description":"clean","choices":["once","session","deny"]}"""), "srq-1")
        assertEquals(ApprovalKind.COMMAND, cmd.kind)
        assertEquals(listOf("once", "session", "deny"), cmd.choices)
        assertFalse(cmd.takesReason)
        val access = ApprovalRequest.fromParams(obj("""{"kind":"access","path":"/home/u/docs","access":"read_write","risk":"Can change files","choices":["once","always","deny"]}"""), "srq-2")
        assertEquals(ApprovalKind.ACCESS, access.kind)
        assertEquals("/home/u/docs", access.path)
        assertEquals("read_write", access.access)
        assertEquals("Can change files", access.risk)
        assertTrue(access.takesReason)
        val net = ApprovalRequest.fromParams(obj("""{"kind":"network","host":"api.example.com","label":"Example API"}"""))
        assertEquals(ApprovalKind.NETWORK, net.kind)
        assertEquals("api.example.com", net.host)
        assertEquals("Example API", net.label)
        assertEquals(listOf("once", "deny"), net.choices)
    }

    @Test
    fun aMalformedAccessOrNetworkCardFallsBackToACommandCard() {
        assertEquals(ApprovalKind.COMMAND, ApprovalRequest.fromParams(obj("""{"kind":"access","command":"x"}""")).kind)
        assertEquals(ApprovalKind.COMMAND, ApprovalRequest.fromParams(obj("""{"kind":"network","host":"  "}""")).kind)
        assertNull(ApprovalRequest.fromParams(obj("""{"kind":"access","path":"/p","access":"everything"}""")).access)
    }

    // ---- handshake -------------------------------------------------------------------------

    @Test
    fun theIdentityFollowsUpstreamsLabelRule() {
        val id = ClientHandshake.identity("3.2.0-beta.25")
        assertEquals("keryx", (id["name"] as JsonPrimitive).content)
        assertEquals("3.2.0-beta.25", (id["version"] as JsonPrimitive).content)
        assertEquals("mobile", (id["kind"] as JsonPrimitive).content)
        // A version upstream would refuse is dropped, never sent malformed.
        assertNull(ClientHandshake.identity("3.2 beta")["version"])
        assertNull(ClientHandshake.identity(null)["version"])
        assertEquals("keryx", (ClientHandshake.identity("1", name = "Keryx")["name"] as JsonPrimitive).content)
    }

    @Test
    fun theHelloAnswerSplitsIntoWindows_withEachSessionsOpenRequests() {
        val h = ClientHandshake.hello(
            obj(
                """{"capabilities_result":{"server_requests":["approval"],"client_activity":true},
                "skin_etag":"e","per_session_replay":[
                  {"session_id":"a","events":[{"type":"message.delta","session_id":"a","seq":5,"payload":{"text":"x"}}],"epoch":"E","latest_seq":5,"truncated":false,"error":null,"open_requests":null},
                  {"session_id":"b","events":[],"epoch":"","latest_seq":0,"error":"not_found","open_requests":null}],
                "open_requests":[{"id":"srq-1","method":"approval","params":{"session_id":"a","command":"ls"}},
                                 {"id":"srq-2","method":"clarify","params":{"session_id":"z","question":"?"}}]}""",
            ),
        )
        assertTrue(h.capabilities.clientActivity)
        assertEquals(setOf("a", "b"), h.windows.keys)
        assertNull(h.windows["a"]!!.error)
        assertEquals("not_found", h.windows["b"]!!.error)
        val aOpen = h.windows["a"]!!.window["open_requests"] as JsonArray
        assertEquals(1, aOpen.size)
        assertEquals(2, h.openRequests.size)
        val p = ClientHandshake.helloParams(JsonObject(mapOf("server_requests" to JsonPrimitive(true))), "E", mapOf("a" to 5L))
        assertEquals("5", ((p["watermarks"] as JsonObject)["a"] as JsonPrimitive).content)
        assertTrue(ClientHandshake.resumedHandshake(obj("""{"resumed_handshake":true}""")))
        assertFalse(ClientHandshake.resumedHandshake(obj("""{}""")))
    }

    @Test
    fun activityAwayClearsTheSessions() {
        val here = ClientHandshake.activityParams(List(20) { "s$it" }, 3.0, away = false)
        assertEquals(16, (here["sessions"] as JsonArray).size)
        assertNull(here["away"])
        val gone = ClientHandshake.activityParams(listOf("s1"), 0.0, away = true)
        assertEquals(0, (gone["sessions"] as JsonArray).size)
        assertEquals("true", (gone["away"] as JsonPrimitive).content)
    }

    // ---- list deltas -----------------------------------------------------------------------

    @Test
    fun sessionsChangedNamesItsRows() {
        val c = ListChanges.sessions(obj("""{"profiles":["default"],"changes":[{"profile":"default","seq":7,"session_ids":["s1","s2"],"deleted_ids":["s9"]}],"broadcast_id":"b"}"""))
        assertFalse(c.fullRefresh)
        assertEquals(setOf("s1", "s2"), c.changed)
        assertEquals(setOf("s9"), c.deleted)
        assertEquals(mapOf("default" to 7L), c.seqs)
        assertTrue(ListChanges.sessions(obj("{}")).fullRefresh)
        assertTrue(ListChanges.sessions(obj("""{"changes":[{"profile":"p","seq":1,"full_refresh":true}]}""")).fullRefresh)
        assertTrue(ListChanges.sessions(obj("""{"changes":[{"profile":"default","seq":2,"deleted_ids":["x"]}]}""")).deletesOnly)
    }

    @Test
    fun aBroadcastHeardTwiceIsSkipped() {
        val w = ListChanges.SeqWatch()
        val c = ListChanges.sessions(obj("""{"changes":[{"profile":"default","seq":3,"session_ids":["a"]}]}"""))
        assertTrue(w.isNew(c))
        assertFalse(w.isNew(c))
        assertTrue(w.isNew(ListChanges.sessions(obj("{}")))) // no seqs: always new
        w.reset()
        assertTrue(w.isNew(c))
    }

    // ---- paging ----------------------------------------------------------------------------

    @Test
    fun theCursorQueryDropsTheOffset() {
        val q = sessionMessagesQuery(120, offset = 240, beforeCursor = "eyJ2IjoxfQ")
        assertTrue("before_cursor=eyJ2IjoxfQ" in q)
        assertTrue("offset=0" in q && "offset=240" !in q)
        assertTrue("order=latest" in q && "include_compacted=true" in q)
        assertTrue("before_cursor" !in sessionMessagesQuery(120, 240))
        assertTrue("before_cursor=a%2Bb" in sessionMessagesQuery(10, beforeCursor = "a+b"))
    }

    // ---- config issues ---------------------------------------------------------------------

    @Test
    fun configIssuesParse_errorsFirst() {
        val issues = ConfigIssues.parse(
            obj("""{"issues":[{"severity":"warning","message":"Unknown timezone","hint":"Use an IANA name"},
                {"severity":"error","message":"custom provider has no base_url","hint":null},{"severity":"error"}]}"""),
        )
        assertEquals(2, issues.size)
        assertTrue(issues[0].isError)
        assertEquals("", issues[0].hint)
        assertEquals("Use an IANA name", issues[1].hint)
        assertTrue(ConfigIssues.parse(obj("{}")).isEmpty())
    }

    // ---- compaction trigger ----------------------------------------------------------------

    @Test
    fun theTriggerMatchesHermesArithmetic() {
        val d = CompressionConfig()
        assertEquals(500_000L, CompactionTrigger.tokens(d, 1_000_000))
        assertEquals(96_000L, CompactionTrigger.tokens(d, 128_000)) // small window: floor 75%
        assertEquals(54_400L, CompactionTrigger.tokens(d, 64_000)) // the 64K floor capped at 85%
        assertEquals(80_000L, CompactionTrigger.tokens(d.copy(thresholdTokensCap = 80_000), 1_000_000))
        assertEquals(0L, CompactionTrigger.tokens(d.copy(enabled = false), 1_000_000))
        assertEquals(0L, CompactionTrigger.tokens(d, 0))
        val perModel = d.copy(modelThresholds = mapOf("qwen" to 0.6, "qwen3.8" to 0.9, "other:qwen3.8" to 0.3))
        assertEquals(900_000L, CompactionTrigger.tokens(perModel, 1_000_000, "qwen3.8-flash"))
        assertEquals(300_000L, CompactionTrigger.tokens(perModel, 1_000_000, "qwen3.8-flash", provider = "other"))
    }

    @Test
    fun theCompressionBlockIsReadFromConfig() {
        val c = CompactionTrigger.config(obj("""{"model":{},"compression":{"enabled":true,"threshold":0.7,"threshold_tokens":200000,"model_thresholds":{"m":0.8,"bad":"x"}}}"""))
        assertEquals(0.7, c.threshold)
        assertEquals(200_000L, c.thresholdTokensCap)
        assertEquals(mapOf("m" to 0.8), c.modelThresholds)
        val none = CompactionTrigger.config(obj("""{"compression":{"threshold_tokens":null}}"""))
        assertNull(none.thresholdTokensCap)
        assertEquals(CompressionConfig.DEFAULT_THRESHOLD, none.threshold)
        assertEquals(CompressionConfig(), CompactionTrigger.config(obj("{}")))
    }

    // ---- cron continuation -----------------------------------------------------------------

    private fun m(id: String, sender: SenderType, text: String = "", ts: Long = 0, tools: Boolean = false, reasoning: String? = null) =
        Message(
            id = id, roomId = "r", sender = sender, content = text, timestamp = ts, reasoning = reasoning,
            toolCalls = if (tools) listOf(ToolCall(toolId = "t$id", name = "terminal", status = ToolStatus.COMPLETED)) else emptyList(),
        )

    @Test
    fun aCronRunsReportIsQuotedIntoANewChat() {
        val run = listOf(
            m("1", SenderType.ME, "run the job"),
            m("2", SenderType.HERMES, tools = true),
            m("3", SenderType.HERMES, "All 3 backups OK.\n\nOne warning: disk 81%."),
            m("4", SenderType.SYSTEM, "x").copy(failure = TurnFailure("provider", "timeout", true, "x")),
        )
        val report = CronContinuation.finalReport(run)
        assertEquals("All 3 backups OK.\n\nOne warning: disk 81%.", report)
        val first = CronContinuation.firstMessage(report!!, "Nightly backups", note = "why 81%?")
        assertTrue(first.startsWith("Following up on the scheduled job \"Nightly backups\""))
        assertTrue("> All 3 backups OK.\n>\n> One warning: disk 81%." in first)
        assertTrue(first.endsWith("why 81%?"))
        assertTrue(CronContinuation.isCronSource("cron"))
        assertFalse(CronContinuation.isCronSource("tui"))
        assertNull(CronContinuation.finalReport(listOf(m("1", SenderType.ME, "x"))))
    }

    // ---- worked-for folds ------------------------------------------------------------------

    @Test
    fun aSettledTurnFoldsItsStepsAboveTheAnswer() {
        val t = listOf(
            m("u1", SenderType.ME, "check the logs", ts = 1_000),
            m("th", SenderType.HERMES, reasoning = "thinking", ts = 2_000),
            m("tools", SenderType.HERMES, tools = true, ts = 5_000),
            m("mid", SenderType.HERMES, "Looking further…", ts = 9_000),
            m("div", SenderType.SYSTEM, "model changed", ts = 10_000).copy(mark = TimelineMark("model_switch", "model changed")),
            m("ans", SenderType.HERMES, "Found it.", ts = 34_000),
            m("u2", SenderType.ME, "thanks", ts = 40_000),
            m("ans2", SenderType.HERMES, "Any time.", ts = 41_000),
        )
        val folds = TurnFolds.of(t)
        assertEquals(1, folds.size) // the second turn has no steps
        val f = folds.single()
        assertEquals("u1", f.promptId)
        assertEquals("ans", f.answerId)
        assertEquals(listOf("th", "tools", "mid"), f.stepIds)
        assertEquals(33L, f.seconds)
    }

    @Test
    fun aTurnStillStreamingOrWithoutAnAnswerDoesNotFold() {
        val streaming = listOf(
            m("u", SenderType.ME, "go", ts = 1),
            m("tools", SenderType.HERMES, tools = true, ts = 2),
            m("ans", SenderType.HERMES, "part", ts = 3).copy(isStreaming = true),
        )
        assertTrue(TurnFolds.of(streaming).isEmpty())
        val failed = listOf(
            m("u", SenderType.ME, "go", ts = 1),
            m("tools", SenderType.HERMES, tools = true, ts = 2),
            m("f", SenderType.SYSTEM, "boom", ts = 3).copy(failure = TurnFailure("provider", "timeout", true, "boom")),
        )
        assertTrue(TurnFolds.of(failed).isEmpty())
    }
}
