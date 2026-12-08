package chat.keryx.app.presentation.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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

/** Shows the sheet while a message's "Button" action has a turn open. Place once per screen. */
@Composable
fun MakeButtonHost(onMade: (String) -> Unit) {
    val board = rememberButtonBoard() ?: return
    val proposal by board.proposal.collectAsState()
    val p = proposal ?: return
    MakeButtonSheet(p, board, onDismiss = { board.dismissProposal() }, onMade = onMade)
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun MakeButtonSheet(
    proposal: ActionButtons.Proposal,
    board: ButtonBoard,
    onDismiss: () -> Unit,
    onMade: (String) -> Unit,
) {
    val haptics = LocalKeryxHaptics.current
    KeryxSheet(onDismiss = onDismiss, title = stringResource(R.string.btn32_make)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = KeryxSpacing.gutter).padding(top = KeryxSpacing.s, bottom = KeryxSpacing.xl),
        ) {
            when (proposal) {
                is ActionButtons.Proposal.NotPossible -> {
                    Text(
                        stringResource(
                            when (proposal.why) {
                                ActionButtons.Why.NO_COMMAND -> R.string.btn32_no_command
                                ActionButtons.Why.THINKING -> R.string.btn32_thinking
                                ActionButtons.Why.TOO_MANY -> R.string.btn32_too_many
                            },
                        ),
                        fontSize = KeryxType.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.padding(top = KeryxSpacing.l))
                    TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                        Text(stringResource(R.string.app_tour_got_it))
                    }
                }
                is ActionButtons.Proposal.Offer -> {
                    var label by remember(proposal) { mutableStateOf(proposal.label) }
                    var picked by remember(proposal) { mutableStateOf(proposal.picked) }
                    var saving by remember(proposal) { mutableStateOf(false) }
                    var error by remember(proposal) { mutableStateOf<String?>(null) }
                    val failedText = stringResource(R.string.btn32_make_failed, "%s")
                    val madeText = stringResource(R.string.btn32_made, "%s")
                    Text(
                        stringResource(R.string.btn32_runs_alone),
                        fontSize = KeryxType.body,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.padding(top = KeryxSpacing.m))
                    OutlinedTextField(
                        value = label,
                        onValueChange = { label = it.take(ActionButtons.MAX_LABEL) },
                        label = { Text(stringResource(R.string.btn32_name)) },
                        singleLine = true,
                        enabled = !saving,
                        shape = RoundedCornerShape(KeryxRadius.field),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.padding(top = KeryxSpacing.l))
                    KeryxSectionHeader(stringResource(R.string.btn32_what_runs))
                    Spacer(Modifier.padding(top = KeryxSpacing.xs))
                    proposal.steps.forEachIndexed { i, step ->
                        val on = i in picked
                        val canTick = on || picked.size < ActionButtons.MAX_STEPS
                        Row(
                            verticalAlignment = Alignment.Top,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(KeryxRadius.field))
                                .keryxPressable(enabled = canTick && !saving) {
                                    haptics.press()
                                    picked = if (on) picked - i else picked + i
                                }
                                .heightIn(min = KeryxSpacing.rowMin)
                                .padding(vertical = KeryxSpacing.xs),
                        ) {
                            Checkbox(checked = on, onCheckedChange = null, enabled = canTick && !saving)
                            Column(Modifier.weight(1f).padding(top = KeryxSpacing.m, end = KeryxSpacing.xs)) {
                                Text(
                                    step.command,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = KeryxType.caption,
                                    color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (step.destructive && on) Text(
                                    stringResource(R.string.btn32_asks),
                                    fontSize = KeryxType.micro,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(top = KeryxSpacing.xs),
                                )
                            }
                        }
                    }
                    error?.let {
                        Text(it, fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = KeryxSpacing.s))
                    }
                    Spacer(Modifier.padding(top = KeryxSpacing.l))
                    Button(
                        enabled = !saving && picked.isNotEmpty() && label.isNotBlank(),
                        onClick = {
                            haptics.commit()
                            saving = true
                            error = null
                            val steps = proposal.steps.filterIndexed { i, _ -> i in picked }
                            board.create(label.trim(), steps) { result ->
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
                }
            }
        }
    }
}

/**
 * A tap on a button: straight to a run, or — for one whose command could hurt if pressed by
 * mistake — through a "Run X?" that shows the command. Returns the tap; draws its own dialog.
 */
@Composable
fun rememberButtonTap(board: ButtonBoard): (ButtonBoard.Button) -> Unit {
    var asking by remember { mutableStateOf<ButtonBoard.Button?>(null) }
    val haptics = LocalKeryxHaptics.current
    asking?.let { b ->
        AlertDialog(
            shape = RoundedCornerShape(KeryxRadius.sheet),
            onDismissRequest = { asking = null },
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
            dismissButton = { TextButton(onClick = { asking = null }) { Text(stringResource(R.string.mk_cancel)) } },
        )
    }
    return { b ->
        if (b.destructive) { haptics.press(); asking = b } else { haptics.commit(); board.run(b) }
    }
}

/** What a button is doing, as the glyph in front of its name. */
@Composable
private fun RunMark(run: ButtonBoard.Run?) {
    val tint = when (run) {
        is ButtonBoard.Run.Over -> if (run.ok) KeryxStatus.good else MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }
    Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
        when (run) {
            ButtonBoard.Run.Going -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = tint)
            is ButtonBoard.Run.Over -> Icon(if (run.ok) KeryxGlyphs.Check else KeryxGlyphs.Close, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            null -> Icon(KeryxGlyphs.Play, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        }
    }
}

/** The words a finished run leaves beside its button. */
@Composable
private fun overLine(run: ButtonBoard.Run.Over): String =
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
    if (buttons.isEmpty() || !board.available) return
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
                    RunMark(runs[b.id])
                    Spacer(Modifier.width(KeryxSpacing.s))
                    Text(
                        b.label,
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
                b.label + " · " + overLine(over),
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

/**
 * The Schedule page's group of buttons (3.2): they are jobs on the gateway, but jobs that never
 * run on a clock, so they get their own group rather than reading as broken scheduled ones.
 */
@Composable
fun ButtonsGroup(board: ButtonBoard) {
    val buttons by board.buttons.collectAsState()
    val runs by board.runs.collectAsState()
    if (buttons.isEmpty()) return
    var managing by remember { mutableStateOf<ButtonBoard.Button?>(null) }
    KeryxHubGroup(label = stringResource(R.string.btn32_buttons)) {
        buttons.forEachIndexed { i, b ->
            if (i > 0) KeryxHubDivider()
            val run = runs[b.id]
            KeryxHubRow(
                icon = KeryxGlyphs.Play,
                title = b.label,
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
private fun ButtonSheet(board: ButtonBoard, button: ButtonBoard.Button, onDismiss: () -> Unit) {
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
                RunMark(run)
                Spacer(Modifier.width(KeryxSpacing.m))
                Column(Modifier.weight(1f)) {
                    Text(
                        b.label,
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
