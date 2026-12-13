package chat.keryx.app.presentation.ui.components

import androidx.compose.ui.res.stringResource
import chat.keryx.app.R
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.core.model.Message
import chat.keryx.core.model.Theater
import chat.keryx.core.model.ToolCall
import chat.keryx.core.model.ToolGrammar
import chat.keryx.core.model.SenderType
import chat.keryx.core.protocol.MessageParser

/**
 * A single Hermes tool invocation as a dream-aesthetic "Sandbox Card": the tool's own glyph,
 * monospace name, the (string) argument as a soft wrapping subtitle, and a quiet ✓. Shared by the
 * inline renderer ([MessageContent]) and the collapsible [ToolTheaterRun].
 */
@Composable
fun ToolTheaterRow(
    call: ToolCall,
    accent: Color,
    baseColor: Color,
    /** The recipient's answer, when this call turned out to be an inter-agent delivery and the
     *  run carried a reply back (2.3 §2). */
    deliveryReply: String? = null,
    /** The same call as the side-channel saw it, when the turn was watched live (2.4) — this is
     *  where a duration, a real verdict and a diff come from; the message text has none. */
    beat: ToolCall? = null,
    /** False when the run's header already IS this row's title — a run of one call read "Ran
     *  python3 …" on the header and again on the only row inside it (2.16). The row keeps its
     *  verdict, timing and output; the repeated sentence goes. */
    titled: Boolean = true,
    /** The run this call belongs to is still working: a call landing now arrives on the page
     *  (3.2). History, including calls that never carried a verdict, is simply there. */
    live: Boolean = false,
) {
    // An inter-agent delivery is a `terminal` call by mechanism and a conversation by meaning.
    // A FAILED one keeps the terminal row on purpose: when the mechanism breaks, the mechanism is
    // exactly what you need to see.
    // A reaction the agent placed shows up AS the reaction chip on the row it landed on — the
    // call that put it there is mechanism, and a row saying "react_to_message ✓" beside the
    // chip said the same thing twice. A FAILED one stays visible for the same reason a failed
    // delivery does.
    if (call.name == "react_to_message" && !call.failed) return
    val deliveryTarget = if (call.failed) null else deliveryTargetOf(call)
    if (deliveryTarget != null) {
        // message_agent (2.18) is fire-and-forget: its own result is a dispatch receipt, and the
        // teammate's reply arrives later as a message of its own. The notice carries what was said.
        val viaTool = call.name == chat.keryx.core.model.AgentDeliveryCommand.MESSAGE_AGENT
        AgentDeliverySentNotice(
            target = deliveryTarget,
            pending = call.verdictOk == null,
            reply = if (viaTool) "" else deliveryReply.orEmpty(),
            message = chat.keryx.core.model.AgentDeliveryCommand.messageOfCall(call.name, call.argsJson.ifBlank { call.context }),
            stateKey = "delivery:$deliveryTarget:${call.context.hashCode()}",
            accent = accent,
        )
        return
    }
    // `skill_manage` is the agent saving/editing a reusable skill (its closed learning loop) — surface
    // it distinctly so "it just learned something" stands out from ordinary tool noise. This rides
    // genuine, universal Hermes output (the tool call itself) — no config or plugin to set up.
    val isSkill = call.name == "skill_manage"
    // The theater's row, at rest. Same glyph, same verb grammar, same quiet — this is the same
    // call the live view already showed, and a boxed gradient card beside a hairline row made
    // one run look like two features.
    val target = ToolGrammar.targetOf(call.name, call.context)
    val ok = beat?.verdictOk ?: call.verdictOk
    val durS = beat?.durationS
    // What the tool handed back, read rather than dumped (2.16): the shell envelope's output,
    // its exit code and its own error. Every other shape passes through as it came.
    val output = beat?.result?.ifBlank { null } ?: call.result
    val parsed = remember(output) { chat.keryx.core.protocol.ToolOutput.parse(output) }
    var showOutput by androidx.compose.runtime.saveable.rememberSaveable(
        "out:" + call.name + call.context,
    ) { mutableStateOf(false) }
    // A call that lands on the page while it is still running arrives (once, layer only, so the
    // run's height is never in motion); one read back from history is simply there.
    val arriving = live && ok == null
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .inkArrive(key = "call:" + call.name + ":" + call.context.hashCode(), enabled = arriving)
            .padding(vertical = 1.dp),
    ) {
        // One stop for a screen reader: "Succeeded, Ran, ls -la, 2s" — not four.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { },
        ) {
            // Three verdicts, not two: a ✓ has to mean the call was SEEN to succeed. Most tool
            // lines carry no verdict in the text, and printing ✓ for those told a turn's one
            // failure apart from its successes only by luck. Unknown gets its own faint mark; a
            // watched turn fills it in for real from the beat.
            // Verdicts wear the app's status colours (2.6.2): a seen success is quietly green,
            // a failure is the same red every failed thing in Keryx wears, unknown stays ink.
            val verdictLabel = when (ok) {
                true -> stringResource(R.string.chat_tool_succeeded)
                false -> stringResource(R.string.chat_tool_failed)
                null -> stringResource(R.string.chat_tool_no_verdict)
            }
            Text(
                when (ok) { true -> "✓"; false -> "✕"; null -> "·" },
                fontSize = KeryxType.micro,
                // No alpha on the verdicts. The paper palette is tuned so each status clears
                // 4.5:1 on parchment EXACTLY (PaperContrastTest pins it), so an 0.8 wash on the
                // tick dropped it to 3.24:1 while the cross beside it stayed at 4.51 — a run's
                // successes were fainter than its failures, which is backwards. The unknown mark
                // is the one that stays quiet, and it is quiet by being a "·".
                color = when (ok) {
                    false -> KeryxStatus.bad
                    true -> KeryxStatus.good
                    null -> baseColor.copy(alpha = 0.45f)
                },
                // The settled ✓ writes itself when the call lands while you watch; a failure
                // takes its ✕ without a shake or a flash.
                modifier = Modifier.width(6.dp).inkWrite(ok == true).semantics {
                    contentDescription = verdictLabel
                },
            )
            Spacer(modifier = Modifier.width(KeryxSpacing.s))
            if (!titled) {
                // The header above says what ran; this line carries what came of it.
                ToolOutputToggle(parsed, showOutput, baseColor) { showOutput = !showOutput }
                Spacer(modifier = Modifier.weight(1f))
            } else {
            // The glyph is the tool's identity and its family's colour is the kind of work —
            // a shell is gold, a read is slate, an edit is amber — so a run's shape reads
            // before a single verb is read (2.6.2 tool-log pass).
            Text(
                if (isSkill) "✦" else ToolGrammar.glyphOf(call.name),
                fontSize = KeryxType.micro,
                // Same reason: KeryxToolTint's paper set is tuned to land ON the 4.5:1 line, so
                // a 10% wash put four of the eight families under it. The tint is already the
                // quiet version of itself.
                color = if (isSkill) accent else KeryxToolTint.forTool(call.name),
                // The title beside it names the tool; the glyph read aloud is noise.
                modifier = Modifier.clearAndSetSemantics { },
            )
            Spacer(modifier = Modifier.width(KeryxSpacing.xs))
            Text(
                text = ToolGrammar.title(call.name, "", running = false),
                color = baseColor.copy(alpha = 0.72f),
                fontSize = KeryxType.micro,
                maxLines = 1,
            )
            if (target.isNotBlank()) {
                Spacer(modifier = Modifier.width(KeryxSpacing.s))
                Text(
                    text = target,
                    color = baseColor.copy(alpha = 0.5f),
                    fontSize = KeryxType.micro,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }
            }
            if (beat != null && (beat.added > 0 || beat.removed > 0)) {
                Spacer(modifier = Modifier.width(KeryxSpacing.s))
                DiffStat(added = beat.added, removed = beat.removed)
            }
            if (durS != null && durS > 0.0) {
                Spacer(modifier = Modifier.width(KeryxSpacing.s))
                Text(
                    if (durS >= 1.0) stringResource(R.string.chat_duration_seconds, durS.toInt()) else stringResource(R.string.chat_duration_millis, (durS * 1000).toInt()),
                    fontSize = KeryxType.micro,
                    fontFamily = FontFamily.Monospace,
                    color = baseColor.copy(alpha = 0.35f),
                )
            }
        }
        // What the tool handed back (2.5.7). Both producers carry it now — the direct door always
        // did (`tool.complete.result`), the side-channel since every `end` frame started carrying
        // its result — and neither was drawn: a failure showed a ✕ and kept its reason to itself,
        // and a `write_file` result with the syntax oracle's verdict appended had no window at all
        // (feedback: "I don't see the tool payloads or failures"). A failure's reason is always on
        // show; the full payload is a fold, because a run of twelve calls is a wall otherwise.
        // Hermes flagged what came back (2.19): said once, in the warning colour, so it is
        // not lost in a long run. The model was warned too; this is the human's copy.
        // The structured beat carries it on the live path; a call can carry it directly.
        val risky = beat?.takeIf { it.flagged } ?: call.takeIf { it.flagged }
        if (risky != null) {
            Text(
                text = risky.riskFindings.takeIf { it.isNotEmpty() }
                    ?.joinToString(", ") { it.replace('_', ' ') }
                    ?.let { stringResource(R.string.chat_tool_flagged_with, it) }
                    ?: stringResource(R.string.chat_tool_flagged),
                color = KeryxStatus.warn,
                fontSize = KeryxType.micro,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = ToolIndent, top = 1.dp),
            )
        }
        if (ok == false && output.isNotBlank()) {
            Text(
                text = Theater.reason(output),
                color = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                fontSize = KeryxType.micro,
                fontFamily = FontFamily.Monospace,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = ToolIndent, top = 1.dp),
            )
        } else if (parsed.error != null) {
            // A shell that answered with an error of its own but no failed verdict (the verdict
            // line above already shows a failure's reason; this is the case it doesn't cover).
            Text(
                text = parsed.error.orEmpty(),
                color = KeryxStatus.bad,
                fontSize = KeryxType.micro,
                fontFamily = FontFamily.Monospace,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = ToolIndent, top = 1.dp),
            )
        }
        if (output.isNotBlank()) {
            if (titled) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = ToolToggleIndent)) {
                    ToolOutputToggle(parsed, showOutput, baseColor) { showOutput = !showOutput }
                }
            }
            if (showOutput && parsed.body.isNotBlank()) {
                Text(
                    text = parsed.body,
                    color = baseColor.copy(alpha = 0.78f),
                    fontSize = KeryxType.micro,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .padding(start = ToolIndent, top = 2.dp, bottom = 2.dp)
                        .clip(RoundedCornerShape(KeryxRadius.chip))
                        .background(baseColor.copy(alpha = 0.06f))
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
                )
            }
        }
        if (beat != null && beat.hasDiff) {
            var open by androidx.compose.runtime.saveable.rememberSaveable(call.name + call.context) {
                mutableStateOf(false)
            }
            val diffLabel = stringResource(R.string.chat_tool_diff_label)
            Text(
                (if (open) "▾ " else "▸ ") + stringResource(R.string.chat_tool_diff),
                fontSize = KeryxType.micro,
                fontFamily = FontFamily.Monospace,
                color = baseColor.copy(alpha = 0.72f),
                modifier = Modifier
                    .padding(start = ToolToggleIndent)
                    .clip(RoundedCornerShape(KeryxRadius.chip))
                    .clickable(onClickLabel = if (open) stringResource(R.string.chat_tool_diff_hide) else stringResource(R.string.chat_tool_diff_show)) { open = !open }
                    .semantics { contentDescription = diffLabel }
                    .padding(horizontal = 4.dp, vertical = 8.dp),
            )
            if (open) {
                DiffPanel(
                    diff = beat.inlineDiff,
                    truncated = beat.diffTruncated,
                    baseColor = baseColor,
                    modifier = Modifier.padding(start = ToolIndent, top = 2.dp, bottom = 2.dp),
                )
            }
        }
        // What the agent saw, when this call was a look at a screen (3.1).
        val shot = if (call.hasShot) call else beat?.takeIf { it.hasShot }
        if (shot != null) ToolShot(shot, baseColor, Modifier.padding(start = ToolIndent, bottom = 2.dp))
    }
}

