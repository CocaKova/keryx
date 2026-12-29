package chat.keryx.app.presentation.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import chat.keryx.app.presentation.LinkHealth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * The signature moments of three places (3.2, docs/FEEL.md): Settings (switches snap, a theme
 * change spreads from the finger, a page's groups arrive in turn), Schedule (a running job has a
 * pulse, a job can be flicked sideways to pause it) and Connection (the gateway's health as a
 * heartbeat). Crafted marks only: hairlines, ink and clean edges, no glow, blur or gradient.
 * Every flourish here stills under Reduce motion and keeps the state it shows.
 */

private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

// --- Connection: the heartbeat ------------------------------------------------------------------

/**
 * When the link's heart beats inside one [CYCLE_MS] sweep, and how hard. A healthy link beats
 * evenly and slowly, a link carrying tokens a little quicker, a link still being checked unevenly,
 * and a dead one not at all (null).
 */
private class BeatPattern(val onsets: FloatArray, val amps: FloatArray)

private const val CYCLE_MS = 3_200

private val STEADY = BeatPattern(floatArrayOf(0f, 1_600f), floatArrayOf(1f, 1f))
private val QUICK = BeatPattern(floatArrayOf(0f, 800f, 1_600f, 2_400f), floatArrayOf(1f, 1f, 1f, 1f))
private val UNEVEN = BeatPattern(floatArrayOf(0f, 460f, 1_520f, 2_260f), floatArrayOf(0.9f, 0.45f, 0.7f, 0.3f))

private fun patternOf(health: LinkHealth): BeatPattern? = when (health) {
    LinkHealth.LIVE -> QUICK
    LinkHealth.OK -> STEADY
    LinkHealth.UNKNOWN -> UNEVEN
    LinkHealth.OFF, LinkHealth.UNREACHABLE -> null
}

/** Milliseconds since [onset], wrapped into the cycle. */
private fun since(t: Float, onset: Float): Float {
    val d = (t - onset) % CYCLE_MS
    return if (d < 0f) d + CYCLE_MS else d
}

/** One beat as a pulse line draws it: a small dip, the spike, the fall below, and a low swell. */
private fun trace(dt: Float): Float = when {
    dt < 40f -> -0.18f * (dt / 40f)
    dt < 80f -> mix(-0.18f, 1f, (dt - 40f) / 40f)
    dt < 120f -> mix(1f, -0.4f, (dt - 80f) / 40f)
    dt < 160f -> mix(-0.4f, 0f, (dt - 120f) / 40f)
    dt in 240f..420f -> 0.22f * sin(PI.toFloat() * (dt - 240f) / 180f)
    else -> 0f
}

/** One beat as a dot feels it: lub, then a softer dub. */
private fun thump(dt: Float): Float = when {
    dt < 140f -> sin(PI.toFloat() * dt / 140f)
    dt in 200f..320f -> 0.6f * sin(PI.toFloat() * (dt - 200f) / 120f)
    else -> 0f
}

private fun BeatPattern.line(t: Float): Float {
    var s = 0f
    for (i in onsets.indices) s += amps[i] * trace(since(t, onsets[i]))
    return s
}

private fun BeatPattern.pulse(t: Float): Float {
    var s = 0f
    for (i in onsets.indices) s += amps[i] * thump(since(t, onsets[i]))
    return s
}

/**
 * The heart's clock, in milliseconds through the cycle, or null when it should be still: a
 * dead link, Reduce motion, or [beating] false. A loop, so a timed repeat is right here.
 */
