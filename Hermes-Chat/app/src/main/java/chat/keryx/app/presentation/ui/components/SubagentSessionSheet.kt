package chat.keryx.app.presentation.ui.components

import chat.keryx.app.R
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.app.data.remote.HermesStreamClient.HubMessage
import chat.keryx.app.presentation.tapin.CrewMind
import chat.keryx.core.model.Delegation
import chat.keryx.core.model.DelegationBeat
import chat.keryx.core.model.DelegationState
import chat.keryx.core.model.Message
import chat.keryx.core.model.ToolGrammar
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.isActive

/**
 * What a subagent actually did (2.4).
 *
 * The wing shows a goal, a rollup and the summary that came back — enough to know it worked, and
 * nothing about how. That was the gap the owner found on device: a delegation lands and there is no
 * way in. A delegated child is not a live gateway session and its event relay is never persisted,
 * so the only durable trace is the session the child wrote, and the gateway hands us its id
 * (`child_session_id`). This opens it.
 *
 * Read-only on purpose. The Sessions tab already owns resuming and deleting a session; a
 * subagent's transcript is evidence about a turn that already happened, and the useful verb here
 * is "show me", not "carry on".
 *
 * Two sources, one sheet (2.11). A child that has LANDED has a stored session, and that is the
 * fuller record, so it wins. A child still FLYING has none — its transcript is written when it
 * finishes — but its `subagent.*` frames are arriving right now, and [Delegation.trail] is
 * holding them. Opening a running wing shows that, live, and swaps itself for the stored
 * session the moment the wing settles. Before this the sheet could only be opened after the
 * fact, which is the wrong half of a delegation to be able to watch.
 */
/**
 * What the direct door can do with a flying helper (2.13). Null on the Matrix door, where the
 * sheet stays what it was: a trail while flying, a transcript once landed.
 *
 * `messages` opens the child's own session — the gateway's watch window — so the sheet can
 * show the helper's mind and not just its tool names; `tail` is what ran before the window
 * opened; `steer` and `stop` address that one helper, never the parent turn.
 */
