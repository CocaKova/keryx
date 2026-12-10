package chat.keryx.app.presentation.ui.components

import chat.keryx.app.R
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import chat.keryx.app.data.remote.HermesStreamClient.HubJob
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.app.presentation.RunsEditorDelegate
import chat.keryx.core.model.CronDelivery
import chat.keryx.core.model.CronHumanize
import chat.keryx.core.model.CronJobDraft
import chat.keryx.core.model.CronJobForm
import chat.keryx.core.model.CronScheduleForm
import chat.keryx.core.model.DeliveryOption
import chat.keryx.core.model.ScheduleDraft
import chat.keryx.core.model.ScheduleKind
import chat.keryx.core.protocol.CronBlueprint
import chat.keryx.core.protocol.CronBlueprints
import chat.keryx.core.protocol.CronHistoryRun

/**
 * The job editor (2.16) — the one form that creates and edits scheduled work, opened from the
 * Runs page (its + and a job's sheet) and from the Hub's Jobs spoke. It replaced two Hub
 * dialogs that asked for a raw cron line and a raw delivery string: here the schedule is a
 * picker that writes the cron line (and reads one back — anything it cannot draw stays as
 * typed, under Custom), the delivery is chosen from the places the gateway says a report can
 * go, and a model can be pinned where the gateway takes one. A new job can start from one of
 * the gateway's blueprints instead of a blank form.
 *
 * Every offer degrades with the gateway: no delivery list → the picker keeps save-only, this
 * room and the job's own value; no dashboard cron routes → no model row, no blueprints. Nothing
 * here polls; the dashboard is asked once per visit (see [RunsEditorDelegate.probe]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun JobEditorSheet(viewModel: ChatViewModel, job: HubJob?, onDismiss: () -> Unit) {
    val editor = viewModel.runsEditor
    LaunchedEffect(Unit) { editor.probe() }
    val extras by editor.extras.collectAsState()
    val rooms by viewModel.rooms.collectAsState()
    val currentRoom by viewModel.currentRoom.collectAsState()
    val roomName: (String) -> String? = remember(rooms) { { id -> rooms.firstOrNull { it.id == id }?.name } }

    val original = remember(job) { job?.let { RunsEditorDelegate.draftOf(it) } }
    // "This room" is a Matrix delivery (`matrix:<room>`); a gateway session id in that slot is a
    // job whose output goes nowhere, so the direct door offers the gateway's own list instead.
    val roomOption = currentRoom?.takeIf { !viewModel.transportIsDirect }?.let { r ->
        DeliveryOption("matrix:${r.id}", stringResource(R.string.work_job_this_room, r.name), stringResource(R.string.work_job_this_room_detail))
    }

    var name by remember { mutableStateOf(original?.name.orEmpty()) }
    var prompt by remember { mutableStateOf(original?.prompt.orEmpty()) }
    var schedule by remember { mutableStateOf(CronScheduleForm.parse(original?.schedule ?: NEW_JOB_SCHEDULE)) }
    var deliver by remember { mutableStateOf(original?.deliver ?: roomOption?.value ?: CronDelivery.LOCAL) }
    var model by remember { mutableStateOf(original?.model.orEmpty()) }
    var provider by remember { mutableStateOf(original?.provider.orEmpty()) }
    var saving by remember { mutableStateOf(false) }
    var blueprint by remember { mutableStateOf<CronBlueprint?>(null) }

    val draft = CronJobDraft(
        name = name, prompt = prompt, schedule = CronScheduleForm.build(schedule), deliver = deliver,
        model = model, provider = provider, scriptOnly = job?.scriptOnly == true,
    )
    val problem = CronJobForm.problem(draft) ?: CronScheduleForm.problem(schedule)
    val changed = original == null || CronJobForm.changes(original, draft).isNotEmpty()

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // 3.2 feel: the sheet's own buttons put it away the way a drag does, sliding down before it
    // goes, instead of vanishing on the spot. A drag or the scrim still dismisses as before.
    val scope = rememberCoroutineScope()
    val close: () -> Unit = { scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() } }
    KeryxSheet(
        onDismiss = onDismiss,
        title = blueprint?.title ?: if (job == null) stringResource(R.string.work_job_new) else stringResource(R.string.work_job_edit),
        sheetState = sheetState,
    ) {
        // The blueprint's form and the full form turn over in place (fade, and the sheet glides
        // to the new height) rather than swapping in one frame.
        AnimatedContent(
            targetState = blueprint,
            transitionSpec = {
                (fadeIn(KeryxMotion.settle) togetherWith fadeOut(KeryxMotion.leave))
                    .using(SizeTransform(clip = false) { _, _ -> KeryxMotion.settleSize })
            },
            label = "jobEditorForm",
        ) { bp ->
        if (bp != null) {
            BlueprintForm(
                bp = bp,
                deliverLabel = { CronDelivery.label(it, extras.targets.orEmpty(), roomName) },
                saving = saving,
                onBack = { blueprint = null },
                onCreate = { values ->
                    saving = true
                    editor.createFromBlueprint(bp, values) { ok -> saving = false; if (ok) close() }
                },
            )
        } else {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    // On the gutter, so the fields line up under the sheet's title.
                    .padding(horizontal = KeryxSpacing.gutter)
                    .padding(bottom = KeryxSpacing.xl),
            ) {
                // Starting points: only for a new job, only where the gateway serves a catalog.
                // The catalog lands a beat after the sheet opens, so the shelf reveals.
                val catalog = extras.blueprints.orEmpty()
                AnimatedVisibility(job == null && catalog.isNotEmpty(), enter = keryxReveal(), exit = keryxConceal()) {
                    Column {
                        EditorLabel(stringResource(R.string.work_job_from_blueprint))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = KeryxSpacing.m),
                        ) {
                            catalog.forEach { b -> BlueprintTile(b) { blueprint = b } }
                        }
                        EditorLabel(stringResource(R.string.work_job_write_own))
                    }
                }
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.work_job_name)) }, singleLine = true,
                    shape = RoundedCornerShape(KeryxRadius.field),
                    supportingText = if (original != null && name.trim() != original.name) ({
                        // Runs are grouped by the name they were written under; say so before it bites.
                        Text(stringResource(R.string.work_job_rename_note), fontSize = KeryxType.micro)
                    }) else null,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = prompt, onValueChange = { prompt = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = {
                        Text(if (job?.scriptOnly == true) stringResource(R.string.work_job_prompt_script) else stringResource(R.string.work_job_prompt))
                    },
                    minLines = 4, maxLines = 10,
                    shape = RoundedCornerShape(KeryxRadius.field),
                )
                Spacer(Modifier.height(16.dp))
                EditorLabel(stringResource(R.string.work_job_when))
                SchedulePicker(schedule) { schedule = it }
                Spacer(Modifier.height(16.dp))
                EditorLabel(stringResource(R.string.work_job_where))
                DeliveryPicker(
                    options = CronDelivery.options(extras.targets, deliver, roomOption, roomName),
                    value = deliver,
                    label = CronDelivery.label(deliver, extras.targets.orEmpty(), roomName),
                    onPick = { deliver = it },
                )
                // A model pin only where the gateway takes one (the dashboard's cron routes);
                // Hermes Link's job PATCH has no model field.
                AnimatedVisibility(extras.dashboard, enter = keryxReveal(), exit = keryxConceal()) {
                    Column {
                        Spacer(Modifier.height(16.dp))
                        EditorLabel(stringResource(R.string.work_job_model))
                        ModelPicker(viewModel, model, provider) { m, p -> model = m; provider = p }
                    }
                }
                Spacer(Modifier.height(KeryxSpacing.l))
                // What still stops a save comes and goes as you type: it reveals, it doesn't pop.
                // The last words are kept so the line still reads while it folds away.
                val lastProblem = remember { arrayOf("") }
                if (problem != null) lastProblem[0] = problem
                AnimatedVisibility(problem != null, enter = keryxReveal(), exit = keryxConceal()) {
                    Column {
                        Text(lastProblem[0], fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(KeryxSpacing.s))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = close) { Text(stringResource(R.string.mk_cancel)) }
                    TextButton(
                        enabled = problem == null && changed && !saving,
                        onClick = {
                            saving = true
                            editor.save(job, draft) { ok -> saving = false; if (ok) close() }
                        },
                    ) { Text(if (job == null) stringResource(R.string.work_job_schedule_verb) else stringResource(R.string.work_save)) }
                }
            }
        }
        }
    }
}

/** A new job opens on "daily at 08:00" — a shape, so the picker has something to show. */
private const val NEW_JOB_SCHEDULE = "0 8 * * *"

