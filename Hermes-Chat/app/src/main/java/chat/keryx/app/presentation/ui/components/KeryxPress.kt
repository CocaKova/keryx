package chat.keryx.app.presentation.ui.components

import android.view.View
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.lang.ref.WeakReference

/**
 * What was just pressed, so whatever it opens can grow out of it (3.1).
 *
 * One general mechanism instead of an origin wired into every button. The app root notes every
 * finger-down on the Initial pass and consumes nothing, so each control behaves exactly as
 * before. When a place or page opens within [FRESH_MS] of a press, [pressedBounds] asks the
 * semantics tree which clickable thing sat under that finger (the topmost one) and the open
 * grows out of that thing's own rectangle. The lookup runs only when something opens, never
 * per touch, so scrolling pays nothing for it.
 *
 * Opens nobody pressed for (a deep link, the tour, a notification) find no fresh press and keep
 * their old arrival. Window coordinates throughout.
 */
object KeryxPress {
    private const val FRESH_MS = 900L

    @Volatile private var point: Offset? = null
    @Volatile private var at = 0L
    private var root: WeakReference<View>? = null

    internal fun record(view: View, windowPoint: Offset) {
        if (root?.get() !== view) root = WeakReference(view)
        point = windowPoint
        at = android.os.SystemClock.uptimeMillis()
    }

    /** The bounds of the clickable thing the fresh press landed on, or null. */
    fun pressedBounds(): Rect? {
        val p = point?.takeIf { android.os.SystemClock.uptimeMillis() - at <= FRESH_MS } ?: return null
        val owner = (root?.get() as? androidx.compose.ui.platform.ViewRootForTest)?.semanticsOwner ?: return null
        return runCatching {
            // Preorder walk: later nodes draw over earlier ones, so the LAST clickable under the
            // finger is the one on top — a row in an open place, not the chat button beneath it.
            var hit: Rect? = null
            fun walk(n: SemanticsNode) {
                val b = n.boundsInWindow
                if (!b.contains(p)) return
                if (n.config.contains(SemanticsActions.OnClick) && b.width > 1f && b.height > 1f) hit = b
                n.children.forEach(::walk)
            }
            walk(owner.rootSemanticsNode)
            // A whole-screen tap catcher is not a thing anyone pressed: grow from the finger.
            hit?.takeIf { it.width * it.height < 0.6f * (owner.rootSemanticsNode.boundsInWindow.let { r -> r.width * r.height }) }
                ?: Rect(p.x - 40f, p.y - 40f, p.x + 40f, p.y + 40f)
        }.getOrNull()
    }
}

/** At the app root: note every press for [KeryxPress]. Observes only; consumes nothing. */
fun Modifier.trackKeryxPress(): Modifier = composed {
    val view = LocalView.current
    val offset = remember { floatArrayOf(0f, 0f) }
    this
        .onGloballyPositioned { val p = it.positionInWindow(); offset[0] = p.x; offset[1] = p.y }
        .pointerInput(view) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                KeryxPress.record(view, Offset(down.position.x + offset[0], down.position.y + offset[1]))
            }
        }
}

/** The grow's timing: unhurried, with Material's emphasized curves — in decelerates, and out settles onto where it came from. */
object RevealMotion {
    val open: TweenSpec<Float> = tween(560, easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f))
    // 3.2: the way home decelerates onto its row. The old curve held the page nearly whole and
    // dropped it in the last frames, so the fold was never seen arriving.
    val close: TweenSpec<Float> = tween(380, easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f))
}

/** A rounded rectangle somewhere inside the layer — the container's edge mid-flight. */
private class RevealShape(private val rect: Rect, private val radius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(rect, CornerRadius(radius)))
}

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

/**
 * Whether a [containerReveal] at progress [g] (last frame [last]) is on its way home. A drop
 * starts the close; once closing it stays closing until it lands at 0 or is back whole at 1, so a
 * back-scrub that wobbles forward for a frame never flips to the opening curve (a flicker).
 */
