package chat.keryx.app

import chat.keryx.app.data.remote.HermesStreamClient.GatewayError
import chat.keryx.app.data.remote.HubJson
import chat.keryx.app.data.remote.LinkRoads
import chat.keryx.core.protocol.PlainHermes
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.ConnectException

/**
 * A stock Hermes behind the app's own parsers: bodies taken from a plain 1.0.0 gateway with no
 * plugin and no API server (2026-12-27), through [PlainHermes], into [HubJson].
 */
class PlainHermesTest {
    private val sent = mutableListOf<String>()
    private val answers = HashMap<String, () -> String>()

    private fun on(request: String, body: String) { answers[request] = { body } }
    private fun json(s: String): JsonElement = Json.parseToJsonElement(s)
    private fun body(s: String): JsonObject = json(s).jsonObject

    private val plain = PlainHermes(
        call = { m, p, b ->
            sent += "$m $p" + (b?.let { " $it" } ?: "")
            json((answers["$m $p"] ?: throw PlainHermes.Refused(404, "No such API endpoint: $p")).invoke())
        },
        rpc = { m, p -> sent += "$m $p"; json(answers.getValue(m).invoke()).jsonObject },
        editSession = { id, title, pinned -> sent += "edit $id $title $pinned" },
        deleteSession = { id -> sent += "delete $id" },
    )

    private fun serve(method: String, path: String, b: JsonObject? = null) = runBlocking { plain.serve(method, path, b) }

    @Before fun quiet() = LinkRoads.forget()

    // --- Schedule ---

    @Test fun jobsReadLikeTheLinks() {
        on("GET /api/cron/jobs", """[{"id":"c2","name":"Check the backup","prompt":"","model":null,"script":"check-backup.sh","no_agent":true,
            "schedule":{"kind":"interval","minutes":120,"display":"every 120m"},"schedule_display":"every 120m","repeat":{"times":null,"completed":3},
            "enabled":true,"state":"scheduled","next_run_at":"2026-12-28T00:14:01.967866-06:00","last_status":"ok","failure_streak":0,"deliver":"local","profile":"default"}]""")
        val job = HubJson.jobs(serve("GET", "/api/jobs?include_disabled=true")!!).single()
        assertEquals("Check the backup", job.name)
        assertEquals("every 120m", job.scheduleDisplay)
        assertTrue(job.enabled && job.scriptOnly)
        assertEquals(3, job.repeatCompleted)
    }

    @Test fun anotherAgentsJobsStayWithIt() {
        fun job(id: String, main: Boolean) = """{"id":"$id","name":"$id","enabled":true,"is_default_profile":$main}"""
        on("GET /api/cron/jobs", "[${job("mine", true)},${job("research", false)}]")
        assertEquals(listOf("mine"), HubJson.jobs(serve("GET", "/api/jobs")!!).map { it.name })
        on("GET /api/cron/jobs", "[${job("named", false)}]")
        assertEquals(listOf("named"), HubJson.jobs(serve("GET", "/api/jobs")!!).map { it.name })
    }

    @Test fun jobVerbsUseTheStockNames() {
        listOf("trigger", "pause", "resume").forEach { on("POST /api/cron/jobs/c2/$it", "{}") }
        on("PUT /api/cron/jobs/c2", "{}"); on("DELETE /api/cron/jobs/c2", "{}")
        serve("POST", "/api/jobs/c2/run"); serve("POST", "/api/jobs/c2/pause"); serve("DELETE", "/api/jobs/c2")
        serve("PATCH", "/api/jobs/c2", body("""{"name":"x"}"""))
        assertEquals(
            listOf("POST /api/cron/jobs/c2/trigger {}", "POST /api/cron/jobs/c2/pause {}", "DELETE /api/cron/jobs/c2", """PUT /api/cron/jobs/c2 {"updates":{"name":"x"}}"""),
            sent,
        )
    }

    // --- Sessions ---

