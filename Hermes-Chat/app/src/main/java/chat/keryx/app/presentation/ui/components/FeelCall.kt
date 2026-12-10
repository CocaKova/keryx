package chat.keryx.app.presentation.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/*
 * The Call's crafted pieces (3.2, docs/FEEL.md "Call: the mascot becomes an orb that answers
 * both voices"). Pen on paper, never glass: an astrolabe dial of hairline rings and tick marks
 * around the agent's face, a small four-point star that orbits while the agent thinks, and a few
 * ink motes drifting up the page. Everything here is drawn in the draw phase from State reads, so
 * a voice sample redraws one canvas and recomposes nothing.
 */

/** Ticks on the dial: one every five degrees, a long one every thirty. */
internal const val CALL_TICKS = 72

/**
 * The call's frame clock in seconds, for the dial's slow turn, the thinking star and the motes.
 * A loop, so it only runs while [running] (the call passes `!reduced`: up, and Reduce motion
 * off); stilled it holds at 0 and every flourish that reads it holds a still frame.
 */
@Composable
internal fun rememberCallClock(running: Boolean): State<Float> {
    val t = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(running) {
        if (!running) {
            t.floatValue = 0f
            return@LaunchedEffect
        }
        val start = withFrameNanos { it }
        while (isActive) {
            withFrameNanos { now -> t.floatValue = (now - start) / 1_000_000_000f }
        }
    }
    return t
}

/**
 * A voice level (0..1) carried on a spring instead of a timed smoothing: each sample retargets
 * [KeryxMotion.settle] from wherever the level is now, keeping its speed, so a word swells and
 * falls with momentum rather than stepping. Negative samples ("no meter") read as silence.
 * Reduce motion snaps to each sample: the orb still rides the voice, it just carries no mass.
 */
@Composable
internal fun rememberVoiceFollower(source: StateFlow<Float>, reduced: Boolean): Animatable<Float, AnimationVector1D> {
    val level = remember { Animatable(0f) }
    LaunchedEffect(source, reduced) {
        source.collect { raw ->
            val v = raw.coerceIn(0f, 1f)
            // A new coroutine per sample: animateTo reads the running velocity before it takes
            // over, so the follow keeps its momentum across samples.
            if (reduced) level.snapTo(v) else launch { level.animateTo(v, KeryxMotion.settle) }
        }
    }
    return level
}

/** Strokes, dash and a reusable path for the dial, built once per density: nothing per frame. */
internal class CallInk(density: Float) {
    val hair = Stroke(width = 1f * density)
    val tick = Stroke(width = 1.25f * density, cap = StrokeCap.Round)
    val dashed = Stroke(
        width = 1f * density,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f * density, 6f * density)),
    )
    val star = Path()
    val trail = Path()
    /** A fixed spread per tick, so a held vowel still moves the dial unevenly, like a real hand. */
    val jitter = FloatArray(CALL_TICKS).also { a ->
        val rnd = Random(11)
        for (i in a.indices) a[i] = rnd.nextFloat()
    }
}

@Composable
internal fun rememberCallInk(): CallInk {
    val density = LocalDensity.current.density
    return remember(density) { CallInk(density) }
}

// The four-point ink star is the app-wide `drawInkStar` (FeelWelcome.kt): one star everywhere.

/**
 * The astrolabe dial around the orb.
 *
 *  - [draw] 0..1: the ink drawing itself in. Both rings sweep round and the ticks follow the pen;
 *    run backwards it un-draws as the call leaves.
 *  - [you] 0..1: your voice. The outer ticks rise outward in ink.
 *  - [agent] 0..1: the agent's voice. Ticks inside the inner ring reach inward in [accent].
 *  - [think] 0..1: a small star orbits the outer ring trailing a thin constellation line.
 *  - [mute] 0..1: the outer ring breaks into a dashed line and the ticks lie down.
 *
 * [t] is the call clock (seconds); 0 holds a still frame.
 */