/** A field group's caption, in the section voice. */
@Composable
private fun EditorLabel(text: String) {
    KeryxSectionHeader(text, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = KeryxSpacing.s))
}

/** A pickable chip — accent-filled when chosen. Shared by the job and mission editors. */
@Composable
internal fun EditorChip(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Text(
        label,
        fontSize = KeryxType.caption,
        maxLines = 1,
        softWrap = false,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (selected) contrastColorFor(accent) else keryxAccentInk(accent),
        modifier = Modifier
            .clip(RoundedCornerShape(KeryxRadius.chip))
            .background(if (selected) accent else accent.copy(alpha = 0.12f))
            .clickable(enabled = enabled && !selected, onClick = onClick)
            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
    )
}

private val KIND_LABELS = listOf(
    ScheduleKind.INTERVAL to R.string.work_job_kind_interval,
    ScheduleKind.DAILY to R.string.work_job_kind_daily,
    ScheduleKind.WEEKDAYS to R.string.work_job_kind_weekdays,
    ScheduleKind.WEEKLY to R.string.work_job_kind_weekly,
    ScheduleKind.MONTHLY to R.string.work_job_kind_monthly,
    ScheduleKind.CUSTOM to R.string.work_job_kind_custom,
)

/** Interval presets, in minutes, with the words a person uses for them. */
private val INTERVALS = listOf(15, 30, 60, 120, 360, 720)

