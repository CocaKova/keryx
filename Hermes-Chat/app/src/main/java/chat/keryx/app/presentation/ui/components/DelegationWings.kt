package chat.keryx.app.presentation.ui.components

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import chat.keryx.app.R
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.core.model.Delegation
import chat.keryx.core.model.DelegationState
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import androidx.compose.ui.draw.drawBehind

/**
 * A delegation, live: the subagents a turn sent out, and what each is doing right now.
 *
 * This is what survived the tool theater's live stage (3.1 §A3). The stage itself is gone — the
 * transcript renders a turn's tool calls now, live and settled alike, so a second live vocabulary
 * inside the reply bubble had nothing left to say that the run above it wasn't already saying
 * better. (on device, 2.4: "the tool call log and the new tool call kind of fight." They
 * were two ages of one run; there is one now.)
 *
 * A delegation is the exception, and always was. A delegated child is not a session you can open
 * and its relay is never persisted, so this live view is the only window onto it: a tail of what
 * it is doing beats a silent spinner, and the token rollup is the one number that makes
 * delegating legible as a decision. Both producers' wings render through here — the side-channel's
 * `subagent.*` frames and the direct door's, one renderer, inside [ToolTheaterRun].
 */


/** The subagents this turn sent out, hanging from a hairline rail — because that is exactly what
 *  this is: work happening somewhere else, at the same time. */
@Composable
internal fun DelegationWings(
    runs: List<Delegation>,
    live: Boolean,
    baseColor: Color,
    onOpen: ((Delegation) -> Unit)?,
) {
    val accent = MaterialTheme.colorScheme.tertiary
    val flying = runs.count { it.running }
    // One clock for the whole dispatch, not one per wing, and only while something is actually
    // flying: a settled run already carries the gateway's own duration and must not hold a
    // ticker open behind it. Second resolution — this is a "how long has this been going"
    // reading, not a stopwatch.
    val ticking = live && flying > 0
    val now by produceState(0L, ticking) {
        value = if (ticking) System.currentTimeMillis() else 0L
        while (ticking && isActive) {
            delay(1_000)
            value = System.currentTimeMillis()
        }
    }
    Row(Modifier.height(IntrinsicSize.Min).padding(top = 2.dp)) {
        Rail(active = flying > 0 && live, baseColor = baseColor, accent = accent)
        Column {
            Text(
                when {
                    // The fan-out size comes from the gateway's own task_count, so a single
                    // delegation never claims to be a squadron.
                    flying > 0 && runs.size > 1 -> pluralStringResource(R.plurals.chat_subagents_running, runs.size, flying, runs.size)
                    flying > 0 -> stringResource(R.string.chat_subagent_running_lower)
                    runs.size > 1 -> pluralStringResource(R.plurals.chat_subagents_count, runs.size, runs.size)
                    else -> stringResource(R.string.chat_subagent)
                },
                color = baseColor.copy(alpha = 0.45f),
                fontSize = KeryxType.micro,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.8.sp,
            )
            runs.forEach { DelegationWing(it, live, now, baseColor, onOpen) }
        }
    }
}

