package chat.keryx.app.presentation.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import chat.keryx.core.model.DotFace
import chat.keryx.core.model.DotFaces
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The first minute (3.2, docs/FEEL.md "Welcome / pairing"): the mascot draws itself while you
 * pair and comes alive when the link completes. Plus the few small pieces the welcome, the
 * scanner, the tour and the empty places share: a staggered arrival, a revealed note, the
 * inking dots that stand in for a spinner, an ink star and a frame's corner ticks.
 *
 * Crafted, not glowing: hairlines, ink dots, a 4-point star, a wax-seal press. Every flourish
 * stills under [rememberReducedMotion] and keeps its meaning.
 */
object FeelWelcome {
    /** Between one arriving row and the next: short enough that nobody waits on it. */
    const val STAGGER_MS = 60L

    /** The wax-seal press, start to the moment the next thing may happen (the relaunch). */
    const val SEAL_BEAT_MS = 420L

    /** A pen's pace across the mascot's dots, end to end. */
    internal const val DRAW_MS = 1_150

    /** One pass of the inking dots in a button. */
    internal const val INK_CYCLE_MS = 1_200
}

/**
 * This row arrives once, [order] steps after the first: a short rise on [KeryxMotion.settle].
 * Recomposition never replays it; only entering composition does. The control is live from the
 * first frame (only its layer moves). Reduced motion: it is simply there.
 */
@Composable
fun Modifier.staggerIn(order: Int, reduced: Boolean, rise: Dp = KeryxSpacing.s): Modifier {
    val v = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (v.value >= 1f) return@LaunchedEffect
        delay(order.coerceAtLeast(0) * FeelWelcome.STAGGER_MS)
        v.animateTo(1f, KeryxMotion.settle)
    }
    val risePx = with(LocalDensity.current) { rise.toPx() }
    return graphicsLayer {
        val e = v.value
        alpha = e.coerceIn(0f, 1f)
        translationY = (1f - e) * risePx
    }
}

/**
 * A note that reveals instead of shaking: [message] in on [keryxReveal], out on [keryxConceal],
 * the last words held while it leaves. Reduced motion: it appears and goes.
 */
@Composable
fun RevealedNote(message: String?, reduced: Boolean, content: @Composable (String) -> Unit) {
    // Plain holder, not state: written and read in the same pass, so the leaving note keeps its words.
    val held = remember { arrayOfNulls<String>(1) }
    if (message != null) held[0] = message
    AnimatedVisibility(
        visible = message != null,
        enter = if (reduced) EnterTransition.None else keryxReveal(),
        exit = if (reduced) ExitTransition.None else keryxConceal(),
    ) {
        content(held[0].orEmpty())
    }
}

/**
 * Waiting as life, not a bare spinner: three ink dots written one after another along a
 * hairline, then lifted, again. Only composed while something is really in flight. Like the
 * app's spinners it keeps moving under Battery Saver, because it is the "working" sign itself.
 * Drawn in the draw phase only.
 */
@Composable
fun InkingDots(color: Color, modifier: Modifier = Modifier, dot: Dp = 6.dp) {
    val pen by rememberInfiniteTransition(label = "inking").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(FeelWelcome.INK_CYCLE_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "inkingPen",
    )
    Canvas(modifier.size(width = dot * 6, height = dot * 2)) {
        val r = dot.toPx() / 2f
        val step = size.width / 3f
        val y = size.height / 2f
        val p = pen
        // The last stretch lifts the ink off the page before the next pass.
        val lift = 1f - ((p - 0.82f) / 0.18f).coerceIn(0f, 1f)
        var prev: Offset? = null
        for (i in 0 until 3) {
            val k = ((p - i * 0.2f) / 0.16f).coerceIn(0f, 1f)
            if (k <= 0f) break
            val e = 1f - (1f - k) * (1f - k)
            val c = Offset(step * (i + 0.5f), y)
            prev?.let { drawLine(color.copy(alpha = 0.45f * lift), it, c, strokeWidth = 1.dp.toPx()) }
            drawCircle(color.copy(alpha = e * lift), radius = r * e, center = c)
            prev = c
        }
    }
}

/**
 * A small 4-point ink star at [center], the app's one bit of sparkle. [path] is the caller's,
 * remembered, so a star drawn every frame allocates nothing.
 */