class CrewControls(
    val messages: (childSessionId: String) -> Flow<List<Message>>,
    val tail: suspend (subagentId: String) -> String,
    val steer: (subagentId: String, role: String, text: String) -> Unit,
    val stop: (subagentId: String, role: String) -> Unit,
    /** Ask a FINISHED helper more (3.2): it reruns on its own conversation via the parent
     *  agent. Not wired into the sheet yet — the look is still being chosen. */
    val followUp: ((subagentId: String, goal: String, role: String, text: String) -> Unit)? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubagentSessionSheet(
    run: Delegation,
    fetch: suspend (String) -> Result<List<HubMessage>>,
    onDismiss: () -> Unit,
    crew: CrewControls? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().padding(horizontal = KeryxSpacing.gutter).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("⑂", fontSize = KeryxType.title, color = MaterialTheme.colorScheme.tertiary)
                Spacer(Modifier.width(8.dp))
                Text(
                    run.goal.ifBlank { stringResource(R.string.agent_sub_delegated_task) },
                    fontSize = KeryxType.title,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            // The sheet keeps its own clock while the child is flying, for the same reason the
            // wing does: a running subagent with no elapsed reads the same at 5s and at 4min.
            val now by produceState(0L, run.running) {
                value = if (run.running) System.currentTimeMillis() else 0L
                while (run.running && isActive) {
                    delay(1_000)
                    value = System.currentTimeMillis()
                }
            }
            val meta = buildList {
                if (run.taskCount > 1) add(stringResource(R.string.agent_sub_task_n_of_m, run.taskIndex + 1, run.taskCount))
                if (run.model.isNotBlank()) add(run.model)
                if (run.toolCount > 0) add(pluralStringResource(R.plurals.agent_session_tools, run.toolCount, run.toolCount))
                run.elapsedSeconds(now)?.takeIf { it > 0 }?.let { add(stringResource(R.string.agent_sub_seconds, it.toInt())) }
                if (run.running) add(stringResource(R.string.agent_sub_running))
                if (run.totalTokens > 0) add(stringResource(R.string.agent_sub_ktok, (run.totalTokens / 1000).toInt()))
                if (run.apiCalls > 0) add(pluralStringResource(R.plurals.agent_session_calls, run.apiCalls.toInt(), run.apiCalls.toInt()))
                if (run.filesReadN > 0) add(stringResource(R.string.agent_sub_files_read, run.filesReadN.toInt()))
                if (run.filesWrittenN > 0) add(stringResource(R.string.agent_sub_files_written, run.filesWrittenN.toInt()))
                if (run.state == DelegationState.FAILED) add(stringResource(R.string.agent_sub_failed))
                if (run.state == DelegationState.INTERRUPTED) add(stringResource(R.string.agent_sub_interrupted))
            }
            if (meta.isNotEmpty()) {
                Text(
                    meta.joinToString(" · "),
                    fontSize = KeryxType.micro,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, start = KeryxSpacing.xl),
                )
            }
            Spacer(Modifier.padding(top = KeryxSpacing.m))

            if (run.running) {
                // The direct door can open the child's own session while it flies (2.13): the
                // gateway's watch window mirrors its thinking, words and tools as native
                // deltas on that sid. Until anything has come through, the trail the parent
                // wire gave us is still the truer thing to show than a blank.
                val watch = crew?.takeIf { run.sessionId.isNotBlank() }
                if (watch == null) {
                    TrailList(run.trail, live = true)
                    return@Column
                }
                val role = remember(run.goal) { chat.keryx.app.presentation.tapin.TapIn.roleOf(run.goal) }
                val childMessages by remember(run.sessionId) { watch.messages(run.sessionId) }
                    .collectAsState(initial = emptyList())
                // Steer, stop and the tail all address the helper by the gateway's own id; a wing
                // that arrived without one can still be watched, just not spoken to.
                val addressable = run.hasGatewayId
                val earlier by produceState("", run.key) { if (addressable) value = watch.tail(run.key) }
                val mind = remember(childMessages, earlier) { CrewMind.of(childMessages, earlier) }
                var confirmStop by remember { mutableStateOf(false) }
                // Hoisted: the helper's name rides into notices sent from callbacks.
                val theHelper = stringResource(R.string.agent_sub_the_helper)
                val shownRole = role.ifBlank { stringResource(R.string.agent_sub_this_helper) }
                Column(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
                    if (mind.empty) {
                        TrailList(run.trail, live = true)
                    } else {
                        CrewMindView(mind, trail = run.trail, modifier = Modifier.weight(1f, fill = false))
                    }
                }
                if (!addressable) return@Column
                Spacer(Modifier.padding(top = KeryxSpacing.m))
                chat.keryx.app.presentation.tapin.SteerBar(
                    placeholder = stringResource(R.string.agent_sub_steer_hint, shownRole),
                    onSteer = { text -> watch.steer(run.key, role.ifBlank { theHelper }, text) },
                    onStop = { confirmStop = true },
                )
                if (confirmStop) {
                    AlertDialog(
                        onDismissRequest = { confirmStop = false },
                        title = { Text(stringResource(R.string.agent_sub_stop_title, shownRole)) },
                        text = { Text(stringResource(R.string.agent_sub_stop_body)) },
                        confirmButton = {
                            TextButton(onClick = { confirmStop = false; watch.stop(run.key, role.ifBlank { theHelper }) }) { Text(stringResource(R.string.agent_sub_stop_it)) }
                        },
                        dismissButton = { TextButton(onClick = { confirmStop = false }) { Text(stringResource(R.string.agent_sub_keep_going)) } },
                    )
                }
                return@Column
            }

            // Re-keyed on `running` as well as the id, so a sheet opened over a flying wing
            // fetches the real transcript the moment that wing settles underneath it.
            // Hoisted: the produce block is a coroutine, where stringResource can't be called.
            val noSessionId = stringResource(R.string.agent_sub_no_session_id)
            val state by produceState<Result<List<HubMessage>>?>(initialValue = null, run.sessionId, run.running) {
                value = if (run.sessionId.isBlank()) {
                    Result.failure(IllegalStateException(noSessionId))
                } else {
                    fetch(run.sessionId)
                }
            }
            when (val result = state) {
                null -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(vertical = 12.dp),
                ) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier.width(16.dp).heightIn(min = 16.dp, max = 16.dp),
                    )
                    Spacer(Modifier.width(KeryxSpacing.m))
                    Text(stringResource(R.string.agent_sub_opening), fontSize = KeryxType.caption)
                }

                else -> result.fold(
                    onSuccess = { messages ->
                        if (messages.isEmpty()) {
                            // A child that ran entirely inside its parent's turn may never have
                            // been written out — say that, rather than showing an empty box that
                            // looks like a failed load. If we WATCHED it, though, say that
                            // instead and show what we saw: a second-hand record beats none,
                            // as long as it is labelled as the one we kept rather than the one
                            // the gateway holds.
                            Text(
                                if (run.trail.isNotEmpty())
                                    stringResource(R.string.agent_sub_no_transcript_seen)
                                else
                                    stringResource(R.string.agent_sub_no_transcript),
                                fontSize = KeryxType.caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (run.trail.isNotEmpty()) {
                                Spacer(Modifier.padding(top = 8.dp))
                                TrailList(run.trail, live = false)
                            }
                            if (run.summary.isNotBlank()) {
                                Text(
                                    run.summary,
                                    fontSize = KeryxType.body,
                                    lineHeight = 17.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                                    modifier = Modifier.padding(top = KeryxSpacing.m),
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(messages) { m -> ChildTurn(m) }
                            }
                        }
                    },
                    onFailure = { e ->
                        Text(
                            stringResource(R.string.agent_sub_open_failed, e.message?.take(120) ?: stringResource(R.string.agent_unknown_error)),
                            fontSize = KeryxType.caption,
                            color = MaterialTheme.colorScheme.error,
                        )
                        if (run.summary.isNotBlank()) {
                            Text(
                                run.summary,
                                fontSize = KeryxType.body,
                                lineHeight = 17.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                                modifier = Modifier.padding(top = KeryxSpacing.m),
                            )
                        }
                    },
                )
            }
        }
    }
}