    @Test fun moreThanOnePageOfRuns() {
        fun rows(n: Int, from: Int) = (from until from + n).joinToString(",") { """{"id":"r$it","source":"cron","title":"Run $it","last_active":1.0,"pinned":${it == 0}}""" }
        on("GET /api/sessions?limit=100&offset=0&order=recent&source=cron", """{"sessions":[${rows(100, 0)}],"total":120}""")
        on("GET /api/sessions?limit=50&offset=100&order=recent&source=cron", """{"sessions":[${rows(20, 100)}],"total":120}""")
        val got = HubJson.sessions(serve("GET", "/api/sessions?limit=150&source=cron")!!)
        assertEquals(120, got.size)
        assertTrue(got.first().pinned)
    }

    @Test fun aTranscriptAndASessionEdit() {
        on("GET /api/sessions/s1/messages?inline_images=false", """{"session_id":"s1","messages":[{"role":"user","content":"hi"},{"role":"assistant","content":"No problems found."}]}""")
        assertEquals("No problems found.", HubJson.messages(serve("GET", "/api/sessions/s1/messages")!!).last().content)
        serve("PATCH", "/api/sessions/s%201", body("""{"pinned":true}"""))
        serve("PATCH", "/api/sessions/s1", body("""{"title":"New"}"""))
        serve("DELETE", "/api/sessions/s1")
        assertEquals(listOf("edit s 1 null true", "edit s1 New null", "delete s1"), sent.drop(1))
        assertNull(serve("POST", "/api/sessions/s1/fork", body("{}")))
    }

    // --- The gateway ---

    @Test fun healthLogsToolsetsAndModel() {
        on("GET /api/status", """{"version":"1.0.0","gateway_state":"running","overall":"ok","gateway_platforms":{"matrix":{"state":"connected"}},"active_agents":2,"gateway_busy":true}""")
        HubJson.health(serve("GET", "/health/detailed")!!).let {
            assertEquals("running", it.gatewayState); assertEquals(2, it.activeAgents); assertEquals("connected", it.platforms.single().state)
        }
        on("GET /api/logs?file=gateway&lines=3", """{"file":"gateway","lines":["a\n","b\n"]}""")
        assertEquals(JsonPrimitive("a\nb"), serve("GET", "/keryx/logs?lines=3")!!["text"])
        on("GET /api/tools/toolsets", """[{"name":"web","label":"Web","description":"d","enabled":true,"configured":true,"tools":["web_search"]}]""")
        HubJson.toolsets(serve("GET", "/keryx/toolsets")!!).let { assertTrue(it.canToggle); assertEquals("web", it.toolsets.single().name) }
        on("GET /api/model/info", """{"model":"nano","provider":"custom"}""")
        assertEquals("nano", HubJson.models(serve("GET", "/v1/models")!!).single().id)
    }

    @Test fun petsRideTheSocket() {
        on("pet.thumb", """{"ok":true,"slug":"cat","dataUri":"data:image/png;base64,QUJD"}""")
        assertEquals(JsonPrimitive("QUJD"), serve("GET", "/keryx/pet/thumb?slug=cat")!!["thumbBase64"])
    }

    @Test fun whatOnlyThePluginHasIsNotAnError() {
        listOf("/keryx/brains", "/keryx/config", "/keryx/skill-trash", "/keryx/update", "/keryx/suggestions", "/keryx/kanban/subs", "/keryx/skills/x/file?path=a", "/keryx/config/raw", "/v1/runs/r1").forEach { assertNull(it, serve("GET", it)) }
        assertNull(serve("DELETE", "/keryx/skills/x"))
        assertTrue(sent.isEmpty())
    }

    // --- Missions ---

    private val blocked = """{"id":"t1","title":"Sort the photos","body":"By year.","assignee":null,"status":"blocked","priority":0,"block_kind":null,
        "latest_summary":"Which year first?","created_at":1798431244,"diagnostics":[{"kind":"k","severity":"warning","title":"T","detail":"D","actions":[{"label":"Fix","suggested":true}]}],
        "warnings":{"count":1,"kinds":{"k":1},"latest_at":1,"highest_severity":"warning"}}"""

