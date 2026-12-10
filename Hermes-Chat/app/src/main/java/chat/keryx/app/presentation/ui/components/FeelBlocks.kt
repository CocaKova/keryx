package chat.keryx.app.presentation.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * The feel of what the agent puts on the page (3.2, docs/FEEL.md "Chat: rich blocks").
 *
 * Crafted, not glowing: ink that writes itself, a stroke that travels while work is underway, a
 * seal pressed once. Every piece here animates in the draw or layer phase, so a block in a long
 * streaming transcript never recomposes or re-lays out for its motion, and every piece stills
 * under [rememberReducedMotion] while keeping the state it shows.
 */

/**
 * Which entrances have already played in this app run. A row scrolled out of the transcript loses
 * its `remember`, so "once" lives here: scrolling back to a chart must not draw it again.
 */
internal object FeelOnce {
    private val keys = object : LinkedHashMap<Any, Unit>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Any, Unit>) = size > 512
    }

    fun seen(key: Any): Boolean = synchronized(keys) { keys.containsKey(key) }
    fun mark(key: Any) {
        synchronized(keys) { keys[key] = Unit }
    }
}

/**
 * A block's draw-in: [progress] runs 0 → 1 on [KeryxMotion.settle] the first time the block is
 * actually on screen (not when the list composes it ahead of the scroll), once per [key] per app
 * run. Put [watch] on the block; read [progress] inside a draw lambda, never while composing.
 */
@Stable
internal class InkDrawIn(
    private val anim: Animatable<Float, AnimationVector1D>,
    /** Watches for the block's first frame on screen; an empty Modifier once it has been seen. */
    val watch: Modifier,
) {
    /** 0 → 1, a hair past 1 on the settle's overshoot. */
    val progress: Float get() = anim.value

    /** [progress] held to 0..1, for things that must not overshoot (an arc, a clip). */
    val clamped: Float get() = anim.value.coerceIn(0f, 1f)
}

@Composable
internal fun rememberInkDrawIn(key: Any): InkDrawIn {
    val reduced by rememberReducedMotion()
    val seen = remember(key) { FeelOnce.seen(key) }
    val anim = remember(key) { Animatable(if (seen || reduced) 1f else 0f) }
    var onScreen by remember(key) { mutableStateOf(seen) }
    LaunchedEffect(key, onScreen) {
        if (!onScreen) return@LaunchedEffect
        // Marked as it starts: scrolled away mid-draw, it comes back drawn, never again.
        FeelOnce.mark(key)
        if (reduced) anim.snapTo(1f) else anim.animateTo(1f, KeryxMotion.settle)
    }
    val watch = if (onScreen) Modifier else Modifier.onGloballyPositioned { c ->
        if (c.isAttached) {
            // Clipped to every parent, so a row placed under the list's edge reads as empty.
            val b = c.boundsInWindow()
            if (b.width > 0f && b.height > 0f) onScreen = true
        }
    }
    return InkDrawIn(anim, watch)
}

/**
 * A mark that writes itself, start to end, when [written] turns true while it is on screen: a
 * tool's ✓ landing, a gate passing, a step ticked off, a copy confirmed. Composed already
 * written (history, a scroll back) it is simply there. The content is clipped only while it
 * writes, with room for a glyph that overhangs its box.
 */
@Composable
internal fun Modifier.inkWrite(written: Boolean): Modifier {
    val reduced by rememberReducedMotion()
    // A plain holder, not state: noting what we saw must not ask for another composition.
    val sawUnwritten = remember { BooleanArray(1) }
    if (!written) sawUnwritten[0] = true
    val stroke = remember(written) {
        Animatable(if (written && sawUnwritten[0] && !reduced) 0f else 1f)
    }
    LaunchedEffect(stroke) {
        if (stroke.value < 1f) stroke.animateTo(1f, KeryxMotion.settle)
    }
    return drawWithContent {
        val p = stroke.value
        if (p >= 1f) {
            drawContent()
        } else {
            val ext = size.height
            val from = -ext
            val to = size.width + ext
            val edge = from + (to - from) * p.coerceAtLeast(0f)
            if (layoutDirection == LayoutDirection.Rtl) {
                clipRect(left = size.width - edge, top = -ext, right = size.width - from, bottom = size.height + ext) {
                    this@drawWithContent.drawContent()
                }
            } else {
                clipRect(left = from, top = -ext, right = edge, bottom = size.height + ext) {
                    this@drawWithContent.drawContent()
                }
            }
        }
    }
}

/**
 * A disclosure chevron ("▸") that turns on [KeryxMotion.settle] instead of swapping glyphs.
 * Layer phase only; snaps under reduced motion.
 */