/**
 * A flying helper's mind (2.13), top to bottom: what ran before the window opened (folded),
 * what it is thinking (tail-followed while it streams), what it has done, what it has said.
 *
 * The trail is still drawn under the tools when the mirror has fewer of them than the parent
 * wire reported — a window opened late missed the early calls, and the parent counted them.
 */
@Composable
private fun CrewMindView(mind: CrewMind, trail: List<DelegationBeat>, modifier: Modifier = Modifier) {
    val base = MaterialTheme.colorScheme.onSurface
    val accent = MaterialTheme.colorScheme.tertiary
    val listState = rememberLazyListState()
    var earlierOpen by remember { mutableStateOf(false) }
    // Follow the thought only while it grows, as the trail does — never scroll a reader.
    LaunchedEffect(mind.thinking.length, mind.saying.length, mind.streaming) {
        val last = listState.layoutInfo.totalItemsCount - 1
        if (mind.streaming && last >= 0) listState.animateScrollToItem(last, scrollOffset = Int.MAX_VALUE / 4)
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (mind.earlier.isNotBlank()) item(key = "earlier") {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(KeryxRadius.chip))
                    .background(base.copy(alpha = 0.04f))
                    .clickable { earlierOpen = !earlierOpen }
                    .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
            ) {
                Text(
                    if (earlierOpen) stringResource(R.string.agent_sub_before_opened) else stringResource(R.string.agent_sub_before_opened_tap),
                    fontSize = KeryxType.micro,
                    fontWeight = FontWeight.Medium,
                    color = base.copy(alpha = 0.55f),
                )
                // Unrolls out of the line that was tapped, and rolls back into it.
                androidx.compose.animation.AnimatedVisibility(visible = earlierOpen, enter = keryxReveal(), exit = keryxConceal()) {
                    Text(
                        mind.earlier,
                        fontSize = KeryxType.micro,
                        lineHeight = 15.sp,
                        fontFamily = FontFamily.Monospace,
                        color = base.copy(alpha = 0.7f),
                        modifier = Modifier.padding(top = KeryxSpacing.s),
                    )
                }
            }
        }
        if (mind.thinking.isNotBlank()) item(key = "thinking") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
                Text(
                    if (mind.streaming) stringResource(R.string.agent_sub_thinking) else stringResource(R.string.agent_sub_thought),
                    fontSize = KeryxType.micro,
                    fontWeight = FontWeight.Medium,
                    color = if (mind.streaming) accent else base.copy(alpha = 0.55f),
                )
                Text(
                    mind.thinking,
                    fontSize = KeryxType.caption,
                    lineHeight = 17.sp,
                    color = base.copy(alpha = 0.7f),
                    modifier = Modifier.padding(top = KeryxSpacing.xs),
                )
            }
        }
        if (mind.tools.isNotEmpty()) item(key = "tools") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
                Text(stringResource(R.string.agent_sub_did), fontSize = KeryxType.micro, fontWeight = FontWeight.Medium, color = base.copy(alpha = 0.55f))
                mind.tools.forEachIndexed { i, call ->
                    val newest = mind.streaming && i == mind.tools.lastIndex && call.status == chat.keryx.core.model.ToolStatus.EXECUTING
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                        Text(
                            ToolGrammar.glyphOf(call.name),
                            fontSize = KeryxType.micro,
                            color = if (newest) accent else base.copy(alpha = 0.45f),
                            modifier = Modifier.width(20.dp),
                        )
                        Text(
                            ToolGrammar.title(call.name, call.context, running = newest),
                            fontSize = KeryxType.caption,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = if (newest) FontWeight.SemiBold else FontWeight.Normal,
                            color = base.copy(alpha = if (newest) 0.95f else 0.75f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                val missed = trail.count { it.kind == "tool" } - mind.tools.size
                if (missed > 0) {
                    Text(
                        stringResource(R.string.agent_sub_missed, missed),
                        fontSize = KeryxType.micro,
                        color = base.copy(alpha = 0.45f),
                        modifier = Modifier.padding(top = 4.dp, start = 20.dp),
                    )
                }
            }
        }
        if (mind.saying.isNotBlank()) item(key = "saying") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
                Text(stringResource(R.string.agent_sub_said_heading), fontSize = KeryxType.micro, fontWeight = FontWeight.Medium, color = base.copy(alpha = 0.55f))
                Text(
                    mind.saying,
                    fontSize = KeryxType.body,
                    lineHeight = 17.sp,
                    color = base.copy(alpha = 0.85f),
                    modifier = Modifier.padding(top = KeryxSpacing.xs),
                )
            }
        }
    }
}