fun DrawScope.drawInkStar(path: Path, center: Offset, radius: Float, color: Color) {
    val w = radius * 0.2f
    val x = center.x
    val y = center.y
    path.reset()
    path.moveTo(x, y - radius)
    path.quadraticTo(x + w, y - w, x + radius, y)
    path.quadraticTo(x + w, y + w, x, y + radius)
    path.quadraticTo(x - w, y + w, x - radius, y)
    path.quadraticTo(x - w, y - w, x, y - radius)
    path.close()
    drawPath(path, color)
}

/**
 * A frame's four corners as hairline ticks, like a viewfinder or a printer's crop marks: what
 * the scanner and the tour's spotlight draw instead of a glowing edge.
 */
fun DrawScope.drawCornerTicks(rect: Rect, arm: Float, color: Color, stroke: Float) {
    val a = arm.coerceAtMost(minOf(rect.width, rect.height) / 2f)
    val l = rect.left
    val t = rect.top
    val r = rect.right
    val b = rect.bottom
    drawLine(color, Offset(l, t), Offset(l + a, t), stroke, StrokeCap.Round)
    drawLine(color, Offset(l, t), Offset(l, t + a), stroke, StrokeCap.Round)
    drawLine(color, Offset(r, t), Offset(r - a, t), stroke, StrokeCap.Round)
    drawLine(color, Offset(r, t), Offset(r, t + a), stroke, StrokeCap.Round)
    drawLine(color, Offset(l, b), Offset(l + a, b), stroke, StrokeCap.Round)
    drawLine(color, Offset(l, b), Offset(l, b - a), stroke, StrokeCap.Round)
    drawLine(color, Offset(r, b), Offset(r - a, b), stroke, StrokeCap.Round)
    drawLine(color, Offset(r, b), Offset(r, b - a), stroke, StrokeCap.Round)
}

/**
 * The welcome's signature moment. The face draws itself: its dots are inked one by one along a
 * thin constellation line, centre outwards, a small ink star for the pen. Then the line lifts
 * away and the face blinks awake, and from there on it is the real [DotMascot], frame for frame
 * (the finished drawing is [drawDotFace] itself, so the hand-over shows no seam).
 *
 * While [linking] the mascot works (its dots ripple): waiting shows as life. When [sealed] (the
 * link completed) it takes one wax-seal press: the face sinks and springs back while a milled
 * seal ring comes down round it. The caller plays the `completion` tick, so the buzz lands
 * even if this screen is already leaving.
 *
 * Draws once per visit (it survives rotation). Reduced motion: the finished face, still, and a
 * seal ring that is simply there.
 */