/** Where a call's reason, output and diff sit: under its title, past the verdict and glyph. */
private val ToolIndent = 20.dp

/** The folds' own indent: their 4 dp of hit padding lands their text on [ToolIndent]. */
private val ToolToggleIndent = 16.dp

/**
 * The "▸ output" fold and the exit chip beside it (2.16). The chip is the command's verdict in
 * its own words: a quiet "✓ 0", or "✕ 2" in the failure colour every failed thing in Keryx wears.
 * A result with nothing printed has no fold to open — the chip alone says how it ended.
 */
@Composable
private fun ToolOutputToggle(
    parsed: chat.keryx.core.protocol.ToolOutput,
    open: Boolean,
    baseColor: Color,
    onToggle: () -> Unit,
) {
    if (parsed.body.isNotBlank()) {
        val outputLabel = stringResource(R.string.chat_tool_output_label)
        // ⚠️ `padding().clickable()` puts the padding OUTSIDE the hit area, so this was a
        // 9.5sp line of text and nothing else: a **~12dp** target, and the only way into a
        // tool's payload. Padding moved inside the clickable, and the ink lifted from 0.42
        // (2.58:1 on parchment — the least readable interactive string in the run) to the
        // 0.72 the tool's own title beside it already uses.
        Text(
            (if (open) "▾ " else "▸ ") + stringResource(R.string.chat_tool_output),
            fontSize = KeryxType.micro,
            fontFamily = FontFamily.Monospace,
            color = baseColor.copy(alpha = 0.72f),
            modifier = Modifier
                .clip(RoundedCornerShape(KeryxRadius.chip))
                .clickable(onClickLabel = if (open) stringResource(R.string.chat_tool_output_hide) else stringResource(R.string.chat_tool_output_show)) { onToggle() }
                .semantics { contentDescription = outputLabel }
                .padding(horizontal = 4.dp, vertical = 8.dp),
        )
    }
    val exit = parsed.exitCode ?: return
    val failed = exit != 0
    val exitLabel = if (failed) stringResource(R.string.chat_tool_exit_failed, exit) else stringResource(R.string.chat_tool_exit_ok)
    Spacer(modifier = Modifier.width(4.dp))
    Text(
        if (failed) "✕ $exit" else "✓ $exit",
        fontSize = KeryxType.micro,
        fontFamily = FontFamily.Monospace,
        // The quiet case is the toggle's own 0.72 ink: a clean exit is the expected news.
        color = if (failed) KeryxStatus.bad else baseColor.copy(alpha = 0.72f),
        modifier = Modifier
            .clip(RoundedCornerShape(KeryxRadius.chip))
            .background(if (failed) KeryxStatus.bad.copy(alpha = 0.10f) else baseColor.copy(alpha = 0.06f))
            .padding(horizontal = KeryxSpacing.xs, vertical = 1.dp)
            .semantics { contentDescription = exitLabel },
    )
}