/**
 * The child's own record, oldest first — one row per thing it did.
 *
 * Full type sizes on purpose. The wing this opened from is 9.5sp at 40% alpha because it is a
 * margin note inside somebody else's reply bubble; a sheet is a place you came to in order to
 * read, and the same restraint here would just be small text with more room around it.
 *
 * @param live whether the trail is still growing — the newest row is marked and followed.
 */
@Composable
private fun TrailList(trail: List<DelegationBeat>, live: Boolean) {
    val base = MaterialTheme.colorScheme.onSurface
    val accent = MaterialTheme.colorScheme.tertiary
    if (trail.isEmpty()) {
        Text(
            if (live) stringResource(R.string.agent_sub_nothing_yet) else stringResource(R.string.agent_sub_nothing_recorded),
            fontSize = KeryxType.caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val listState = rememberLazyListState()
    // Follow the tail only while it is growing: scrolling a settled trail out from under
    // somebody reading it would be the same bug as a chat that jumps.
    LaunchedEffect(trail.size, live) {
        if (live) listState.animateScrollToItem(trail.lastIndex)
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        itemsIndexed(trail) { i, beat ->
            val newest = live && i == trail.lastIndex
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                // Same glyph vocabulary as the transcript — a child's tool call is still a
                // tool call, and should not need a second alphabet to be read.
                Text(
                    if (beat.kind == "tool") ToolGrammar.glyphOf(beat.name) else "·",
                    fontSize = KeryxType.micro,
                    color = if (newest) accent else base.copy(alpha = 0.45f),
                    modifier = Modifier.width(20.dp),
                )
                Column(Modifier.weight(1f)) {
                    if (beat.name.isNotBlank()) {
                        Text(
                            beat.name,
                            fontSize = KeryxType.caption,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = if (newest) FontWeight.SemiBold else FontWeight.Normal,
                            color = base.copy(alpha = if (newest) 0.95f else 0.75f),
                        )
                    }
                    if (beat.text.isNotBlank()) {
                        Text(
                            beat.text,
                            fontSize = KeryxType.caption,
                            lineHeight = 16.sp,
                            color = base.copy(alpha = 0.6f),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = if (beat.name.isBlank()) 0.dp else 1.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChildTurn(m: HubMessage) {
    val base = MaterialTheme.colorScheme.onSurface
    val isTool = m.toolName.isNotBlank()
    val label = when {
        isTool -> ToolGrammar.title(m.toolName, "", running = false)
        m.role == "assistant" -> stringResource(R.string.agent_sub_said)
        m.role == "user" -> stringResource(R.string.agent_sub_was_asked)
        else -> m.role
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(KeryxRadius.chip))
            .background(base.copy(alpha = 0.05f))
            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Same glyph vocabulary as everywhere else — a child's tool call is still a tool call.
            Text(
                if (isTool) ToolGrammar.glyphOf(m.toolName) else "·",
                fontSize = KeryxType.micro,
                color = base.copy(alpha = 0.5f),
            )
            Spacer(Modifier.width(KeryxSpacing.s))
            Text(
                label,
                fontSize = KeryxType.micro,
                fontWeight = FontWeight.Medium,
                color = base.copy(alpha = 0.6f),
            )
            if (m.toolCallCount > 1) {
                Spacer(Modifier.width(KeryxSpacing.s))
                Text(
                    "×${m.toolCallCount}",
                    fontSize = KeryxType.micro,
                    fontFamily = FontFamily.Monospace,
                    color = base.copy(alpha = 0.4f),
                )
            }
        }
        if (m.content.isNotBlank()) {
            Text(
                m.content,
                fontSize = KeryxType.caption,
                lineHeight = 17.sp,
                color = base.copy(alpha = 0.85f),
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/**
 * Any stored session, read-only, by id (2.14.1) — the Missions run deck's "View session ›". A
 * kanban worker is a gateway session like a landed subagent is, so it gets the same rows
 * ([ChildTurn]) instead of a second renderer; what it lacks is a [Delegation] to be described
 * by, hence this adapter over a plain id, a [title] and a [meta] line.
 *
 * [live] = the run is still going: the transcript is re-fetched every [LIVE_REFRESH_MS] while
 * the sheet is open, and follows its tail only while the reader is already at the end. A failed
 * re-fetch keeps the last good transcript on screen. [onOpenInChat] adds the one verb this
 * sheet offers beyond reading — carrying on in the chat is the Sessions door's job, so here it
 * is a way out, never an in-place composer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionTranscriptSheet(
    sessionId: String,
    title: String,
    meta: String,
    live: Boolean,
    fetch: suspend (String) -> Result<List<HubMessage>>,
    onDismiss: () -> Unit,
    onOpenInChat: (() -> Unit)? = null,
) {
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val state by produceState<Result<List<HubMessage>>?>(initialValue = null, sessionId, live) {
        // Only while the app is on screen: a sheet left open kept re-reading the whole
        // transcript every few seconds after you left the app (2.19.1).
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            while (isActive) {
                val next = fetch(sessionId)
                // A blip mid-watch must not wipe what is on screen; only a first load shows the error.
                if (next.isSuccess || value?.isSuccess != true) value = next
                if (!live) break
                delay(LIVE_REFRESH_MS)
            }
        }
    }
    KeryxSheet(onDismiss = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = KeryxSpacing.gutter).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (live) {
                    KeryxBreathingDot(color = MaterialTheme.colorScheme.primary, alive = true, size = 8.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    title,
                    fontSize = KeryxType.title,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (onOpenInChat != null) {
                    TextButton(onClick = onOpenInChat) { Text(stringResource(R.string.agent_open_in_chat), fontSize = KeryxType.caption) }
                }
            }
            if (meta.isNotBlank()) {
                Text(
                    meta,
                    fontSize = KeryxType.micro,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Spacer(Modifier.padding(top = KeryxSpacing.m))
            when (val result = state) {
                null -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(vertical = 12.dp),
                ) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier.width(16.dp).heightIn(min = 16.dp, max = 16.dp),
                    )
                    Spacer(Modifier.width(KeryxSpacing.m))
                    Text(stringResource(R.string.agent_sub_opening_session), fontSize = KeryxType.caption)
                }
                else -> result.fold(
                    onSuccess = { messages ->
                        if (messages.isEmpty()) {
                            Text(
                                if (live) stringResource(R.string.agent_sub_nothing_written)
                                else stringResource(R.string.agent_sub_no_session_transcript),

                                fontSize = KeryxType.caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            val listState = rememberLazyListState()
                            // Follow the tail only for a reader already there: a live transcript
                            // that yanks you down mid-read is the chat-that-jumps bug again.
                            var atEnd by remember { mutableStateOf(true) }
                            LaunchedEffect(messages.size) {
                                if (live && atEnd) listState.scrollToItem(messages.lastIndex)
                            }
                            LaunchedEffect(listState) {
                                androidx.compose.runtime.snapshotFlow { !listState.canScrollForward }
                                    .collect { atEnd = it }
                            }
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(messages) { m -> ChildTurn(m) }
                            }
                        }
                    },
                    onFailure = { e ->
                        Text(
                            stringResource(R.string.agent_sub_open_failed, e.message?.take(120) ?: stringResource(R.string.agent_unknown_error)),
                            fontSize = KeryxType.caption,
                            color = MaterialTheme.colorScheme.error,
                        )
                    },
                )
            }
        }
    }
}

/** How often a live run's transcript is re-read while its sheet is open. */
private const val LIVE_REFRESH_MS = 4_000L
