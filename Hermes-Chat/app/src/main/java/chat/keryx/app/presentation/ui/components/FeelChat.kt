package chat.keryx.app.presentation.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * The chat's feel helpers (3.2, docs/FEEL.md): what the transcript and the composer need on top
 * of the shared vocabulary in KeryxDesign.kt, built only from [KeryxMotion]'s springs.
 *
 * The one rule they all keep: only what is new THIS moment moves. A row scrolled back into view,
 * a page of history, a room reopened: those are already there, and they arrive still.
 */

/** [KeryxMotion.glide] for layout sizes: a box growing with what it holds (the composer's draft). */
val KeryxGlideSize: FiniteAnimationSpec<IntSize> =
    spring(KeryxMotion.glide.dampingRatio, KeryxMotion.glide.stiffness) // feel: KeryxMotion.glide, IntSize-typed

/**
 * Which transcript things this process has already shown, so an arrival plays once: the first
 * time a live thing is seen, never again when it is scrolled back into view or its room reopens.
 * Bounded; the oldest ids fall out first.
 */
internal object ChatArrivals {
    private const val CAP = 512
    private val seen = object : LinkedHashMap<String, Boolean>(64, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean = size > CAP
    }

    /** True the first time [id] is asked about, false after. */
    fun firstSight(id: String): Boolean = synchronized(seen) { seen.put(id, true) == null }

    /** How close to now a thing's own time must be for it to count as arriving, not as history. */
    const val FRESH_MS = 20_000L
}

/**
 * True when the thing with [id], stamped [timestamp], is arriving now: stamped within
 * [ChatArrivals.FRESH_MS] of the clock and never shown before. History and re-shown rows are false.
 */
@Composable
internal fun rememberFreshArrival(id: String, timestamp: Long): Boolean = remember(id) {
    timestamp > 0L &&
        kotlin.math.abs(System.currentTimeMillis() - timestamp) <= ChatArrivals.FRESH_MS &&
        ChatArrivals.firstSight(id)
}

/**
 * New content's quiet arrival: when [fresh], the row rises the last few dp into its place on
 * [KeryxMotion.settle]. Drawn in the layer only, so the list's layout (and tail-follow) never sees
 * it. Rows that are not fresh, and everything under reduced motion, are untouched.
 */
@Composable
fun Modifier.keryxArrival(fresh: Boolean, rise: Dp = 8.dp): Modifier {
    if (!fresh) return this
    val reduced by rememberReducedMotion()
    if (reduced) return this
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) { p.animateTo(1f, KeryxMotion.settle) }
    val risePx = with(LocalDensity.current) { rise.toPx() }
    return graphicsLayer { translationY = (1f - p.value) * risePx }
}

/**
 * A chip appearing as itself, once: on its first composition it pops from [KeryxMotion]'s pop
 * scale on [KeryxMotion.settle]. Still under reduced motion.
 */
@Composable
fun Modifier.keryxPopOnce(): Modifier {
    val reduced by rememberReducedMotion()
    if (reduced) return this
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) { p.animateTo(1f, KeryxMotion.settle) }
    return graphicsLayer {
        val t = p.value
        val s = POP_FROM + (1f - POP_FROM) * t
        scaleX = s; scaleY = s
        alpha = t.coerceIn(0f, 1f)
    }
}

/** keryxPop's starting scale, for the one-shot pop above. */
private const val POP_FROM = 0.86f

/**
 * Ink drawing itself (a divider's hairline): progress 0 → 1 on [KeryxMotion.glide] when [fresh],
 * so the line lands without overshooting the label it runs into. Already 1 when not fresh or
 * under reduced motion. Read the returned lambda in the draw phase ([inkStroke]).
 */
@Composable
fun rememberInkDraw(fresh: Boolean): () -> Float {
    val reduced by rememberReducedMotion()
    val p = remember { Animatable(if (fresh && !reduced) 0f else 1f) }
    LaunchedEffect(Unit) { if (p.value < 1f) p.animateTo(1f, KeryxMotion.glide) }
    LaunchedEffect(reduced) { if (reduced && p.value < 1f) p.snapTo(1f) }
    return remember(p) { { p.value } }
}

/**
 * One half of a divider's hairline drawn by [progress]: it grows from the end nearest the centre
 * (the label) outward. [leading] is the half laid out first in the row, whose centre side is its
 * end — the right in a left-to-right language, the left in a right-to-left one.
 */
@Composable
fun Modifier.inkStroke(progress: () -> Float, leading: Boolean): Modifier {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val origin = if (leading != rtl) InkFromRight else InkFromLeft
    return graphicsLayer {
        scaleX = progress()
        transformOrigin = origin
    }
}

private val InkFromRight = TransformOrigin(1f, 0.5f)
private val InkFromLeft = TransformOrigin(0f, 0.5f)