/** The profile an inter-agent delivery is addressed to, or null for an ordinary tool call. */
internal fun deliveryTargetOf(call: ToolCall): String? {
    val args = call.argsJson.ifBlank { call.context }
    // Only these two can be deliveries (AgentDeliveryCommand.targetOfCall); the rest is a no.
    val answers = deliveryAnswers[call.name]
        ?: return chat.keryx.core.model.AgentDeliveryCommand.targetOfCall(call.name, args)
    synchronized(answers) { answers[args] }?.let { return it.takeUnless { it == NOT_A_DELIVERY } }
    val target = chat.keryx.core.model.AgentDeliveryCommand.targetOfCall(call.name, args)
    synchronized(answers) { answers[args] = target ?: NOT_A_DELIVERY }
    return target
}

/**
 * [deliveryTargetOf]'s answers, per tool, by the call's arguments (3.0 perf). The chat regroups
 * the turn on every publish of the live row, up to ten a second, and dedupCalls asks this of
 * every call in it: each ask parsed the call's arguments as JSON and ran a regex over the
 * command. A long run's terminal calls carry tens of kilobytes of arguments (h2h, 10-18:
 * 17–49 KB per compaction segment), all of it parsed again on each tick. A row hands back the
 * same Strings, so a hit is a cached hash and an identity compare.
 *
 * Weak on the arguments, not capped: an answer lives as long as some row still holds its call.
 * A capped LRU asked about a turn's calls in order missed on every one of them once the turn
 * outgrew it (measured: 265 calls against 256 entries, no faster than parsing).
 */