/** Cron day numbers in week order, Sunday first, as the gateway counts them. */
private val DAYS = (0..6).toList()

/** Cron day [n] (0 = Sunday) in the phone's language: one letter, or the full name. */
private fun dayName(n: Int, style: java.time.format.TextStyle): String =
    java.time.DayOfWeek.of(if (n == 0) 7 else n).getDisplayName(style, java.util.Locale.getDefault())

/**
 * The schedule picker: a kind, then only that kind's controls, then the result in words with
 * the line the gateway will store. Custom takes anything the gateway's parser reads.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SchedulePicker(draft: ScheduleDraft, onChange: (ScheduleDraft) -> Unit) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    var clockOpen by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s), verticalArrangement = Arrangement.spacedBy(KeryxSpacing.s)) {
        KIND_LABELS.forEach { (kind, label) ->
            EditorChip(stringResource(label), selected = draft.kind == kind) {
                // Into Custom with the current line already typed, so it is an edit, not a blank.
                onChange(
                    if (kind == ScheduleKind.CUSTOM && draft.raw.isBlank()) draft.copy(kind = kind, raw = CronScheduleForm.build(draft))
                    else draft.copy(kind = kind),
                )
            }
        }
    }
    Spacer(Modifier.height(KeryxSpacing.m))
    // Each kind's own controls turn over in place: the old fade out, the new fade in, and the
    // sheet glides to the new height instead of jumping.
    AnimatedContent(
        targetState = draft.kind,
        transitionSpec = {
            (fadeIn(KeryxMotion.settle) togetherWith fadeOut(KeryxMotion.leave))
                .using(SizeTransform(clip = false) { _, _ -> KeryxMotion.settleSize })
        },
        label = "scheduleKind",
    ) { kind ->
    Column {
    when (kind) {
            ScheduleKind.INTERVAL -> {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s), verticalArrangement = Arrangement.spacedBy(KeryxSpacing.s)) {
                    INTERVALS.forEach { mins ->
                        val label = if (mins < 60) stringResource(R.string.work_job_minutes_short, mins)
                        else stringResource(R.string.work_job_hours_short, mins / 60)
                        EditorChip(label, selected = draft.everyMinutes == mins) { onChange(draft.copy(everyMinutes = mins)) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                // The field keeps what is typed (an empty box mid-edit stays empty); a preset tap
                // rewrites it.
                var text by remember { mutableStateOf(draft.everyMinutes.toString()) }
                LaunchedEffect(draft.everyMinutes) {
                    if ((text.toIntOrNull() ?: 0) != draft.everyMinutes) text = draft.everyMinutes.toString()
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { v ->
                        text = v.filter { it.isDigit() }.take(6)
                        onChange(draft.copy(everyMinutes = text.toIntOrNull() ?: 0))
                    },
                    label = { Text(stringResource(R.string.work_job_minutes_between)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(KeryxRadius.field),
                    modifier = Modifier.widthIn(max = 220.dp),
                )
            }
            ScheduleKind.CUSTOM -> OutlinedTextField(
                value = draft.raw,
                onValueChange = { onChange(draft.copy(raw = it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.work_job_schedule)) },
                supportingText = { Text(stringResource(R.string.work_job_schedule_help), fontSize = KeryxType.micro) },
                singleLine = true,
                textStyle = TextStyle(textDirection = androidx.compose.ui.text.style.TextDirection.Content, fontFamily = FontFamily.Monospace, fontSize = KeryxType.body),
                shape = RoundedCornerShape(KeryxRadius.field),
            )
            else -> {
                if (kind == ScheduleKind.WEEKLY) {
                    Row(horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s)) {
                        DAYS.forEach { n ->
                            val letter = dayName(n, java.time.format.TextStyle.NARROW)
                            val dayLabel = stringResource(
                                if (n in draft.days) R.string.work_job_day_on else R.string.work_job_day_off,
                                dayName(n, java.time.format.TextStyle.FULL),
                            )
                            val on = n in draft.days
                            val accent = MaterialTheme.colorScheme.primary
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(if (on) accent else accent.copy(alpha = 0.10f))
                                    .clickable { onChange(draft.copy(days = if (on) draft.days - n else draft.days + n)) }
                                    .semanticsLabel(dayLabel),
                            ) {
                                Text(
                                    letter, fontSize = KeryxType.caption, fontWeight = FontWeight.SemiBold,
                                    color = if (on) contrastColorFor(accent) else keryxAccentInk(accent),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(KeryxSpacing.m))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (kind == ScheduleKind.MONTHLY) {
                        var dayText by remember { mutableStateOf(draft.dayOfMonth.toString()) }
                        OutlinedTextField(
                            value = dayText,
                            onValueChange = { v ->
                                dayText = v.filter { it.isDigit() }.take(2)
                                onChange(draft.copy(dayOfMonth = dayText.toIntOrNull() ?: 0))
                            },
                            label = { Text(stringResource(R.string.work_job_day_of_month)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(KeryxRadius.field),
                            modifier = Modifier.width(140.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                    }
                    Text(stringResource(R.string.work_job_at), fontSize = KeryxType.body, color = quiet)
                    Spacer(Modifier.width(8.dp))
                    EditorChip(CronScheduleForm.clockText(draft.hour, draft.minute), selected = false) { clockOpen = true }
                }
            }
    }
    }
    }
    // The result, in words — then the line itself, for whoever reads cron.
    val line = CronScheduleForm.build(draft)
    if (line.isNotBlank()) {
        Spacer(Modifier.height(8.dp))
        val words = CronHumanize.schedule(line)
        Text(
            if (words == line) line else "$words  ·  $line",
            fontSize = KeryxType.micro, fontFamily = FontFamily.Monospace, color = quiet,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
    if (clockOpen) {
        ClockDialog(draft.hour, draft.minute, onPick = { h, m -> clockOpen = false; onChange(draft.copy(hour = h, minute = m)) }) {
            clockOpen = false
        }
    }
}

/** A spoken name for a glyph-sized control whose visible text is one letter ("T" is two days). */
private fun Modifier.semanticsLabel(label: String): Modifier =
    this.then(Modifier.clearAndSetSemantics { contentDescription = label })

