package chat.keryx.app.presentation.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import chat.keryx.app.KeryxApp
import chat.keryx.app.R
import chat.keryx.app.buttons.ButtonBoard
import chat.keryx.core.model.ActionButtons
import chat.keryx.core.model.ButtonIcon
import chat.keryx.core.model.ButtonStates

/**
 * Action buttons on screen (3.2): the "Make this a button" sheet, the drawer's strip, the
 * Schedule page's group, and the one confirm a destructive button asks on every tap.
 * Everything reads the process's one [ButtonBoard], so a run started anywhere shows everywhere.
 */

/** The process's board; null only where there is no Keryx app (a preview). */
@Composable
fun rememberButtonBoard(): ButtonBoard? {
    val ctx = LocalContext.current.applicationContext
    return remember(ctx) { (ctx as? KeryxApp)?.buttons }
}

/**
 * Shows the sheet while a message's "Button" action has one in the making. Place once per screen.
 * Closing the sheet only puts it away: the agent keeps writing, and an answer that lands while it
 * is closed comes back as a notice whose action reopens it ([onNotice]).
 */
@Composable
fun MakeButtonHost(onMade: (String) -> Unit, onNotice: (chat.keryx.app.presentation.KeryxNotice) -> Unit) {
    val board = rememberButtonBoard() ?: return
    val making by board.making.collectAsState()
    val shown by board.sheetShown.collectAsState()
    val readyText = stringResource(R.string.btn32_ready)
    val failedText = stringResource(R.string.btn32_needs_look)
    val reviewText = stringResource(R.string.btn32_review)
    LaunchedEffect(board) {
        board.finishedAway.collect { m ->
            val text = if (m is ButtonBoard.Making.Ready) readyText else failedText
            onNotice(chat.keryx.app.presentation.KeryxNotice(text, reviewText) { board.showMaking() })
        }
    }
    val m = making ?: return
    if (!shown) return
    MakeButtonSheet(m, board, onDismiss = { board.hideMaking() }, onMade = onMade)
}

/**
 * "Make this a button": the agent writes it (a calm wait you can close), then the sheet shows
 * its name (yours to edit), one sentence of what a tap does, and — folded away — the exact
 * script. Nothing runs until the button is tapped.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun MakeButtonSheet(
    making: ButtonBoard.Making,
    board: ButtonBoard,
    onDismiss: () -> Unit,
    onMade: (String) -> Unit,
) {
    KeryxSheet(onDismiss = onDismiss, title = stringResource(R.string.btn32_make)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = KeryxSpacing.gutter).padding(top = KeryxSpacing.s, bottom = KeryxSpacing.xl),
        ) {
            when (making) {
                ButtonBoard.Making.Writing -> WritingView(onCancel = { board.dismissMaking() })
                ButtonBoard.Making.NothingRan -> AnswerView(stringResource(R.string.btn32_no_command), { board.dismissMaking() })
                is ButtonBoard.Making.NotAButton ->
                    AnswerView(making.reason.ifBlank { stringResource(R.string.btn32_not_button) }, { board.dismissMaking() })
                is ButtonBoard.Making.Failed -> AnswerView(
                    stringResource(
                        when (making.why) {
                            ButtonBoard.Why.OFFLINE -> R.string.btn32_fail_offline
                            ButtonBoard.Why.TIMED_OUT -> R.string.btn32_fail_timeout
                            ButtonBoard.Why.ACTED -> R.string.btn32_fail_acted
                            ButtonBoard.Why.UNREADABLE -> R.string.btn32_fail_unreadable
                        },
                    ),
                    { board.dismissMaking() },
                    onRetry = { board.retry() },
                )
                is ButtonBoard.Making.Ready -> DraftView(making.draft, board, onMade)
            }
        }
    }
}

/** The agent at work on the button: its face, one line, and a way out. */
@Composable
private fun ColumnScope.WritingView(onCancel: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = KeryxSpacing.rowMin)) {
        MascotSpinner(MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(KeryxSpacing.m))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.btn32_writing), fontSize = KeryxType.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(
                stringResource(R.string.btn32_writing_sub),
                fontSize = KeryxType.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = KeryxSpacing.xs),
            )
            Text(
                stringResource(R.string.btn32_keeps_going),
                fontSize = KeryxType.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = KeryxSpacing.xs),
            )
        }
    }
    Spacer(Modifier.padding(top = KeryxSpacing.l))
    TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.End)) { Text(stringResource(R.string.mk_cancel)) }
}