private val deliveryAnswers: Map<String, java.util.WeakHashMap<String, String>> = mapOf(
    "terminal" to java.util.WeakHashMap(),
    chat.keryx.core.model.AgentDeliveryCommand.MESSAGE_AGENT to java.util.WeakHashMap(),
)
/** A kept "no": the map holds no nulls, so a miss and a no stay apart. */
private const val NOT_A_DELIVERY = "\u0000"

/**
 * A run of consecutive tool-only Hermes messages, collapsed into one compact bubble. While the
 * agent is still working ([active]) it shows a pulsing "Running N tools…"; once done it settles to
 * "Ran N tools". Tap to expand the individual [ToolTheaterRow]s with a fluid accordion.
 *
 * The expanded body opens with all of the run's reasoning gathered into ONE collapsible block (so a
 * mid-run "let me correct course" thought no longer fragments the chain), then the tool steps in a
 * height-bounded scroller that always starts at the top — the first (oldest) tool, not the last.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ToolTheaterRun(
    run: ChatRenderItem.ToolRun,
    active: Boolean,
    baseColor: Color,
    onToggle: (expanded: Boolean) -> Unit = {},
    /** How many px the open body grew (shrank, negative) this frame, told before layout so the
     *  transcript can move by the same amount in the same frame. */
    onGrow: (Float) -> Unit = {},
    /**
     * The structured record of this run, when the turn was watched live (2.4).
     *
     * The committed message only ever carried tool NAMES and a display argument, so a written
     * file could never say what it changed. The side-channel knows — durations, verdicts, real
     * diffs — and while the app is up it keeps that record keyed to the message the turn
     * committed to. Empty for history loaded from Matrix after a restart, which is simply the
     * pre-2.4 card: same grammar, fewer facts.
     */
    structured: List<ToolCall> = emptyList(),
    /** Open a landed subagent's own session. Rode the live stage until 3.1 §A2 retired it; the
     *  wings live in the run now, and so does the way into them. */
    onOpenSubagent: ((chat.keryx.core.model.Delegation) -> Unit)? = null,
    /** Tap-In (2.12): a long press on the header steps into this run, full screen — live while
     *  it runs, frozen after. Only the newest run gets one; older runs have no record behind them. */
    onTapIn: (() -> Unit)? = null,
) {
    val accent = MaterialTheme.colorScheme.primary
    // Expand state persists as the group grows (keyed on the stable oldest-message id).
    // rememberSaveable, not remember: the LazyColumn disposes items that scroll off-screen (a tall
    // expanded run + one auto-follow was enough), and plain remember state died with the item —
    // the log "closed on its own" while being watched.
    var expanded by androidx.compose.runtime.saveable.rememberSaveable(run.id) { mutableStateOf(false) }

    // While the agent works the run's hairline holds the accent and an ink stroke writes itself
    // along its foot ([inkUnderway], 3.2): life in the page's own hand rather than a breathing
    // glow. Drawn, not composed, so no call row recomposes for it; Battery Saver keeps the
    // accent hairline alone, which still reads as running.
    val headerPress = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }

    val calls = run.entries.filterIsInstance<ToolRunEntry.Call>().map { it.call }
    val wings = run.entries.filterIsInstance<ToolRunEntry.Delegated>().map { it.run }
    // The theater's glyphs, not the emoji the gateway happened to print into the message text:
    // the live view and this record are the same run at two ages and must not look like two
    // different features (on device: "the tool call log and the new tool call kind of
    // fight"). Same source of truth for the summary sentence, too.
    // One tool per distinct glyph, so the strip's tints follow its shapes (2.6.2).
    val distinctGlyphTools = calls.map { it.name }.distinctBy { ToolGrammar.glyphOf(it) }.take(3)
        .ifEmpty { listOf("⚙") }
    val n = run.callCount
    val failed = calls.count { it.failed }
    // A continuation run (header-less fence output only — no headered Call survived Hermes'
    // progress grouping) counts its output steps instead of reading "Ran 0 tools".
    val steps = run.entries.count { it is ToolRunEntry.Note }
    // Remembered on the steps (3.0 perf): the newest run is rebuilt on every publish of the live
    // row, and the sentence walked every call of the turn through the grammar each time.
    val res = androidx.compose.ui.platform.LocalContext.current.resources
    val label = remember(run.entries, active, res) { buildString {
        if (calls.isNotEmpty()) {
            append(
                ToolGrammar.summarize(
                    calls.map {
                        ToolGrammar.Mention(
                            name = it.name,
                            target = ToolGrammar.targetOf(it.name, it.context),
                            running = active && it.verdictOk == null,
                        )
                    },
                    live = active,
                )
            )
        } else if (n > 0) {
            append(
                if (active) res.getQuantityString(R.plurals.chat_tools_running, n, n)
                else res.getQuantityString(R.plurals.chat_tools_ran, n, n),
            )
        } else if (wings.isNotEmpty()) {
            // A wings-only run (a background fan-out's dispatch or its landed report): the
            // rail says what it is; the header just counts.
            val flying = wings.count { it.running }
            append(
                when {
                    flying > 0 && wings.size > 1 -> res.getQuantityString(R.plurals.chat_subagents_running, wings.size, flying, wings.size)
                    flying > 0 -> res.getString(R.string.chat_subagent_running)
                    wings.size > 1 -> res.getQuantityString(R.plurals.chat_delegated_tasks, wings.size, wings.size)
                    else -> res.getString(R.string.chat_delegated_task)
                },
            )
        } else {
            append(if (active) res.getString(R.string.chat_working) else res.getQuantityString(R.plurals.chat_output_steps, steps, steps))
        }
    }.let { if (failed > 0) res.getQuantityString(R.plurals.chat_run_with_failed, failed, it, failed) else it } }
    val runState = if (expanded) stringResource(R.string.chat_state_open) else stringResource(R.string.chat_state_folded)
    val enriched = remember(calls, structured) { Theater.align(calls.map { it.name }, structured) }
    // A run of exactly one call: its header already reads as that call's title.
    val singleCall = run.entries.size == 1 && calls.size == 1
    val added = enriched.values.sumOf { it.added }
    val removed = enriched.values.sumOf { it.removed }

    // Helpers are written on the page (3.2, design B): a run that is nothing but helpers (the
    // flying row, a landed helper, a background report) is just their threads, no header pill;
    // a run that also called tools keeps its header and hangs the threads under it, folded or
    // not, the way bot-to-bot deliveries stay on the page.
    if (wings.isNotEmpty() && run.entries.all { it is ToolRunEntry.Delegated }) {
        Column(Modifier.widthIn(max = 340.dp)) {
            DelegationWings(wings, live = active || wings.any { it.running }, baseColor = baseColor, onOpen = onOpenSubagent)
        }
        return
    }

    Column(
        horizontalAlignment = Alignment.Start,
        // No animateContentSize here (3.0): the body's own reveal already animates the height,
        // and a second size animation over it lagged behind the first — the two fought, and the
        // run wobbled open. Only the header pill keeps one, for its live sentence growing.
        // A run that lands while the agent works arrives (once, layer only); history is just there.
        modifier = Modifier.widthIn(max = 340.dp).inkArrive(key = "run:" + run.id, enabled = active),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                // The header sinks under the finger, like every pressable surface.
                .keryxPressScale(headerPress)
                .animateContentSize(KeryxMotion.settleSize)
                .clip(RoundedCornerShape(KeryxRadius.field))
                // Hairline, not a filled gradient card. This is scaffolding around the answer,
                // and at rest it should read as quietly as the live theater does.
                .drawnBorder(1.dp, RoundedCornerShape(KeryxRadius.field)) {
                    if (active) accent.copy(alpha = 0.42f) else baseColor.copy(alpha = 0.16f)
                }
                .inkUnderway(active, accent.copy(alpha = 0.7f))
                .combinedClickable(
                    interactionSource = headerPress,
                    indication = androidx.compose.material3.ripple(),
                    onClick = { expanded = !expanded; onToggle(expanded) },
                    onClickLabel = if (expanded) stringResource(R.string.chat_steps_fold) else stringResource(R.string.chat_steps_show),
                    onLongClick = onTapIn,
                    onLongClickLabel = if (onTapIn != null) stringResource(R.string.chat_tap_in_run) else null,
                )
                .semantics { stateDescription = runState }
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            // The header's glyph strip, each glyph in its family's colour: the run's shape at
            // a glance, before it is opened.
            Text(
                buildAnnotatedString {
                    distinctGlyphTools.forEachIndexed { i, tool ->
                        if (i > 0) append(" ")
                        withStyle(SpanStyle(color = KeryxToolTint.forTool(tool).copy(alpha = 0.9f))) {
                            append(ToolGrammar.glyphOf(tool))
                        }
                    }
                },
                fontSize = KeryxType.caption,
                // The sentence beside it says what ran; the strip is for the eye.
                modifier = Modifier.clearAndSetSemantics { },
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = label,
                color = baseColor.copy(alpha = 0.8f),
                fontSize = KeryxType.body,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            // What a run of edits actually did, on the collapsed header — the question you have
            // before deciding whether to open it at all.
            if (added > 0 || removed > 0) {
                Spacer(modifier = Modifier.width(8.dp))
                DiffStat(added = added, removed = removed)
            }
            Spacer(modifier = Modifier.width(8.dp))
            // One chevron that turns as the run opens, from the header it opens out of.
            Text(
                "▸", color = baseColor.copy(alpha = 0.5f), fontSize = KeryxType.micro,
                modifier = Modifier.keryxChevron(expanded).clearAndSetSemantics { },
            )
        }

        // Bot-to-bot messages are conversation, not machinery (2.18): they stay on the page under
        // the run's header, folded or not, and the expanded steps skip them. A FAILED delivery is
        // not lifted — it stays a tool row inside, where the mechanism is what you need to see.
        val deliveryIdx = remember(run.entries) {
            run.entries.indices.filterTo(HashSet()) { i ->
                (run.entries[i] as? ToolRunEntry.Call)?.call?.let { !it.failed && deliveryTargetOf(it) != null } == true
            }
        }
        if (deliveryIdx.isNotEmpty()) {
            Column(modifier = Modifier.padding(top = 4.dp, start = 8.dp)) {
                deliveryIdx.sorted().forEach { i ->
                    ToolTheaterRow(
                        (run.entries[i] as ToolRunEntry.Call).call,
                        accent,
                        baseColor,
                        deliveryReply = (run.entries.getOrNull(i + 1) as? ToolRunEntry.Note)
                            ?.let { chat.keryx.core.model.AgentDeliveryCommand.replyText(it.text) },
                    )
                }
            }
        }

        if (wings.isNotEmpty()) {
            Column(Modifier.padding(top = 4.dp, start = 8.dp)) {
                DelegationWings(wings, live = active || wings.any { it.running }, baseColor = baseColor, onOpen = onOpenSubagent, attachTop = 4.dp)
            }
        }

        // Folded, the run still shows its newest screenshot under the header (3.1): a run of
        // clicks and captures is mostly "what's on the screen now", and that shouldn't need a
        // tap. Open, each step shows its own instead.
        if (!expanded) {
            val shots = remember(calls) { calls.filter { it.hasShot } }
            shots.lastOrNull()?.let { newest ->
                ToolShot(newest, baseColor, Modifier.padding(start = 8.dp), more = shots.size - 1)
            }
        }

        // Opened by hand, not by AnimatedVisibility (3.0): the reveal tells the transcript how
        // far it grew each frame, BEFORE that frame is laid out, so the list moves the same
        // amount in the same frame — the header stays under the finger and the steps unroll
        // below it, instead of the run growing upward and the list chasing it afterwards.
        RunReveal(expanded = expanded, onGrow = onGrow) {
            Column(modifier = Modifier.padding(top = KeryxSpacing.s, start = 8.dp)) {
                // One consolidated reasoning block for the whole run, above the steps — the same
                // disclosure every settled thought renders as (3.1 §B3: one renderer, one voice).
                // Not keyed on the text: the block grows while the run is live, and re-keying
                // collapsed it mid-read; the stable run id keeps the user's toggle.
                run.reasoning?.let {
                    ReasoningDisclosure(
                        reasoning = it,
                        seconds = null,
                        streaming = false,
                        stateKey = "runthink-${run.id}",
                    )
                }
                // Tool steps: bounded height + own scroll, so a long run opens at the FIRST tool
                // (the scroll state starts at the top) instead of jumping to the newest one.
                // Which index is consumed by the delivery before it, and which rows a wing group
                // stands for, worked out once: the steps are a lazy list now (3.0), so a long run
                // composes the rows on screen, not all of them in the frame it opens (that frame
                // was the stutter on a long log).
                val consumed = remember(run.entries) {
                    run.entries.indices.filterTo(HashSet()) { i ->
                        val call = run.entries[i] as? ToolRunEntry.Call
                        call != null && !call.call.failed && deliveryTargetOf(call.call) != null &&
                            run.entries.getOrNull(i + 1) is ToolRunEntry.Note
                    }.mapTo(HashSet()) { it + 1 }
                }
                val stepRows = remember(run.entries, consumed, deliveryIdx) {
                    buildList {
                        run.entries.forEachIndexed { i, entry ->
                            if (i in consumed || i in deliveryIdx) return@forEachIndexed
                            // Helpers are drawn on the page under the header (3.2), not in the steps.
                            if (entry !is ToolRunEntry.Delegated) add(i)
                        }
                    }
                }
                // Tool steps: bounded height + own scroll, so a long run opens at the FIRST tool
                // (the list state starts at the top) instead of jumping to the newest one.
                androidx.compose.foundation.lazy.LazyColumn(
                    modifier = Modifier.heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
                ) {
                    items(stepRows.size, key = { stepRows[it] }) { row ->
                        val i = stepRows[row]
                        val entry = run.entries[i]
                        when (entry) {
                            is ToolRunEntry.Call -> ToolTheaterRow(
                                entry.call,
                                accent,
                                baseColor,
                                titled = !singleCall,
                                live = active,
                                deliveryReply = (run.entries.getOrNull(i + 1) as? ToolRunEntry.Note)
                                    ?.takeIf { i + 1 in consumed }
                                    ?.let { chat.keryx.core.model.AgentDeliveryCommand.replyText(it.text) },
                                beat = enriched[calls.indexOfFirst { c -> c === entry.call }],
                            )
                            // A tool's own output (terminal stdout, vision result): monospace in a
                            // subtle code surface so it reads as machine output, not prose.
                            is ToolRunEntry.Note -> Text(
                                text = entry.text,
                                color = baseColor.copy(alpha = 0.78f),
                                fontSize = KeryxType.caption,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier
                                    .padding(start = 8.dp)
                                    .clip(RoundedCornerShape(KeryxRadius.chip))
                                    .background(baseColor.copy(alpha = 0.06f))
                                    .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
                            )
                            is ToolRunEntry.Action -> ActionOutputCard(entry.action, accent, baseColor)
                            // A mid-run automated check-in: quieter than everything else in the run.
                            is ToolRunEntry.Telemetry -> Text(
                                text = entry.text,
                                color = baseColor.copy(alpha = 0.45f),
                                fontSize = KeryxType.micro,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(start = 8.dp, top = 2.dp, bottom = 2.dp),
                            )
                            is ToolRunEntry.Delegated -> Unit // drawn as a wing group above
                        }
                    }
                }
            }
        }
    }
}