/** The Material clock, 24-hour, in a plain dialog — schedules are written in 24-hour time. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ClockDialog(hour: Int, minute: Int, onPick: (Int, Int) -> Unit, onDismiss: () -> Unit) {
    val state = rememberTimePickerState(initialHour = hour.coerceIn(0, 23), initialMinute = minute.coerceIn(0, 59), is24Hour = true)
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(KeryxRadius.sheet), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                TimePicker(state = state)
                Row(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.mk_cancel)) }
                    TextButton(onClick = { onPick(state.hour, state.minute) }) { Text(stringResource(R.string.work_job_set)) }
                }
            }
        }
    }
}

/** A field-shaped row that opens a menu: what is chosen, and why it matters. */
@Composable
private fun PickerRow(label: String, detail: String?, warning: Boolean, onClick: () -> Unit) {
    val outline = MaterialTheme.colorScheme.outline
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(KeryxRadius.field))
            .border(1.dp, outline.copy(alpha = 0.5f), RoundedCornerShape(KeryxRadius.field))
            .clickable(onClick = onClick)
            .padding(horizontal = KeryxSpacing.l, vertical = KeryxSpacing.m),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = KeryxType.body, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            detail?.let {
                Text(
                    it, fontSize = KeryxType.micro,
                    color = if (warning) KeryxStatus.bad else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(KeryxGlyphs.ChevronDown, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
    }
}

/**
 * Where the report goes: the gateway's own targets as words, never a typed `matrix:<room>`.
 * "Other target…" still takes a raw value — an operator's exact room is a real choice.
 */
@Composable
private fun DeliveryPicker(options: List<DeliveryOption>, value: String, label: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    val chosen = options.firstOrNull { it.value == value }
    Box {
        PickerRow(label, chosen?.detail, chosen?.warning == true) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { o ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(o.label, fontSize = KeryxType.body, fontWeight = if (o.value == value) FontWeight.SemiBold else FontWeight.Normal)
                            o.detail?.let {
                                Text(it, fontSize = KeryxType.micro, color = if (o.warning) KeryxStatus.bad else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    },
                    onClick = { open = false; typing = false; onPick(o.value) },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.work_job_other_target), fontSize = KeryxType.body) },
                onClick = { open = false; typing = true },
            )
        }
    }
    AnimatedVisibility(typing, enter = keryxReveal(), exit = keryxConceal()) {
        Column {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = value,
                onValueChange = onPick,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.work_job_target)) },
                supportingText = { Text(stringResource(R.string.work_job_target_help), fontSize = KeryxType.micro) },
                singleLine = true,
                textStyle = TextStyle(textDirection = androidx.compose.ui.text.style.TextDirection.Content, fontFamily = FontFamily.Monospace, fontSize = KeryxType.caption),
                shape = RoundedCornerShape(KeryxRadius.field),
            )
        }
    }
}