@Composable
private fun rememberHeartClock(beating: Boolean): State<Float>? {
    val reduced by rememberReducedMotion()
    if (!beating || reduced) return null
    return rememberInfiniteTransition(label = "heart").animateFloat(
        initialValue = 0f,
        targetValue = CYCLE_MS.toFloat(),
        animationSpec = infiniteRepeatable(tween(CYCLE_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "heartClock",
    )
}

/**
 * The link's health as a dot that beats (3.2 Connection): even and slow while the link is good,
 * quicker while tokens flow, unevenly while it is still being checked, and still when it is dead.
 * [beating] false holds it still whatever the health (a surface that never leaves the screen).
 */
@Composable
internal fun LinkHeartDot(health: LinkHealth, color: Color, size: Dp = 8.dp, beating: Boolean = true) {
    val pattern = patternOf(health)
    val clock = key(pattern) { rememberHeartClock(beating && pattern != null) }
    Box(
        Modifier
            .size(size)
            .graphicsLayer {
                val t = clock?.value
                if (t != null && pattern != null) {
                    val s = 1f + 0.32f * pattern.pulse(t)
                    scaleX = s; scaleY = s
                }
            }
            .clip(CircleShape)
            .drawBehind { drawRect(color) },
    )
}

/**
 * The link's health as a pulse line (3.2 Connection): ink that draws itself left to right, one
 * sweep per cycle, the old trace fading ahead of the pen. A dead link is a flat, still line.
 * Under Reduce motion the trace is drawn whole and holds still. The line says its health to a
 * screen reader in words.
 */
@Composable
internal fun LinkHeartbeatLine(health: LinkHealth, color: Color, modifier: Modifier = Modifier) {
    val pattern = patternOf(health)
    val clock = key(pattern) { rememberHeartClock(pattern != null) }
    val label = linkHealthLabel(health)
    Spacer(
        modifier
            .semantics { contentDescription = label }
            .drawWithCache {
                val stroke = 1.5.dp.toPx()
                val mid = size.height * 0.62f
                val amp = size.height * 0.55f
                onDrawBehind {
                    if (pattern == null) {
                        drawLine(color.copy(alpha = color.alpha * 0.6f), Offset(0f, mid), Offset(size.width, mid), stroke)
                        return@onDrawBehind
                    }
                    val pen = clock?.value?.div(CYCLE_MS)
                    var px = 0f
                    var py = mid - amp * pattern.line(0f)
                    for (i in 1..TRACE_STEPS) {
                        val f = i / TRACE_STEPS.toFloat()
                        val x = f * size.width
                        val y = mid - amp * pattern.line(f * CYCLE_MS)
                        val a = if (pen == null) 0.9f else {
                            // How long ago, as a share of a sweep, the pen passed here.
                            val age = ((pen - f) % 1f + 1f) % 1f
                            if (age > 0.94f) 0f else 1f - 0.7f * age
                        }
                        if (a > 0f) drawLine(color.copy(alpha = color.alpha * a), Offset(px, py), Offset(x, y), stroke)
                        px = x; py = y
                    }
                }
            },
    )
}

private const val TRACE_STEPS = 96

// --- Schedule: the running job's pulse ----------------------------------------------------------

private const val PULSE_MS = 1_800

/**
 * A running job's pulse (3.2 Schedule): two hairline ink rings, a heartbeat apart, widen from
 * the mark's edge by [reach] and thin out, then rest. Drawn only while [active], and only while
 * the mark is composed (a row scrolled away stops it). Still under Reduce motion.
 */
@Composable
internal fun Modifier.inkPulse(active: Boolean, color: Color, reach: Dp = 6.dp): Modifier {
    val reduced by rememberReducedMotion()
    if (!active || reduced) return this
    val t = rememberInfiniteTransition(label = "inkPulse").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(PULSE_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "inkPulseT",
    )
    return this.drawWithCache {
        val stroke = Stroke(1.dp.toPx())
        val base = size.minDimension / 2f
        val out = reach.toPx()
        onDrawBehind {
            val p = t.value
            for (k in 0..1) {
                // Each ring lives for the first 45% of its own beat; the second starts 16% later.
                val q = (p - 0.16f * k) / 0.45f
                if (q <= 0f || q >= 1f) continue
                val ease = 1f - (1f - q) * (1f - q)
                drawCircle(
                    color,
                    radius = base + out * ease,
                    center = center,
                    alpha = (if (k == 0) 0.6f else 0.4f) * (1f - q),
                    style = stroke,
                )
            }
        }
    }
}

/**
 * A row you can flick sideways (3.2 Schedule). It follows the finger 1:1; let go past a third of
 * its width (or flung) and [onCommit] runs with a commit tick, then it springs home either way.
 * Behind it, on the side it uncovers, [glyph] inks in as the drag nears the commit point.
 */
@Composable
internal fun FlickRow(
    enabled: Boolean,
    glyph: ImageVector,
    tint: Color,
    onCommit: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalKeryxHaptics.current
    val reduced by rememberReducedMotion()
    val offset = remember { Animatable(0f) }
    var width by remember { mutableStateOf(1) }
    val flingPx = with(androidx.compose.ui.platform.LocalDensity.current) { FLICK_FLING.toPx() }
    val minPx = with(androidx.compose.ui.platform.LocalDensity.current) { KeryxSpacing.xl.toPx() }
    // The finger's position is tracked synchronously: snaps are queued coroutines, so reading
    // offset.value at release could miss the last deltas, and a snap landing after the settle
    // started would cancel it and leave the row stuck off-centre.
    var x by remember { mutableFloatStateOf(0f) }
    val drag = rememberDraggableState { dx -> x += dx; val to = x; scope.launch { offset.snapTo(to) } }
    // The glyph the drag started with, held until the row is home: a commit flips the caller's
    // state at once, and the icon behind the springing row must not turn into the opposite action.
    var heldGlyph by remember { mutableStateOf<ImageVector?>(null) }
    val shownGlyph = heldGlyph ?: glyph
    val commitAt = { width / 3f }
    Box(modifier.onSizeChanged { width = max(1, it.width) }) {
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { alpha = (offset.value / commitAt()).coerceIn(0f, 1f) },
            contentAlignment = AbsoluteAlignment.CenterLeft,
        ) {
            Icon(shownGlyph, contentDescription = null, tint = tint, modifier = Modifier.padding(start = KeryxSpacing.l).size(20.dp))
        }
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { alpha = (-offset.value / commitAt()).coerceIn(0f, 1f) },
            contentAlignment = AbsoluteAlignment.CenterRight,
        ) {
            Icon(shownGlyph, contentDescription = null, tint = tint, modifier = Modifier.padding(end = KeryxSpacing.l).size(20.dp))
        }
        Box(
            Modifier
                .fillMaxWidth()
                .graphicsLayer { translationX = offset.value }
                .draggable(
                    state = drag,
                    orientation = Orientation.Horizontal,
                    enabled = enabled,
                    onDragStarted = { x = offset.value; heldGlyph = glyph },
                    onDragStopped = { velocity ->
                        val at = x
                        x = 0f
                        val flung = abs(velocity) > flingPx && abs(at) > minPx && (velocity > 0f) == (at > 0f)
                        if (abs(at) > commitAt() || flung) {
                            haptics.commit()
                            onCommit()
                        }
                        // Launched on the same scope as the snaps, so it queues behind any still pending.
                        scope.launch {
                            if (reduced) offset.snapTo(0f) else offset.animateTo(0f, KeryxMotion.settle, initialVelocity = velocity)
                            // Home (a new drag cancels the settle and keeps the hold): show the new state.
                            heldGlyph = null
                        }
                    },
                ),
            content = content,
        )
    }
}

