package chat.keryx.app.transport.direct

import chat.keryx.core.model.ActionButtons
import chat.keryx.core.model.ActionButtons.ButtonJob
import chat.keryx.core.protocol.CronRestParser
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

/**
 * Action buttons on the wire (3.2) — stock `hermes dashboard` routes only, the ones its own
 * Cron and Files pages use; no plugin, no server code of ours:
 *
 *  - `GET  /api/profiles/active`, `GET /api/profiles` — which profile, and its HERMES_HOME
 *  - `POST /api/fs/write-text` — the button's `.sh` into `<home>/scripts/` (the folder a cron
 *    script must live in, `cron/job_args.py` `_validate_cron_script_path`); `POST
 *    /api/files/mkdir` first when a fresh install has no such folder yet
 *  - `POST /api/cron/jobs` — the `no_agent` script job ([ActionButtons.createBody])
 *  - `GET  /api/cron/jobs` — the list, read back by name/script ([ActionButtons.jobs])
 *  - `POST /api/cron/jobs/{id}/trigger` — Run now; `GET /api/cron/jobs/{id}` until it settles,
 *    `GET /api/cron/jobs/{id}/runs?limit=1` for what it printed
 *  - `PUT`/`DELETE /api/cron/jobs/{id}` — rename and remove; `GET /api/fs/read-text` — the
 *    command, out of the script itself, so the gateway stays the only record of it.
 */

private val wire = Json { ignoreUnknownKeys = true; isLenient = true }

private fun enc(v: String): String = java.net.URLEncoder.encode(v, "UTF-8").replace("+", "%20")

private fun profileQuery(profile: String): String = if (profile.isBlank()) "" else "?profile=" + enc(profile)

/** Every button on this gateway, across its profiles. */
internal suspend fun GatewayRest.buttons(): Result<List<ButtonJob>> =
    call("GET", "/api/cron/jobs").mapCatching { ActionButtons.jobs(it) ?: error("no job list here") }

/** The command a button runs, out of its script; null when it can't be read. */
internal suspend fun GatewayRest.buttonCommand(job: ButtonJob): String? =
    if (job.home.isBlank()) null else readText(job.scriptPath).getOrNull()?.text?.let(ActionButtons::commandOf)

/** The profile new buttons belong to, and its home folder. */
private suspend fun GatewayRest.activeHome(): Pair<String, String> {
    val active = call("GET", "/api/profiles/active").getOrNull()
        ?.let { runCatching { (wire.parseToJsonElement(it) as JsonObject)["active"] as? JsonPrimitive }.getOrNull()?.contentOrNull }
        ?.ifBlank { null } ?: "default"
    val rows = (wire.parseToJsonElement(call("GET", "/api/profiles").getOrThrow()) as JsonObject)["profiles"] as? JsonArray
    val path = rows?.mapNotNull { it as? JsonObject }
        ?.firstOrNull { (it["name"] as? JsonPrimitive)?.contentOrNull == active }
        ?.let { (it["path"] as? JsonPrimitive)?.contentOrNull }
        ?.ifBlank { null }
        ?: error("the gateway didn't say where profile '$active' lives")
    return active to path.trimEnd('/')
}

/**
 * Write the script and create its job. The script is written first: a job naming a script
 * that is not there is refused by the gateway, and a script without a job is harmless.
 */
internal suspend fun GatewayRest.makeButton(label: String, steps: List<ActionButtons.Step>): Result<ButtonJob> = runCatching {
    val (profile, home) = activeHome()
    val file = ActionButtons.scriptName(label, java.lang.Long.toString(System.currentTimeMillis() % 1_679_616L, 36))
    val scripts = "$home/scripts"
    val write = buildJsonObject {
        put("path", JsonPrimitive("$scripts/$file"))
        put("content", JsonPrimitive(ActionButtons.scriptBody(label, steps)))
    }.toString()
    val first = call("POST", "/api/fs/write-text", write)
    if (first.isFailure) {
        // A gateway that never ran a script job has no scripts/ folder yet.
        call("POST", "/api/files/mkdir", buildJsonObject { put("path", JsonPrimitive(scripts)) }.toString())
        call("POST", "/api/fs/write-text", write).getOrThrow()
    }
    val made = call("POST", "/api/cron/jobs" + profileQuery(profile), ActionButtons.createBody(label, file)).getOrThrow()
    ActionButtons.jobOf(made)?.let { if (it.home.isBlank()) it.copy(home = home, profile = profile) else it }
        ?: ButtonJob(
            id = runCatching { ((wire.parseToJsonElement(made) as JsonObject)["id"] as JsonPrimitive).content }.getOrDefault(""),
            label = ActionButtons.clip(label), script = file, profile = profile, home = home,
            lastRunAt = null, lastStatus = null, lastError = null, live = false,
        )
}

internal suspend fun GatewayRest.renameButton(job: ButtonJob, label: String): Result<Unit> =
    call("PUT", "/api/cron/jobs/" + enc(job.id) + profileQuery(job.profile), ActionButtons.renameBody(label)).map { }

/** Remove the job, then (best effort) its script: a stray script runs nothing on its own. */
internal suspend fun GatewayRest.deleteButton(job: ButtonJob): Result<Unit> =
    call("DELETE", "/api/cron/jobs/" + enc(job.id) + profileQuery(job.profile)).map {
        if (job.home.isNotBlank()) {
            call("DELETE", "/api/files", buildJsonObject { put("path", JsonPrimitive(job.scriptPath)) }.toString())
        }
    }

private suspend fun GatewayRest.jobNow(job: ButtonJob): ButtonJob? =
    call("GET", "/api/cron/jobs/" + enc(job.id) + profileQuery(job.profile)).getOrNull()
        ?.let(ActionButtons::jobOf)

/**
 * Run a button now and wait for it to finish: the trigger, then the job read until its run is
 * recorded (the trigger answers when the run is done on most gateways, but a gateway that hands
 * the run to its own process answers sooner, and a long command outlives any read timeout).
 */
internal suspend fun GatewayRest.runButton(job: ButtonJob, maxWaitMs: Long = 5 * 60_000L): ActionButtons.Outcome {
    val before = (jobNow(job) ?: job).lastRunAt
    val fired = exchange("POST", "/api/cron/jobs/" + enc(job.id) + "/trigger" + profileQuery(job.profile), "{}", slow = true)
    fired.getOrNull()?.let { (code, body) ->
        // 409 = already running (a double tap): wait for that run instead.
        if (code !in 200..299 && code != 409) {
            return ActionButtons.Outcome(false, CronRestParser.errorDetail("HTTP $code for trigger — $body").take(120))
        }
    }
    val started = System.currentTimeMillis()
    var done: ButtonJob? = fired.getOrNull()?.second?.let(ActionButtons::jobOf)?.takeIf { ActionButtons.settled(before, it) }
    while (done == null) {
        if (System.currentTimeMillis() - started > maxWaitMs) return ActionButtons.Outcome(false, "")
        delay(1_500)
        done = jobNow(job)?.takeIf { ActionButtons.settled(before, it) }
    }
    val finished: ButtonJob = done ?: return ActionButtons.Outcome(false, "")
    val preview = if (finished.lastStatus.equals("ok", ignoreCase = true)) {
        call("GET", "/api/cron/jobs/" + enc(job.id) + "/runs?limit=1" + (if (job.profile.isBlank()) "" else "&profile=" + enc(job.profile)))
            .getOrNull()?.let(CronRestParser::runs)?.firstOrNull()?.preview
    } else null
    return ActionButtons.outcome(finished, preview)
}
