package chat.keryx.app.presentation.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import chat.keryx.app.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

// The owner's hands on a card (2.14): the `hermes kanban` moves that are not an answer to an ask.
// A card that asked for something answers from the mission sheet's main button; these are for everything else —
// a stuck run, a parked brief, the wrong profile, a card that is simply finished.

/** One owner move. [verb] is the gateway's action name; [confirm] = asks before it happens. */
enum class CardMove(
    val verb: String,
    val label: String,
    val explain: String,
    val confirm: Boolean = false,
    /** null = no note field; false = optional; true = required. */
    val noteRequired: Boolean? = false,
) {
    START("promote", "Start it", "Moves it to ready — the dispatcher picks it up on its next pass."),
    UNBLOCK("unblock", "Unblock", "Back to work as it is. The next run starts from where the last one stopped."),
    RECLAIM(
        "reclaim", "Stop this run",
        "Ends the running worker and puts the card back in ready, so a fresh run takes it.",
        confirm = true,
    ),
    REASSIGN("reassign", "Hand to…", "Another profile runs it next. A running card is stopped first."),
    PAUSE(
        "block", "Pause",
        "Parks it as waiting on you. The reason is what the next run reads when you unblock it.",
        confirm = true, noteRequired = true,
    ),
    DONE(
        "complete", "Mark done",
        "Closes it by hand. The note becomes its summary, and cards waiting on it can start.",
        confirm = true,
    ),
    ARCHIVE("archive", "Archive", "Takes it off the board. A running worker is stopped.", confirm = true, noteRequired = null);

    /**
     * The toast after the gateway said yes. [words] reads the strings: the app's language at
     * run time, the English file in the plain-JVM tests. [status] is the gateway's own word.
     */
    fun landed(
        status: String,
        assignee: String,
        words: (Int) -> String = { chat.keryx.app.KeryxText.get(it) },
    ): String {
        fun w(id: Int, vararg args: Any) = if (args.isEmpty()) words(id) else words(id).format(*args)
        return when (this) {
            REASSIGN -> {
                val who = assignee.ifBlank { w(R.string.p2_move_nobody) }
                if (status.isNotBlank()) w(R.string.p2_move_handed_status, who, status) else w(R.string.p2_move_handed, who)
            }
            DONE -> w(R.string.p2_move_marked_done)
            ARCHIVE -> w(R.string.app_archived)
            PAUSE -> w(R.string.p2_move_paused)
            else -> w(R.string.p2_move_now, w(titleRes(this)), status.ifBlank { w(R.string.p2_move_moving) })
        }
    }
}

/** The moves that make sense from [status]. Review has its own verdicts in the AskPanel, so it
 *  only offers the moves that aren't a verdict. Order = most likely first. */
internal fun movesFor(status: String): List<CardMove> = when (status) {
    "triage" -> listOf(CardMove.START, CardMove.REASSIGN, CardMove.ARCHIVE)
    "todo" -> listOf(CardMove.START, CardMove.REASSIGN, CardMove.PAUSE, CardMove.DONE, CardMove.ARCHIVE)
    "blocked" -> listOf(CardMove.UNBLOCK, CardMove.REASSIGN, CardMove.DONE, CardMove.ARCHIVE)
    "scheduled" -> listOf(CardMove.UNBLOCK, CardMove.REASSIGN, CardMove.ARCHIVE)
    "ready" -> listOf(CardMove.REASSIGN, CardMove.PAUSE, CardMove.DONE, CardMove.ARCHIVE)
    "running" -> listOf(CardMove.RECLAIM, CardMove.REASSIGN, CardMove.PAUSE, CardMove.ARCHIVE)
    "review" -> listOf(CardMove.REASSIGN, CardMove.ARCHIVE)
    "done" -> listOf(CardMove.ARCHIVE)
    else -> emptyList()
}

/** What a move is called in the ⋯ menu (3.0): the action, in a person's words. */
internal fun menuLabel(move: CardMove): String = when (move) {
    CardMove.REASSIGN -> "Hand to someone else…"
    CardMove.RECLAIM -> "Stop this run…"
    CardMove.PAUSE -> "Pause…"
    CardMove.DONE -> "Mark done…"
    CardMove.ARCHIVE -> "Archive…"
    else -> move.label
}

/** [menuLabel], from the app's resources (the English above stays for the JVM tests). */
@androidx.annotation.StringRes
internal fun menuLabelRes(move: CardMove): Int = when (move) {
    CardMove.START -> R.string.work_move_menu_start
    CardMove.UNBLOCK -> R.string.work_move_menu_unblock
    CardMove.REASSIGN -> R.string.work_move_menu_reassign
    CardMove.RECLAIM -> R.string.work_move_menu_reclaim
    CardMove.PAUSE -> R.string.work_move_menu_pause
    CardMove.DONE -> R.string.work_move_menu_done
    CardMove.ARCHIVE -> R.string.work_move_menu_archive
}