    @Test fun theBoardSaysWhoWaitsOnYou() {
        on("GET /api/plugins/kanban/board?board=home", """{"columns":[{"name":"triage","tasks":[]},{"name":"blocked","tasks":[$blocked,
            {"id":"t2","title":"Waits for t1","status":"blocked","block_kind":"dependency"}]},{"name":"done","tasks":[{"id":"t3","title":"x","status":"done","latest_summary":"did it"}]}],"latest_event_id":9}""")
        val b = HubJson.kanbanBoard(serve("GET", "/keryx/kanban/board?board=home")!!)
        assertEquals("home", b.board)
        assertEquals(1, b.needsYou)
        val t = b.tasks.getValue("blocked").first()
        assertTrue(t.needsYou)
        assertEquals("Which year first?", t.ask)
        assertEquals("By year.", t.bodyExcerpt)
        assertEquals(1, t.diagCount)
        assertEquals("warning", t.diagSeverity)
        assertFalse(b.tasks.getValue("blocked")[1].needsYou)
        assertEquals("", b.tasks.getValue("done").single().ask)
    }

    private fun card(status: String) = """{"task":{"id":"t1","title":"x","status":"$status"},"events":[],"links":{"parents":[],"children":[]}}"""

    @Test fun aCardOpensWithItsAskLinksAndRuns() {
        on("GET /api/plugins/kanban/tasks/t1", """{"task":$blocked,"comments":[{"author":"user","body":"hello","created_at":5}],
            "events":[{"id":1,"kind":"created","payload":{},"created_at":1},{"id":4,"kind":"blocked","payload":{"reason":"Which year first?","kind":null},"created_at":2}],
            "attachments":[],"links":{"parents":["p1"],"children":["gone"]},"link_tasks":[{"id":"p1","title":"Parent","status":"done"}],
            "runs":[{"id":1,"status":"blocked","outcome":"blocked","summary":"s","started_at":1,"ended_at":2}]}""")
        val d = HubJson.kanbanDetail(serve("GET", "/keryx/kanban/task/t1")!!, "t1")
        assertEquals("Which year first?", d.task.ask)
        assertEquals("Fix", d.diagnostics.single().suggestedAction)
        assertEquals("Parent", d.parents.single().title)
        assertEquals("gone", d.children.single().title)
        assertEquals(2, d.events.size)
        assertEquals(1, d.runs.size)
    }

    @Test fun answeringACardSpeaksThenFreesIt() {
        on("GET /api/plugins/kanban/tasks/t1", card("blocked")); on("POST /api/plugins/kanban/tasks/t1/comments", "{}")
        on("PATCH /api/plugins/kanban/tasks/t1", card("ready"))
        val r = HubJson.kanbanReply(serve("POST", "/keryx/kanban/task/t1/reply", body("""{"body":"2019","unblock":true}"""))!!)
        assertTrue(r.unblocked); assertEquals("ready", r.status)
        assertEquals("""POST /api/plugins/kanban/tasks/t1/comments {"body":"2019","author":"user"}""", sent[1])
        assertEquals("""PATCH /api/plugins/kanban/tasks/t1 {"status":"ready"}""", sent[2])
    }

