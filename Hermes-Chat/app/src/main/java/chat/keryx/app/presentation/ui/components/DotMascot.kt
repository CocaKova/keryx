package chat.keryx.app.presentation.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import chat.keryx.core.model.DotFace
import chat.keryx.core.model.DotFaces
import chat.keryx.core.model.FaceGeometry
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.random.Random

/**
 * What a dot mascot is doing (3.1). It follows the bot lights: a bot with a turn in flight is
 * [WORKING]; [WAITING] is a bot that needs you (a question or a text to approve).
 */
enum class MascotMood { IDLE, WORKING, WAITING }

private val Ink = Color(0xFF1B1B24)
private val Sclera = Color(0xFFFAFAFC)

/** "#RRGGBB" → colour, or null. */
fun dotFaceColor(hex: String?): Color? = hex?.removePrefix("#")?.takeIf { it.length == 6 }
    ?.toLongOrNull(16)?.let { Color(0xFF000000 or it) }

/**
 * A bot's dot face, drawn live. Idle, it blinks now and then and glances about — a handful of
 * short animations a minute, nothing running between them. Working, its dots ripple outward
 * from the middle on a frame clock, which only runs while the bot really has a turn going.
 * Battery Saver holds a still face throughout, and [animate] = false draws a still frame
 * (the drawer composes while closed).
 */
@Composable
fun DotMascot(
    face: DotFace,
    accent: Color,
    size: Dp,
    modifier: Modifier = Modifier,
    mood: MascotMood = MascotMood.IDLE,
    animate: Boolean = true,
    /** Draw the soft disc behind the face (the drawer and roster want it; the picker's big preview too). */
    backdrop: Boolean = true,
    label: String? = null,
) {
    val geo = remember(face) { DotFaces.geometry(face) }
    val base = dotFaceColor(face.color) ?: accent
    val reduced by rememberReducedMotion()
    val live = animate && !reduced

    val open = remember { Animatable(1f) }
    val gazeX = remember { Animatable(0f) }
    val gazeY = remember { Animatable(0f) }
    LaunchedEffect(live, face.seed) {
        if (!live) { open.snapTo(1f); gazeX.snapTo(0f); gazeY.snapTo(0f); return@LaunchedEffect }
        val rnd = Random(face.seed)
        while (isActive) {
            delay(2_200L + rnd.nextLong(3_400L))
            open.animateTo(0.08f, tween(70))
            open.animateTo(1f, tween(120))
            if (rnd.nextInt(5) == 0) { delay(140); open.animateTo(0.08f, tween(60)); open.animateTo(1f, tween(110)) }
            if (rnd.nextInt(3) == 0) {
                gazeX.animateTo((rnd.nextFloat() - 0.5f) * 0.9f, tween(220))
                gazeY.animateTo((rnd.nextFloat() - 0.6f) * 0.5f, tween(220))
                delay(900L + rnd.nextLong(900L))
                gazeX.animateTo(0f, tween(260)); gazeY.animateTo(0f, tween(260))
            }
        }
    }
    // Reduced-motion gate: [live] is false under Battery Saver, so this clock never starts there.
    val clock: State<Float> = if (live && mood != MascotMood.IDLE) {
        rememberInfiniteTransition(label = "dotFace").animateFloat(
            initialValue = 0f, targetValue = 60f,
            animationSpec = infiniteRepeatable(tween(60_000, easing = LinearEasing), RepeatMode.Restart),
            label = "dotFaceClock",
        )
    } else remember { mutableFloatStateOf(0f) }

    Canvas(
        modifier
            .size(size)
            .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier),
    ) {
        val t = clock.value
        val pulse = if (mood == MascotMood.WAITING && live) 1f + 0.05f * kotlin.math.sin(t * 4.4f) else 1f
        val look = if (mood == MascotMood.WAITING) Offset(0f, -0.45f) else Offset(gazeX.value, gazeY.value)
        scale(pulse) {
            drawDotFace(
                geo = geo, face = face, base = base,
                t = t, working = mood == MascotMood.WORKING && live,
                openness = open.value, gaze = look,
                backdrop = if (backdrop) base.copy(alpha = 0.14f) else null,
            )
        }
    }
}