/** A release this fast (per second) counts as a flick even short of the commit point. */
private val FLICK_FLING = 1_200.dp

// --- Settings: the switch ------------------------------------------------------------------------

/**
 * The switch (3.2 Settings): Material's shape and colours, but the thumb travels on
 * [KeryxMotion.settle], so it snaps across with a touch of mass and a second tap mid-way turns it
 * around. The thumb swells while pressed, as Material's does. With [onCheckedChange] null it only
 * draws (a row that is itself the switch owns the toggle); pass the row's [interactionSource] so
 * the thumb swells when the row is pressed.
 */
@Composable
internal fun KeryxSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    interactionSource: MutableInteractionSource? = null,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val reduced by rememberReducedMotion()
    val pressed by source.collectIsPressedAsState()
    val travel = remember { Animatable(if (checked) 1f else 0f) }
    LaunchedEffect(checked, reduced) {
        val to = if (checked) 1f else 0f
        if (reduced) travel.snapTo(to) else travel.animateTo(to, KeryxMotion.settle)
    }
    val swell by animateFloatAsState(if (pressed && !reduced) 1f else 0f, KeryxMotion.settle, label = "switchSwell")
    val cs = MaterialTheme.colorScheme
    val trackOn = cs.primary
    val trackOff = cs.surfaceContainerHighest
    val edge = cs.outline
    val thumbOn = cs.onPrimary
    val thumbOff = cs.outline
    val toggle = if (onCheckedChange != null) {
        Modifier
            .minimumInteractiveComponentSize()
            .toggleable(
                value = checked,
                interactionSource = source,
                indication = ripple(bounded = false, radius = 20.dp),
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
    } else Modifier
    Box(modifier.then(toggle), contentAlignment = Alignment.Center) {
        Spacer(
            Modifier
                .size(width = 52.dp, height = 32.dp)
                .drawWithCache {
                    val line = 2.dp.toPx()
                    val outline = Stroke(line)
                    val r = size.height / 2f
                    val off = 16.dp.toPx()
                    val on = 24.dp.toPx()
                    val held = 28.dp.toPx()
                    val startX = 16.dp.toPx()
                    val endX = size.width - 16.dp.toPx()
                    onDrawBehind {
                        val t = travel.value
                        val c = t.coerceIn(0f, 1f)
                        drawRoundRect(lerp(trackOff, trackOn, c), cornerRadius = CornerRadius(r))
                        if (c < 1f) drawRoundRect(
                            edge.copy(alpha = edge.alpha * (1f - c)),
                            topLeft = Offset(line / 2f, line / 2f),
                            size = Size(size.width - line, size.height - line),
                            cornerRadius = CornerRadius(r - line / 2f),
                            style = outline,
                        )
                        val d = mix(mix(off, on, c), held, swell)
                        drawCircle(lerp(thumbOff, thumbOn, c), radius = d / 2f, center = Offset(mix(startX, endX, t), r))
                    }
                },
        )
    }
}