    @Test fun theEventFeedReadsOnlyWhatCanHaveEnded() {
        on("GET /api/plugins/kanban/board", """{"columns":[{"name":"blocked","tasks":[$blocked]},{"name":"running","tasks":[{"id":"r","status":"running"}]},
            {"name":"done","tasks":[{"id":"old","status":"done","completed_at":10},{"id":"t9","status":"done","completed_at":999000}]}],"latest_event_id":40,"now":1000000}""")
        on("GET /api/plugins/kanban/tasks/t1", """{"task":$blocked,"events":[{"id":30,"kind":"blocked","payload":{"reason":"r"},"created_at":1}]}""")
        on("GET /api/plugins/kanban/tasks/t9", """{"task":{"id":"t9","status":"done"},"events":[{"id":12,"kind":"created","created_at":1},{"id":39,"kind":"completed","payload":{"summary":"s"},"created_at":2}]}""")
        HubJson.events(serve("GET", "/keryx/kanban/events?since=20")!!, 20).let { page ->
            assertEquals(listOf("t1" to "blocked", "t9" to "completed"), page.events.map { it.taskId to it.kind }); assertEquals(40, page.cursor)
        }
        assertEquals("the old card and the running one are left alone", 3, sent.size)
        sent.clear()
        assertEquals(40, HubJson.events(serve("GET", "/keryx/kanban/events?since=0")!!, 0).cursor)
        assertEquals(40, HubJson.events(serve("GET", "/keryx/kanban/events?since=40")!!, 40).cursor)
        assertEquals("nothing new: the board and no more", 2, sent.size)
    }

    @Test fun aVerdictNeedsAReview() {
        on("GET /api/plugins/kanban/tasks/t1", card("running"))
        for (verb in listOf("approve", "request-changes")) {
            try { serve("POST", "/keryx/kanban/task/t1/$verb", body("""{"reason":"no"}""")); fail(verb) } catch (e: PlainHermes.Refused) { assertEquals(400, e.status) }
        }
        assertTrue("nothing was changed", sent.none { it.startsWith("PATCH") || it.startsWith("POST") })
    }

    @Test fun promotingOutOfTriageStopsAtTodoWhenAParentIsOpen() {
        on("GET /api/plugins/kanban/tasks/t1", card("triage"))
        var n = 0
        answers["PATCH /api/plugins/kanban/tasks/t1"] = { if (n++ == 0) card("todo") else throw PlainHermes.Refused(409, "blocked by parent(s) not done") }
        assertEquals(JsonPrimitive("todo"), serve("POST", "/keryx/kanban/task/t1/action", body("""{"action":"promote"}"""))!!["status"])
    }

    @Test fun clearingAnOverrideSaysSo() {
        on("PATCH /api/plugins/kanban/tasks/t1", card("todo"))
        serve("POST", "/keryx/kanban/task/t1/settings", body("""{"model":"","reasoning_effort":"high"}"""))
        assertEquals("""PATCH /api/plugins/kanban/tasks/t1 {"clear_model_override":true,"reasoning_effort":"high"}""", sent.single())
    }

    @Test fun aCardThatJustStoppedIsReadAheadOfOldParkedOnes() {
        val old = (1..9).joinToString(",") { """{"id":"o$it","status":"blocked","created_at":10}""" }
        on("GET /api/plugins/kanban/board", """{"columns":[{"name":"blocked","tasks":[$old,{"id":"new","status":"blocked","created_at":5,"started_at":900000}]}],"latest_event_id":40,"now":1000000}""")
        (1..9).forEach { on("GET /api/plugins/kanban/tasks/o$it", """{"task":{"id":"o$it"},"events":[]}""") }
        on("GET /api/plugins/kanban/tasks/new", """{"task":{"id":"new"},"events":[{"id":40,"kind":"blocked","payload":{},"created_at":999000}]}""")
        assertTrue(serve("GET", "/keryx/kanban/events?since=30").toString().contains("\"new\""))
    }

    // --- Which road ---

    private val yes = JsonObject(mapOf("from" to JsonPrimitive("plain")))
    private val link = JsonObject(mapOf("from" to JsonPrimitive("link")))
    private var linkAsked = 0

    private fun travel(method: String, path: String, plain: (suspend () -> JsonObject?)?, viaLink: (suspend () -> JsonObject)?, now: Long = 0L) = runBlocking {
        LinkRoads.travel(method, path, plain, viaLink?.let { f -> { linkAsked++; f() } }, "http://h:8642", { now }, { "Hermes Link is off" })
    }