@Composable
private fun DelegationWing(
    run: Delegation,
    live: Boolean,
    /** The group clock, or 0 when nothing is flying — see [DelegationWings]. */
    now: Long,
    baseColor: Color,
    onOpen: ((Delegation) -> Unit)?,
) {
    val accent = MaterialTheme.colorScheme.tertiary
    val error = MaterialTheme.colorScheme.error
    val failed = run.state == DelegationState.FAILED
    val interrupted = run.state == DelegationState.INTERRUPTED
    Column(Modifier.padding(vertical = 1.dp).alpha(if (run.running) 1f else 0.75f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.widthIn(min = 12.dp)) {
                // A flying wing breathes; a settled one keeps the delegate glyph. Success stays
                // silent — only failure earns a mark.
                if (run.running && live) Pulse(accent)
                else Text(
                    if (failed) "!" else "⑂",
                    color = if (failed) error else baseColor.copy(alpha = 0.5f),
                    fontSize = KeryxType.micro,
                )
            }
            Spacer(Modifier.width(4.dp))
            // A wing with anything behind it is a door, and should look like one.
            //
            // Until 2.11 this also required `!run.running`, which locked the door at exactly
            // the moment you wanted through it: while a child is flying is when "what is it
            // doing" is a live question, and afterwards it is a settled one. A running wing
            // opens onto its trail; a landed one opens onto its stored session.
            val canOpen = onOpen != null && run.hasRecord
            val delegatedTask = stringResource(R.string.chat_delegated_task_lower)
            Text(
                buildString {
                    // A fan-out's wings are told apart by their 1-based index, matching the
                    // gateway's own "[2] " prefixes in the CLI tree.
                    if (run.taskCount > 1) append("[${run.taskIndex + 1}] ")
                    append(run.goal.ifBlank { delegatedTask })
                },
                color = baseColor.copy(alpha = 0.85f),
                fontSize = KeryxType.micro,
                textDecoration = if (canOpen) TextDecoration.Underline else null,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .then(if (canOpen) Modifier.clickable { onOpen!!(run) } else Modifier),
            )
            if (canOpen) {
                Spacer(Modifier.width(KeryxSpacing.xs))
                Text("↗", fontSize = KeryxType.micro, color = baseColor.copy(alpha = 0.45f))
            }
        }
        val meta = buildList {
            if (run.model.isNotBlank()) add(run.model)
            if (run.toolCount > 0) add(pluralStringResource(R.plurals.chat_tool_count, run.toolCount, run.toolCount))
            durationLabel(run.elapsedSeconds(now))?.let { add(it) }
            if (run.totalTokens > 0) add(stringResource(R.string.chat_tokens_k, (run.totalTokens / 1000).toInt()))
            if (run.filesWrittenN > 0) add(pluralStringResource(R.plurals.chat_files_written, run.filesWrittenN, run.filesWrittenN))
            if (interrupted) add(stringResource(R.string.chat_interrupted))
        }
        if (meta.isNotEmpty()) {
            Text(
                meta.joinToString(" · "),
                color = baseColor.copy(alpha = 0.4f),
                fontSize = KeryxType.micro,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 16.dp),
            )
        }
        // While it flies: the newest line it sent. Once it lands: the summary it came back
        // with — for a fan-out reporting back, that summary IS the work, and the only place
        // the child's result exists on this screen. Two lines at rest, the rest one tap away
        // rather than gone.
        val tail = if (run.running) run.activity else run.summary
        var expanded by rememberSaveable(run.key) { mutableStateOf(false) }
        val expandable = !run.running && tail.isNotBlank()
        if (tail.isNotBlank()) {
            // The wing's newest line rolls up into place as the old one leaves upward: in on the
            // settle, out on the leave (3.2). Under reduced motion the words simply change.
            val reduced by rememberReducedMotion()
            AnimatedContent(
                targetState = tail,
                transitionSpec = {
                    if (reduced) {
                        androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                    } else {
                        (slideInVertically(KeryxMotion.settleInt) { it } + fadeIn(KeryxMotion.settle)) togetherWith
                            (slideOutVertically(KeryxMotion.leaveInt) { -it } + fadeOut(KeryxMotion.leave))
                    }
                },
                label = "wingTail",
            ) { line ->
                Text(
                    line,
                    color = if (failed) error.copy(alpha = 0.8f) else baseColor.copy(alpha = 0.5f),
                    fontSize = KeryxType.micro,
                    lineHeight = 13.sp,
                    maxLines = when {
                        run.running -> 1
                        expanded -> Int.MAX_VALUE
                        else -> 2
                    },
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(start = 16.dp)
                        .then(if (expandable) Modifier.clickable { expanded = !expanded } else Modifier),
                )
            }
        }
    }
}

/** The hairline a grouped run hangs from — one mark, no box, no fill. */
@Composable
private fun Rail(active: Boolean, baseColor: Color, accent: Color) {
    Box(
        Modifier
            .padding(end = KeryxSpacing.s, top = 2.dp, bottom = 2.dp)
            .width(1.dp)
            .fillMaxHeight()
            .background(if (active) accent.copy(alpha = 0.5f) else baseColor.copy(alpha = 0.25f)),
    )
}

@Composable
private fun Pulse(color: Color) {
    // The transition only exists while it actually animates: a turn that runs for minutes under
    // Battery Saver must not hold a frame-clock client open for a 5dp dot. Stilled, the dot keeps
    // the bright end of its range — it is marking something genuinely live, so it reads as lit
    // rather than as a beat that stopped.
    val reduced by rememberReducedMotion()
    val a = if (!reduced) {
        val transition = rememberInfiniteTransition(label = "beat")
        transition.animateFloat(
            initialValue = 0.25f, targetValue = 0.9f,
            animationSpec = infiniteRepeatable(tween(760), RepeatMode.Reverse),
            label = "beatAlpha",
        )
    } else null
    Box(Modifier.size(5.dp).clip(CircleShape).drawBehind { drawRect(color.copy(alpha = a?.value ?: 0.9f)) })
}

@Composable
private fun durationLabel(seconds: Double?): String? {
    val s = seconds ?: return null
    if (s <= 0.0) return null
    return if (s < 60.0) stringResource(R.string.chat_duration_seconds, s.toInt())
    else stringResource(R.string.chat_duration_min_sec_compact, (s / 60).toInt(), (s % 60).toInt())
}
