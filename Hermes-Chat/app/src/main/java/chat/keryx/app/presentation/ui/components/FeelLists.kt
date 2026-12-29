package chat.keryx.app.presentation.ui.components

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * List motion for the places you move between (3.2 feel pass): the drawer, the board, the
 * archive. Rows move instead of jumping, cards are dealt once, a face hops when you touch it.
 * Everything here is drawn in the layer (graphicsLayer) and stills under reduced motion.
 */
object KeryxListMotion {
    /**
     * [KeryxMotion.glide], offset-typed: the spring a lazy row rides to its new place when the
     * list reorders. The same stiffness and damping as the token, not a new tuning.
     */
    val glidePlacement: FiniteAnimationSpec<IntOffset> = SpringSpec(
        dampingRatio = KeryxMotion.glide.dampingRatio,
        stiffness = KeryxMotion.glide.stiffness,
        visibilityThreshold = IntOffset.VisibilityThreshold,
    )

    /** How far apart the cards of one deal land, and how many of them wait their turn. */
    internal const val STAGGER_MS = 36L
    internal const val MAX_STAGGERED = 8

    /** Cards that start within this window belong to the same deal. */
    internal const val BURST_WINDOW_MS = 240L
}

/**
 * A lazy row's arrival, departure and move (FEEL "Physical"): it fades in on [KeryxMotion.settle],
 * glides to a new place on [KeryxMotion.glide] and fades out on [KeryxMotion.leave]. Under
 * [reduced] motion the row still fades but takes its new place at once.
 */
fun LazyItemScope.keryxItem(reduced: Boolean): Modifier = Modifier.animateItem(
    fadeInSpec = KeryxMotion.settle,
    placementSpec = if (reduced) null else KeryxListMotion.glidePlacement,
    fadeOutSpec = KeryxMotion.leave,
)

/**
 * One deal of cards (the board's signature moment): which keys have already landed, so a card
 * is dealt once and not again when it scrolls back into view, and the running stagger of the
 * deal in progress. Remember one per list content (a board, a project).
 */
@Stable
class KeryxDeal internal constructor() {
    internal val dealt = HashSet<Any>()
    private var burstStart = 0L
    private var burstCount = 0

    /** The wait before the next card of the current deal; a new deal starts after a pause. */
    internal fun nextDelay(now: Long): Long {
        if (now - burstStart > KeryxListMotion.BURST_WINDOW_MS) {
            burstStart = now
            burstCount = 0
        }
        val wait = burstCount.coerceAtMost(KeryxListMotion.MAX_STAGGERED) * KeryxListMotion.STAGGER_MS
        burstCount++
        return wait
    }
}

/** A fresh [KeryxDeal] whenever [key] changes (another board, another project). */
@Composable
fun rememberKeryxDeal(key: Any? = Unit): KeryxDeal = remember(key) { KeryxDeal() }

/**
 * A card dealt into place: it arrives from ([fromX], [fromY]) and fades in on a
 * [KeryxMotion.settle] spring, a few tens of milliseconds after the card before it. Each [key]
 * is dealt once per [deal]; a card already dealt (scrolled back into view, the list re-filtered)
 * simply stands there. Under [reduced] motion nothing moves.
 */
@Composable
fun Modifier.keryxDealt(
    deal: KeryxDeal,
    key: Any,
    reduced: Boolean,
    fromX: Dp = 0.dp,
    fromY: Dp = KeryxSpacing.m,
): Modifier {
    val p = remember(deal, key) { Animatable(if (reduced || key in deal.dealt) 1f else 0f) }
    LaunchedEffect(deal, key) {
        deal.dealt += key
        if (p.value >= 1f) return@LaunchedEffect
        val wait = deal.nextDelay(SystemClock.uptimeMillis())
        if (wait > 0) delay(wait)
        p.animateTo(1f, KeryxMotion.settle)
    }
    return graphicsLayer {
        val v = p.value
        if (v != 1f) {
            alpha = v.coerceIn(0f, 1f)
            translationX = (1f - v) * fromX.toPx()
            translationY = (1f - v) * fromY.toPx()
        }
    }
}

/**
 * A face that answers a touch (Bots: "mascots react when tapped"): while [source] is pressed the
 * face hops a few dp off its feet on [KeryxMotion.leave] and lands back on [KeryxMotion.float],
 * a little give at the bottom. Drawn in the layer; still under reduced motion.
 */
@Composable
fun Modifier.keryxHopOnPress(source: InteractionSource, height: Dp = 4.dp): Modifier {
    val reduced by rememberReducedMotion()
    val hop = remember { Animatable(0f) }
    LaunchedEffect(source, reduced) {
        if (reduced) {
            hop.snapTo(0f)
            return@LaunchedEffect
        }
        source.interactions.collect { interaction ->
            if (interaction is PressInteraction.Press) launch {
                hop.animateTo(1f, KeryxMotion.leave)
                hop.animateTo(0f, KeryxMotion.float)
            }
        }
    }
    return graphicsLayer {
        val h = hop.value
        if (h != 0f) {
            transformOrigin = TransformOrigin(0.5f, 1f)
            translationY = -h * height.toPx()
            scaleX = 1f - 0.04f * h
            scaleY = 1f + 0.05f * h
        }
    }
}

/**
 * A selection mark that arrives as itself: the moment [selected] turns on, the thing pops from a
 * little smaller on [KeryxMotion.settle]. Not on first show, not when it turns off. Still under
 * reduced motion.
 */
@Composable
fun Modifier.keryxSelectPop(selected: Boolean): Modifier {
    val reduced by rememberReducedMotion()
    val scale = remember { Animatable(1f) }
    val was = remember { booleanArrayOf(selected) }
    LaunchedEffect(selected) {
        val turnedOn = selected && !was[0]
        was[0] = selected
        if (turnedOn && !reduced) {
            scale.snapTo(0.86f)
            scale.animateTo(1f, KeryxMotion.settle)
        }
    }
    return graphicsLayer {
        val s = scale.value
        if (s != 1f) {
            scaleX = s
            scaleY = s
        }
    }
}