    @Test fun stockFirstExceptWhereThePluginKnowsMore() {
        assertEquals(yes, travel("GET", "/api/jobs", { yes }, { link }))
        assertEquals(link, travel("GET", "/keryx/kanban/board", { yes }, { link }))
        assertEquals(link, travel("GET", "/keryx/brains", { null }, { link }))
        assertEquals(link, travel("GET", "/api/jobs", null, { link }))
        assertEquals(yes, travel("GET", "/keryx/kanban/board", { yes }, null))
    }

    @Test fun aLinkNobodyAnswersAtIsLeftAloneForAMinute() {
        val dead: suspend () -> JsonObject = { throw ConnectException("refused") }
        assertEquals(yes, travel("POST", "/keryx/kanban/task", { yes }, dead))
        assertEquals(yes, travel("GET", "/keryx/kanban/board", { yes }, dead, now = 1_000))
        assertEquals(1, linkAsked)
        travel("GET", "/keryx/kanban/board", { yes }, dead, now = 61_000)
        assertEquals(2, linkAsked)
    }

    @Test fun aChangeThatMayHaveLandedIsNeverSentAgain() {
        var plainAsked = 0
        try {
            travel("POST", "/keryx/kanban/task", { plainAsked++; yes }, { throw java.net.SocketTimeoutException("timeout") }); fail()
        } catch (_: IOException) {}
        assertEquals(0, plainAsked)
        try { travel("POST", "/api/jobs", { throw IOException("reset") }, { link }); fail() } catch (_: IOException) {}
        assertEquals(1, linkAsked)
        // A read may be asked again.
        assertEquals(link, travel("GET", "/api/jobs", { throw IOException("reset") }, { link }))
    }

    @Test fun aHermesThatIsDownSaysSoAndNotThatTheLinkIsOff() {
        val dead: suspend () -> JsonObject = { throw ConnectException("refused") }
        try { travel("GET", "/api/jobs", { throw IOException("no route") }, dead); fail() } catch (e: IOException) { assertEquals("no route", e.message) }
        // Nobody ever answered at the Link's address: it is not there, and the page says so.
        LinkRoads.forget()
        try { travel("GET", "/keryx/brains", { null }, dead); fail() } catch (e: GatewayError) { assertEquals(404, e.httpStatus) }
        // One that answered before is down, also while it is left alone.
        LinkRoads.forget()
        assertEquals(link, travel("GET", "/keryx/brains", { null }, { link }))
        repeat(2) { try { travel("GET", "/keryx/brains", { null }, dead); fail() } catch (e: IOException) { assertEquals("refused", e.message) } }
    }

    @Test fun aProxyWithNoLinkBehindItLetsAReadThroughButNotAChange() {
        val proxy: suspend () -> JsonObject = { throw GatewayError("HTTP 502", httpStatus = 502) }
        assertEquals(yes, travel("GET", "/keryx/kanban/board", { yes }, proxy))
        try { travel("POST", "/keryx/kanban/task", { yes }, proxy); fail() } catch (e: GatewayError) { assertEquals(502, e.httpStatus) }
    }

    @Test fun aRefusalIsTheAnswerAndAMissingRouteIsNot() {
        try { travel("POST", "/api/jobs", { throw PlainHermes.Refused(400, "bad schedule") }, { link }); fail() } catch (e: GatewayError) {
            assertEquals("bad schedule", e.message); assertEquals(400, e.httpStatus)
        }
        assertEquals(link, travel("GET", "/api/jobs", { throw PlainHermes.Refused(404, "No such API endpoint: /api/cron/jobs") }, { link }))
        try { travel("GET", "/keryx/brains", { null }, { throw GatewayError("HTTP 401", httpStatus = 401) }); fail() } catch (e: GatewayError) {
            assertEquals("Hermes Link is off", e.message); assertEquals(404, e.httpStatus)
        }
    }
}