internal fun DrawScope.drawCallDial(
    ink: CallInk,
    radius: Float,
    draw: Float,
    t: Float,
    you: Float,
    agent: Float,
    think: Float,
    mute: Float,
    pen: Color,
    quiet: Color,
    accent: Color,
) {
    val d = draw.coerceIn(0f, 1f)
    if (d <= 0f) return
    val c = center
    val inner = radius * 0.86f
    val tau = 2f * PI.toFloat()
    val live = 1f - mute.coerceIn(0f, 1f)

    // The rings: the outer drawn clockwise from the top, the inner counter-clockwise from the
    // bottom, so the pen seems to work both ways round at once.
    val outerAlpha = quiet.alpha
    drawArc(
        quiet.copy(alpha = outerAlpha * live), startAngle = -90f, sweepAngle = 360f * d, useCenter = false,
        topLeft = c - Offset(radius, radius), size = Size(radius * 2f, radius * 2f), style = ink.hair,
    )
    if (mute > 0f) {
        drawArc(
            quiet.copy(alpha = outerAlpha * mute.coerceIn(0f, 1f)), startAngle = -90f, sweepAngle = 360f * d, useCenter = false,
            topLeft = c - Offset(radius, radius), size = Size(radius * 2f, radius * 2f), style = ink.dashed,
        )
    }
    drawArc(
        quiet.copy(alpha = outerAlpha * 0.7f), startAngle = 90f, sweepAngle = -360f * d, useCenter = false,
        topLeft = c - Offset(inner, inner), size = Size(inner * 2f, inner * 2f), style = ink.hair,
    )

    // The rete turns slowly, four degrees a second: the dial is never quite still.
    val turn = t * 4f
    val px = density
    val shown = (d * CALL_TICKS).toInt()
    for (i in 0 until shown) {
        val deg = i * (360f / CALL_TICKS) + turn - 90f
        val a = deg * PI.toFloat() / 180f
        val dir = Offset(cos(a), sin(a))
        val major = i % 6 == 0
        val j = ink.jitter[i]
        // Your voice: the ticks lift outward, unevenly, with a slow travelling swell.
        val swell = 0.45f + 0.55f * (0.5f + 0.5f * sin(a * 3f + t * 2.4f + j * tau))
        val rest = (if (major) 7f else 3.5f) * px * (0.35f + 0.65f * live)
        val lift = you * 16f * px * swell * (0.6f + 0.4f * j)
        val from = c + dir * radius
        drawLine(
            lerp(quiet, pen, (you * 1.4f).coerceIn(0f, 1f)),
            start = from, end = from + dir * (rest + lift),
            strokeWidth = ink.tick.width, cap = StrokeCap.Round,
        )
        // The agent's voice: amber ticks reaching in from the inner ring.
        if (agent > 0.01f) {
            val reach = agent * 13f * px * (0.35f + 0.65f * (0.5f + 0.5f * sin(a * 5f - t * 3.1f + j * tau)))
            val start = c + dir * inner
            drawLine(
                accent.copy(alpha = accent.alpha * (0.35f + 0.65f * agent.coerceIn(0f, 1f))),
                start = start, end = start - dir * reach,
                strokeWidth = ink.tick.width, cap = StrokeCap.Round,
            )
        }
    }

    // Thinking: one small star on the outer ring with three fading points behind it, joined by a
    // hairline: a constellation being traced.
    if (think > 0.01f) {
        val k = think.coerceIn(0f, 1f) * d
        val head = (t * 70f - 90f) * PI.toFloat() / 180f
        ink.trail.reset()
        for (s in 0..3) {
            val a = head - s * 0.24f
            val r = radius + (if (s % 2 == 0) 0f else 6f * px)
            val p = c + Offset(cos(a), sin(a)) * r
            if (s == 0) ink.trail.moveTo(p.x, p.y) else ink.trail.lineTo(p.x, p.y)
            if (s > 0) drawCircle(pen.copy(alpha = pen.alpha * k * (0.5f - s * 0.12f)), radius = 1.5f * px, center = p)
        }
        drawPath(ink.trail, quiet.copy(alpha = quiet.alpha * k * 0.8f), style = ink.hair)
        drawInkStar(ink.star, c + Offset(cos(head), sin(head)) * radius, 5f * px, accent.copy(alpha = accent.alpha * k))
    }
}

/**
 * A few ink motes drifting slowly up the page behind the call: seven small stars, faint, each on
 * its own lane and pace. Reads the clock in the draw phase only; stilled, they hold their places.
 */
@Composable
internal fun CallMotes(clock: State<Float>, ink: Color, modifier: Modifier = Modifier) {
    val motes = remember {
        val rnd = Random(7)
        FloatArray(MOTES * 4).also { a ->
            for (i in 0 until MOTES) {
                a[i * 4] = 0.08f + rnd.nextFloat() * 0.84f      // x
                a[i * 4 + 1] = rnd.nextFloat()                  // y start
                a[i * 4 + 2] = 0.006f + rnd.nextFloat() * 0.01f // rise per second (of height)
                a[i * 4 + 3] = 2f + rnd.nextFloat() * 2f        // radius, dp
            }
        }
    }
    val path = remember { Path() }
    Canvas(modifier.fillMaxSize()) {
        val t = clock.value
        for (i in 0 until MOTES) {
            val x = motes[i * 4] * size.width
            val y = ((motes[i * 4 + 1] - t * motes[i * 4 + 2]) % 1f + 1f) % 1f
            // Fade in from the bottom and out near the top, never popping at the wrap.
            val edge = sin(y * PI.toFloat())
            drawInkStar(path, Offset(x + sin(t * 0.4f + i) * 6.dp.toPx(), y * size.height), motes[i * 4 + 3].dp.toPx(), ink.copy(alpha = ink.alpha * edge))
        }
    }
}

private const val MOTES = 7
