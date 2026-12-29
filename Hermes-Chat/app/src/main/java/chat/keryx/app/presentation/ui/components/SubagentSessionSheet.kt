package chat.keryx.app.presentation.ui.components

import chat.keryx.app.R
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.withStyle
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
    /** The helper's colour in its batch (3.2), so the sheet wears the thread it grew from. */
    hue: androidx.compose.ui.graphics.Color? = null,
    /** Finds a landed helper's own saved chat by its id when the row doesn't name it (a helper
     *  rebuilt from the background report after the chat was reopened). */
    resolveChild: (suspend (Delegation) -> String?)? = null,
) {
    // The thread continued (3.2, design B): the helper's knot and goal at the top, its own thread
    // down the left in its colour, its steps folded into beads, its answer on the knot, and the
    // bottom edge for the one thing you can do — steer it while it works, ask it more once done.
    val ink = helperInk(run, hue)
    KeryxSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = KeryxSpacing.gutter).padding(bottom = KeryxSpacing.xl)) {
            // The sheet keeps its own clock while the child is flying, as the thread does.
            val now by produceState(0L, run.running) {
                value = if (run.running) System.currentTimeMillis() else 0L
                while (run.running && isActive) {
                    delay(1_000)
                    value = System.currentTimeMillis()
                }
            }
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = KeryxSpacing.xs)) { KeryxBreathingDot(color = ink, alive = run.running, size = KeryxSpacing.m) }
                Spacer(Modifier.width(KeryxSpacing.m))
                Column(Modifier.weight(1f)) {
                    if (chat.keryx.core.model.HelperSources.classify(run) == chat.keryx.core.model.HelperSource.REVIEW) {
                        Text(
                            stringResource(R.string.h37_review),
                            color = ink,
                            fontSize = KeryxType.micro,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 0.8.sp,
                        )
                    }
                    Text(
                        run.goal.ifBlank { stringResource(R.string.agent_sub_delegated_task) },
                        fontSize = KeryxType.title,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    val steps = if (run.trail.isNotEmpty()) run.trail.size else run.toolCount
                    val meta = buildList {
                        if (steps > 0) add(pluralStringResource(R.plurals.h37_steps, steps, steps))
                        run.elapsedSeconds(now)?.takeIf { it > 0 }?.let { secs ->
                            add("${(secs / 60).toInt()}:${"%02d".format((secs % 60).toInt())}")
                        }
                        if (run.totalTokens > 0) add(stringResource(R.string.agent_sub_ktok, (run.totalTokens / 1000).toInt()))
                        if (run.model.isNotBlank()) add(run.model)
                        if (run.state == DelegationState.FAILED) add(stringResource(R.string.agent_sub_failed))
                        if (run.state == DelegationState.INTERRUPTED) add(stringResource(R.string.agent_sub_interrupted))
                    }
                    if (meta.isNotEmpty()) {
                        Text(
                            monoNumbers(meta.joinToString(" · ")),
                            fontSize = KeryxType.caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    if (run.resumed) {
                        Text(
                            stringResource(R.string.h37_picked_up),
                            fontSize = KeryxType.caption,
                            color = androidx.compose.ui.graphics.Color(helperPalette()[5].first.toInt()),
                        )
                    }
                }
            }
            Spacer(Modifier.padding(top = KeryxSpacing.m))

            // Everything below hangs from the helper's own thread, and scrolls: a landed answer
            // plus its chat runs longer than any sheet (device, beta.40: "I can't scroll down").
            // The steer / ask-more edge below stays pinned outside it.
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(androidx.compose.foundation.rememberScrollState())
                    .fillMaxWidth()
                    .padding(start = 4.dp)
                    .drawBehind {
                        drawLine(ink, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(0f, size.height), strokeWidth = 1.5.dp.toPx())
                    }
                    .padding(start = KeryxSpacing.l),
            ) {
                Beads(run.trail, ink, live = run.running)
                if (run.running) {
                    FlyingBody(run, crew)
                } else {
                    LandedBody(run, fetch, ink, resolveChild)
                }
            }

            // The bottom edge: steer while it works, ask it more once it has landed.
            val role = remember(run.goal) { chat.keryx.app.presentation.tapin.TapIn.roleOf(run.goal) }
            val theHelper = stringResource(R.string.agent_sub_the_helper)
            val shownRole = role.ifBlank { stringResource(R.string.agent_sub_this_helper) }
            if (crew != null && run.hasGatewayId) {
                var confirmStop by remember { mutableStateOf(false) }
                Spacer(Modifier.padding(top = KeryxSpacing.m))
                if (run.running) {
                    chat.keryx.app.presentation.tapin.SteerBar(
                        placeholder = stringResource(R.string.agent_sub_steer_hint, shownRole),
                        onSteer = { text -> crew.steer(run.key, role.ifBlank { theHelper }, text) },
                        onStop = { confirmStop = true },
                        tint = ink,
                    )
                } else crew.followUp?.let { followUp ->
                    var asked by remember(run.key) { mutableStateOf(listOf<String>()) }
                    asked.forEach { q ->
                        Text(
                            q,
                            fontSize = KeryxType.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .align(Alignment.End)
                                .padding(bottom = KeryxSpacing.s)
                                .clip(RoundedCornerShape(KeryxRadius.card))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
                        )
                    }
                    chat.keryx.app.presentation.tapin.SteerBar(
                        placeholder = stringResource(R.string.h37_ask_more),
                        onSteer = { text ->
                            followUp(run.key, run.goal, role.ifBlank { theHelper }, text)
                            asked = asked + text
                        },
                        onStop = null,
                        tint = ink,
                        sendLabel = stringResource(R.string.h37_ask_more),
                    )
                }
                if (confirmStop) {
                    AlertDialog(
                        onDismissRequest = { confirmStop = false },
                        title = { Text(stringResource(R.string.agent_sub_stop_title, shownRole)) },
                        text = { Text(stringResource(R.string.agent_sub_stop_body)) },
                        confirmButton = {
                            TextButton(onClick = { confirmStop = false; crew.stop(run.key, role.ifBlank { theHelper }) }) { Text(stringResource(R.string.agent_sub_stop_it)) }
                        },
                        dismissButton = { TextButton(onClick = { confirmStop = false }) { Text(stringResource(R.string.agent_sub_keep_going)) } },
                    )
                }
            }
        }
    }
}

