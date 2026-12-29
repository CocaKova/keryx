package chat.keryx.core.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

/**
 * Hermes Link's requests, answered by a stock Hermes (3.2), so Keryx leans on the
 * plugin as little as it can.
 *
 * The app grew up asking one address, the Link: Hermes' API server for jobs, sessions and skills,
 * and the keryx-stream plugin for everything under `/keryx/`. Someone who only signs in has
 * neither, and Schedule, Missions and the rest were missing or empty for them, though the gateway
 * they signed in to serves the same facts under other names. This is the one place that knows
 * both vocabularies: a Link request goes in, the stock routes are called, and the answer comes
 * out in the Link's shape, so no page and no parser knows which one spoke.
 *
 * [serve] answers null for what a stock Hermes has no route for. That is not an error: the caller
 * asks the Link instead, or says the feature needs it.
 */
class PlainHermes(
    /** One call on the signed-in connection. Throws [Refused] for a non-2xx answer. */
    private val call: suspend (method: String, path: String, body: JsonObject?) -> JsonElement,
    /** One request on the live socket, for what the gateway only serves there (pets). */
    private val rpc: suspend (method: String, params: JsonObject) -> JsonObject,
    /** Session edits are fenced on Hermes 1.0; the connection owns that handshake. */
    private val editSession: suspend (id: String, title: String?, pinned: Boolean?) -> Unit,
    private val deleteSession: suspend (id: String) -> Unit,
) {
    class Refused(val status: Int, message: String) : IllegalStateException(message)

    suspend fun serve(method: String, linkPath: String, body: JsonObject? = null): JsonObject? {
        val path = linkPath.substringBefore('?')
        val query = linkPath.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
            .associate { it.substringBefore('=') to it.substringAfter('=', "") }
        val parts = path.trim('/').split('/')
        return when {
            path == "/keryx/kanban/events" && method == "GET" -> events(query["since"]?.toLongOrNull() ?: 0L, query["board"])
            path.startsWith("/keryx/kanban/") -> kanban(method, parts.drop(2), query["board"], body)
            path.startsWith("/keryx/pet") -> pets(parts, query, body)
            path.startsWith("/keryx/skills") -> skillText(method, parts.drop(2), body)
            path == "/api/jobs" || path.startsWith("/api/jobs/") -> jobs(method, parts.drop(2), body)
            path == "/api/sessions" || path.startsWith("/api/sessions/") -> sessions(method, parts.drop(2), linkPath, query, body)
            method == "GET" && path == "/v1/skills" -> data(call("GET", "/api/skills", null))
            method == "GET" && (path == "/keryx/toolsets" || path == "/v1/toolsets") ->
                JsonObject(data(call("GET", "/api/tools/toolsets", null)) + ("canToggle" to JsonPrimitive(true)))
            method == "PUT" && path.startsWith("/keryx/toolsets/") ->
                call("PUT", "/api/tools/toolsets/" + parts.last(), body).obj()
            method == "GET" && path == "/health/detailed" -> health(call("GET", "/api/status", null).obj())
            method == "GET" && path == "/keryx/capabilities" -> capabilities(call("GET", "/api/model/info", null).obj())
            method == "GET" && path == "/v1/models" -> call("GET", "/api/model/info", null).obj().str("model").let { m ->
                buildJsonObject { put("data", buildJsonArray { if (m.isNotBlank()) add(buildJsonObject { put("id", JsonPrimitive(m)) }) }) }
            }
            method == "GET" && (path == "/keryx/model/options" || path == "/api/model/options") ->
                call("GET", "/api/model/options?explicit_only=true", null).obj()
            method == "GET" && path == "/keryx/logs" -> logs(query["lines"])
            method == "POST" && path == "/keryx/sessions/prune" -> call("POST", "/api/sessions/prune", body).obj()
            else -> null
        }
    }

    // --- Schedule -------------------------------------------------------------------------------

    private suspend fun jobs(method: String, rest: List<String>, body: JsonObject?): JsonObject? {
        val id = rest.getOrNull(0)
        val verb = rest.getOrNull(1)
        return when {
            id == null && method == "GET" ->
                buildJsonObject { put("jobs", mainAgents(call("GET", "/api/cron/jobs", null) as? JsonArray ?: JsonArray(emptyList()))) }
            id == null && method == "POST" -> call("POST", "/api/cron/jobs", body).obj()
            id == null -> null
            verb == null && method == "PATCH" ->
                call("PUT", "/api/cron/jobs/$id", buildJsonObject { put("updates", body ?: JsonObject(emptyMap())) }).obj()
            verb == null && method == "DELETE" -> call("DELETE", "/api/cron/jobs/$id", null).obj()
            method == "POST" && (verb == "pause" || verb == "resume") -> call("POST", "/api/cron/jobs/$id/$verb", EMPTY).obj()
            method == "POST" && verb == "run" -> call("POST", "/api/cron/jobs/$id/trigger", EMPTY).obj()
            else -> null
        }
    }

    /**
     * The stock list spans every profile; the Link's is the gateway's own agent, and so are the
     * runs beside it. Another agent's job here would look like one that never ran. A gateway
     * started as a named profile lists only that one, and none of its jobs is marked default.
     */
    private fun mainAgents(jobs: JsonArray): JsonArray {
        val own = jobs.filter { (it as? JsonObject)?.bool("is_default_profile") != false }
        return if (own.isEmpty()) jobs else JsonArray(own)
    }

    // --- Sessions -------------------------------------------------------------------------------

    private suspend fun sessions(
        method: String, rest: List<String>, linkPath: String, query: Map<String, String>, body: JsonObject?,
    ): JsonObject? {
        val id = rest.getOrNull(0)
        return when {
            id == null && method == "GET" -> sessionList(query)
            id == null -> null
            rest.size == 1 && method == "PATCH" -> {
                editSession(unescape(id), body?.str("title")?.takeIf { body["title"] != null }, body?.bool("pinned"))
                EMPTY
            }
            rest.size == 1 && method == "DELETE" -> { deleteSession(unescape(id)); EMPTY }
            method == "GET" && rest[1] == "messages" -> {
                // Same words on both sides (`order`, `limit`, `offset`, `include_compacted`); the
                // pictures inside a transcript are megabytes nobody here draws.
                val sep = if ('?' in linkPath) "&" else "?"
                val page = call("GET", linkPath + sep + "inline_images=false", null).obj()
                buildJsonObject { put("data", page["messages"] as? JsonArray ?: JsonArray(emptyList())) }
            }
            else -> null
        }
    }

    /** The stock list answers at most [PAGE] rows at a time; the Link's callers ask for more. */
    private suspend fun sessionList(query: Map<String, String>): JsonObject {
        val want = query["limit"]?.toIntOrNull() ?: PAGE
        val rows = ArrayList<JsonElement>()
        var offset = 0
        while (rows.size < want) {
            val n = minOf(PAGE, want - rows.size)
            val page = call(
                "GET",
                "/api/sessions?limit=$n&offset=$offset&order=recent" + query["source"]?.let { "&source=$it" }.orEmpty(),
                null,
            ).obj()["sessions"] as? JsonArray ?: break
            rows.addAll(page)
            // Pinned rows come on top of the page asked for: they don't move the next one.
            offset += n
            if (page.size < n) break
        }
        return buildJsonObject { put("data", JsonArray(rows)) }
    }

    // --- The gateway itself ---------------------------------------------------------------------

    private fun health(s: JsonObject): JsonObject = buildJsonObject {
        put("status", JsonPrimitive(s.str("overall").ifBlank { "ok" }))
        s["version"]?.let { put("version", it) }
        s["gateway_state"]?.let { put("gateway_state", it) }
        s["gateway_platforms"]?.let { put("platforms", it) }
        s["active_agents"]?.let { put("active_agents", it) }
        s["gateway_busy"]?.let { put("gateway_busy", it) }
        s["gateway_pid"]?.let { put("pid", it) }
    }

    /**
     * The model's name and that it takes an effort level. Which levels THIS model takes is what
     * only the plugin works out, so the list is empty and the menu offers the general scale.
     */
    private fun capabilities(info: JsonObject): JsonObject = buildJsonObject {
        put("model", JsonPrimitive(info.str("model")))
        put("provider", JsonPrimitive(info.str("provider")))
        put("reasoning", buildJsonObject { put("mode", JsonPrimitive("effort")) })
    }

    private suspend fun logs(lines: String?): JsonObject {
        val page = call("GET", "/api/logs?file=gateway&lines=" + (lines?.toIntOrNull() ?: 120), null).obj()
        val text = (page["lines"] as? JsonArray).orEmpty().joinToString("\n") { (it as? JsonPrimitive)?.contentOrNull.orEmpty().trimEnd() }
        return buildJsonObject { put("source", JsonPrimitive("file")); put("text", JsonPrimitive(text)) }
    }

    // --- Skills ---------------------------------------------------------------------------------

    /** SKILL.md itself, read, rewritten and created. Side files and the trash are the plugin's. */
    private suspend fun skillText(method: String, rest: List<String>, body: JsonObject?): JsonObject? = when {
        rest.isEmpty() && method == "POST" -> call("POST", "/api/skills", body).obj()
        rest.size == 1 && method == "GET" -> call("GET", "/api/skills/content?name=" + rest[0], null).obj().let { s ->
            buildJsonObject { put("name", JsonPrimitive(s.str("name"))); put("content", JsonPrimitive(s.str("content"))) }
        }
        rest.size == 1 && method == "PUT" -> call(
            "PUT", "/api/skills/content",
            buildJsonObject { put("name", JsonPrimitive(unescape(rest[0]))); put("content", body?.get("content") ?: JsonNull) },
        ).obj()
        else -> null
    }

    // --- Pets -----------------------------------------------------------------------------------

    private suspend fun pets(parts: List<String>, query: Map<String, String>, body: JsonObject?): JsonObject? =
        when (parts.drop(1).joinToString("/")) {
            "pet" -> rpc("pet.info", EMPTY).let { if (query["meta"] == "1") JsonObject(it - "spritesheetBase64") else it }
            "pets" -> rpc("pet.gallery", buildJsonObject { put("localOnly", JsonPrimitive(query["localOnly"] == "1")) })
            "pet/select" -> rpc("pet.select", buildJsonObject { put("slug", body?.get("slug") ?: JsonNull) })
            "pet/thumb" -> rpc("pet.thumb", buildJsonObject {
                put("slug", JsonPrimitive(unescape(query["slug"].orEmpty())))
                query["url"]?.let { put("url", JsonPrimitive(unescape(it))) }
            }).let { t ->
                val png = t.str("dataUri").substringAfter("base64,", "")
                if (png.isEmpty()) t else JsonObject(t + ("thumbBase64" to JsonPrimitive(png)))
            }
            else -> null
        }

    // --- Missions -------------------------------------------------------------------------------

    private suspend fun kanban(method: String, rest: List<String>, board: String?, body: JsonObject?): JsonObject? {
        val at = board?.let { "?board=$it" }.orEmpty()
        val id = rest.getOrNull(1)
        suspend fun task(): JsonObject = call("GET", "$TASKS/$id$at", null).obj().sub("task")
        suspend fun patch(edit: JsonObject): JsonObject = call("PATCH", "$TASKS/$id$at", edit).obj().sub("task")
        suspend fun say(text: String) {
            call("POST", "$TASKS/$id/comments$at", buildJsonObject {
                put("body", JsonPrimitive(text)); put("author", JsonPrimitive(OWNER))
            })
        }
        fun landed(before: JsonObject?, after: JsonObject) = buildJsonObject {
            put("task_id", JsonPrimitive(id.orEmpty()))
            before?.let { put("from", JsonPrimitive(it.str("status"))) }
            put("status", JsonPrimitive(after.str("status")))
            put("assignee", JsonPrimitive(after.str("assignee")))
        }
        return when {
            method == "GET" && rest == listOf("board") -> board(call("GET", "$KANBAN/board$at", null).obj(), board)
            method == "GET" && rest.size == 2 && rest[0] == "task" -> detail(call("GET", "$TASKS/$id$at", null).obj())
            method != "POST" || rest.firstOrNull() != "task" -> null
            rest.size == 1 -> {
                val made = call("POST", "$TASKS$at", JsonObject(body.orEmpty().filterNot { (k, v) ->
                    k == "assignee" && (v as? JsonPrimitive)?.contentOrNull.isNullOrBlank()
                })).obj().sub("task")
                buildJsonObject { put("task_id", JsonPrimitive(made.str("id"))) }
            }
            else -> when (rest.getOrNull(2)) {
                "comment" -> { say(body?.str("body").orEmpty()); EMPTY }
                "settings" -> patch(settings(body ?: EMPTY)).let { landed(null, it) }
                "reply" -> {
                    val before = task()
                    say(body?.str("body").orEmpty())
                    val free = body?.bool("unblock") == true && before.str("status") in PARKED
                    val after = if (free) patch(status("ready")) else before
                    JsonObject(landed(before, after) + ("unblocked" to JsonPrimitive(free)))
                }
                "approve" -> {
                    val before = task()
                    if (before.str("status") != "review") throw Refused(400, "only a card awaiting review can be approved (this one is ${before.str("status")})")
                    val note = body?.str("note").orEmpty()
                    if (note.isNotBlank()) say("APPROVED: $note")
                    landed(before, patch(status("done", "summary" to note.ifBlank { "Approved by the owner from Keryx" })))
                }
                "request-changes" -> {
                    val before = task()
                    // A reviewer at work owns its run, and no stock route takes it back.
                    if (before.str("status") != "review") throw Refused(400, "cannot request changes: the card is ${before.str("status")}, not in review")
                    // Said first: the card is picked up again the moment it reopens.
                    say("CHANGES REQUESTED: " + body?.str("reason").orEmpty())
                    landed(before, patch(status("ready")))
                }
                "action" -> act(body ?: EMPTY, "$TASKS/$id", at, ::task, ::patch, ::say, ::landed)
                else -> null
            }
        }
    }

    private suspend fun act(
        body: JsonObject, card: String, at: String,
        task: suspend () -> JsonObject, patch: suspend (JsonObject) -> JsonObject, say: suspend (String) -> Unit,
        landed: (JsonObject?, JsonObject) -> JsonObject,
    ): JsonObject? {
        val action = body.str("action")
        val note = body.str("note")
        val before = task()
        val was = before.str("status")
        val word = ACTION_WORDS[action] ?: return null
        if (action == "unblock" && was !in PARKED) throw Refused(400, "only a blocked or scheduled card can be unblocked (this one is $was)")
        if (action == "block" && note.isBlank()) throw Refused(400, "a reason is required to block (the next run reads it)")
        if (note.isNotBlank()) say("$word: $note")
        val after = when (action) {
            "unblock" -> patch(status("ready"))
            "promote" -> if (was != "triage") patch(status("ready")) else {
                val todo = patch(status("todo"))
                // Ready at once when no parent is open; the gateway refuses it otherwise, and todo is right.
                try { patch(status("ready")) } catch (_: Refused) { todo }
            }
            "block" -> patch(status("blocked", "block_reason" to note))
            "complete" -> patch(status("done", "summary" to note.ifBlank { "Marked done by the owner from Keryx" }))
            "archive" -> patch(status("archived"))
            "reclaim" -> {
                call("POST", "$card/reclaim$at", buildJsonObject { put("reason", JsonPrimitive(note.ifBlank { "reclaimed from Keryx" })) })
                task()
            }
            "reassign" -> {
                call("POST", "$card/reassign$at", buildJsonObject {
                    put("profile", JsonPrimitive(body.str("assignee")))
                    put("reclaim_first", JsonPrimitive(was == "running"))
                    if (note.isNotBlank()) put("reason", JsonPrimitive(note))
                })
                task()
            }
            else -> return null
        }
        return landed(before, after)
    }

    /**
     * What happened on the board since event [since]. The stock feed is a socket for a page that
     * stays open; a phone that looks once in a while reads the board, which names the newest
     * event, and only when that moved the cards that can have ended or stopped since: the parked
     * ones and those done within [RECENT_S]. A first look ([since] 0) is told where "now" is and
     * nothing else, which is all its caller wants of it.
     */
    private suspend fun events(since: Long, board: String?): JsonObject {
        val at = board?.let { "?board=$it" }.orEmpty()
        val b = call("GET", "$KANBAN/board$at", null).obj()
        val newest = b.num("latest_event_id")
        val found = ArrayList<JsonObject>()
        if (since > 0L && newest > since) {
            val now = b.num("now")
            val cards = b.objs("columns").flatMap { it.objs("tasks") }
            val ended = cards.filter { it.str("status") == "done" && it.num("completed_at") >= now - RECENT_S }
                .sortedByDescending { it.num("completed_at") }
            // Newest first: a card that just stopped must not wait behind a pile of old parked ones.
            val parked = cards.filter { it.str("status") == "blocked" }
                .sortedByDescending { c -> listOf("last_heartbeat_at", "started_at", "created_at").maxOf { c.num(it) } }
            (ended.take(LOOK_AT) + parked.take(LOOK_AT)).forEach { t ->
                val id = t.str("id")
                call("GET", "$TASKS/$id$at", null).obj().objs("events").filter { it.num("id") > since }
                    .forEach { found.add(JsonObject(it + ("task_id" to JsonPrimitive(id)))) }
            }
        }
        return buildJsonObject {
            put("events", JsonArray(found.sortedBy { it.num("id") }))
            put("cursor", JsonPrimitive(maxOf(since, newest)))
        }
    }

    /** A key that is there is applied, blank clearing it; one that is absent is left alone. */
    private fun settings(b: JsonObject): JsonObject = buildJsonObject {
        if ("model" in b) {
            if (b.str("model").isBlank()) put("clear_model_override", JsonPrimitive(true)) else {
                put("model_override", JsonPrimitive(b.str("model")))
                if (b.str("provider").isNotBlank()) put("provider_override", JsonPrimitive(b.str("provider")))
            }
        }
        if ("reasoning_effort" in b) {
            if (b.str("reasoning_effort").isBlank()) put("clear_reasoning_effort", JsonPrimitive(true))
            else put("reasoning_effort", JsonPrimitive(b.str("reasoning_effort")))
        }
    }

    private fun status(to: String, vararg more: Pair<String, String>): JsonObject = buildJsonObject {
        put("status", JsonPrimitive(to))
        more.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
    }

    private fun board(b: JsonObject, slug: String?): JsonObject {
        val cards = b.objs("columns").flatMap { it.objs("tasks") }.map { t ->
            JsonObject(card(t) + buildMap {
                put("body_excerpt", JsonPrimitive(t.str("body").take(BODY_EXCERPT)))
                put("latest_summary_excerpt", JsonPrimitive(t.str("latest_summary")))
                // The board carries no events. A parked card's newest summary IS what it said when it parked.
                put("ask_excerpt", JsonPrimitive(if (t.str("status") in ASKING) t.str("latest_summary") else ""))
            } - "body")
        }
        return buildJsonObject {
            put("board", JsonPrimitive(slug?.let(::unescape) ?: "default"))
            put("tasks", JsonObject(cards.groupBy { it.str("status") }.mapValues { JsonArray(it.value) }))
            put("needs_you", JsonPrimitive(cards.count { it.bool("needs_you") == true }))
        }
    }

    /** What both views add to a stock card: whose move it is, and its warnings as one badge. */
    private fun card(t: JsonObject): JsonObject = JsonObject(t + buildMap {
        val parked = t.str("status") == "blocked" && t.str("block_kind") !in SELF_CLEARING
        put("needs_you", JsonPrimitive(t.str("status") == "review" || parked))
        val w = t["warnings"] as? JsonObject
        put("diagnostics", if (w == null) JsonNull else buildJsonObject {
            put("count", w["count"] ?: JsonPrimitive(0))
            put("severity", w["highest_severity"] ?: JsonPrimitive(""))
        })
    })

    private fun detail(d: JsonObject): JsonObject {
        val t = d.sub("task")
        val events = d.objs("events")
        fun last(kind: String, vararg keys: String): String = events.lastOrNull { it.str("kind") == kind }
            ?.let { it["payload"] as? JsonObject }?.let { p -> keys.firstNotNullOfOrNull { k -> p.str(k).takeIf(String::isNotBlank) } }.orEmpty()
        val ask = when (t.str("status")) {
            "blocked" -> last("blocked", "reason")
            "review" -> t.str("latest_summary").ifBlank { last("review_requested", "summary", "reason") }
            else -> ""
        }
        val named = d.objs("link_tasks").associateBy { it.str("id") }
        fun links(side: String) = JsonArray(((d["links"] as? JsonObject)?.get(side) as? JsonArray).orEmpty().map { el ->
            val id = (el as? JsonPrimitive)?.contentOrNull.orEmpty()
            named[id] ?: buildJsonObject { put("id", JsonPrimitive(id)); put("title", JsonPrimitive(id)) }
        })
        return buildJsonObject {
            put("task", JsonObject(card(t) + ("ask" to JsonPrimitive(ask))))
            put("comments", d["comments"] ?: JsonArray(emptyList()))
            put("events", JsonArray(events.takeLast(EVENTS)))
            put("runs", d["runs"] ?: JsonArray(emptyList()))
            put("attachments", d["attachments"] ?: JsonArray(emptyList()))
            put("diagnostics", t["diagnostics"] as? JsonArray ?: JsonArray(emptyList()))
            put("parents", links("parents"))
            put("children", links("children"))
        }
    }

    // --- Json -----------------------------------------------------------------------------------

    private fun data(rows: JsonElement): JsonObject = buildJsonObject { put("data", rows as? JsonArray ?: JsonArray(emptyList())) }
    private fun JsonElement.obj(): JsonObject = this as? JsonObject ?: EMPTY
    private fun JsonObject.sub(k: String): JsonObject = this[k] as? JsonObject ?: EMPTY
    private fun JsonObject.str(k: String): String = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.num(k: String): Long = (this[k] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toLong() ?: 0L
    private fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.objs(k: String): List<JsonObject> = (this[k] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
    private fun JsonObject?.orEmpty(): JsonObject = this ?: EMPTY

    companion object {
        private const val KANBAN = "/api/plugins/kanban"
        private const val TASKS = "$KANBAN/tasks"
        private const val PAGE = 100
        private const val BODY_EXCERPT = 200
        private const val EVENTS = 50
        /** As far back as the watcher still rings for: a sleeping phone may look hours late. */
        private const val RECENT_S = 24 * 60 * 60L
        private const val LOOK_AT = 8
        /** Whose name the phone's comments carry: the CLI's own default. */
        private const val OWNER = "user"
        private val EMPTY = JsonObject(emptyMap())
        private val PARKED = setOf("blocked", "scheduled")
        private val ASKING = setOf("blocked", "review")
        /** Blocks a worker clears by itself; every other one waits on the owner. */
        private val SELF_CLEARING = setOf("dependency", "transient")
        private val ACTION_WORDS = mapOf(
            "unblock" to "UNBLOCK", "promote" to "PROMOTE", "reclaim" to "RECLAIM", "reassign" to "REASSIGN",
            "block" to "BLOCKED", "complete" to "DONE", "archive" to "ARCHIVE",
        )

        /**
         * What keryx-stream answers better than a stock Hermes: a card's own words for what it
         * asks, a skill's side files, which effort levels a model takes, a chat's own toolsets.
         * The Link is asked first for these when it is there, the stock routes otherwise. For
         * everything else the stock routes come first, plugin or not, so one road is everyone's.
         */
        fun linkKnowsMore(linkPath: String): Boolean {
            val p = linkPath.substringBefore('?')
            return p.startsWith("/keryx/kanban/") || p.startsWith("/keryx/skills") || p.startsWith("/keryx/toolsets") ||
                p == "/keryx/capabilities" || p == "/keryx/sessions/prune"
        }

        /** `%xx` and `+` undone, for an id that travelled in a path and goes back in a body. */
        fun unescape(s: String): String {
            if ('%' !in s && '+' !in s) return s
            val bytes = ArrayList<Byte>(s.length)
            var i = 0
            while (i < s.length) {
                val c = s[i]
                val hex = if (c == '%' && i + 2 < s.length) s.substring(i + 1, i + 3).toIntOrNull(16) else null
                if (hex != null) { bytes += hex.toByte(); i += 3 }
                else { bytes.addAll((if (c == '+') " " else c.toString()).encodeToByteArray().toList()); i++ }
            }
            return bytes.toByteArray().decodeToString()
        }
    }
}
