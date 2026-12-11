package chat.keryx.app.presentation.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import chat.keryx.app.R
import chat.keryx.app.theme.quietInk
import chat.keryx.core.model.ConfigIssue
import chat.keryx.core.model.Routed
import chat.keryx.core.model.TurnFold

/*
 * Hermes 1.0's smaller surfaces (3.2): the held queue's bar, a scheduled job's chat's way on, the
 * "Worked for" line over a settled answer, and config.yaml's problems on Connection.
 */

/** The floor the bars over the composer stand on: solid, like the composer's, so nothing reads through. */
@Composable
private fun Modifier.barFloor(): Modifier {
    val shape = RoundedCornerShape(KeryxRadius.card)
    return this
        .fillMaxWidth()
        .clip(shape)
        .background(MaterialTheme.colorScheme.surface)
        .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f), shape)
}

/**
 * After Stop, on a gateway that holds the queue: the messages you queued behind the turn wait
 * instead of starting. One quiet line above the composer says so, with the one way on.
 */
@Composable
fun QueuePausedBar(onResume: () -> Unit) {
    val haptics = LocalKeryxHaptics.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(bottom = KeryxSpacing.s)
            .barFloor()
            .heightIn(min = KeryxSpacing.rowMin)
            .padding(start = KeryxSpacing.l, end = KeryxSpacing.xs),
    ) {
        Text(
            stringResource(R.string.h1_queue_paused),
            fontSize = KeryxType.body,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { haptics.commit(); onResume() }) {
            Text(stringResource(R.string.h1_queue_resume), fontSize = KeryxType.body, fontWeight = FontWeight.SemiBold, color = keryxAccentInk())
        }
    }
}

/**
 * A scheduled job's chat, where the composer would be: the job owns this chat and a typed
 * message would only be refused, so the bar says whose chat it is and offers the way on. The
 * button opens a small sheet for an optional note; Continue starts a new chat that quotes the
 * run's report (and the note) and opens it.
 *
 * [onContinue] gets the note and a callback for the outcome (an error's words, or null).
 */