@Composable
fun DrawnMascot(
    face: DotFace,
    accent: Color,
    size: Dp,
    modifier: Modifier = Modifier,
    linking: Boolean = false,
    sealed: Boolean = false,
    label: String? = null,
) {
    val reduced by rememberReducedMotion()
    val geo = remember(face) { DotFaces.geometry(face) }
    val base = dotFaceColor(face.color) ?: accent
    val light = remember(base) { lerp(base, Color.White, 0.35f) }
    val dark = remember(base) { lerp(base, Color.Black, 0.25f) }
    // Centre outwards, sweeping round as it goes: a spiral a pen could follow.
    val order = remember(geo) {
        geo.dots.indices.sortedBy { i ->
            val d = geo.dots[i]
            d.ring * 0.85f + ((d.angle + PI.toFloat()) / (2f * PI.toFloat())) * 0.15f
        }.toIntArray()
    }

    var drawn by rememberSaveable { mutableStateOf(false) }
    val pen = remember { Animatable(if (drawn) 1f else 0f) }
    val line = remember { Animatable(if (drawn) 0f else 1f) }
    val open = remember { Animatable(if (drawn) 1f else 0.05f) }
    LaunchedEffect(reduced) {
        if (drawn) return@LaunchedEffect
        if (reduced) {
            pen.snapTo(1f); line.snapTo(0f); open.snapTo(1f)
            drawn = true
            return@LaunchedEffect
        }
        // feel: a pen's steady pace across the dots is a timeline, not a move from A to B
        pen.animateTo(1f, tween(FeelWelcome.DRAW_MS, easing = LinearEasing))
        launch { line.animateTo(0f, KeryxMotion.glide) }
        open.animateTo(1f, KeryxMotion.settle)
        drawn = true
    }

    val press = remember { Animatable(1f) }
    val seal = remember { Animatable(if (sealed) 1f else 0f) }
    LaunchedEffect(sealed, reduced) {
        if (!sealed) { seal.snapTo(0f); press.snapTo(1f); return@LaunchedEffect }
        if (reduced) { seal.snapTo(1f); press.snapTo(1f); return@LaunchedEffect }
        if (seal.value >= 1f) return@LaunchedEffect
        launch { seal.animateTo(1f, KeryxMotion.settle) }
        press.animateTo(0.9f, KeryxMotion.leave)
        press.animateTo(1f, KeryxMotion.settle)
    }

    val star = remember { Path() }
    val sealInk = dark
    Box(
        modifier
            .size(size)
            .graphicsLayer {
                scaleX = press.value
                scaleY = press.value
            }
            .drawWithContent {
                drawContent()
                val k = seal.value
                if (k <= 0f) return@drawWithContent
                // The seal comes down from a little above the face and lands round it, milled.
                val s = this.size.minDimension
                val c = Offset(this.size.width / 2f, this.size.height / 2f)
                val radius = s / 2f * (1.06f + 0.12f * (1f - k))
                val a = k.coerceIn(0f, 1f)
                val hair = 1.5.dp.toPx()
                drawCircle(sealInk.copy(alpha = 0.7f * a), radius, c, style = Stroke(hair))
                val tick = 4.dp.toPx()
                for (i in 0 until SEAL_TICKS) {
                    val ang = i * (2f * PI.toFloat() / SEAL_TICKS)
                    val ux = cos(ang)
                    val uy = sin(ang)
                    drawLine(
                        sealInk.copy(alpha = 0.55f * a),
                        Offset(c.x + ux * (radius + hair), c.y + uy * (radius + hair)),
                        Offset(c.x + ux * (radius + hair + tick), c.y + uy * (radius + hair + tick)),
                        strokeWidth = 1.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
            .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (drawn) {
            DotMascot(
                face = face,
                accent = accent,
                size = size,
                mood = if (linking && !sealed) MascotMood.WORKING else MascotMood.IDLE,
            )
        } else {
            Canvas(Modifier.size(size)) {
                val s = this.size.minDimension
                val p = pen.value
                if (p >= 1f) {
                    drawDotFace(
                        geo = geo, face = face, base = base,
                        openness = open.value,
                        backdrop = base.copy(alpha = 0.14f),
                    )
                } else {
                    drawCircle(base.copy(alpha = 0.14f * p), radius = s / 2f, center = Offset(s / 2f, s / 2f))
                }
                // Dots inked so far (fractional: the one under the pen is still spreading).
                val head = p * order.size
                val hair = 1.dp.toPx()
                val lineA = line.value.coerceIn(0f, 1f)
                var prev: Offset? = null
                for (i in order.indices) {
                    val k = (head - i).coerceIn(0f, 1f)
                    if (k <= 0f) break
                    val d = geo.dots[order[i]]
                    val c = Offset(d.x * s, d.y * s)
                    if (p < 1f) {
                        // Ink spreading into paper: quick at first, then easing out.
                        val e = 1f - (1f - k) * (1f - k)
                        drawCircle(lerp(light, dark, d.shade), radius = d.r * s * e, center = c, alpha = e)
                    }
                    // The constellation: neighbours joined, long jumps left open.
                    val q = prev
                    if (q != null && lineA > 0f && hypot(c.x - q.x, c.y - q.y) < s * 0.2f) {
                        drawLine(dark.copy(alpha = 0.4f * lineA), q, c, strokeWidth = hair, cap = StrokeCap.Round)
                    }
                    prev = c
                }
                // The pen: a small ink star riding the head of the line.
                if (p < 1f && order.isNotEmpty()) {
                    val i = head.toInt().coerceIn(0, order.size - 1)
                    val d = geo.dots[order[i]]
                    drawInkStar(star, Offset(d.x * s, d.y * s), 4.dp.toPx(), dark)
                }
            }
        }
    }
}

/** Notches round the seal's edge. */
private const val SEAL_TICKS = 24