/** The move's name as a dialog title, no ellipsis. */
@androidx.annotation.StringRes
private fun titleRes(move: CardMove): Int = when (move) {
    CardMove.START -> R.string.work_move_start
    CardMove.UNBLOCK -> R.string.work_move_unblock
    CardMove.REASSIGN -> R.string.work_move_reassign
    CardMove.RECLAIM -> R.string.work_move_reclaim
    CardMove.PAUSE -> R.string.work_move_pause
    CardMove.DONE -> R.string.work_move_done
    CardMove.ARCHIVE -> R.string.work_move_archive
}

@androidx.annotation.StringRes
private fun explainRes(move: CardMove): Int = when (move) {
    CardMove.START -> R.string.work_move_start_explain
    CardMove.UNBLOCK -> R.string.work_move_unblock_explain
    CardMove.REASSIGN -> R.string.work_move_reassign_explain
    CardMove.RECLAIM -> R.string.work_move_reclaim_explain
    CardMove.PAUSE -> R.string.work_move_pause_explain
    CardMove.DONE -> R.string.work_move_done_explain
    CardMove.ARCHIVE -> R.string.work_move_archive_explain
}

/**
 * The card's other moves behind ⋯ (3.0): the sheet's one filled button makes the move that fits,
 * and these — hand over, pause, stop a run, mark done, archive — wait here instead of sitting in
 * a row of equal chips at the top of the sheet. Tapping one either acts at once or opens
 * [MoveDialog] (anything that ends a run, closes the card, needs a reason or needs a profile).
 * [hide] = moves the sheet's main button already offers.
 */
@Composable
internal fun CardMovesMenu(
    status: String,
    currentAssignee: String,
    profiles: List<String>,
    hide: Set<CardMove> = emptySet(),
    onMove: (move: CardMove, note: String, assignee: String) -> Unit,
) {
    val moves = movesFor(status).filter { it !in hide }
    if (moves.isEmpty()) return
    var open by remember(status) { mutableStateOf(false) }
    var pending by remember(status) { mutableStateOf<CardMove?>(null) }
    androidx.compose.foundation.layout.Box {
        androidx.compose.material3.IconButton(onClick = { open = true }) {
            Text("⋯", fontSize = KeryxType.title, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            moves.forEach { move ->
                val destructive = move == CardMove.ARCHIVE || move == CardMove.RECLAIM
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(stringResource(menuLabelRes(move)), color = if (destructive) KeryxStatus.bad else MaterialTheme.colorScheme.onSurface) },
                    onClick = {
                        open = false
                        if (move.confirm || move == CardMove.REASSIGN) pending = move else onMove(move, "", "")
                    },
                )
            }
        }
    }
    pending?.let { move ->
        MoveDialog(
            move = move,
            profiles = profiles.filter { it != currentAssignee },
            onConfirm = { note, assignee -> pending = null; onMove(move, note, assignee) },
            onDismiss = { pending = null },
        )
    }
}

@Composable
private fun MoveDialog(
    move: CardMove,
    profiles: List<String>,
    onConfirm: (note: String, assignee: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var note by remember { mutableStateOf("") }
    var assignee by remember { mutableStateOf(if (move == CardMove.REASSIGN) profiles.firstOrNull().orEmpty() else "") }
    val ready = (move.noteRequired != true || note.isNotBlank()) &&
        (move != CardMove.REASSIGN || assignee.isNotBlank())
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(KeryxRadius.sheet), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(20.dp)) {
                KeryxSectionHeader(stringResource(titleRes(move)))
                Spacer(Modifier.height(8.dp))
                Text(stringResource(explainRes(move)), fontSize = KeryxType.body, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (move == CardMove.REASSIGN) {
                    Spacer(Modifier.height(12.dp))
                    if (profiles.isEmpty()) {
                        Text(stringResource(R.string.work_move_no_profile), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.error)
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
                        verticalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
                    ) {
                        profiles.forEach { p ->
                            val selected = p == assignee
                            Text(
                                p.replaceFirstChar { it.uppercase() },
                                fontSize = KeryxType.caption,
                                maxLines = 1,
                                softWrap = false,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    // The chosen profile pops as it is picked (3.2 feel).
                                    .keryxSelectPop(selected)
                                    .clip(RoundedCornerShape(KeryxRadius.chip))
                                    .background(
                                        if (selected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                    )
                                    .clickable { assignee = p }
                                    .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.xs),
                            )
                        }
                    }
                }
                if (move.noteRequired != null) {
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text(
                                when {
                                    move.noteRequired == true -> stringResource(R.string.work_move_note_why)
                                    move == CardMove.DONE -> stringResource(R.string.work_move_note_done)
                                    else -> stringResource(R.string.work_move_note_optional)
                                },
                                fontSize = KeryxType.caption,
                            )
                        },
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = KeryxType.body),
                        shape = RoundedCornerShape(KeryxRadius.field),
                        minLines = 2,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.mk_cancel)) }
                    TextButton(enabled = ready, onClick = { onConfirm(note.trim(), assignee) }) {
                        Text(if (move == CardMove.REASSIGN) stringResource(R.string.work_move_hand_over) else stringResource(titleRes(move)))
                    }
                }
            }
        }
    }
}