// --- Settings: a theme change spreads from the finger --------------------------------------------

/**
 * The look of a page, changing (3.2 Settings). [reveal] photographs the page as it is, makes the
 * change, then lets the new colours spread from what was pressed as a clean-edged circle with a
 * hairline of ink at its rim, over the photograph of the old. Under Reduce motion the old simply
 * fades. The app root wears [inkReveal] ([LocalRootInkReveal]), so the whole window changes under one
 * circle; a page hosts its own only when no root reveal is provided.
 */
@Stable
internal class InkReveal internal constructor(
    private val scope: CoroutineScope,
    internal val live: GraphicsLayer,
) {
    internal var frame by mutableStateOf<ImageBitmap?>(null)
    internal val progress = Animatable(1f)
    internal var origin = Offset.Zero
    internal var hostAt = Offset.Zero
    internal var reduced = false
    private var job: Job? = null
    private var generation = 0

    fun reveal(change: () -> Unit) {
        if (live.size == IntSize.Zero) { change(); return }
        val from = KeryxPress.pressedBounds()
        val gen = ++generation
        job?.cancel()
        job = scope.launch {
            try {
                val photo = runCatching { live.toImageBitmap() }.getOrNull()
                if (photo == null) { change(); return@launch }
                origin = from?.center?.minus(hostAt) ?: Offset(live.size.width / 2f, live.size.height / 2f)
                progress.snapTo(0f)
                frame = photo
                change()
                if (reduced) {
                    // feel: an alpha-only fade, the reduced-motion stand-in for the spread
                    progress.animateTo(1f, tween(REDUCED_FADE_MS, easing = KeryxMotion.arcane))
                } else {
                    progress.animateTo(1f, KeryxMotion.settle)
                }
            } finally {
                if (generation == gen) frame = null
            }
        }
    }
}