/** How many models the menu lists before it stops — a menu is not the model picker. */
private const val MODEL_MENU_MAX = 40

/**
 * The job's model pin: the gateway's default, or one of the models the gateway can route to
 * (the same catalog the chat's model picker reads). A model the job already has that the catalog
 * does not list stays on the menu as it is.
 */
@Composable
private fun ModelPicker(viewModel: ChatViewModel, model: String, provider: String, onPick: (String, String) -> Unit) {
    val catalog by viewModel.models.catalog.collectAsState()
    var open by remember { mutableStateOf(false) }
    val choices = remember(catalog) {
        catalog?.usable.orEmpty()
            .flatMap { p -> p.models.filter { !it.unavailable }.map { it to p.name } }
            .take(MODEL_MENU_MAX)
    }
    Box {
        PickerRow(
            label = model.ifBlank { stringResource(R.string.work_job_gateway_default) },
            detail = if (model.isBlank()) stringResource(R.string.work_job_gateway_default_detail) else provider.ifBlank { null },
            warning = false,
        ) {
            open = true
            viewModel.models.refresh()
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.work_job_gateway_default), fontSize = KeryxType.body) }, onClick = { open = false; onPick("", "") })
            if (model.isNotBlank() && choices.none { it.first.name == model }) {
                DropdownMenuItem(
                    text = { Text(model, fontSize = KeryxType.body, fontWeight = FontWeight.SemiBold) },
                    onClick = { open = false },
                )
            }
            if (choices.isEmpty()) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.work_job_reading_models), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                    onClick = {},
                    enabled = false,
                )
            }
            choices.forEach { (choice, providerName) ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                choice.shortName, fontSize = KeryxType.body,
                                fontWeight = if (choice.name == model) FontWeight.SemiBold else FontWeight.Normal,
                            )
                            Text(providerName, fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    onClick = { open = false; onPick(choice.name, choice.provider) },
                )
            }
        }
    }
}

