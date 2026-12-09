package chat.keryx.app.buttons

import android.content.Context
import chat.keryx.app.transport.direct.DirectTransport
import chat.keryx.app.transport.direct.GatewayRest
import chat.keryx.app.transport.direct.OneShotAsk
import chat.keryx.app.transport.direct.buttonCommand
import chat.keryx.app.transport.direct.buttons
import chat.keryx.app.transport.direct.deleteButton
import chat.keryx.app.transport.direct.makeButton
import chat.keryx.app.transport.direct.renameButton
import chat.keryx.app.transport.direct.runButton
import chat.keryx.core.model.ActionButtons
import chat.keryx.core.model.ActionButtons.ButtonJob
import chat.keryx.core.model.Message
import chat.keryx.core.model.ShellRead
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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
    /** The direct door; null on doors that can't run buttons (Matrix, the Link, the demo). */
    private val door: () -> DirectTransport?,
) {
    private fun rest(): GatewayRest? = door()?.restClient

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

    /** Where the "Make this a button" sheet is; null = no sheet. */
    sealed interface Making {
        /** The agent is writing the button. */
        data object Writing : Making
        /** Nothing ran in the turn, so there is nothing to repeat (no need to ask). */
        data object NothingRan : Making
        /** The agent's draft, ready to save. */
        data class Ready(val draft: ActionButtons.Draft.Ready) : Making
        /** The agent said this can't be a button; [reason] in its words (blank = it gave none). */
        data class NotAButton(val reason: String) : Making
        /** No usable answer: [why] says which, and the sheet offers Retry. */
        data class Failed(val why: Why) : Making
    }

    enum class Why { OFFLINE, TIMED_OUT, ACTED, UNREADABLE }

    private val _making = MutableStateFlow<Making?>(null)
    val making: StateFlow<Making?> = _making.asStateFlow()

    /** Whether the sheet is on screen. A closed sheet does not stop the agent: the draft keeps
     *  being written and waits (the drawer shows it) until it is saved or discarded. */
    private val _sheetShown = MutableStateFlow(false)
    val sheetShown: StateFlow<Boolean> = _sheetShown.asStateFlow()

    /** An answer that landed while the sheet was closed: the screen offers to open it. */
    private val _finishedAway = kotlinx.coroutines.flow.MutableSharedFlow<Making>(extraBufferCapacity = 1)
    val finishedAway: kotlinx.coroutines.flow.SharedFlow<Making> = _finishedAway
    private var asking: Job? = null
    /** The turn and the chat the open sheet was asked about, for Retry. */
    private var askedAbout: Pair<String, ActionButtons.Turn>? = null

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
                    Button(job, command, destructive = command.isBlank() || ShellRead.destructive(command))
                }
                _buttons.value = next
                save(next)
            } finally {
                refreshing = false
            }
        }
    }

    // --- Making one ------------------------------------------------------------------------------

    /** Open the sheet on [messageId]'s turn in chat [sessionId] and have the agent write the button. */
    fun propose(sessionId: String, messages: List<Message>, messageId: String) {
        val turn = ActionButtons.turnOf(messages, messageId)
        if (turn == null || ActionButtons.ranNothing(turn)) {
            asking?.cancel()
            askedAbout = null
            _making.value = Making.NothingRan
            _sheetShown.value = true
            return
        }
        askedAbout = sessionId to turn
        _sheetShown.value = true
        ask()
    }

    /** Ask again after a failure. */
    fun retry() { if (askedAbout != null) { _sheetShown.value = true; ask() } }

    /**
     * Put the sheet away without giving anything up: an agent still writing keeps writing, and a
     * finished draft stays until it is saved or discarded. An answer with nothing to keep (no
     * command, not a button, a failure) is simply closed.
     */
    fun hideMaking() {
        when (_making.value) {
            Making.Writing, is Making.Ready -> _sheetShown.value = false
            else -> dismissMaking()
        }
    }

    /** Bring the sheet back to whatever is being made. */
    fun showMaking() {
        if (_making.value != null) _sheetShown.value = true
    }

    private fun ask() {
        val (sessionId, turn) = askedAbout ?: return
        asking?.cancel()
        _making.value = Making.Writing
        asking = scope.launch {
            val d = door()
            val next = if (d == null) Making.Failed(Why.OFFLINE) else {
                d.askOnce(sessionId, ActionButtons.prompt(turn), ActionButtons.ASK_TIMEOUT_MS, ActionButtons.READ_ONLY_TOOLS).fold(
                    onSuccess = { reply ->
                        when (val draft = ActionButtons.parseDraft(reply, turn.request)) {
                            is ActionButtons.Draft.Ready -> Making.Ready(draft)
                            is ActionButtons.Draft.NotAButton -> Making.NotAButton(draft.reason)
                            null -> Making.Failed(Why.UNREADABLE)
                        }
                    },
                    onFailure = { e ->
                        Making.Failed(
                            when (e) {
                                is OneShotAsk.TimedOut -> Why.TIMED_OUT
                                is OneShotAsk.Acted -> Why.ACTED
                                else -> Why.OFFLINE
                            },
                        )
                    },
                )
            }
            if (_making.value == Making.Writing) {
                _making.value = next
                if (!_sheetShown.value) _finishedAway.tryEmit(next)
            }
        }
    }

    /** Give it up: an ask still running is stopped (its session is closed and deleted). */
    fun dismissMaking() {
        asking?.cancel()
        asking = null
        askedAbout = null
        _making.value = null
        _sheetShown.value = false
    }

    fun create(label: String, draft: ActionButtons.Draft.Ready, onDone: (Result<Button>) -> Unit) {
        scope.launch {
            val r = awaitRest(3_000L)
            val made = if (r == null) Result.failure(IllegalStateException("not connected"))
            else r.makeButton(label, draft.script).map { job -> Button(job, draft.script, draft.destructive) }
            made.onSuccess { b ->
                val next = _buttons.value.filterNot { it.id == b.id } + b
                _buttons.value = next
                save(next)
                dismissMaking()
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