@Composable
internal fun Modifier.keryxChevron(open: Boolean, degrees: Float = 90f): Modifier {
    val turn = rememberChevronTurn(open, degrees)
    return graphicsLayer { rotationZ = turn.value }
}

@Composable
internal fun rememberChevronTurn(open: Boolean, degrees: Float = 90f): State<Float> {
    val reduced by rememberReducedMotion()
    return animateFloatAsState(
        targetValue = if (open) degrees else 0f,
        animationSpec = if (reduced) snap<Float>() else KeryxMotion.settle,
        label = "keryxChevron",
    )
}

/**
 * A quiet arrival for something the agent just put on the page: it lifts [rise] into place and
 * inks in, once per [key] per app run. Layer phase only, so the row's height is its final
 * height from its first frame and the transcript's anchoring never sees it. Disabled (or under
 * reduced motion) it is simply there.
 */
@Composable
internal fun Modifier.inkArrive(key: Any, enabled: Boolean = true, rise: Dp = 4.dp): Modifier {
    val reduced by rememberReducedMotion()
    val fresh = remember(key) { enabled && !reduced && !FeelOnce.seen(key) }
    val p = remember(key) { Animatable(if (fresh) 0f else 1f) }
    LaunchedEffect(key) {
        if (enabled) FeelOnce.mark(key)
        if (p.value < 1f) p.animateTo(1f, KeryxMotion.settle)
    }
    return graphicsLayer {
        val v = p.value
        if (v < 1f) {
            alpha = v.coerceIn(0f, 1f)
            translationY = (1f - v) * rise.toPx()
        }
    }
}

/**
 * Work underway, drawn as ink: a short stroke writes itself along the bottom edge, lifts from
 * its start, and writes again. The life a spinner would show, in the page's own hand. Draw phase
 * only; no frame clock at all when [active] is false or motion is reduced (the caller's static
 * accent then carries "running").
 */
@Composable
internal fun Modifier.inkUnderway(active: Boolean, color: Color, inset: Dp = 12.dp): Modifier {
    val reduced by rememberReducedMotion()
    if (!active || reduced) return this
    val t = rememberInfiniteTransition(label = "inkUnderway")
    val phase = t.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Restart),
        label = "inkUnderwayPhase",
    )
    return drawBehind {
        val p = phase.value
        // The head writes across in the first 60%; the tail follows from 40% and lifts it off.
        val head = KeryxMotion.arcane.transform((p / 0.6f).coerceIn(0f, 1f))
        val tail = KeryxMotion.arcane.transform(((p - 0.4f) / 0.6f).coerceIn(0f, 1f))
        if (head <= tail) return@drawBehind
        val l = inset.toPx()
        val r = size.width - inset.toPx()
        if (r <= l) return@drawBehind
        val y = size.height - 2.dp.toPx()
        var x0 = l + (r - l) * tail
        var x1 = l + (r - l) * head
        if (layoutDirection == LayoutDirection.Rtl) {
            val a = size.width - x1
            x1 = size.width - x0
            x0 = a
        }
        drawLine(color, Offset(x0, y), Offset(x1, y), strokeWidth = 1.dp.toPx(), cap = StrokeCap.Round)
    }
}

/**
 * The chosen answer pressed like a wax seal: one beat down on [KeryxMotion.leave] and back up on
 * [KeryxMotion.settle] while its [ink] fills the [shape]. Plays once each time [stamped] turns
 * true; under reduced motion only the fill lands. Place it after the surface's clip.
 */
@Composable
internal fun Modifier.stampPress(stamped: Boolean, ink: Color, shape: Shape): Modifier {
    val reduced by rememberReducedMotion()
    val press = remember { Animatable(0f) }
    val fill = remember { Animatable(0f) }
    LaunchedEffect(stamped) {
        if (!stamped) {
            press.snapTo(0f)
            fill.animateTo(0f, KeryxMotion.leave)
            return@LaunchedEffect
        }
        if (reduced) {
            fill.snapTo(1f)
            return@LaunchedEffect
        }
        launch { fill.animateTo(1f, KeryxMotion.settle) }
        press.animateTo(1f, KeryxMotion.leave)
        press.animateTo(0f, KeryxMotion.settle)
    }
    return graphicsLayer {
        val s = 1f - STAMP_DEPTH * press.value
        scaleX = s
        scaleY = s
    }.drawBehind {
        val f = fill.value.coerceIn(0f, 1f)
        if (f > 0f) drawOutline(shape.createOutline(size, layoutDirection, this), ink.copy(alpha = ink.alpha * 0.16f * f))
    }
}

/** How far a stamped answer presses in: deeper than a tap's sink, so it reads as a commitment. */
private const val STAMP_DEPTH = 0.08f