/** A plain answer with no button in it: why, then Close (and Retry when trying again can help). */
@Composable
private fun ColumnScope.AnswerView(text: String, onClose: () -> Unit, onRetry: (() -> Unit)? = null) {
    val haptics = LocalKeryxHaptics.current
    Text(text, fontSize = KeryxType.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    Spacer(Modifier.padding(top = KeryxSpacing.l))
    Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onClose) { Text(stringResource(R.string.chat_close)) }
        if (onRetry != null) {
            Spacer(Modifier.width(KeryxSpacing.s))
            Button(onClick = { haptics.commit(); onRetry() }, shape = RoundedCornerShape(KeryxRadius.field)) {
                Text(stringResource(R.string.chat_action_retry))
            }
        }
    }
}

/**
 * The agent's draft: name, what a tap does, what else it worked out (what the button acts on,
 * and a toggle you can switch off to keep it one-way), the exact script on request, and Make
 * button.
 */
@Composable
private fun ColumnScope.DraftView(draft: ActionButtons.Draft.Ready, board: ButtonBoard, onMade: (String) -> Unit) {
    val haptics = LocalKeryxHaptics.current
    var label by remember(draft) { mutableStateOf(draft.label) }
    var showScript by remember(draft) { mutableStateOf(false) }
    var saving by remember(draft) { mutableStateOf(false) }
    var error by remember(draft) { mutableStateOf<String?>(null) }
    var useToggle by remember(draft) { mutableStateOf(draft.toggle != null) }
    val toggle = draft.toggle?.takeIf { useToggle }
    val failedText = stringResource(R.string.btn32_make_failed, "%s")
    val madeText = stringResource(R.string.btn32_made, "%s")
    OutlinedTextField(
        value = label,
        onValueChange = { label = it.take(ActionButtons.MAX_LABEL) },
        label = { Text(stringResource(R.string.btn32_name)) },
        singleLine = true,
        enabled = !saving,
        shape = RoundedCornerShape(KeryxRadius.field),
        modifier = Modifier.fillMaxWidth(),
    )
    if (draft.summary.isNotBlank()) Text(
        draft.summary,
        fontSize = KeryxType.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = KeryxSpacing.m),
    )
    Text(
        stringResource(R.string.btn32_runs_alone),
        fontSize = KeryxType.caption,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = KeryxSpacing.xs),
    )
    if (toggle?.destructive ?: draft.destructive) Text(
        stringResource(R.string.btn32_asks),
        fontSize = KeryxType.caption,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(top = KeryxSpacing.xs),
    )
    WorkedOut(draft, useToggle, enabled = !saving, onToggle = { haptics.commit(); useToggle = it })
    Spacer(Modifier.padding(top = KeryxSpacing.xs))
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(KeryxRadius.field))
            .keryxPressable { haptics.press(); showScript = !showScript }
            .heightIn(min = KeryxSpacing.rowMin),
    ) {
        Text(
            stringResource(if (showScript) R.string.btn32_hide_command else R.string.btn32_show_command),
            fontSize = KeryxType.body,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        val turn by androidx.compose.animation.core.animateFloatAsState(if (showScript) 180f else 0f, KeryxMotion.settle, label = "btn_script_chevron")
        Icon(
            KeryxGlyphs.ChevronDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp).rotate(turn),
        )
    }
    AnimatedVisibility(visible = showScript, enter = keryxReveal(), exit = keryxConceal()) {
        Column {
            ScriptBlock(toggle?.script ?: draft.script)
            if (toggle != null) {
                Text(
                    stringResource(R.string.btn32_how_checks),
                    fontSize = KeryxType.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = KeryxSpacing.m, bottom = KeryxSpacing.xs),
                )
                ScriptBlock(toggle.check)
            }
        }
    }
    error?.let {
        Text(it, fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = KeryxSpacing.s))
    }
    Spacer(Modifier.padding(top = KeryxSpacing.l))
    Button(
        enabled = !saving && label.isNotBlank(),
        onClick = {
            haptics.commit()
            saving = true
            error = null
            board.create(label.trim(), draft, toggle = useToggle) { result ->
                saving = false
                result
                    .onSuccess { haptics.completion(); onMade(madeText.replace("%s", it.label)) }
                    .onFailure {
                        error = failedText.replace(
                            "%s",
                            chat.keryx.core.protocol.CronRestParser.errorDetail(it.message).take(120),
                        )
                    }
            }
        },
        shape = RoundedCornerShape(KeryxRadius.field),
        modifier = Modifier.fillMaxWidth().heightIn(min = KeryxSpacing.rowMin),
    ) {
        if (saving) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
        else Text(stringResource(R.string.btn32_save))
    }
    // A closed sheet keeps the draft; Discard is the way to let it go.
    TextButton(
        onClick = { haptics.press(); board.dismissMaking() },
        enabled = !saving,
        modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = KeryxSpacing.xs),
    ) { Text(stringResource(R.string.chat_discard)) }
}

