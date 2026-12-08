package chat.keryx.app.buttons

import android.content.Context
import chat.keryx.app.transport.direct.GatewayRest
import chat.keryx.app.transport.direct.buttonCommand
import chat.keryx.app.transport.direct.buttons
import chat.keryx.app.transport.direct.deleteButton
import chat.keryx.app.transport.direct.makeButton
import chat.keryx.app.transport.direct.renameButton
import chat.keryx.app.transport.direct.runButton
import chat.keryx.core.model.ActionButtons
import chat.keryx.core.model.ActionButtons.ButtonJob
import chat.keryx.core.model.Message
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Action buttons for the whole process (3.2): the list, what each one is doing right now, and
 * the verbs — one board the drawer, the Schedule page, the message menu and the Quick Settings
 * tile all read, so a tap in the shade shows as running in the drawer too.
 *
 * The gateway is the record ([ActionButtons]); the copy kept here is a cache, so the tile has
 * something to list before the door has dialed and the drawer has no empty frame on open.
 */
class ButtonBoard(
    context: Context,
    private val scope: CoroutineScope,
    private val rest: () -> GatewayRest?,
) {
    data class Button(val job: ButtonJob, val command: String, val destructive: Boolean) {
        val id: String get() = job.id
        val label: String get() = job.label
    }

    sealed interface Run {
        data object Going : Run
        /** [line] is what to show beside the button; blank = just "Done" / "Didn't finish". */
        data class Over(val ok: Boolean, val line: String) : Run
    }

    private val prefs = context.applicationContext.getSharedPreferences("keryx_buttons", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _buttons = MutableStateFlow(load())
    val buttons: StateFlow<List<Button>> = _buttons.asStateFlow()

    private val _runs = MutableStateFlow<Map<String, Run>>(emptyMap())
    val runs: StateFlow<Map<String, Run>> = _runs.asStateFlow()

    /** The turn the "Make this a button" sheet is open on; null = no sheet. */
    private val _proposal = MutableStateFlow<ActionButtons.Proposal?>(null)
    val proposal: StateFlow<ActionButtons.Proposal?> = _proposal.asStateFlow()

    /** Buttons need the direct door's dashboard client (Matrix and the Link have no Run now). */
    val available: Boolean get() = rest() != null

    /** The rest client, waiting a little for a door that is still dialing (a cold tile tap). */
    suspend fun awaitRest(timeoutMs: Long = 10_000L): GatewayRest? {
        val until = System.currentTimeMillis() + timeoutMs
        while (true) {
            rest()?.let { return it }
            if (System.currentTimeMillis() > until) return null
            delay(250)
        }
    }

    private var refreshing = false

    /** Re-read the list from the gateway; commands are re-read only for scripts not seen before. */
    fun refresh() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            try {
                val r = awaitRest(3_000L) ?: return@launch
                val jobs = r.buttons().getOrNull() ?: return@launch
                val known = _buttons.value.associateBy { it.job.id }
                val next = jobs.map { job ->
                    val held = known[job.id]?.takeIf { it.job.script == job.script && it.command.isNotBlank() }
                    val command = held?.command ?: r.buttonCommand(job).orEmpty()
                    // Unreadable script: ask anyway — a "yes" too many beats a surprise.
                    Button(job, command, destructive = command.isBlank() || ActionButtons.destructive(command))
                }
                _buttons.value = next
                save(next)
            } finally {
                refreshing = false
            }
        }
    }

    // --- Making one ------------------------------------------------------------------------------

    fun propose(messages: List<Message>, messageId: String) {
        val turn = ActionButtons.turnOf(messages, messageId)
        _proposal.value = turn?.let(ActionButtons::propose)
            ?: ActionButtons.Proposal.NotPossible(ActionButtons.Why.NO_COMMAND)
    }

    fun dismissProposal() { _proposal.value = null }

    fun create(label: String, steps: List<ActionButtons.Step>, onDone: (Result<Button>) -> Unit) {
        scope.launch {
            val r = awaitRest(3_000L)
            val made = if (r == null) Result.failure(IllegalStateException("not connected"))
            else r.makeButton(label, steps).map { job ->
                val command = ActionButtons.commandOf(ActionButtons.scriptBody(label, steps)).orEmpty()
                Button(job, command, ActionButtons.destructive(command))
            }
            made.onSuccess { b ->
                val next = _buttons.value.filterNot { it.id == b.id } + b
                _buttons.value = next
                save(next)
                _proposal.value = null
            }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { onDone(made) }
        }
    }

    // --- Using one -------------------------------------------------------------------------------

    /** Run it now. A second tap while it runs does nothing; the result stays a while, then goes. */
    fun run(button: Button, onOver: ((Run.Over) -> Unit)? = null) {
        if (_runs.value[button.id] == Run.Going) return
        set(button.id, Run.Going)
        scope.launch {
            val r = awaitRest()
            val over = if (r == null) Run.Over(false, "")
            else runCatching { r.runButton(button.job) }
                .map { Run.Over(it.ok, it.line) }
                .getOrElse { Run.Over(false, it.message?.take(90).orEmpty()) }
            set(button.id, over)
            onOver?.let { cb -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { cb(over) } }
            delay(SHOW_RESULT_MS)
            if (_runs.value[button.id] == over) set(button.id, null)
        }
    }

    fun rename(button: Button, label: String) {
        val clean = ActionButtons.clip(label)
        if (clean.isBlank() || clean == button.label) return
        val renamed = button.copy(job = button.job.copy(label = clean))
        _buttons.value = _buttons.value.map { if (it.id == button.id) renamed else it }
        save(_buttons.value)
        scope.launch {
            val ok = rest()?.renameButton(button.job, clean)?.isSuccess == true
            if (!ok) refresh()
        }
    }

    fun delete(button: Button) {
        _buttons.value = _buttons.value.filterNot { it.id == button.id }
        save(_buttons.value)
        scope.launch {
            val ok = rest()?.deleteButton(button.job)?.isSuccess == true
            if (!ok) refresh()
        }
    }

    private fun set(id: String, run: Run?) {
        _runs.value = if (run == null) _runs.value - id else _runs.value + (id to run)
    }

    // --- The cache ---------------------------------------------------------------------------------

    private fun save(list: List<Button>) {
        val arr = buildJsonArray {
            list.forEach { b ->
                add(buildJsonObject {
                    put("id", b.job.id)
                    put("label", b.job.label)
                    put("script", b.job.script)
                    put("profile", b.job.profile)
                    put("home", b.job.home)
                    put("command", b.command)
                    put("destructive", b.destructive)
                })
            }
        }
        runCatching { prefs.edit().putString(KEY, arr.toString()).apply() }
    }

    private fun load(): List<Button> = runCatching {
        val arr = json.parseToJsonElement(prefs.getString(KEY, null) ?: return emptyList()) as JsonArray
        arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val id = s("id").ifBlank { return@mapNotNull null }
            Button(
                job = ButtonJob(
                    id = id, label = s("label"), script = s("script"), profile = s("profile"), home = s("home"),
                    lastRunAt = null, lastStatus = null, lastError = null, live = false,
                ),
                command = s("command"),
                destructive = (o["destructive"] as? JsonPrimitive)?.booleanOrNull ?: true,
            )
        }
    }.getOrDefault(emptyList())

    companion object {
        private const val KEY = "buttons_v1"
        /** How long "Done" (or the error) stays beside a button after a run. */
        const val SHOW_RESULT_MS = 8_000L
    }
}