/** One blueprint as a tile on the "start from" shelf: its name and when it would run. */
@Composable
private fun BlueprintTile(bp: CronBlueprint, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Column(
        Modifier
            .width(168.dp)
            .heightIn(min = 72.dp)
            .clip(RoundedCornerShape(KeryxRadius.card))
            .background(accent.copy(alpha = 0.06f))
            .border(1.dp, accent.copy(alpha = 0.22f), RoundedCornerShape(KeryxRadius.card))
            .clickable(onClick = onClick)
            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.m),
    ) {
        Text(bp.title, fontSize = KeryxType.body, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (bp.scheduleHuman.isNotBlank()) {
            Spacer(Modifier.height(KeryxSpacing.xs))
            Text(bp.scheduleHuman, fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * A blueprint's own form: its slots, filled, and "Schedule it" — the gateway builds the job
 * (its prompt, schedule and skills) from them. Edit it afterwards like any other job.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BlueprintForm(
    bp: CronBlueprint,
    deliverLabel: (String) -> String,
    saving: Boolean,
    onBack: () -> Unit,
    onCreate: (Map<String, String>) -> Unit,
) {
    var values by remember(bp.key) { mutableStateOf(CronBlueprints.initialValues(bp)) }
    var clockFor by remember { mutableStateOf<String?>(null) }
    val problem = CronBlueprints.problem(bp, values)
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = KeryxSpacing.gutter)
            .padding(bottom = KeryxSpacing.xl),
    ) {
        if (bp.description.isNotBlank()) {
            Text(bp.description, fontSize = KeryxType.body, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(KeryxSpacing.l))
        }
        bp.fields.forEach { f ->
            EditorLabel(f.label.ifBlank { f.name })
            val v = values[f.name].orEmpty()
            when {
                f.type == "time" -> EditorChip(v.ifBlank { stringResource(R.string.work_job_pick_time) }, selected = false) { clockFor = f.name }
                f.options.isNotEmpty() -> FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
                    verticalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
                ) {
                    f.options.forEach { o ->
                        // From the dashboard, "origin" has no chat behind it: it lands in the
                        // configured home channel, and the label says that instead.
                        val text = if (f.name == "deliver") (if (o == CronDelivery.ORIGIN) stringResource(R.string.work_job_home_channel) else deliverLabel(o)) else o
                        EditorChip(text, selected = v == o) { values = values + (f.name to o) }
                    }
                }
                else -> OutlinedTextField(
                    value = v,
                    onValueChange = { values = values + (f.name to it) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = f.type != "text",
                    shape = RoundedCornerShape(KeryxRadius.field),
                )
            }
            if (f.help.isNotBlank()) {
                Text(f.help, fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = KeryxSpacing.xs))
            }
            Spacer(Modifier.height(KeryxSpacing.l))
        }
        problem?.let {
            Text(it, fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(KeryxSpacing.s))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text(stringResource(R.string.work_back)) }
            Spacer(Modifier.weight(1f))
            TextButton(enabled = problem == null && !saving, onClick = { onCreate(values) }) { Text(stringResource(R.string.work_job_schedule_it)) }
        }
    }
    clockFor?.let { field ->
        val (h, m) = CronScheduleForm.clock(values[field].orEmpty()) ?: (8 to 0)
        ClockDialog(h, m, onPick = { hh, mm ->
            values = values + (field to CronScheduleForm.clockText(hh, mm))
            clockFor = null
        }) { clockFor = null }
    }
}