/**
 * A run's body, opened and shut as a fraction of its natural height: critically damped, opening
 * on [KeryxMotion.glide] and shutting on [KeryxMotion.leave] (the shared settle springs a hair
 * past and back, which on a tall log shoved the transcript), and
 * reporting each frame's growth through [onGrow] from the animation step, which runs before the
 * frame's layout. A restored open run starts open, without a reveal.
 */
@Composable
internal fun RunReveal(expanded: Boolean, onGrow: (Float) -> Unit, content: @Composable () -> Unit) {
    val reduced by rememberReducedMotion()
    val fraction = remember { androidx.compose.animation.core.Animatable(if (expanded) 1f else 0f) }
    // The body's natural height, written while measuring: a plain holder, not state, so writing
    // it never asks for another layout.
    val bodyPx = remember { IntArray(1) }
    val grow by androidx.compose.runtime.rememberUpdatedState(onGrow)
    androidx.compose.runtime.LaunchedEffect(expanded) {
        val target = if (expanded) 1f else 0f
        if (fraction.value == target) return@LaunchedEffect
        // Opening: one frame for the body to be measured at 0 before it starts to grow.
        if (expanded && bodyPx[0] == 0) androidx.compose.runtime.withFrameNanos { }
        var last = fraction.value
        val step: androidx.compose.animation.core.Animatable<Float, *>.() -> Unit = {
            val d = (value - last) * bodyPx[0]
            last = value
            if (d != 0f) grow(d)
        }
        if (reduced) {
            fraction.snapTo(target); fraction.step()
        } else {
            fraction.animateTo(target, if (expanded) KeryxMotion.glide else KeryxMotion.leave, block = step)
        }
    }
    if (!expanded && fraction.value == 0f) return
    Box(
        Modifier
            .clipToBounds()
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = androidx.compose.ui.unit.Constraints.Infinity))
                bodyPx[0] = placeable.height
                val h = (placeable.height * fraction.value).toInt()
                layout(placeable.width, h) { placeable.place(0, 0) }
            }
            .graphicsLayer { alpha = fraction.value },
    ) { content() }
}
