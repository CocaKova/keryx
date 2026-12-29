package chat.keryx.app.buttons

import android.content.Context
import chat.keryx.app.transport.direct.DirectTransport
import chat.keryx.app.transport.direct.GatewayRest
import chat.keryx.app.transport.direct.OneShotAsk
import chat.keryx.app.transport.direct.ButtonPlan
import chat.keryx.app.transport.direct.buttonFile
import chat.keryx.app.transport.direct.buttons
import chat.keryx.app.transport.direct.deleteButton
import chat.keryx.app.transport.direct.lastPrinted
import chat.keryx.app.transport.direct.makeButton
import chat.keryx.app.transport.direct.renameButton
import chat.keryx.app.transport.direct.runButton
import chat.keryx.core.model.ActionButtons
import chat.keryx.core.model.ActionButtons.ButtonJob
import chat.keryx.core.model.ButtonIcon
import chat.keryx.core.model.ButtonMeta
import chat.keryx.core.model.ButtonStates
import chat.keryx.core.model.CronTriage
import chat.keryx.core.model.Message
import chat.keryx.core.model.RingRank
import chat.keryx.core.model.ShellRead
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Action buttons for the whole process (3.2): the list, what each one is doing right now, and
 * the verbs — one board the drawer, the Schedule page, the message menu and the Quick Settings
 * tile all read, so a tap in the shade shows as running in the drawer too.
 *
 * The gateway is the record ([ActionButtons]); the copy kept here is a cache, so the tile has
 * something to list before the door has dialed and the drawer has no empty frame on open.
 *
 * Kept on this phone only, as conveniences: the toggle states last seen (with when — the
 * gateway still has each check's last run, so a fresh install reads them back), which buttons
 * you keep on the mascot's ring, and a decaying tap count that fills the ring's other seats
 * ([RingRank]).
 */
class ButtonBoard(
    context: Context,
    private val scope: CoroutineScope,
    /** The direct door; null on doors that can't run buttons (Matrix, the Link, the demo). */
    private val door: () -> DirectTransport?,
) {
    private fun rest(): GatewayRest? = door()?.restClient

    data class Button(
        val job: ButtonJob,
        val command: String,
        val destructive: Boolean,
        /** What the agent worked out: target, icon, toggle. Null = a plain button from before. */
        val meta: ButtonMeta? = null,
        /** A toggle's state check job; null for a one-way button (or a check not found). */
        val check: ButtonJob? = null,
    ) {
        val id: String get() = job.id
        val label: String get() = job.label
        val target: String? get() = meta?.target
        /** The toggle, only when its check job is really there to tell the state. */
        val toggle: ButtonMeta.Toggle? get() = meta?.toggle?.takeIf { check != null }
        /** What a tap does now: the toggle's label for [known], else the name. */
        fun face(known: ButtonStates.Known?): String = ButtonStates.faceLabel(label, toggle, known)
        fun icon(known: ButtonStates.Known?): ButtonIcon =
            ButtonIcon.pick(toggle?.iconFor(known?.state) ?: meta?.icon, face(known))
    }

    sealed interface Run {
        data object Going : Run
        /** [line] is what to show beside the button; blank = just "Done" / "Didn't finish". */
        data class Over(val ok: Boolean, val line: String) : Run
    }

    /**
     * One file per gateway: job ids are minted by each gateway on its own, so a board cached
     * from gateway A must never be what a tile tap runs on gateway B. A gateway switch relaunches
     * the process, so the gateway this board was built on is the one it serves.
     */
    private val prefs = boardPrefs(context.applicationContext)
    private val json = Json { ignoreUnknownKeys = true }

    private val _buttons = MutableStateFlow(load())
    val buttons: StateFlow<List<Button>> = _buttons.asStateFlow()

    private val _runs = MutableStateFlow<Map<String, Run>>(emptyMap())
    val runs: StateFlow<Map<String, Run>> = _runs.asStateFlow()

    /** The toggle states last seen, by button id. */
    private val _states = MutableStateFlow(loadStates())
    val states: StateFlow<Map<String, ButtonStates.Known>> = _states.asStateFlow()

    /** Buttons whose state check is running right now. */
    private val _checking = MutableStateFlow<Set<String>>(emptySet())
    val checking: StateFlow<Set<String>> = _checking.asStateFlow()

    /** Buttons kept on the ring, in the order they were put there. */
    private val _pins = MutableStateFlow(loadPins())
    val pins: StateFlow<List<String>> = _pins.asStateFlow()

    private val _uses = MutableStateFlow(loadUses())
    val uses: StateFlow<Map<String, RingRank.Use>> = _uses.asStateFlow()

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

    /**
     * Re-read the list from the gateway. A script is re-read (command and meta) only when it is
     * new; a state check that ran since the state was last seen is read back for its state.
     */
    fun refresh() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            try {
                val r = awaitRest(3_000L) ?: return@launch
                val jobs = r.buttons().getOrNull() ?: return@launch
                val checks = jobs.filter { it.isCheck }
                val known = _buttons.value.associateBy { it.job.id }
                val next = jobs.filterNot { it.isCheck }.map { job ->
                    val held = known[job.id]?.takeIf { it.job.script == job.script && it.command.isNotBlank() }
                    val (command, meta) = if (held != null) held.command to held.meta else {
                        val file = r.buttonFile(job)
                        file?.let(ActionButtons::commandOf).orEmpty() to file?.let(ActionButtons::metaOf)
                    }
                    val check = meta?.toggle?.check?.let { cf -> checks.firstOrNull { it.script.substringAfterLast('/') == cf } }
                    // Unreadable script: ask anyway — a "yes" too many beats a surprise.
                    Button(job, command, destructive = command.isBlank() || ShellRead.destructive(command), meta = meta, check = check)
                }
                _buttons.value = next
                save(next)
                val ids = next.map { it.id }.toSet()
                if (_states.value.keys.any { it !in ids }) setStates { m -> m.filterKeys { it in ids } }
                // A check that ran since (from another phone, or before a reinstall) says the state.
                next.forEach { b ->
                    val t = b.toggle ?: return@forEach
                    val c = b.check ?: return@forEach
                    val ranAt = CronTriage.parseIso(c.lastRunAt) ?: return@forEach
                    if (!c.lastStatus.equals("ok", ignoreCase = true)) return@forEach
                    if ((_states.value[b.id]?.atMs ?: 0L) >= ranAt) return@forEach
                    val state = r.lastPrinted(c)?.let { ButtonStates.read(it, t.states) } ?: return@forEach
                    putState(b.id, ButtonStates.Known(state, ranAt))
                }
            } finally {
                refreshing = false
            }
        }
    }

    /**
     * Check the state of every toggle in [among] (all of them by default) whose state is older
     * than [ButtonStates.STALE_MS], by running its check job. Async and never blocking: the ring,
     * More and the drawer call it as they open and show what they know meanwhile.
     */
    fun freshen(among: Collection<String>? = null) {
        val now = System.currentTimeMillis()
        _buttons.value
            .filter { among == null || it.id in among }
            .filter { it.toggle != null && it.id !in _checking.value && ButtonStates.stale(_states.value[it.id], now) }
            .forEach { b ->
                val c = b.check ?: return@forEach
                val t = b.toggle ?: return@forEach
                _checking.update { it + b.id }
                scope.launch {
                    try {
                        val r = awaitRest() ?: return@launch
                        val out = runCatching { r.runButton(c, maxWaitMs = CHECK_WAIT_MS) }.getOrNull() ?: return@launch
                        if (out.ok) ButtonStates.read(out.line, t.states)?.let { putState(b.id, ButtonStates.Known(it, System.currentTimeMillis())) }
                    } finally {
                        _checking.update { it - b.id }
                    }
                }
            }
    }

    private fun putState(id: String, known: ButtonStates.Known) = setStates { it + (id to known) }

    private fun setStates(change: (Map<String, ButtonStates.Known>) -> Map<String, ButtonStates.Known>) {
        val next = _states.updateAndGet(change)
        val o = buildJsonObject {
            next.forEach { (id, k) -> put(id, buildJsonObject { put("state", k.state); put("at", k.atMs) }) }
        }
        runCatching { prefs.edit().putString(KEY_STATES, o.toString()).apply() }
    }

    // --- The ring ----------------------------------------------------------------------------------

    /** Keep [id] on the ring, or take it off. */
    fun togglePin(id: String) {
        val next = if (id in _pins.value) _pins.value - id else _pins.value + id
        _pins.value = next
        runCatching { prefs.edit().putString(KEY_PINS, buildJsonArray { next.forEach { add(JsonPrimitive(it)) } }.toString()).apply() }
    }

    /** The ring's buttons ([RingRank]): kept ones first, then the most used lately. */
    fun ring(buttons: List<Button>, pins: List<String>, uses: Map<String, RingRank.Use>, nowMs: Long = System.currentTimeMillis()): List<Button> {
        val byId = buttons.associateBy { it.id }
        return RingRank.pick(buttons.map { it.id }, pins, uses, nowMs).mapNotNull { byId[it] }
    }

    private fun used(id: String) {
        val next = _uses.updateAndGet { it + (id to RingRank.bump(it[id], System.currentTimeMillis())) }
        val o = buildJsonObject { next.forEach { (k, u) -> put(k, buildJsonObject { put("s", u.score); put("at", u.atMs) }) } }
        runCatching { prefs.edit().putString(KEY_USES, o.toString()).apply() }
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

    /**
     * Save the draft as a button. [toggle] = false (the sheet's switch) saves the agent's
     * one-way script with no state check; true saves its check-then-act script and the check.
     */
    fun create(label: String, draft: ActionButtons.Draft.Ready, toggle: Boolean, onDone: (Result<Button>) -> Unit) {
        scope.launch {
            val r = awaitRest(3_000L)
            val t = draft.toggle?.takeIf { toggle }
            val script = t?.script ?: draft.script
            val meta = ButtonMeta(
                target = draft.target,
                icon = draft.icon,
                summary = draft.summary,
                toggle = t?.let { ButtonMeta.Toggle(it.states, it.labels, it.icons, it.how) },
            )
            val made = if (r == null) Result.failure(IllegalStateException("not connected"))
            else r.makeButton(ButtonPlan(label, script, meta, t?.check)).map { m ->
                Button(m.job, script, t?.destructive ?: draft.destructive, meta = meta.copy(toggle = meta.toggle?.copy(check = m.check?.script?.substringAfterLast('/').orEmpty())), check = m.check)
            }
            made.onSuccess { b ->
                val next = _buttons.value.filterNot { it.id == b.id } + b
                _buttons.value = next
                save(next)
                dismissMaking()
                // The new toggle's first state, so its face is right from the start.
                if (b.toggle != null) freshen(listOf(b.id))
            }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { onDone(made) }
        }
    }

    // --- Using one -------------------------------------------------------------------------------

    /** Run it now. A second tap while it runs does nothing; the result stays a while, then goes. */
    fun run(button: Button) {
        if (_runs.value[button.id] == Run.Going) return
        set(button.id, Run.Going)
        used(button.id)
        scope.launch {
            val r = awaitRest()
            val over = if (r == null) Run.Over(false, "")
            else runCatching { r.runButton(button.job) }
                .map { Run.Over(it.ok, it.line) }
                .getOrElse { Run.Over(false, it.message?.take(90).orEmpty()) }
            set(button.id, over)
            // A toggle's outcome line says where it left things ("office-pc is asleep"); when it
            // doesn't, the state is unknown until the next check rather than wrongly kept.
            button.toggle?.let { t ->
                val now = System.currentTimeMillis()
                val said = ButtonStates.read(over.line, t.states)
                if (said != null) putState(button.id, ButtonStates.Known(said, now))
                else if (button.id in _states.value) setStates { it - button.id }
            }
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
            val ok = rest()?.renameButton(button.job, button.check, clean)?.isSuccess == true
            if (!ok) refresh()
        }
    }

    fun delete(button: Button) {
        _buttons.value = _buttons.value.filterNot { it.id == button.id }
        save(_buttons.value)
        if (button.id in _pins.value) togglePin(button.id)
        scope.launch {
            val ok = rest()?.deleteButton(button.job, button.check)?.isSuccess == true
            if (!ok) refresh()
        }
    }

    private fun set(id: String, run: Run?) {
        _runs.value = if (run == null) _runs.value - id else _runs.value + (id to run)
    }

    // --- The cache ---------------------------------------------------------------------------------

    private fun save(list: List<Button>) {
        fun jobJson(j: ButtonJob) = buildJsonObject {
            put("id", j.id)
            put("label", j.label)
            put("script", j.script)
            put("profile", j.profile)
            put("home", j.home)
        }
        val arr = buildJsonArray {
            list.forEach { b ->
                add(buildJsonObject {
                    jobJson(b.job).forEach { (k, v) -> put(k, v) }
                    put("command", b.command)
                    put("destructive", b.destructive)
                    b.meta?.let { put("meta", ActionButtons.metaJson(it)) }
                    b.check?.let { put("check", jobJson(it)) }
                })
            }
        }
        runCatching { prefs.edit().putString(KEY, arr.toString()).apply() }
    }

    private fun load(): List<Button> = runCatching {
        val arr = json.parseToJsonElement(prefs.getString(KEY, null) ?: return emptyList()) as JsonArray
        fun job(o: JsonObject, isCheck: Boolean): ButtonJob? {
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val id = s("id").ifBlank { return null }
            return ButtonJob(
                id = id, label = s("label"), script = s("script"), profile = s("profile"), home = s("home"),
                lastRunAt = null, lastStatus = null, lastError = null, live = false, isCheck = isCheck,
            )
        }
        arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            Button(
                job = job(o, false) ?: return@mapNotNull null,
                command = (o["command"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                destructive = (o["destructive"] as? JsonPrimitive)?.booleanOrNull ?: true,
                meta = (o["meta"] as? JsonPrimitive)?.contentOrNull?.let { ActionButtons.metaOf("# keryx-meta: $it") },
                check = (o["check"] as? JsonObject)?.let { job(it, true) },
            )
        }
    }.getOrDefault(emptyList())

    private fun loadStates(): Map<String, ButtonStates.Known> = runCatching {
        val o = json.parseToJsonElement(prefs.getString(KEY_STATES, null) ?: return emptyMap()) as JsonObject
        o.mapNotNull { (id, v) ->
            val e = v as? JsonObject ?: return@mapNotNull null
            val state = (e["state"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val at = (e["at"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
            id to ButtonStates.Known(state, at)
        }.toMap()
    }.getOrDefault(emptyMap())

    private fun loadPins(): List<String> = runCatching {
        (json.parseToJsonElement(prefs.getString(KEY_PINS, null) ?: return emptyList()) as JsonArray)
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    }.getOrDefault(emptyList())

    private fun loadUses(): Map<String, RingRank.Use> = runCatching {
        val o = json.parseToJsonElement(prefs.getString(KEY_USES, null) ?: return emptyMap()) as JsonObject
        o.mapNotNull { (id, v) ->
            val e = v as? JsonObject ?: return@mapNotNull null
            val score = (e["s"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
            val at = (e["at"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
            id to RingRank.Use(score, at)
        }.toMap()
    }.getOrDefault(emptyMap())

    companion object {
        private const val FILE = "keryx_buttons"
        private const val MIGRATED = "migrated_from_shared_v1"

        /** The gateway this process is on (direct door), blank elsewhere — the settings ledgers' own rule. */
        private fun activeGateway(app: Context): String {
            return runCatching {
                val settings = (app as? chat.keryx.app.KeryxApp)?.settingsRepository ?: return ""
                if (settings.transportMode == "direct") settings.fleet.activeId else ""
            }.getOrDefault("")
        }

        /**
         * This gateway's file. The first read on a gateway takes over the old shared file (from
         * before buttons were kept per gateway) — moved, not copied, so a second gateway starts
         * empty instead of inheriting the first one's job ids.
         */
        private fun boardPrefs(app: Context): android.content.SharedPreferences {
            val gateway = activeGateway(app)
            val shared = app.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            if (gateway.isBlank()) return shared
            val own = app.getSharedPreferences("${FILE}_$gateway", Context.MODE_PRIVATE)
            runCatching {
                val old = shared.all.filterKeys { it != MIGRATED }
                if (old.isNotEmpty() && own.all.isEmpty()) {
                    val ed = own.edit()
                    old.forEach { (k, v) -> if (v is String) ed.putString(k, v) }
                    ed.putBoolean(MIGRATED, true).commit()
                    shared.edit().clear().commit()
                }
            }
            return own
        }

        private const val KEY = "buttons_v1"
        private const val KEY_STATES = "button_states_v1"
        private const val KEY_PINS = "ring_pins_v1"
        private const val KEY_USES = "ring_uses_v1"
        /** How long a state check may take before it counts as "couldn't tell". */
        const val CHECK_WAIT_MS = 60_000L
        /** How long "Done" (or the error) stays beside a button after a run. */
        const val SHOW_RESULT_MS = 8_000L
    }
}