/** How many runs the job sheet's history reads. */
private const val HISTORY_SHOWN = 20

/**
 * A job's history, from the dashboard's per-job run list — every run, script fires included
 * (a `no_agent` job's fires never reached the session list, so the page showed "no runs yet"
 * for a job that runs every half hour). A session run opens like any run; a script fire has no
 * transcript, so tapping it unfolds its output instead. Hidden where the gateway has no such
 * route: the card's own run list still stands there.
 */
@Composable
internal fun JobHistorySection(viewModel: ChatViewModel, jobId: String, onOpen: (CronHistoryRun) -> Unit) {
    // (loaded, runs): runs null after loading = the route is not here.
    val state by produceState<Pair<Boolean, List<CronHistoryRun>?>>(false to null, jobId) {
        value = true to viewModel.runsEditor.history(jobId, HISTORY_SHOWN)
    }
    val (loaded, runs) = state
    if (loaded && runs == null) return
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Spacer(Modifier.height(12.dp))
    KeryxSectionHeader(stringResource(R.string.work_job_history), count = runs?.size, color = quiet)
    Spacer(Modifier.height(4.dp))
    when {
        !loaded -> KeryxSkeleton(rows = 2)
        runs.isNullOrEmpty() -> Text(stringResource(R.string.work_job_no_runs), fontSize = KeryxType.caption, color = quiet.copy(alpha = 0.7f))
        else -> runs.forEach { run -> HistoryRow(run, onOpen) }
    }
}

@Composable
private fun HistoryRow(run: CronHistoryRun, onOpen: (CronHistoryRun) -> Unit) {
    var unfolded by remember(run.id) { mutableStateOf(false) }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val (glyph, tint) = when {
        run.live -> "●" to MaterialTheme.colorScheme.primary
        run.failed -> "✕" to KeryxStatus.bad
        else -> "✓" to KeryxStatus.good.copy(alpha = 0.8f)
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(KeryxRadius.field))
            .clickable { if (run.scriptOutput) unfolded = !unfolded else onOpen(run) }
            .padding(horizontal = KeryxSpacing.xs, vertical = KeryxSpacing.s),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(glyph, fontSize = KeryxType.micro, color = tint, modifier = Modifier.width(16.dp))
            Text(
                // Session runs are titled "<job> · <when>": the job is the sheet's own title.
                if (run.scriptOutput) run.title.ifBlank { stringResource(R.string.work_job_script_run) } else run.title.substringAfter(" · ", run.title),
                fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(historyWhen(run.startedAt), fontSize = KeryxType.micro, fontFamily = FontFamily.Monospace, color = quiet.copy(alpha = 0.7f))
        }
        if (run.scriptOutput && run.preview.isNotBlank()) {
            Text(
                run.preview,
                fontSize = KeryxType.micro, fontFamily = FontFamily.Monospace, color = quiet,
                maxLines = if (unfolded) 12 else 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 16.dp, top = 1.dp),
            )
        }
    }
}

/** "4h ago" for a history row — the same clock the run rows use. */
@Composable
private fun historyWhen(ms: Long): String {
    if (ms <= 0L) return ""
    val mins = ((System.currentTimeMillis() - ms) / 60_000L).coerceAtLeast(0).toInt()
    return when {
        mins < 1 -> stringResource(R.string.work_ago_now)
        mins < 60 -> stringResource(R.string.work_ago_m, mins)
        mins < 60 * 24 -> stringResource(R.string.work_ago_h, mins / 60)
        else -> stringResource(R.string.work_ago_d, mins / (60 * 24))
    }
}
