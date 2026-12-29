package chat.keryx.app.presentation.ui.components

import androidx.compose.ui.res.stringResource
import chat.keryx.app.R
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.core.model.TodoPlan

/**
 * FLIGHT PLAN — the agent's own `todo` list, pinned under the top bar with the other
 * instruments. When the agent lays out a 1-2-3-4 it stays STATIC here and ticks itself off
 * as the work lands — the transcript scrolls, the plan doesn't. Collapsed = one line (count +
 * the step in progress); tap for the full checklist. Appears only while a plan exists.
 *
 * The pulse carries information (a step is in flight), so it keeps moving — and under
 * Battery Saver it holds at the bright end rather than reading as "stopped".
 *
 * The strip floats OVER the transcript (it is pinned; the messages scroll beneath it), so it
 * stands on its own floor: the theme surface at [FlightPlanFloor.ALPHA], not a tint of the
 * text colour. A 3% tint was the whole floor once, and every bubble that scrolled under the
 * strip became its background — white on a light bubble, ink on a dark one.
 * [PaperContrastTest] holds the floor to the same AA bar as the rest of the paper.
 *
 * 3.2: the strip's lower hairline is also its progress. An accent stretch of it, from the reading
 * edge, glides to done/total as steps land; a step ticked off while the list is open writes its ✓.
 */
@Composable
fun FlightPlanStrip(plan: TodoPlan) {
    var open by rememberSaveable { mutableStateOf(false) }
    val onSurface = MaterialTheme.colorScheme.onSurface
    val floor = MaterialTheme.colorScheme.surface.copy(alpha = FlightPlanFloor.ALPHA)
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val accent = MaterialTheme.colorScheme.primary
    val good = KeryxStatus.good

    val reduced by rememberReducedMotion()
    // Read while drawing each dot (3.0 perf): read here, the whole strip recomposed every frame
    // a step was in flight. And only made while a step IS in flight: a plan left with steps to
    // go and none started (the turn over) holds still instead of repainting every frame.
    val pulseState = if (reduced || plan.active == null) null else rememberInfiniteTransition(label = "plan_pulse").animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "plan_pulse_alpha",
    )
    val pulse: () -> Float = { pulseState?.value ?: 1f }
    // Read while drawing the hairline, never while composing the strip.
    val progress = animateFloatAsState(
        targetValue = if (plan.total > 0) (plan.done.toFloat() / plan.total).coerceIn(0f, 1f) else 0f,
        animationSpec = if (reduced) snap<Float>() else KeryxMotion.glide,
        label = "planProgress",
    )
    val progressInk = if (plan.allDone) good else accent

    @Composable
    fun Dot(color: Color, size: Dp, alpha: () -> Float) {
        androidx.compose.foundation.layout.Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .drawBehind { drawRect(color.copy(alpha = color.alpha * alpha())) },
        )
    }

    Column(
        Modifier
            .fillMaxWidth()
            .background(floor)
            // The instrument's lower edge — the one hairline that says "this does not scroll".
            .drawBehind {
                val edge = 1.dp.toPx()
                val y = size.height - edge / 2f
                drawLine(
                    color = onSurface.copy(alpha = FlightPlanFloor.EDGE_ALPHA),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = edge,
                )
                val w = size.width * progress.value
                if (w > 0f) {
                    val rtl = layoutDirection == LayoutDirection.Rtl
                    drawLine(
                        color = progressInk.copy(alpha = 0.6f),
                        start = Offset(if (rtl) size.width else 0f, y),
                        end = Offset(if (rtl) size.width - w else w, y),
                        strokeWidth = edge,
                    )
                }
            }
            .clickable { open = !open }
            .padding(horizontal = KeryxSpacing.gutter, vertical = KeryxSpacing.s),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Dot(if (plan.allDone) good else accent, 7.dp, if (plan.allDone) ({ 0.9f }) else pulse)
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.chat_flight_plan),
                color = quiet,
                fontSize = KeryxType.micro,
                fontWeight = FontWeight.Medium,
                letterSpacing = 1.2.sp,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "${plan.done}/${plan.total}",
                color = if (plan.allDone) good else quiet,
                fontSize = KeryxType.micro,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.width(KeryxSpacing.s))
            Text(
                when {
                    plan.allDone -> stringResource(R.string.chat_flight_all_done)
                    else -> plan.active?.content ?: stringResource(
                        R.string.chat_flight_next,
                        plan.items.firstOrNull { it.status == "pending" }?.content ?: "—",
                    )
                },
                color = onSurface.copy(alpha = if (plan.allDone) 0.45f else FlightPlanFloor.LINE_ALPHA),
                fontSize = KeryxType.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text("▸", color = chat.keryx.app.theme.quietInk(alpha = 0.5f), fontSize = KeryxType.micro, modifier = Modifier.keryxChevron(open))
        }

        // The checklist unrolls out of the strip and rolls back into it.
        AnimatedVisibility(visible = open, enter = keryxReveal(), exit = keryxConceal()) {
            Column(Modifier.padding(top = KeryxSpacing.s, bottom = 2.dp)) {
                plan.items.forEach { item ->
                    val done = item.status == "completed"
                    val cancelled = item.status == "cancelled"
                    val running = item.status == "in_progress"
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(vertical = 2.dp),
                    ) {
                        // One slot for the mark, whatever the step's state, so a step that lands
                        // while you watch writes its ✓ in where its dot was.
                        Box(Modifier.inkWrite(done), contentAlignment = Alignment.Center) {
                            when {
                                running -> Dot(accent, 6.dp, pulse)
                                done -> Text("✓", color = good.copy(alpha = 0.75f), fontSize = KeryxType.micro)
                                cancelled -> Text("✕", color = quiet.copy(alpha = 0.5f), fontSize = KeryxType.micro)
                                else -> Text("○", color = quiet.copy(alpha = 0.55f), fontSize = KeryxType.micro)
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            item.content,
                            color = when {
                                running -> onSurface.copy(alpha = 0.9f)
                                done || cancelled -> onSurface.copy(alpha = 0.38f)
                                else -> onSurface.copy(alpha = 0.66f)
                            },
                            fontSize = KeryxType.caption,
                            lineHeight = 16.sp,
                            fontWeight = if (running) FontWeight.Medium else FontWeight.Normal,
                            textDecoration = if (cancelled) TextDecoration.LineThrough else null,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * How opaque the flight plan's floor is. Pure numbers, held apart from the composable so the
 * contrast test can do the arithmetic: at [ALPHA] the busiest thing that can scroll under the
 * strip (a full-accent bubble, an image) contributes too little to move the text off AA.
 */
object FlightPlanFloor {
    /** Surface opacity of the strip's floor. Solid since 3.0, as the composer's: at 0.94 the
     *  bubble scrolled under the strip still read as faint type behind the plan (10-16). */
    const val ALPHA = 1f
    /** The bottom hairline's opacity (on the text colour). */
    const val EDGE_ALPHA = 0.10f
    /** The collapsed line's text alpha (the faintest text the strip prints while a plan runs). */
    const val LINE_ALPHA = 0.70f
}