internal fun revealClosing(last: Float, g: Float, closing: Boolean): Boolean = when {
    g <= 0f || g >= 1f -> false
    g < last - 0.0005f -> true
    else -> closing
}

/** 0 below [a], 1 above [b], an S-curve between: soft starts and soft landings for fades. */
private fun smooth(a: Float, b: Float, x: Float): Float {
    val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/**
 * The container transform: at [progress] 0 the page is the pressed thing ([from], window
 * coordinates); by 1 it has bloomed out to the whole page. Back runs it the other way and the page
 * folds into what opened it.
 *
 * What keeps it from reading as "a rectangle growing" (3.1, found on a device):
 *  - no hard box on the first frame: the container's colour fades in WITH the content, so the
 *    thing you pressed seems to brighten into the page rather than be covered by a box;
 *  - the shape is never a sharp rectangle mid-flight: the corners swell while it travels (pill-
 *    round while small, soft while large) and only square off as it lands;
 *  - arc motion: width runs ahead of height, so the edges sweep out on a curve instead of sliding
 *    in straight lines.
 *
 * Cheap on purpose: one clip outline and alpha-modulated layers — no offscreen buffer, no blur,
 * no shadow (shadows were where the draw time went on the device).
 */
fun Modifier.containerReveal(
    progress: () -> Float,
    from: Rect,
    hostAt: () -> Offset,
    surface: Color,
    cornerPx: Float,
): Modifier = composed {
    // Which way it is going, read off the progress itself so no caller has to say. The way home
    // (3.2) must stay solid until it has folded down onto what opened it: fading on the opening
    // curve, the page was gone while still half the screen wide, and never met its row.
    // Once closing, it stays closing until it lands (0) or is back whole (1): a back-scrub that
    // wobbles forward for a frame must not flip to the opening curve, which flickers the page.
    val way = remember { floatArrayOf(0f, 0f) } // [last progress, 1 when closing]
    this
    .graphicsLayer {
        val g = progress().coerceIn(0f, 1f)
        way[1] = if (revealClosing(way[0], g, way[1] == 1f)) 1f else 0f
        way[0] = g
        val h = hostAt()
        // Arc motion: the horizontal edges lead, the vertical ones follow.
        val gx = 1f - (1f - g) * (1f - g)          // ease-out: quick to widen
        val gy = g * g * (3f - 2f * g)              // S-curve: slower to grow tall
        val r = Rect(
            lerp(from.left - h.x, 0f, gx),
            lerp(from.top - h.y, 0f, gy),
            lerp(from.right - h.x, size.width, gx),
            lerp(from.bottom - h.y, size.height, gy),
        )
        // Round while it travels: half the short side while small (a pill), capped at a soft
        // large radius mid-flight, easing to square only over the last stretch of the landing.
        val swell = minOf(r.width, r.height) / 2f
        val travel = minOf(swell, cornerPx * 3f)
        val radius = lerp(maxOf(cornerPx, travel), 0f, smooth(0.7f, 1f, g))
        shape = RevealShape(r, radius)
        clip = true
    }
    // The container fades in with the content: no solid box on the first frames.
    .drawBehind { drawRect(surface, alpha = if (way[1] == 1f) smooth(0f, 0.08f, progress()) else smooth(0f, 0.45f, progress())) }
    .graphicsLayer {
        val g = progress().coerceIn(0f, 1f)
        val h = hostAt()
        alpha = if (way[1] == 1f) smooth(0f, 0.08f, g) else smooth(0.12f, 0.6f, g)
        val s = lerp(0.92f, 1f, g)
        scaleX = s
        scaleY = s
        if (size.width > 0f && size.height > 0f) {
            transformOrigin = TransformOrigin(
                ((from.center.x - h.x) / size.width).coerceIn(0f, 1f),
                ((from.center.y - h.y) / size.height).coerceIn(0f, 1f),
            )
        }
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }
}

/** The floor under a blooming place: dims a little as the place comes forward. */
fun Modifier.revealScrim(progress: () -> Float): Modifier =
    drawBehind { drawRect(Color.Black, alpha = 0.28f * smooth(0f, 1f, progress())) }

/** What a page left behind does while another opens over it: settles back a touch and dims. */
fun Modifier.recede(progress: () -> Float): Modifier = graphicsLayer {
    val g = progress().coerceIn(0f, 1f)
    val s = lerp(0.95f, 1f, g)
    scaleX = s
    scaleY = s
    alpha = lerp(0.25f, 1f, g)
    compositingStrategy = CompositingStrategy.ModulateAlpha
}

/**
 * One page host's memory for the reveal: its own bounds in the window, and the rectangle the open
 * deeper page came from, so the way home folds into the same row.
 */
class GrowPages internal constructor() {
    private val at = floatArrayOf(0f, 0f)
    private var size = Size.Zero
    // State, so a page reading [origin] hears the phone turn (the activity keeps itself on rotation).
    private var width by mutableFloatStateOf(0f)
    private var noted: Rect? = null
    private var notedWidth = 0f

    /** Where the open deeper page came from (window coordinates), or null once the host has
     *  changed width since: after a turn that rectangle is somewhere else, so the page leaves the
     *  plain way instead of folding into it. */
    val origin: Rect?
        get() = noted?.takeIf { notedWidth == 0f || notedWidth == width }

    val hostAt: () -> Offset = { Offset(at[0], at[1]) }

    fun track(modifier: Modifier): Modifier = modifier.onGloballyPositioned {
        val p = it.positionInWindow()
        at[0] = p.x; at[1] = p.y
        size = Size(it.size.width.toFloat(), it.size.height.toFloat())
        width = size.width
    }

    /** AnimatedContent's spec: the pages animate themselves ([pageReveal]); this only keeps the
     *  leaving page above the returning one on the way home, and notes where a deeper page came from. */
    fun transition(deeper: Boolean): ContentTransform {
        if (deeper) {
            notedWidth = size.width
            noted = KeryxPress.pressedBounds()
                ?: Rect(at[0] + size.width / 2 - 40f, at[1] + size.height / 3 - 40f, at[0] + size.width / 2 + 40f, at[1] + size.height / 3 + 40f)
        }
        return (EnterTransition.None togetherWith ExitTransition.None).apply {
            if (!deeper) targetContentZIndex = -1f
        }
    }
}

@Composable
fun rememberGrowPages(): GrowPages = remember { GrowPages() }

/** 0 → 1 as this AnimatedContent page arrives, 1 → 0 as it leaves, on [RevealMotion]'s timing. */
@Composable
fun AnimatedVisibilityScope.revealProgress(): State<Float> =
    transition.animateFloat(
        transitionSpec = { if (targetState == EnterExitState.Visible) RevealMotion.open else RevealMotion.close },
        label = "reveal",
    ) { if (it == EnterExitState.Visible) 1f else 0f }

/**
 * The modifier for one page of a page host: the deeper page ([isDeeper]) opens out of what was
 * pressed, the landing recedes under it. Reduced motion: a plain cross-fade.
 */
@Composable
fun AnimatedVisibilityScope.pageReveal(
    pages: GrowPages,
    isDeeper: Boolean,
    reduced: Boolean,
    surface: Color,
): Modifier {
    val p = revealProgress()
    val cornerPx = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.unit.Dp(18f).toPx() }
    val origin = pages.origin
    return when {
        reduced -> Modifier.graphicsLayer { alpha = p.value }
        isDeeper && origin != null -> Modifier.containerReveal({ p.value }, origin, pages.hostAt, surface, cornerPx)
        else -> Modifier.recede { p.value }
    }
}