/** A script exactly as it will run, scrollable both ways, selectable. */
@Composable
private fun ScriptBlock(script: String) {
    SelectionContainer {
        Text(
            script,
            fontFamily = FontFamily.Monospace,
            fontSize = KeryxType.caption,
            color = MaterialTheme.colorScheme.onSurface,
            softWrap = false,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 280.dp)
                .clip(RoundedCornerShape(KeryxRadius.chip))
                .keryxSunken(RoundedCornerShape(KeryxRadius.chip))
                .verticalScroll(rememberScrollState())
                .horizontalScroll(rememberScrollState())
                .padding(KeryxSpacing.m),
        )
    }
}

/**
 * "The agent also worked out": a ruled list of what it named besides the script — what the
 * button acts on, how it knows the state, and that it turns into its opposite (a switch: off
 * keeps it a plain one-way button) — then, for a toggle, its two faces side by side.
 */
@Composable
private fun WorkedOut(draft: ActionButtons.Draft.Ready, useToggle: Boolean, enabled: Boolean, onToggle: (Boolean) -> Unit) {
    val t = draft.toggle
    if (draft.target == null && t == null) return
    val ink = MaterialTheme.colorScheme.onSurface
    val rule = MaterialTheme.colorScheme.outlineVariant
    Text(
        stringResource(R.string.btn32_worked_out),
        fontFamily = chat.keryx.app.theme.CinzelFamily,
        fontSize = KeryxType.body,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = KeryxSpacing.xl),
    )
    Column(
        Modifier
            .padding(top = KeryxSpacing.s)
            .fillMaxWidth()
            .drawBehind { drawLine(ink, Offset.Zero, Offset(size.width, 0f), strokeWidth = 1.25.dp.toPx()) },
    ) {
        val rows = buildList<@Composable () -> Unit> {
            draft.target?.let { target ->
                add { WorkedRow(KeryxGlyphs.Screen, stringResource(R.string.btn32_acts_on)) { RowValue(target) } }
            }
            if (t != null) {
                add {
                    WorkedRow(KeryxGlyphs.Check, stringResource(R.string.btn32_knows, t.states[0], t.states[1])) {
                        if (t.how.isNotBlank()) RowValue(t.how)
                    }
                }
                add {
                    val other = t.states[1]
                    WorkedRow(
                        KeryxGlyphs.Swap,
                        stringResource(R.string.btn32_turns_into, t.labels[other].orEmpty(), other),
                        modifier = Modifier.toggleable(
                            value = useToggle,
                            enabled = enabled,
                            role = androidx.compose.ui.semantics.Role.Switch,
                            onValueChange = onToggle,
                        ),
                    ) {
                        // The row is the switch; this one only shows it.
                        Switch(checked = useToggle, onCheckedChange = null, enabled = enabled)
                    }
                }
            }
        }
        rows.forEachIndexed { i, row ->
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(rule))
            row()
        }
    }
    if (t != null) AnimatedVisibility(visible = useToggle, enter = keryxReveal(), exit = keryxConceal()) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
            modifier = Modifier.fillMaxWidth().padding(top = KeryxSpacing.m),
        ) {
            t.states.forEachIndexed { i, state ->
                ToggleFace(
                    icon = ButtonIcon.pick(t.icons[state] ?: draft.icon, t.labels[state].orEmpty()).glyph,
                    caption = stringResource(R.string.btn32_while, state),
                    label = t.labels[state].orEmpty(),
                    current = i == 0,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun RowValue(text: String) {
    Text(
        text,
        fontSize = KeryxType.bodyLarge,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = 160.dp),
    )
}

@Composable
private fun WorkedRow(icon: ImageVector, text: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth().heightIn(min = KeryxSpacing.rowMin),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(KeryxSpacing.m))
        Text(text, fontSize = KeryxType.bodyLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(KeryxSpacing.s))
        trailing()
    }
}

