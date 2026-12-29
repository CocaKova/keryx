package chat.keryx.app.transport.direct

import chat.keryx.core.model.ActionButtons
import chat.keryx.core.model.ActionButtons.ButtonJob
import chat.keryx.core.model.ButtonMeta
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
 *    command and its [chat.keryx.core.model.ButtonMeta] (target, icon, toggle), out of the
 *    script itself, so the gateway stays the only record of both.
 *
 * A toggle button is two such jobs: the button, and its state check (`Button check: …`, a
 * `keryx-check-….sh` that only prints the state), which the phone runs the same way — trigger,
 * then read — whenever the state it knows has gone stale.
 */

private val wire = Json { ignoreUnknownKeys = true; isLenient = true }

private fun enc(v: String): String = java.net.URLEncoder.encode(v, "UTF-8").replace("+", "%20")

private fun profileQuery(profile: String): String = if (profile.isBlank()) "" else "?profile=" + enc(profile)

/** Every button on this gateway, across its profiles. */
internal suspend fun GatewayRest.buttons(): Result<List<ButtonJob>> =
    call("GET", "/api/cron/jobs").mapCatching { ActionButtons.jobs(it) ?: error("no job list here") }

/** A button's script file as written (its command and its meta line); null when it can't be read. */
internal suspend fun GatewayRest.buttonFile(job: ButtonJob): String? =
    if (job.home.isBlank()) null else readText(job.scriptPath).getOrNull()?.text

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

/** What the sheet saves: the script a tap runs, its meta line, and the state check (toggles only). */
internal class ButtonPlan(
    val label: String,
    val script: String,
    val meta: ButtonMeta?,
    /** The check's script; null for a one-way button. */
    val check: String?,
)

/** The button, and its state check when it is a toggle. */
internal class MadeButton(val job: ButtonJob, val check: ButtonJob?)

/**
 * Write the scripts and create the jobs. Scripts are written first: a job naming a script that
 * is not there is refused by the gateway, and a script without a job is harmless. A toggle's
 * check job is made before the button, and removed again if the button can't be.
 */
internal suspend fun GatewayRest.makeButton(plan: ButtonPlan): Result<MadeButton> = runCatching {
    val (profile, home) = activeHome()
    val salt = java.lang.Long.toString(System.currentTimeMillis() % 1_679_616L, 36)
    val label = plan.label
    val file = ActionButtons.scriptName(label, salt)
    val scripts = "$home/scripts"
    val checkFile = plan.check?.let { ActionButtons.checkScriptName(label, salt) }
    val meta = plan.meta?.let { m -> m.copy(toggle = m.toggle?.takeIf { checkFile != null }?.copy(check = checkFile.orEmpty())) }
    suspend fun write(path: String, content: String) {
        val body = buildJsonObject {
            put("path", JsonPrimitive(path))
            put("content", JsonPrimitive(content))
        }.toString()
        if (call("POST", "/api/fs/write-text", body).isFailure) {
            // A gateway that never ran a script job has no scripts/ folder yet.
            call("POST", "/api/files/mkdir", buildJsonObject { put("path", JsonPrimitive(scripts)) }.toString())
            call("POST", "/api/fs/write-text", body).getOrThrow()
        }
    }
    val checkScript = plan.check
    if (checkScript != null && checkFile != null) write("$scripts/$checkFile", ActionButtons.checkBody(label, checkScript))
    write("$scripts/$file", ActionButtons.scriptBody(label, plan.script, meta))
    fun read(made: String, name: String, script: String, isCheck: Boolean): ButtonJob =
        ActionButtons.jobOf(made)?.let { if (it.home.isBlank()) it.copy(home = home, profile = profile) else it }
            ?: ButtonJob(
                id = runCatching { ((wire.parseToJsonElement(made) as JsonObject)["id"] as JsonPrimitive).content }.getOrDefault(""),
                label = ActionButtons.clip(name), script = script, profile = profile, home = home,
                lastRunAt = null, lastStatus = null, lastError = null, live = false, isCheck = isCheck,
            )
    val check = checkFile?.let { cf ->
        val made = call("POST", "/api/cron/jobs" + profileQuery(profile), ActionButtons.createBody(label, cf, check = true)).getOrThrow()
        read(made, label, cf, isCheck = true)
    }
    val made = call("POST", "/api/cron/jobs" + profileQuery(profile), ActionButtons.createBody(label, file))
    if (made.isFailure && check != null) call("DELETE", "/api/cron/jobs/" + enc(check.id) + profileQuery(profile))
    MadeButton(read(made.getOrThrow(), label, file, isCheck = false), check)
}

/** Rename the button, and (best effort) its state check so the two keep one name. */
internal suspend fun GatewayRest.renameButton(job: ButtonJob, check: ButtonJob?, label: String): Result<Unit> =
    call("PUT", "/api/cron/jobs/" + enc(job.id) + profileQuery(job.profile), ActionButtons.renameBody(label)).map {
        if (check != null) call("PUT", "/api/cron/jobs/" + enc(check.id) + profileQuery(check.profile), ActionButtons.renameBody(label, check = true))
    }

/**
 * Remove the job, then (best effort) its script, and the same for its state check: a stray
 * script runs nothing on its own.
 */
internal suspend fun GatewayRest.deleteButton(job: ButtonJob, check: ButtonJob?): Result<Unit> =
    call("DELETE", "/api/cron/jobs/" + enc(job.id) + profileQuery(job.profile)).map {
        if (job.home.isNotBlank()) {
            call("DELETE", "/api/files", buildJsonObject { put("path", JsonPrimitive(job.scriptPath)) }.toString())
        }
        if (check != null) {
            call("DELETE", "/api/cron/jobs/" + enc(check.id) + profileQuery(check.profile))
            if (check.home.isNotBlank()) {
                call("DELETE", "/api/files", buildJsonObject { put("path", JsonPrimitive(check.scriptPath)) }.toString())
            }
        }
    }

/** What a job's newest run printed (a state check's state line); null when it can't be read. */
internal suspend fun GatewayRest.lastPrinted(job: ButtonJob): String? =
    call("GET", "/api/cron/jobs/" + enc(job.id) + "/runs?limit=1" + (if (job.profile.isBlank()) "" else "&profile=" + enc(job.profile)))
        .getOrNull()?.let(CronRestParser::runs)?.firstOrNull()?.preview?.let(ActionButtons::printed)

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