/** Numbers in monospace, words in the reading face: "7 steps · 1:12 · 18k tokens". */
private fun monoNumbers(text: String): androidx.compose.ui.text.AnnotatedString =
    androidx.compose.ui.text.buildAnnotatedString {
        var i = 0
        Regex("""\d[\d:.,k]*""").findAll(text).forEach { m ->
            append(text.substring(i, m.range.first))
            withStyle(androidx.compose.ui.text.SpanStyle(fontFamily = FontFamily.Monospace)) { append(m.value) }
            i = m.range.last + 1
        }
        append(text.substring(i))
    }

/** The helper's steps folded into beads on its thread; a tap unrolls them. */
@Composable
private fun Beads(trail: List<DelegationBeat>, ink: androidx.compose.ui.graphics.Color, live: Boolean) {
    if (trail.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = KeryxSpacing.rowMin)
            .clickable(role = androidx.compose.ui.semantics.Role.Button) { open = !open },
    ) {
        trail.take(MAX_BEADS).forEach { _ ->
            androidx.compose.foundation.Canvas(Modifier.size(7.dp)) {
                drawCircle(ink, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
            }
            Spacer(Modifier.width(KeryxSpacing.xs))
        }
        Spacer(Modifier.width(KeryxSpacing.xs))
        Text(
            pluralStringResource(R.plurals.h37_steps, trail.size, trail.size) +
                if (!open) " · " + stringResource(R.string.h37_unfold) else "",
            fontSize = KeryxType.caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    androidx.compose.animation.AnimatedVisibility(visible = open, enter = keryxReveal(), exit = keryxConceal()) {
        TrailList(trail, live = live)
    }
}

private const val MAX_BEADS = 12

/** A flying helper: its mind through the gateway's watch window, else the trail we heard. */
@Composable
private fun FlyingBody(run: Delegation, crew: CrewControls?) {
    val watch = crew?.takeIf { run.sessionId.isNotBlank() }
    if (watch == null) {
        if (run.trail.isEmpty()) TrailList(run.trail, live = true)
        return
    }
    val childMessages by remember(run.sessionId) { watch.messages(run.sessionId) }
        .collectAsState(initial = emptyList())
    val addressable = run.hasGatewayId
    val earlier by produceState("", run.key) { if (addressable) value = watch.tail(run.key) }
    val mind = remember(childMessages, earlier) { CrewMind.of(childMessages, earlier) }
    Column(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
        if (mind.empty) {
            if (run.trail.isEmpty()) TrailList(run.trail, live = true)
        } else {
            CrewMindView(mind, trail = run.trail, modifier = Modifier.weight(1f, fill = false))
        }
    }
}

/** A landed helper: its answer on the knot, then its own stored conversation. */
@Composable
private fun LandedBody(
    run: Delegation,
    fetch: suspend (String) -> Result<List<HubMessage>>,
    ink: androidx.compose.ui.graphics.Color,
    resolveChild: (suspend (Delegation) -> String?)?,
) {
    if (run.summary.isNotBlank()) {
        Box(Modifier.fillMaxWidth().padding(vertical = KeryxSpacing.s)) {
            androidx.compose.foundation.Canvas(Modifier.padding(top = KeryxSpacing.s).offset(x = -(KeryxSpacing.l + KeryxSpacing.xs)).size(KeryxSpacing.s)) { drawCircle(ink) }
            // The answer is agent prose: the chat's own renderer, so markdown, code, tables and
            // links read here as they do in the reply (device, beta.37: "rendering isn't supported").
            MessageContent(
                content = run.summary,
                textColor = if (run.state == DelegationState.FAILED) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
    // Re-keyed on `running` as well as the id, so a sheet opened over a flying wing fetches
    // the real transcript the moment that wing settles underneath it.
    val noSessionId = stringResource(R.string.agent_sub_no_session_id)
    val state by produceState<Result<List<HubMessage>>?>(initialValue = null, run.sessionId, run.running) {
        val id = run.sessionId.ifBlank { resolveChild?.invoke(run).orEmpty() }
        value = if (id.isBlank()) Result.failure(IllegalStateException(noSessionId)) else fetch(id)
    }
    when (val result = state) {
        null -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = KeryxSpacing.m)) {
            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.width(16.dp).heightIn(min = 16.dp, max = 16.dp))
            Spacer(Modifier.width(KeryxSpacing.m))
            Text(stringResource(R.string.agent_sub_opening), fontSize = KeryxType.caption)
        }
        else -> result.fold(
            onSuccess = { messages ->
                // The answer is already on the knot; the conversation is the rest of the story.
                val shown = messages.filterNot { it.role == "assistant" && it.content.trim() == run.summary.trim() }
                if (shown.isNotEmpty()) {
                    // A plain column: the whole thread scrolls as one (beta.41). A capped list of
                    // its own under a long answer left the answer's tail and the chat out of reach.
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
                    ) {
                        shown.forEach { m -> ChildTurn(m) }
                    }
                } else if (run.summary.isBlank()) {
                    Text(
                        if (run.trail.isNotEmpty()) stringResource(R.string.agent_sub_no_transcript_seen)
                        else stringResource(R.string.agent_sub_no_transcript),
                        fontSize = KeryxType.caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            onFailure = { e ->
                if (run.summary.isBlank()) Text(
                    stringResource(R.string.agent_sub_open_failed, e.message?.take(120) ?: stringResource(R.string.agent_unknown_error)),
                    fontSize = KeryxType.caption,
                    color = MaterialTheme.colorScheme.error,
                )
            },
        )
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
                MessageContent(
                    content = mind.saying,
                    textColor = base.copy(alpha = 0.88f),
                    isStreaming = mind.streaming,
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
    when {
        // A tool call is machinery: one quiet line in the shared glyph vocabulary.
        isTool -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(ToolGrammar.glyphOf(m.toolName), fontSize = KeryxType.micro, color = base.copy(alpha = 0.5f))
            Spacer(Modifier.width(KeryxSpacing.s))
            Text(
                ToolGrammar.title(m.toolName, "", running = false) +
                    if (m.toolCallCount > 1) " ×${m.toolCallCount}" else "",
                fontSize = KeryxType.caption,
                color = base.copy(alpha = 0.6f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // What it was asked sits in a bubble, as your words do in a chat.
        m.role == "user" -> Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.weight(1f, fill = false).width(KeryxSpacing.xxl))
            Text(
                m.content,
                fontSize = KeryxType.body,
                lineHeight = 18.sp,
                color = base.copy(alpha = 0.9f),
                maxLines = 12,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(KeryxRadius.card))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
            )
        }
        // The agent writes on the page.
        m.content.isNotBlank() -> MessageContent(
            content = m.content,
            textColor = base.copy(alpha = 0.88f),
        )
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