@Composable
fun CronChatBar(onContinue: (note: String?, done: (String?) -> Unit) -> Unit) {
    var sheet by remember { mutableStateOf(false) }
    val fill = keryxAccentInk()
    Column(
        modifier = Modifier
            .barFloor()
            .padding(horizontal = KeryxSpacing.l, vertical = KeryxSpacing.m),
    ) {
        Text(
            stringResource(R.string.h1_cron_bar),
            fontSize = KeryxType.body,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(KeryxSpacing.s))
        Button(
            onClick = { sheet = true },
            shape = RoundedCornerShape(KeryxRadius.field),
            colors = ButtonDefaults.buttonColors(containerColor = fill, contentColor = contrastColorFor(fill)),
            modifier = Modifier.fillMaxWidth().heightIn(min = KeryxSpacing.rowMin),
        ) {
            Text(stringResource(R.string.h1_cron_continue), fontWeight = FontWeight.SemiBold)
        }
    }
    if (sheet) CronContinueSheet(onDismiss = { sheet = false }, onContinue = onContinue)
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun CronContinueSheet(onDismiss: () -> Unit, onContinue: (String?, (String?) -> Unit) -> Unit) {
    val context = LocalContext.current
    val snack = LocalKeryxSnack.current
    val haptics = LocalKeryxHaptics.current
    var note by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    val fill = keryxAccentInk()
    KeryxSheet(onDismiss = onDismiss, title = stringResource(R.string.h1_cron_continue)) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = KeryxSpacing.gutter)
                .padding(top = KeryxSpacing.s, bottom = KeryxSpacing.l)
                .navigationBarsPadding(),
        ) {
            Text(
                stringResource(R.string.h1_cron_sheet_body),
                fontSize = KeryxType.body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(KeryxSpacing.m))
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                maxLines = 4,
                shape = RoundedCornerShape(KeryxRadius.field),
                placeholder = { Text(stringResource(R.string.h1_cron_note_hint), fontSize = KeryxType.body) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(KeryxSpacing.l))
            Button(
                onClick = {
                    working = true
                    haptics.commit()
                    onContinue(note) { err ->
                        working = false
                        if (err == null) onDismiss()
                        else snack.show(context.getString(R.string.h1_cron_failed, err))
                    }
                },
                enabled = !working,
                shape = RoundedCornerShape(KeryxRadius.field),
                colors = ButtonDefaults.buttonColors(containerColor = fill, contentColor = contrastColorFor(fill)),
                modifier = Modifier.fillMaxWidth().heightIn(min = KeryxSpacing.rowMin),
            ) {
                Text(stringResource(R.string.h1_cron_go), fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/**
 * The ink line over a settled answer: "Worked for 33 s" and a chevron. Its height never changes,
 * open or folded, so the transcript's anchoring only ever sees the steps below it move.
 */
@Composable
fun WorkedForLine(fold: TurnFold, open: Boolean, onToggle: () -> Unit) {
    val secs = fold.seconds
    val label = when {
        secs == null -> pluralStringResource(R.plurals.h1_worked_steps, fold.stepIds.size, fold.stepIds.size)
        secs < 60 -> pluralStringResource(R.plurals.h1_worked_seconds, secs.toInt(), secs.toInt())
        else -> {
            val mins = ((secs + 30) / 60).toInt()
            pluralStringResource(R.plurals.h1_worked_minutes, mins, mins)
        }
    }
    val state = if (open) stringResource(R.string.chat_state_open) else stringResource(R.string.chat_state_folded)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(KeryxRadius.chip))
            .clickable(onClickLabel = if (open) stringResource(R.string.h1_fold_close) else stringResource(R.string.h1_fold_open), onClick = onToggle)
            .semantics { stateDescription = state }
            .padding(horizontal = 2.dp, vertical = KeryxSpacing.xs),
    ) {
        FoldDot()
        Spacer(Modifier.width(KeryxSpacing.s))
        Text(label, fontSize = KeryxType.caption, fontWeight = FontWeight.Medium, color = quietInk(alpha = 0.7f))
        Spacer(Modifier.width(KeryxSpacing.s))
        Text(
            "▸",
            fontSize = KeryxType.micro,
            color = quietInk(alpha = 0.55f),
            modifier = Modifier.keryxChevron(open).clearAndSetSemantics { },
        )
    }
}

/** The fold line's mark: the same small ink dot the thought disclosure wears, unlit. */
@Composable
private fun FoldDot() {
    androidx.compose.foundation.layout.Box(
        Modifier.size(8.dp).clip(CircleShape).background(quietInk(alpha = 0.35f)),
    )
}

/**
 * Connection's config.yaml row (Hermes 1.0 `GET /api/config/issues`): "config.yaml has 2
 * problems", errors counted first, opening the list with each problem's hint. Nothing at all when
 * there are none, or the gateway predates the route.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ConfigIssuesRow(load: suspend () -> Routed<List<ConfigIssue>>?) {
    var issues by remember { mutableStateOf<List<ConfigIssue>>(emptyList()) }
    LaunchedEffect(Unit) {
        issues = (load() as? Routed.Ok)?.value.orEmpty()
    }
    if (issues.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    val errors = issues.count { it.isError }
    val warnings = issues.size - errors
    val parts = buildList {
        if (errors > 0) add(pluralStringResource(R.plurals.h1_config_errors, errors, errors))
        if (warnings > 0) add(pluralStringResource(R.plurals.h1_config_warnings, warnings, warnings))
    }
    KeryxHubGroup {
        KeryxHubRow(
            icon = KeryxGlyphs.Warning,
            title = pluralStringResource(R.plurals.h1_config_problems, issues.size, issues.size),
            subtitle = parts.joinToString(" · "),
            onClick = { open = true },
        )
    }
    if (open) KeryxSheet(onDismiss = { open = false }, title = "config.yaml") {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = KeryxSpacing.gutter)
                .padding(top = KeryxSpacing.s, bottom = KeryxSpacing.l)
                .navigationBarsPadding(),
        ) {
            issues.forEachIndexed { i, issue ->
                if (i > 0) androidx.compose.material3.HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                    modifier = Modifier.padding(vertical = KeryxSpacing.m),
                )
                Text(
                    if (issue.isError) stringResource(R.string.h1_config_error) else stringResource(R.string.h1_config_warning),
                    fontSize = KeryxType.micro,
                    fontWeight = FontWeight.SemiBold,
                    color = if (issue.isError) KeryxStatus.bad else KeryxStatus.warn,
                )
                Spacer(Modifier.height(KeryxSpacing.xs))
                Text(issue.message, fontSize = KeryxType.body, color = MaterialTheme.colorScheme.onSurface)
                if (issue.hint.isNotBlank()) {
                    Spacer(Modifier.height(KeryxSpacing.xs))
                    Text(issue.hint, fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