private const val REDUCED_FADE_MS = 240

@Composable
internal fun rememberInkReveal(): InkReveal {
    val scope = rememberCoroutineScope()
    val live = rememberGraphicsLayer()
    val reduced by rememberReducedMotion()
    val reveal = remember(scope, live) { InkReveal(scope, live) }
    SideEffect { reveal.reduced = reduced }
    return reveal
}

/** The page an [InkReveal] plays on, for the controls inside it that change the look. */
internal val LocalInkReveal = staticCompositionLocalOf<InkReveal?> { null }

/**
 * The app-wide [InkReveal] (3.2 continuity): hosted on the root surface, so a new theme or palette
 * spreads over the whole app, the open page and everything around it, from what was pressed.
 * Null outside the main window (lock screen previews, widgets), where pages fall back to their own.
 */
internal val LocalRootInkReveal = staticCompositionLocalOf<InkReveal?> { null }

/** Runs [change] through the page's [InkReveal] when there is one, else at once. */
internal fun InkReveal?.change(change: () -> Unit) {
    if (this == null) change() else reveal(change)
}

internal fun Modifier.inkReveal(reveal: InkReveal, ink: Color): Modifier = this
    .onGloballyPositioned { reveal.hostAt = it.positionInWindow() }
    .drawWithCache {
        val hole = Path()
        val rim = Stroke(1.dp.toPx())
        onDrawWithContent {
            val live = reveal.live
            live.record { this@onDrawWithContent.drawContent() }
            drawLayer(live)
            val old = reveal.frame ?: return@onDrawWithContent
            val p = reveal.progress.value
            if (reveal.reduced) {
                drawImage(old, alpha = (1f - p).coerceIn(0f, 1f))
                return@onDrawWithContent
            }
            val o = reveal.origin
            val far = max(
                max(hypot(o.x, o.y), hypot(size.width - o.x, o.y)),
                max(hypot(o.x, size.height - o.y), hypot(size.width - o.x, size.height - o.y)),
            )
            val r = max(0f, p) * far
            hole.reset()
            hole.addOval(Rect(o, r))
            clipPath(hole, clipOp = ClipOp.Difference) { drawImage(old) }
            drawCircle(ink, radius = r, center = o, alpha = 0.45f * (1f - min(1f, p)).coerceAtLeast(0f), style = rim)
        }
    }

// --- Settings: a page's groups arrive in turn -----------------------------------------------------

/**
 * One page's arrival (3.2 Settings): the groups on a page that has just opened come in one after
 * another, each a short rise and a fade, once. A group that appears later (a switch that shows
 * more rows) is not part of the arrival and simply appears.
 */
internal class PageArrival internal constructor(private val bornAt: Long) {
    private var next = 0
    fun claim(): Int? =
        if (android.os.SystemClock.uptimeMillis() - bornAt > ARRIVAL_WINDOW_MS) null else next++
}

private const val ARRIVAL_WINDOW_MS = 400L
private const val ARRIVAL_STEP_MS = 40L
private const val ARRIVAL_MAX_STEPS = 6

internal val LocalPageArrival = staticCompositionLocalOf<PageArrival?> { null }

@Composable
internal fun rememberPageArrival(): PageArrival = remember { PageArrival(android.os.SystemClock.uptimeMillis()) }

@Composable
internal fun Modifier.keryxArrive(): Modifier {
    val arrival = LocalPageArrival.current ?: return this
    val reduced by rememberReducedMotion()
    val index = remember { arrival.claim() }
    if (index == null || reduced) return this
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(min(index, ARRIVAL_MAX_STEPS) * ARRIVAL_STEP_MS)
        shown.animateTo(1f, KeryxMotion.settle)
    }
    return this.graphicsLayer {
        val p = shown.value
        alpha = p.coerceIn(0f, 1f)
        translationY = (1f - p) * KeryxSpacing.s.toPx()
    }
}