/**
 * Draw [geo] filling this scope. [gaze] is in eye radii (-1..1); [openness] squashes the eyes
 * for a blink. Shared by the live face and the uploaded still, so the two always match.
 */
fun DrawScope.drawDotFace(
    geo: FaceGeometry,
    face: DotFace,
    base: Color,
    t: Float = 0f,
    working: Boolean = false,
    openness: Float = 1f,
    gaze: Offset = Offset.Zero,
    backdrop: Color? = null,
) {
    val s = size.minDimension
    val light = lerp(base, Color.White, 0.35f)
    val dark = lerp(base, Color.Black, 0.25f)
    if (backdrop != null) drawCircle(backdrop, radius = s / 2f, center = Offset(s / 2f, s / 2f))
    for (d in geo.dots) {
        var x = d.x; var y = d.y; var r = d.r
        if (working) r *= DotFaces.ripple(d, t)
        else if (t != 0f) { val (dx, dy) = DotFaces.drift(d, t); x += dx; y += dy }
        drawCircle(lerp(light, dark, d.shade), radius = r * s, center = Offset(x * s, y * s))
    }
    // Eyes look up and to the side while working, as if reading something just off the face.
    val g = if (working) Offset(0.35f * kotlin.math.sin(t * 0.9f), -0.35f) else gaze
    val eyes = listOfNotNull(geo.eyeLeft, geo.eyeRight)
    val er = geo.eyeRadius * s
    val socket = lerp(base, Color.White, 0.55f)
    val inkOn = if (socket.luminance() < 0.35f) Sclera else Ink
    for ((ex, ey) in eyes) {
        val c = Offset(ex * s, ey * s)
        scale(scaleX = 1f, scaleY = openness.coerceIn(0.05f, 1f), pivot = c) {
            when (face.eyes) {
                DotFace.Eyes.DOTS, DotFace.Eyes.SPARKLE -> {
                    drawCircle(socket, er * 1.22f, c)
                    val p = c + Offset(g.x * er * 0.18f, g.y * er * 0.18f)
                    drawCircle(inkOn, er, p)
                    drawCircle(Color.White, er * 0.32f, p + Offset(-er * 0.3f, -er * 0.3f))
                    if (face.eyes == DotFace.Eyes.SPARKLE) drawCircle(Color.White, er * 0.16f, p + Offset(er * 0.35f, er * 0.3f))
                }
                DotFace.Eyes.RINGS -> {
                    drawCircle(socket, er * 1.22f, c)
                    drawCircle(inkOn, er * 0.82f, c, style = Stroke(width = er * 0.35f))
                    drawCircle(inkOn, er * 0.38f, c + Offset(g.x * er * 0.3f, g.y * er * 0.3f))
                }
                DotFace.Eyes.WIDE, DotFace.Eyes.ONE -> {
                    drawCircle(Sclera, er, c)
                    val p = c + Offset(g.x * er * 0.42f, er * 0.12f + g.y * er * 0.42f)
                    drawCircle(Ink, er * 0.52f, p)
                    drawCircle(Color.White, er * 0.16f, p + Offset(-er * 0.18f, -er * 0.2f))
                }
                DotFace.Eyes.SLEEPY -> {
                    drawCircle(socket, er * 1.22f, c)
                    translate(top = -er * 0.3f) {
                        drawArc(
                            inkOn, startAngle = 20f, sweepAngle = 140f, useCenter = false,
                            topLeft = c - Offset(er, er), size = Size(er * 2f, er * 2f),
                            style = Stroke(width = er * 0.4f, cap = StrokeCap.Round),
                        )
                    }
                }
            }
        }
    }
}

/**
 * The still frame uploaded as the profile's avatar: [px] square PNG on a solid disc, so it
 * reads on any client's background (the desktop crops avatars to a circle of its own).
 */
fun renderDotFacePng(face: DotFace, accent: Color, px: Int = 320): ByteArray {
    val base = dotFaceColor(face.color) ?: accent
    val img = ImageBitmap(px, px)
    val canvas = androidx.compose.ui.graphics.Canvas(img)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, canvas, Size(px.toFloat(), px.toFloat())) {
        drawDotFace(DotFaces.geometry(face), face, base, backdrop = lerp(Color(0xFF1C1C24), base, 0.18f))
    }
    return java.io.ByteArrayOutputStream().also { img.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}