/** One face of a toggle: its icon in a small coin, "while awake", and what a tap does then. */
@Composable
private fun ToggleFace(icon: ImageVector, caption: String, label: String, current: Boolean, modifier: Modifier = Modifier) {
    val ink = MaterialTheme.colorScheme.onSurface
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(KeryxRadius.card)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .drawBehind {
                val w = (if (current) 1.25.dp else 1.dp).toPx()
                drawRoundRect(
                    color = if (current) ink else quiet,
                    topLeft = Offset(w / 2, w / 2),
                    size = androidx.compose.ui.geometry.Size(size.width - w, size.height - w),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(KeryxRadius.card.toPx()),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = w,
                        pathEffect = if (current) null else androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
                    ),
                )
            }
            .clip(shape)
            .padding(KeryxSpacing.m),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(32.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(if (current) accent else Color.Transparent)
                .border(1.25.dp, ink, androidx.compose.foundation.shape.CircleShape),
        ) {
            Icon(icon, contentDescription = null, tint = if (current) contrastColorFor(accent) else ink, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(KeryxSpacing.s))
        Column(Modifier.weight(1f)) {
            Text(caption, fontSize = KeryxType.caption, color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(label, fontSize = KeryxType.bodyLarge, fontWeight = FontWeight.Medium, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A button's line icon, as Keryx draws it. */
val ButtonIcon.glyph: ImageVector
    get() = when (this) {
        ButtonIcon.MOON -> KeryxGlyphs.Moon
        ButtonIcon.SUN -> KeryxGlyphs.Sun
        ButtonIcon.POWER -> KeryxGlyphs.Power
        ButtonIcon.RESTART -> KeryxGlyphs.Refresh
        ButtonIcon.LIGHT -> KeryxGlyphs.Bulb
        ButtonIcon.LOCK -> KeryxGlyphs.Lock
        ButtonIcon.UNLOCK -> KeryxGlyphs.LockOpen
        ButtonIcon.PLAY -> KeryxGlyphs.Play
        ButtonIcon.STOP -> KeryxGlyphs.StopSquare
        ButtonIcon.DOWNLOAD -> KeryxGlyphs.Download
        ButtonIcon.UPLOAD -> KeryxGlyphs.Upload
        ButtonIcon.BROOM -> KeryxGlyphs.Broom
        ButtonIcon.GAUGE -> KeryxGlyphs.Gauge
        ButtonIcon.TERMINAL -> KeryxGlyphs.Terminal
    }

/** "asleep · 2 min ago", "checking…", or null when nothing is known about the state. */
@Composable
internal fun stateLine(known: ButtonStates.Known?, checking: Boolean, nowMs: Long): String? {
    if (known == null) return if (checking) stringResource(R.string.ring32_checking) else null
    val age = ButtonStates.age(known.atMs, nowMs)
    val ago = when (age.unit) {
        ButtonStates.AgeUnit.NOW -> stringResource(R.string.ring32_age_now)
        ButtonStates.AgeUnit.MINUTES -> stringResource(R.string.ring32_age_min, age.n.toInt())
        ButtonStates.AgeUnit.HOURS -> stringResource(R.string.ring32_age_h, age.n.toInt())
        ButtonStates.AgeUnit.DAYS -> stringResource(R.string.ring32_age_d, age.n.toInt())
    }
    return known.state + " · " + if (checking) stringResource(R.string.ring32_checking) else ago
}

/** The time, ticking once a minute while shown, so "2 min ago" doesn't stand still. */
@Composable
internal fun rememberMinuteClock(): Long {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(60_000L - now % 60_000L)
            now = System.currentTimeMillis()
        }
    }
    return now
}

/**
 * A tap on a button: straight to a run, or — for one whose command could hurt if pressed by
 * mistake — through a "Run X?" that shows the command. Returns the tap; draws its own dialog.
 */
@Composable
fun rememberButtonTap(board: ButtonBoard, onDeclined: () -> Unit = {}): (ButtonBoard.Button) -> Unit {
    var asking by remember { mutableStateOf<ButtonBoard.Button?>(null) }
    val haptics = LocalKeryxHaptics.current
    asking?.let { b ->
        AlertDialog(
            shape = RoundedCornerShape(KeryxRadius.sheet),
            onDismissRequest = { asking = null; onDeclined() },
            title = { Text(stringResource(R.string.btn32_run_q, b.label), fontSize = KeryxType.titleLarge) },
            text = {
                Text(
                    b.command,
                    fontFamily = FontFamily.Monospace,
                    fontSize = KeryxType.caption,
                    maxLines = 8,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            confirmButton = {
                TextButton(onClick = { asking = null; haptics.commit(); board.run(b) }) {
                    Text(stringResource(R.string.btn32_run), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { asking = null; onDeclined() }) { Text(stringResource(R.string.mk_cancel)) } },
        )
    }
    return { b ->
        if (b.destructive) { haptics.press(); asking = b } else { haptics.commit(); board.run(b) }
    }
}

/** What a button is doing, as the glyph in front of its name. */
@Composable
private fun RunMark(run: ButtonBoard.Run?, idle: ImageVector = KeryxGlyphs.Play) {
    val tint = when (run) {
        is ButtonBoard.Run.Over -> if (run.ok) KeryxStatus.good else MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }
    Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
        when (run) {
            ButtonBoard.Run.Going -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = tint)
            is ButtonBoard.Run.Over -> Icon(if (run.ok) KeryxGlyphs.Check else KeryxGlyphs.Close, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            null -> Icon(idle, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        }
    }
}

/** The words a finished run leaves beside its button. */
@Composable
internal fun overLine(run: ButtonBoard.Run.Over): String =
    run.line.ifBlank { stringResource(if (run.ok) R.string.btn32_done else R.string.sched32_didnt_finish_short) }

/**
 * The drawer's row of buttons (3.2): one chip per button, a tap runs it, a long-press opens it.
 * Drawn only when there are buttons, and only on a door that can run them.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ButtonsStrip(modifier: Modifier = Modifier) {
    val board = rememberButtonBoard() ?: return
    val buttons by board.buttons.collectAsState()
    val runs by board.runs.collectAsState()
    val states by board.states.collectAsState()
    val making by board.making.collectAsState()
    val sheetShown by board.sheetShown.collectAsState()
    // A button being written (or written and waiting) while its sheet is closed.
    val away = making?.takeIf { !sheetShown }
    if ((buttons.isEmpty() && away == null) || !board.available) return
    val tap = rememberButtonTap(board)
    var managing by remember { mutableStateOf<ButtonBoard.Button?>(null) }
    val haptics = LocalKeryxHaptics.current
    Column(modifier.fillMaxWidth()) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = KeryxSpacing.gutter),
        ) {
            away?.let { m -> DraftPill(m, onOpen = { haptics.press(); board.showMaking() }) }
            buttons.forEach { b ->
                val source = remember { MutableInteractionSource() }
                val shape = RoundedCornerShape(KeryxRadius.field)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .keryxPressScale(source)
                        .clip(shape)
                        .keryxRaised(shape)
                        .combinedClickable(
                            interactionSource = source,
                            indication = androidx.compose.material3.ripple(),
                            onLongClick = { haptics.press(); managing = b },
                            onClick = { tap(b) },
                        )
                        .heightIn(min = 40.dp)
                        .widthIn(max = 220.dp)
                        .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
                ) {
                    RunMark(runs[b.id], b.icon(states[b.id]).glyph)
                    Spacer(Modifier.width(KeryxSpacing.s))
                    Text(
                        b.face(states[b.id]),
                        fontSize = KeryxType.body,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        // The newest finished run says how it went, under the row, then goes.
        val last = buttons.firstNotNullOfOrNull { b -> (runs[b.id] as? ButtonBoard.Run.Over)?.let { b to it } }
        AnimatedVisibility(visible = last != null, enter = keryxReveal(), exit = keryxConceal()) {
            val (b, over) = last ?: return@AnimatedVisibility
            Text(
                b.face(states[b.id]) + " · " + overLine(over),
                fontSize = KeryxType.caption,
                color = if (over.ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = KeryxSpacing.gutter, end = KeryxSpacing.gutter, top = KeryxSpacing.s),
            )
        }
    }
    managing?.let { b -> ButtonSheet(board, b, onDismiss = { managing = null }) }
}

/** The button still in the making, first in the drawer's row: tap to look at it. */
@Composable
private fun DraftPill(making: ButtonBoard.Making, onOpen: () -> Unit) {
    val shape = RoundedCornerShape(KeryxRadius.field)
    val ink = when (making) {
        ButtonBoard.Making.Writing -> MaterialTheme.colorScheme.onSurfaceVariant
        is ButtonBoard.Making.Ready -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.error
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(shape)
            .keryxSunken(shape)
            .keryxPressable(onClick = onOpen)
            .heightIn(min = 40.dp)
            .widthIn(max = 220.dp)
            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
    ) {
        if (making == ButtonBoard.Making.Writing) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = ink)
            Spacer(Modifier.width(KeryxSpacing.s))
        }
        Text(
            stringResource(
                when (making) {
                    ButtonBoard.Making.Writing -> R.string.btn32_writing
                    is ButtonBoard.Making.Ready -> R.string.btn32_ready
                    else -> R.string.btn32_needs_look
                },
            ),
            fontSize = KeryxType.body,
            fontWeight = FontWeight.SemiBold,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The Schedule page's group of buttons (3.2): they are jobs on the gateway, but jobs that never
 * run on a clock, so they get their own group rather than reading as broken scheduled ones.
 */
@Composable
fun ButtonsGroup(board: ButtonBoard) {
    val buttons by board.buttons.collectAsState()
    val runs by board.runs.collectAsState()
    val states by board.states.collectAsState()
    if (buttons.isEmpty()) return
    var managing by remember { mutableStateOf<ButtonBoard.Button?>(null) }
    KeryxHubGroup(label = stringResource(R.string.btn32_buttons)) {
        buttons.forEachIndexed { i, b ->
            if (i > 0) KeryxHubDivider()
            val run = runs[b.id]
            KeryxHubRow(
                icon = b.icon(states[b.id]).glyph,
                title = b.face(states[b.id]),
                subtitle = when (run) {
                    ButtonBoard.Run.Going -> "…"
                    is ButtonBoard.Run.Over -> overLine(run)
                    null -> b.command.lineSequence().firstOrNull().orEmpty()
                },
                onClick = { managing = b },
            )
        }
    }
    managing?.let { b -> ButtonSheet(board, b, onDismiss = { managing = null }) }
}

/** One button, opened: run it, rename it, see exactly what it runs, delete it. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun ButtonSheet(board: ButtonBoard, button: ButtonBoard.Button, onDismiss: () -> Unit) {
    val runs by board.runs.collectAsState()
    val haptics = LocalKeryxHaptics.current
    var label by remember(button.id) { mutableStateOf(button.label) }
    var deleting by remember { mutableStateOf(false) }
    val tap = rememberButtonTap(board)
    val run = runs[button.id]
    KeryxSheet(onDismiss = { board.rename(button, label); onDismiss() }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = KeryxSpacing.gutter).padding(bottom = KeryxSpacing.xl)) {
            OutlinedTextField(
                value = label,
                onValueChange = { label = it.take(ActionButtons.MAX_LABEL) },
                label = { Text(stringResource(R.string.btn32_name)) },
                singleLine = true,
                shape = RoundedCornerShape(KeryxRadius.field),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.padding(top = KeryxSpacing.l))
            KeryxSectionHeader(stringResource(R.string.btn32_what_runs))
            Spacer(Modifier.padding(top = KeryxSpacing.xs))
            SelectionContainer {
                Text(
                    button.command.ifBlank { "—" },
                    fontFamily = FontFamily.Monospace,
                    fontSize = KeryxType.caption,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(KeryxRadius.chip))
                        .keryxSunken(RoundedCornerShape(KeryxRadius.chip))
                        .padding(KeryxSpacing.m),
                )
            }
            if (button.destructive) Text(
                stringResource(R.string.btn32_asks),
                fontSize = KeryxType.micro,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = KeryxSpacing.xs),
            )
            if (run is ButtonBoard.Run.Over) Text(
                overLine(run),
                fontSize = KeryxType.caption,
                color = if (run.ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = KeryxSpacing.s),
            )
            Spacer(Modifier.padding(top = KeryxSpacing.l))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { haptics.press(); deleting = true }) {
                    Text(stringResource(R.string.chat_delete), color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.weight(1f))
                Button(
                    enabled = run != ButtonBoard.Run.Going,
                    onClick = { tap(button) },
                    shape = RoundedCornerShape(KeryxRadius.field),
                ) {
                    RunMark(run.takeIf { it == ButtonBoard.Run.Going })
                    Spacer(Modifier.width(KeryxSpacing.s))
                    Text(stringResource(R.string.btn32_run))
                }
            }
        }
    }
    if (deleting) {
        AlertDialog(
            shape = RoundedCornerShape(KeryxRadius.sheet),
            onDismissRequest = { deleting = false },
            title = { Text(stringResource(R.string.btn32_delete_q, button.label), fontSize = KeryxType.titleLarge) },
            confirmButton = {
                TextButton(onClick = { deleting = false; haptics.commit(); board.delete(button); onDismiss() }) {
                    Text(stringResource(R.string.chat_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.mk_cancel)) } },
        )
    }
}

/** A quiet line for where the list would be, when there is none yet. */
@Composable
fun ButtonsEmptyLine(modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.btn32_none),
        fontSize = KeryxType.body,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/**
 * Every button as a row, for the Quick Settings tile's sheet (3.2): a tap runs it (through the
 * confirm when it asks), and the row shows the run and its result in place.
 */
@Composable
fun ButtonPickList(board: ButtonBoard, modifier: Modifier = Modifier) {
    val buttons by board.buttons.collectAsState()
    val runs by board.runs.collectAsState()
    val states by board.states.collectAsState()
    LaunchedEffect(buttons.size) { board.freshen() }
    val tap = rememberButtonTap(board)
    Column(modifier.fillMaxWidth()) {
        if (buttons.isEmpty()) {
            ButtonsEmptyLine(Modifier.padding(vertical = KeryxSpacing.m))
            return@Column
        }
        buttons.forEach { b ->
            val run = runs[b.id]
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(KeryxRadius.field))
                    .keryxPressable(enabled = run != ButtonBoard.Run.Going) { tap(b) }
                    .heightIn(min = KeryxSpacing.rowMin)
                    .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
            ) {
                RunMark(run, b.icon(states[b.id]).glyph)
                Spacer(Modifier.width(KeryxSpacing.m))
                Column(Modifier.weight(1f)) {
                    Text(
                        b.face(states[b.id]),
                        fontSize = KeryxType.title,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val sub = (run as? ButtonBoard.Run.Over)?.let { overLine(it) }
                        ?: b.command.lineSequence().firstOrNull().orEmpty()
                    if (sub.isNotBlank()) Text(
                        sub,
                        fontSize = KeryxType.caption,
                        fontFamily = if (run is ButtonBoard.Run.Over) null else FontFamily.Monospace,
                        color = if ((run as? ButtonBoard.Run.Over)?.ok == false) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
