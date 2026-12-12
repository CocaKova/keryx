package chat.keryx.app.presentation.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import chat.keryx.app.R

/** One pass of the segment across the bar, edge to edge. */
private const val SWEEP_MS = 1_400

/** The segment's share of the bar's width. */
private const val SEGMENT = 0.3f

/**
 * The chat is being compressed: a 2 dp ink hairline along the top bar's bottom edge, with one
 * solid accent segment sliding across it again and again for as long as the work runs. The
 * banner's words can be settled or scrolled past; this stays on the frame of the chat until the
 * compression is over, whoever started it (your `/compress`, or a compaction the gateway began
 * by itself).
 *
 * Zero layout height: it is drawn over the bar's bottom edge, so it never nudges the chat down
 * when it comes and goes. Reduce motion holds it still, the full width in the accent, which
 * keeps the meaning without the movement.
 */
@Composable
fun CompressingLine(
    active: Boolean,
    modifier: Modifier = Modifier,
    /** The segment's colour: the running tool's tint (3.2); null = the accent. */
    color: androidx.compose.ui.graphics.Color? = null,
    /** A compression, said aloud; otherwise the bar's own line already says what runs. */
    compressing: Boolean = true,
    /**
     * Helpers in flight (3.2, design B): the line splits into one 1.5 dp strand per helper, in
     * its colour, each sweeping on its own phase; a strand leaves when its helper lands. Up to
     * four; five or more braid in the chat and the bar keeps one strand in [color]. A
     * compression always wins: it is the single line, as before.
     */
    strands: List<androidx.compose.ui.graphics.Color> = emptyList(),
) {
    if (!active) return
    if (!compressing && strands.isNotEmpty() && strands.size < chat.keryx.core.model.HelperTree.BRAID_AT) {
        HelperStrands(strands, modifier)
        return
    }
    val reduced by rememberReducedMotion()
    val accent by androidx.compose.animation.animateColorAsState(
        color ?: MaterialTheme.colorScheme.primary, label = "workLineTint",
    )
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    val label = if (compressing) stringResource(R.string.chat_compressing_now) else ""
    val line = modifier
        .fillMaxWidth()
        .layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            layout(placeable.width, 0) { placeable.place(0, -placeable.height) }
        }
        .height(2.dp)
        .semantics { if (label.isNotEmpty()) contentDescription = label }
    if (reduced) {
        Canvas(line) { drawRect(accent) }
        return
    }
    val sweep by rememberInfiniteTransition(label = "compressing").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(SWEEP_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "compressingSweep",
    )
    // Read in the draw phase only: the sweep redraws the line, it never recomposes the bar.
    Canvas(line) {
        drawRect(track)
        val segment = size.width * SEGMENT
        drawRect(
            accent,
            topLeft = Offset(-segment + (size.width + segment) * sweep, 0f),
            size = Size(segment, size.height),
        )
    }
}

/** One strand per helper along the bar's foot, each its own sweep, drawn over the bar's edge. */
@Composable
private fun HelperStrands(strands: List<androidx.compose.ui.graphics.Color>, modifier: Modifier) {
    val reduced by rememberReducedMotion()
    val gap = 1.dp
    val each = 1.5.dp
    val total = each * strands.size + gap * (strands.size - 1)
    val line = modifier
        .fillMaxWidth()
        .layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            layout(placeable.width, 0) { placeable.place(0, -placeable.height) }
        }
        .height(total)
    val sweep = if (reduced) null else rememberInfiniteTransition(label = "strands").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(SWEEP_MS * 3 / 2, easing = LinearEasing), RepeatMode.Restart),
        label = "strandSweep",
    )
    Canvas(line) {
        val h = each.toPx()
        val g = gap.toPx()
        strands.forEachIndexed { i, c ->
            val top = i * (h + g)
            drawRect(c.copy(alpha = 0.18f), topLeft = Offset(0f, top), size = Size(size.width, h))
            if (sweep == null) {
                drawRect(c, topLeft = Offset(0f, top), size = Size(size.width, h))
            } else {
                // Each strand on its own phase, so they read as separate threads, not one band.
                val t = (sweep.value + i * 0.23f) % 1f
                val segment = size.width * SEGMENT
                drawRect(c, topLeft = Offset(-segment + (size.width + segment) * t, top), size = Size(segment, h))
            }
        }
    }
}
