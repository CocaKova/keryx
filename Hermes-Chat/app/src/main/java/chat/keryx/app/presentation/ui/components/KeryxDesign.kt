package chat.keryx.app.presentation.ui.components

import androidx.compose.ui.res.stringResource
import chat.keryx.app.R
import chat.keryx.app.presentation.tour.tourTarget

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredWidthIn
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * KeryxDesign — the app's design language as tokens + a few shared components (1.23 "One Dream").
 *
 * Nothing here invents a look. Every value is extracted from the surfaces that already read as
 * Keryx — the Agent Hub's dusk space, the wordmark's two-accent sheen, the hub/mission card — so
 * that every other surface can stop improvising. If a screen needs a radius, a card, a section
 * voice, or a full-screen space, it comes from here or it's a bug.
 */

// --- Tokens ------------------------------------------------------------------------------------

/** The one corner-radius scale. Replaces the ad-hoc 6/8/10/12/16/20dp scatter. */
object KeryxRadius {
    val chip: Dp = 8.dp
    val field: Dp = 12.dp
    val card: Dp = 14.dp
    val sheet: Dp = 20.dp
}

/**
 * The one spacing grid (3.2, docs/FEEL.md "Ordered"). Every gap is a multiple of 4 dp; the
 * feel ratchet counts the ones that are not. Pick by role where a role exists ([gutter],
 * [group], [rowPad]); otherwise take the step.
 */
object KeryxSpacing {
    val xs: Dp = 4.dp
    val s: Dp = 8.dp
    val m: Dp = 12.dp
    val l: Dp = 16.dp
    val xl: Dp = 24.dp
    val xxl: Dp = 32.dp

    /** Content's distance from the screen's edge, on every place, sheet and dialog. */
    val gutter: Dp = 16.dp
    /** Between two groups of rows on one page. */
    val group: Dp = 24.dp
    /** Inside a grouped card, around each row. */
    val rowPad: Dp = 12.dp
    /** A tappable row is never shorter than this. */
    val rowMin: Dp = 48.dp
}

/**
 * The one type scale (2.16). Replaces about 800 `fontSize` literals in 22 sizes, 151 of them under
 * 11 sp (9 sp instrument labels, a 9.5 sp "▸ output"). Each literal moved to the nearest step, so
 * the app reads as it did, except that nothing meant to be read sits below [micro] any more.
 *
 * Pick by role, not by size: a timestamp is [micro] whatever its neighbours are. A new size is a
 * new token here, never a literal at the call site (`TypeScaleTest` fails on one).
 */
object KeryxType {
    /** The floor. Meta lines, chips, timestamps, instrument labels, section labels. */
    val micro: TextUnit = 11.sp
    /** Secondary lines: row subtitles, captions, small buttons, code in tool output. */
    val caption: TextUnit = 12.sp
    /** Default UI text: list rows, card bodies, menu items. */
    val body: TextUnit = 13.sp
    /** Emphasised body: text fields, primary row titles, chat-adjacent prose. */
    val bodyLarge: TextUnit = 14.sp
    /** Card and sheet-row titles. */
    val title: TextUnit = 15.sp
    /** Sheet titles, the conversation title in the top bar. */
    val titleLarge: TextUnit = 16.sp
    /** Screen headings, the play glyph, the brand mark in compact chrome. */
    val headline: TextUnit = 18.sp
    /** The drawer wordmark, reaction emoji, big numerals. */
    val display: TextUnit = 22.sp
    /** Hero numerals (Tap-In's clock, the context breakdown total). */
    val hero: TextUnit = 28.sp
    /** Splash and sign-in wordmark, the heart bloom. */
    val splash: TextUnit = 34.sp

    /** Ascending, for tests and for anything that steps through the scale. */
    val steps: List<TextUnit> get() = listOf(micro, caption, body, bodyLarge, title, titleLarge, headline, display, hero, splash)

    /** Not a reading size: characters that must keep their place in a string but take no room
     *  (the live paragraph's hidden markdown markers). Outside [steps] on purpose. */
    val vanish: TextUnit = 0.01.sp

    /** Not a reading size either: one glyph that is the whole screen (the emoji Google Messages
     *  asks you to tap when the server's bridge signs in). Outside [steps] on purpose. */
    val glyph: TextUnit = 96.sp
}

/** Semantic status colors — the exact values already used across the Hub and board, named. */
/**
 * Status colours, per ground (2.5).
 *
 * These were four fixed values chosen against black, and on parchment three of the four failed:
 * `good` 2.66:1, `warn` 2.07:1, and `idle` — a flat 40% white — measured **1.04:1**, which is to
 * say the "idle" state was not dim in light mode, it was absent. A disconnected platform and a
 * healthy one looked identical.
 *
 * Composable getters rather than a CompositionLocal so every existing `KeryxStatus.good` reads the
 * same at the call site; this is the idiom `MaterialTheme.colorScheme` already uses.
 *
 * ⚠️ These read the THEME's background, not the surface underfoot. Two places are dark whatever
 * the theme says — the Call screen and the media lightbox — so on parchment they would be handed
 * paper colours to paint on black. Both keep their own literals on purpose; do not "tidy" them
 * into this object without giving it a way to be told which ground it is standing on.
 */
object KeryxStatus {
    private val voidGood = Color(0xFF4CAF50)
    private val voidWarn = Color(0xFFE8A33D)
    private val voidBad = Color(0xFFE0524D)
    private val voidIdle = Color(0x66FFFFFF)

    // Same signals, darkened onto parchment until each clears 4.5:1. Idle stays the quietest of
    // the four — but quiet now means faded ink, not invisible.
    private val paperGood = Color(0xFF307D33)
    private val paperWarn = Color(0xFF94651F)
    private val paperBad = Color(0xFFC63F3A)
    private val paperIdle = Color(0x8C4A4438)

    private val onVoid: Boolean
        @Composable get() = MaterialTheme.colorScheme.background.luminance() < 0.5f

    val good: Color @Composable get() = if (onVoid) voidGood else paperGood
    val warn: Color @Composable get() = if (onVoid) voidWarn else paperWarn
    val bad: Color @Composable get() = if (onVoid) voidBad else paperBad
    val idle: Color @Composable get() = if (onVoid) voidIdle else paperIdle

    // The notification shade is a third ground, and not ours: it follows the SYSTEM's theme, not
    // Keryx's, and SystemUI re-tones whatever `setColor` hands it until it reads on its own
    // surface. So the shade gets the void hue as a plain ARGB and no paper twin — the same
    // signals, from the same place, without a theme to ask.
    val shadeWarn: Int get() = voidWarn.toArgb()
    val shadeBad: Int get() = voidBad.toArgb()

    /**
     * A signal as its two grounds at once, for a surface that has no theme to ask but is asked
     * by the SYSTEM which ground it is on — the home-screen widget (2.13), which the launcher
     * draws and re-tints for day or night after we have handed it both. The paper and void
     * values are the same ones the composable getters pick between; nothing new is chosen here.
     */
    data class DayNight(val day: Color, val night: Color)
    val goodDayNight: DayNight get() = DayNight(paperGood, voidGood)
    val warnDayNight: DayNight get() = DayNight(paperWarn, voidWarn)
    val badDayNight: DayNight get() = DayNight(paperBad, voidBad)
    val idleDayNight: DayNight get() = DayNight(paperIdle, voidIdle)
}

/**
 * The accent, made safe to **read**.
 *
 * The accent is a light, and a light behaves differently on the two grounds. On the void it is
 * already legible on its own — the default amber measures 4.9:1 on the deep surface. On
 * parchment it is a highlighter: amber over `SurfaceLight` measures **3.50:1**, and that is the
 * colour [KeryxSectionHeader] sets EVERY section heading in the app in, at 10sp. Small text
 * needs 4.5. Inside a chip whose ground is a 14% wash of the same accent (the Bot Chat and
 * profile badges) it falls to **2.77:1**.
 *
 * So on paper the accent is pressed toward the theme's own ink until it clears the bar, hue
 * kept — the same move [roomLight] makes for a room's light, and for the same reason: the hue
 * is the identity, the ground decides only how hard it is pressed. Default amber lands at
 * ≈#A64606, which reads 5.8:1 on the leaf and 4.6:1 inside its own chip.
 *
 * Pressed by measurement rather than by a fixed factor, because the accent is user-chosen: a
 * flat 60% saves amber and still loses a pale yellow. The loop is a handful of cheap lerps and
 * runs only in light mode.
 *
 * ⚠️ This is the TEXT pass. A fill — a chip's ground, a dot, a rim, a bubble's gilt — keeps the
 * raw accent: pressing those to ink would put out the light this whole language is built on.
 */
@Composable
fun keryxAccentInk(accent: Color = MaterialTheme.colorScheme.primary): Color {
    val cs = MaterialTheme.colorScheme
    if (cs.background.luminance() < 0.5f) return accent
    return paperAccentInk(accent, cs.onSurface)
}

/**
 * [keryxAccentInk]'s arithmetic, without a theme — so PaperContrastTest can hold it to the same
 * bar it holds every other paper hue to. Straight sRGB channel blending and WCAG's own
 * luminance, deliberately: this is the number the test measures, not a colour-space opinion.
 */
fun paperAccentInk(accent: Color, ink: Color): Color {
    var c = accent
    var step = 0
    // The ceiling is set by the WORST paper ground the accent is asked to be read on — its own
    // 14% chip, not the bare leaf — so one token covers both call sites.
    while (wcagLuminance(c) > PAPER_ACCENT_CEILING && step < PAPER_ACCENT_STEPS) {
        c = Color(
            red = c.red + (ink.red - c.red) * PAPER_ACCENT_PRESS,
            green = c.green + (ink.green - c.green) * PAPER_ACCENT_PRESS,
            blue = c.blue + (ink.blue - c.blue) * PAPER_ACCENT_PRESS,
            alpha = accent.alpha,
        )
        step++
    }
    return c
}

/** WCAG 2.1 relative luminance of an sRGB colour. */
private fun wcagLuminance(c: Color): Float {
    fun ch(s: Float): Float =
        if (s <= 0.03928f) s / 12.92f
        else Math.pow(((s + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
    return 0.2126f * ch(c.red) + 0.7152f * ch(c.green) + 0.0722f * ch(c.blue)
}

/** Relative luminance at which the accent clears 4.5:1 against a 14% wash of itself on paper. */
private const val PAPER_ACCENT_CEILING = 0.128f

/** How hard one press moves the hue toward the ink, and how many presses are allowed. Small
 *  steps so a hue that only just fails is only just darkened; the cap stops a white accent
 *  (which can never clear the bar) from looping — it lands on ink, which is the honest answer. */
private const val PAPER_ACCENT_PRESS = 0.12f
private const val PAPER_ACCENT_STEPS = 24

/** The dusk backdrop every full-screen Keryx space sits on: quiet surface up top melting into a
 *  10% accent-2 glow at the foot. */
@Composable
fun duskBrush(): Brush {
    val surface = MaterialTheme.colorScheme.surface
    val accent2 = MaterialTheme.colorScheme.tertiary
    return Brush.verticalGradient(
        0f to surface,
        0.55f to surface,
        1f to accent2.copy(alpha = 0.10f).compositeOver(surface),
    )
}

/**
 * The tool families' colours (2.6.2 tool-log pass). Same contract as [KeryxStatus]: a void set
 * and a paper set, picked by the ground, every paper hue clearing 4.5:1 on parchment
 * (PaperContrastTest pins it). Families come from `ToolGrammar.familyOf`; the tint goes on the
 * tool's glyph and the run header's glyph strip, never on the verdict mark — ✓/✕ keep
 * [KeryxStatus] so "failed" reads the same colour everywhere in the app.
 *
 * Hue logic: shell = gold (the terminal's prompt), files = slate blue (paper), edit = amber
 * (ink still wet), web = teal (the wire), mind = violet (memory, skills, recall), media = rose,
 * people = magenta (delegation, questions, schedules), other = faded ink.
 */
object KeryxToolTint {
    val VOID: Map<chat.keryx.core.model.ToolGrammar.Family, Color> = mapOf(
        chat.keryx.core.model.ToolGrammar.Family.SHELL to Color(0xFFE6C36A),
        chat.keryx.core.model.ToolGrammar.Family.FILES to Color(0xFF8FB4E0),
        chat.keryx.core.model.ToolGrammar.Family.EDIT to Color(0xFFF0A868),
        chat.keryx.core.model.ToolGrammar.Family.WEB to Color(0xFF6FD3C4),
        chat.keryx.core.model.ToolGrammar.Family.MIND to Color(0xFFB9A0F0),
        chat.keryx.core.model.ToolGrammar.Family.MEDIA to Color(0xFFEE9AAE),
        chat.keryx.core.model.ToolGrammar.Family.PEOPLE to Color(0xFFDE8FD6),
        chat.keryx.core.model.ToolGrammar.Family.OTHER to Color(0x99FFFFFF),
    )
    val PAPER: Map<chat.keryx.core.model.ToolGrammar.Family, Color> = mapOf(
        chat.keryx.core.model.ToolGrammar.Family.SHELL to Color(0xFF7A5A12),
        chat.keryx.core.model.ToolGrammar.Family.FILES to Color(0xFF3A5F8A),
        chat.keryx.core.model.ToolGrammar.Family.EDIT to Color(0xFF9A5418),
        chat.keryx.core.model.ToolGrammar.Family.WEB to Color(0xFF1F6F66),
        chat.keryx.core.model.ToolGrammar.Family.MIND to Color(0xFF6A4BB8),
        chat.keryx.core.model.ToolGrammar.Family.MEDIA to Color(0xFFA6405C),
        chat.keryx.core.model.ToolGrammar.Family.PEOPLE to Color(0xFF8E3E86),
        chat.keryx.core.model.ToolGrammar.Family.OTHER to Color(0xFF6B6459),
    )

    /** The tint for [family] on the current ground. */
    val of: @Composable (chat.keryx.core.model.ToolGrammar.Family) -> Color
        get() = { family ->
            val onVoid = MaterialTheme.colorScheme.background.luminance() < 0.5f
            (if (onVoid) VOID else PAPER).getValue(family)
        }

    @Composable
    fun forTool(name: String): Color = of(chat.keryx.core.model.ToolGrammar.familyOf(name))
}

// --- Motion ------------------------------------------------------------------------------------

/**
 * The app's motion vocabulary (2.0): three springs and one curve. Anything that moves picks from
 * here — ad-hoc `tween(300)`s are the radius-scatter of animation, and this object is their
 * KeryxRadius. Springs over tweens because interrupted motion should redirect with momentum,
 * never restart.
 */
object KeryxMotion {
    /** Arrivals and gesture releases: soft, with just enough overshoot to feel like mass. */
    val settle = androidx.compose.animation.core.spring<Float>(dampingRatio = 0.85f, stiffness = 380f)

    /** Things rising out of somewhere (the ring's coins out of the face): slower, with a little give. */
    val float = androidx.compose.animation.core.spring<Float>(dampingRatio = 0.62f, stiffness = 260f)

    /** Departures: quick and sure — leaving must never feel slower than arriving. */
    val leave = androidx.compose.animation.core.spring<Float>(dampingRatio = 1f, stiffness = 1200f)

    /** Layout drift (things making room for other things): critically damped, no bounce. */
    val glide = androidx.compose.animation.core.spring<Float>(dampingRatio = 1f, stiffness = 550f)

    /** The arcane curve, for the rare fade a spring can't carry (color, alpha-only). */
    val arcane = androidx.compose.animation.core.CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

    /** [settle] and [leave] for layout-sized transitions (expand / shrink take an IntSize spring). */
    val settleSize = spring<IntSize>(dampingRatio = 0.85f, stiffness = 380f)
    val leaveSize = spring<IntSize>(dampingRatio = 1f, stiffness = 1200f)

    /** The same pair for slides (offset-typed). */
    val settleInt = spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = 0.85f, stiffness = 380f)
    val leaveInt = spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = 1f, stiffness = 1200f)

    /** How far a pressed surface sinks: enough to feel the tap, never enough to read as a bug. */
    const val PRESS_SCALE = 0.965f
}

/**
 * The reveal pair (2.8.1): every bar, card, row and disclosure that appears in place enters
 * with [KeryxMotion.settle] and leaves with [KeryxMotion.leave] — one arrival, one departure,
 * instead of a dozen `AnimatedVisibility()` defaults each with their own timing.
 */
fun keryxReveal(): EnterTransition = fadeIn(KeryxMotion.settle) + expandVertically(KeryxMotion.settleSize)
fun keryxConceal(): ExitTransition = fadeOut(KeryxMotion.leave) + shrinkVertically(KeryxMotion.leaveSize)

/** The pop pair: chips, badges, tiles — things that appear *as themselves*, not as a row. */
fun keryxPop(): EnterTransition = fadeIn(KeryxMotion.settle) + scaleIn(KeryxMotion.settle, initialScale = 0.86f)
fun keryxVanish(): ExitTransition = fadeOut(KeryxMotion.leave) + scaleOut(KeryxMotion.leave, targetScale = 0.9f)

/**
 * A surface that sinks under the finger: scale toward [KeryxMotion.PRESS_SCALE] while
 * [interactionSource] is pressed, springing back on release. Pair it with the same source's
 * `clickable`/`combinedClickable` so the press the ripple sees is the press the scale sees.
 * Stills to nothing under reduced motion.
 */
@Composable
fun Modifier.keryxPressScale(interactionSource: InteractionSource, scale: Float = KeryxMotion.PRESS_SCALE): Modifier {
    val reduced by rememberReducedMotion()
    val pressed by interactionSource.collectIsPressedAsState()
    val s by animateFloatAsState(
        targetValue = if (pressed && !reduced) scale else 1f,
        animationSpec = KeryxMotion.settle,
        label = "keryxPress",
    )
    // Always the same modifier chain: a layer that swapped in and out on press would re-layout.
    return graphicsLayer { scaleX = s; scaleY = s }
}

/** [keryxPressScale] with its own click: the tile/door/chip case with nothing else to wire. */
@Composable
fun Modifier.keryxPressable(
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    return this
        .keryxPressScale(source)
        .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), enabled = enabled, onClick = onClick)
}

/**
 * The app's one breathing rhythm: a slow alpha pulse between [low] and 1f. Returns 1f (still,
 * fully lit) when [active] is false or the device asked for reduced motion — callers never need
 * their own battery-saver check.
 */
@Composable
fun breathingAlpha(active: Boolean, low: Float = 0.35f, periodMillis: Int = 1600): Float =
    breathingAlphaState(active, low, periodMillis).value

/**
 * [breathingAlpha] as State (3.0 perf). Read its value inside a draw lambda (`drawBehind`,
 * `graphicsLayer`) or a small child scope: a composable that returns a value has no restart
 * scope of its own, so the plain Float form recomposes its WHOLE caller every frame of the pulse.
 * The drawer's running row did that behind the closed drawer for the length of every turn.
 */
@Composable
fun breathingAlphaState(active: Boolean, low: Float = 0.35f, periodMillis: Int = 1600): State<Float> {
    val reduced by rememberReducedMotion()
    if (!active || reduced) return StillBreath
    return rememberInfiniteTransition(label = "keryxBreath").animateFloat(
        initialValue = low,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(periodMillis), RepeatMode.Reverse),
        label = "keryxBreathAlpha",
    )
}

private object StillBreath : State<Float> { override val value = 1f }

/**
 * A border whose colour is read while drawing (3.0 perf), for borders that breathe: the pulse
 * then repaints the edge instead of recomposing everything inside it every frame. The stroke sits
 * inside the bounds, as [androidx.compose.foundation.border] draws it.
 */
fun Modifier.drawnBorder(width: Dp, shape: androidx.compose.ui.graphics.Shape, color: () -> Color): Modifier =
    drawWithCache {
        val w = width.toPx()
        val inner = androidx.compose.ui.geometry.Size((size.width - w).coerceAtLeast(0f), (size.height - w).coerceAtLeast(0f))
        val outline = shape.createOutline(inner, layoutDirection, this)
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(w)
        onDrawWithContent {
            drawContent()
            translate(w / 2f, w / 2f) { drawOutline(outline, color(), style = stroke) }
        }
    }

/**
 * The shimmer ring (2.0): a slow conic gleam of accent→accent-2 traveling a hairline border —
 * the "something alive is happening here" mark for running missions, live turns, and the reply
 * still being dreamed up. Rides over a base ring in [baseColor] (pass it with its alpha already
 * baked in; transparent means no ring, gleam only); stills to that plain ring — or to nothing —
 * when [active] is false or motion is reduced. Takes any [shape] via its outline path. Native
 * SweepGradient + local matrix because Compose's sweep brush can't rotate.
 */
@Composable
fun Modifier.keryxShimmerBorder(
    active: Boolean,
    baseColor: Color,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(KeryxRadius.card),
    strokeWidth: Dp = 1.dp,
    periodMillis: Int = 5200,
): Modifier {
    val reduced by rememberReducedMotion()
    if (!active || reduced) {
        return if (baseColor.alpha > 0f) border(strokeWidth, baseColor, shape) else this
    }
    val accent = MaterialTheme.colorScheme.primary
    val accent2 = MaterialTheme.colorScheme.tertiary
    val angle by rememberInfiniteTransition(label = "keryxShimmer").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(periodMillis, easing = LinearEasing)),
        label = "keryxShimmerAngle",
    )
    return drawWithCache {
        val strokePx = strokeWidth.toPx()
        val outline = shape.createOutline(size, layoutDirection, this)
        val ringPath = androidx.compose.ui.graphics.Path().apply { addOutline(outline) }
        val androidPath = ringPath.asAndroidPath()
        val shader = android.graphics.SweepGradient(
            size.width / 2f,
            size.height / 2f,
            intArrayOf(
                android.graphics.Color.TRANSPARENT,
                accent.copy(alpha = 0.95f).toArgb(),
                accent2.copy(alpha = 0.85f).toArgb(),
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.09f, 0.17f, 0.27f, 1f),
        )
        val matrix = android.graphics.Matrix()
        val paint = android.graphics.Paint().apply {
            isAntiAlias = true
            style = android.graphics.Paint.Style.STROKE
            this.strokeWidth = strokePx
        }
        onDrawWithContent {
            drawContent()
            if (baseColor.alpha > 0f) {
                drawOutline(outline, baseColor, style = Stroke(strokePx))
            }
            matrix.setRotate(angle, size.width / 2f, size.height / 2f)
            shader.setLocalMatrix(matrix)
            paint.shader = shader
            drawContext.canvas.nativeCanvas.drawPath(androidPath, paint)
        }
    }
}

/**
 * Light travel (2.2): while a transition is mid-flight, a band of accent light crosses the
 * surface with it — navigation reads as light moving with you, not screens swapping.
 * [progress] is read in the draw phase only, so the sweep invalidates drawing, never layout.
 *
 * It is built like light rather than like a tint: a long dim **wake** trailing behind, the soft
 * **body**, three thin **filaments** drifting at their own speeds (what gives it texture — a flat
 * band reads as a wash, a bundle of strands reads as something passing), a **prism fringe** where
 * accent2 runs just ahead of accent, and the **blade**, the bright leading edge. Everything scales
 * with sin(pi·p): nothing at rest, brightest mid-journey.
 *
 * ⚠️ Do NOT drive this straight off a transition's progress — see [rememberSweepProgress]. A fast
 * navigation (the agent Hub) finishes in a couple of frames, and the light was gone before it
 * could be seen (second walk: "very very quick on some actions").
 */
/**
 * The gleam's core for the ground underfoot — near-white on the void, ink on parchment. A
 * one-liner so the three call sites stay honest about which they are on.
 */
@Composable
fun keryxSweepCore(): Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color.White else Color(0xFF1F1B14)

fun Modifier.keryxLightSweep(
    accent: Color,
    accent2: Color,
    /**
     * The core of the gleam. On the void it is near-white — light added to darkness. On parchment
     * that is nothing at all: lightening paper is invisible, so the same pass has to travel as a
     * *shadow*, ink laid down rather than light lifted off. Same gesture, opposite sign, because
     * the physical metaphor inverts with the ground.
     */
    core: Color = Color.White,
    progress: () -> Float,
): Modifier = drawWithContent {
    drawContent()
    val p = progress()
    if (p > 0.02f && p < 0.98f) {
        val glow = kotlin.math.sin(p * Math.PI).toFloat()
        val cx = size.width * (p * 1.6f - 0.3f)
        fun band(centre: Float, halfWidth: Float, stops: Array<Pair<Float, Color>>) = drawRect(
            Brush.linearGradient(
                colorStops = stops,
                start = Offset(centre - halfWidth, size.height),
                end = Offset(centre + halfWidth, 0f),
            ),
        )
        // A halo, so the gleam has somewhere to sit and no hard edge — dim enough that on its own
        // it would not be noticed.
        band(
            cx, size.width * 0.26f,
            arrayOf(
                0f to Color.Transparent,
                0.5f to accent.copy(alpha = 0.07f * glow),
                1f to Color.Transparent,
            ),
        )
        // The gleam: ONE narrow specular pass, accent at its shoulders and near-white at its core.
        // A sheen across glass, not a body of colour crossing the page.
        band(
            cx, size.width * 0.075f,
            arrayOf(
                0f to Color.Transparent,
                0.34f to accent.copy(alpha = 0.16f * glow),
                0.5f to core.copy(alpha = 0.17f * glow),
                0.66f to accent2.copy(alpha = 0.14f * glow),
                1f to Color.Transparent,
            ),
        )
    }
}

/**
 * The sweep's own clock.
 *
 * A transition's progress is the wrong tempo to borrow. The page slide takes ~300ms, but opening
 * the agent Hub snaps in a couple of frames, and the light rode that to nothing (second
 * walk: *"it's very very quick on some actions like the agent Hub"*). Light travelling has one
 * speed of its own.
 *
 * So the clock starts when the transition does and runs [durationMs] regardless — and the sweep
 * takes whichever of the two is **further behind**. A snap transition leaves the clock as the only
 * brake, so the light still crosses at its own pace; a slow back-drag leaves the *finger* as the
 * brake, so the light stays under the thumb instead of racing ahead of it and finishing on a
 * screen that hasn't moved yet. Taking the further-ALONG of the two would undo the whole thing:
 * a transition that lands instantly would pin the sweep at 1 and draw nothing.
 *
 * The exit direction is deliberately left riding its driver — the layer is torn down when it
 * reaches zero, so there is nothing left to light.
 */
@Composable
fun rememberSweepProgress(
    durationMs: Int = 620,
    driver: () -> Float,
): () -> Float {
    val clock = remember { Animatable(0f) }
    // Rising off rest, not "mid-flight": a fast transition can go 0 → 1 between two samples, and
    // a window that narrow is never observed at all.
    val started by remember { derivedStateOf { driver() > 0.02f } }
    LaunchedEffect(started) {
        if (started) {
            clock.snapTo(0f)
            clock.animateTo(1f, tween(durationMs, easing = LinearOutSlowInEasing))
        } else {
            clock.snapTo(0f)
        }
    }
    return { minOf(driver(), clock.value) }
}

/** A small status dot that breathes while [alive]; solid and still otherwise. */
@Composable
fun KeryxBreathingDot(color: Color, alive: Boolean, size: Dp = 7.dp) {
    val alpha = breathingAlphaState(active = alive)
    Box(Modifier.size(size).clip(CircleShape).drawBehind { drawRect(color.copy(alpha = color.alpha * alpha.value)) })
}

// --- Section voice -----------------------------------------------------------------------------

/**
 * The one section-header voice: optional status dot, letter-spaced small caps, optional count.
 * Everywhere a list has a heading, it sounds like this.
 */
@Composable
fun KeryxSectionHeader(
    label: String,
    modifier: Modifier = Modifier,
    dotColor: Color? = null,
    count: Int? = null,
    // The heading is TEXT, and 10sp of raw accent on parchment is 3.50:1 — under the 4.5 small
    // text needs, on every section heading in the app. [keryxAccentInk] presses the same hue
    // into the paper; on the void it hands the accent straight back, so dark mode is untouched.
    color: Color = keryxAccentInk(),
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        if (dotColor != null) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
            Spacer(Modifier.width(8.dp))
        }
        Text(
            label.uppercase(),
            fontSize = KeryxType.micro,
            letterSpacing = 2.0.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = chat.keryx.app.theme.CinzelFamily,
            color = color,
        )
        if (count != null) {
            Spacer(Modifier.width(6.dp))
            Text(
                "· $count",
                fontSize = KeryxType.micro,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// --- Card --------------------------------------------------------------------------------------

/**
 * The card recipe (from the hub/mission card that already worked): soft surfaceVariant fill,
 * hairline outline, [KeryxRadius.card] corners. [tint] washes the fill and border toward a status
 * color; [breathing] makes the border pulse with the app's one rhythm (running things breathe).
 */
@Composable
fun KeryxCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    tint: Color? = null,
    breathing: Boolean = false,
    /** How high it stands (3.0 depth): Lifted for the chosen one. */
    height: KeryxDepth.Height = KeryxDepth.Height.Resting,
    /** False when the caller clips [modifier] to the card's shape: it casts the shadow itself,
     *  with [keryxCastShadow] ahead of that clip, or the clip would cut it off. */
    castShadow: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(KeryxRadius.card)
    val borderBase = tint ?: MaterialTheme.colorScheme.outline
    // Makeover: a card you can tap gives under the finger, like every other tile in the app.
    val source = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .let { if (onClick != null) it.keryxPressScale(source) else it }
            // 3.0 depth: the card stands up from the page (KeryxDepth.kt) instead of lying in it
            // as a 35% wash with a hairline box round it.
            .keryxRaised(shape, height = height, tint = tint, castShadow = castShadow)
            // Running things used to pulse; now the shimmer gleam travels their border (2.0).
            // At rest the lit rim is the edge, so no second ring is drawn over it.
            .keryxShimmerBorder(
                active = breathing,
                baseColor = if (breathing) borderBase.copy(alpha = 0.25f) else Color.Transparent,
                shape = shape,
            )
            .let {
                if (onClick != null) it.clickable(
                    interactionSource = source, indication = androidx.compose.material3.ripple(), onClick = onClick,
                ) else it
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        content = content,
    )
}

// --- The space ---------------------------------------------------------------------------------

/**
 * KeryxSpace — the full-screen "a place you go" scaffold the Agent Hub pioneered (1.21), now
 * shared: dusk gradient, braille-snake emblem, letter-spaced title, a live slot under the title
 * (breathing dot + status line), optional action icons, close X, optional floating action.
 *
 * [standalone] spaces host their own Dialog window (nested viewers that overlay another space).
 * Spaces that live on the navigation stack pass false — KeryxNavHost owns their window, their
 * transition, and their back gesture (2.0 Phase 1).
 */
@Composable
fun KeryxSpace(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    liveSlot: @Composable () -> Unit = {},
    actions: @Composable () -> Unit = {},
    floating: (@Composable () -> Unit)? = null,
    standalone: Boolean = true,
    /** A spoke inside a hub (2.10): the emblem's seat holds a back arrow to the hub instead. */
    onBack: (() -> Unit)? = null,
    /** The first-visit hint the header wears (3.0, [chat.keryx.app.presentation.tour.KeryxHints]). */
    hint: String? = null,
    /** A bar along the bottom edge (3.2 edges, usually a [KeryxEdgeBar]): drawn to the screen's
     *  true edge, below the content, padding for the navigation bar itself. */
    bottomBar: (@Composable () -> Unit)? = null,
    /** The content draws its own bar on the bottom edge (one that needs the content's state,
     *  like Missions' lane switcher): the space stops padding the bottom, and the bar pads for
     *  the navigation bar itself ([KeryxEdgeBar] does). */
    ownsBottomEdge: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (standalone) {
        Dialog(
            onDismissRequest = onClose,
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            // Its own window, so its own notice layer: a notice raised in here (Tap-In's
            // "steered") is drawn in here, not under the dialog in the activity.
            KeryxSnackLayer(Modifier.fillMaxSize()) {
                KeryxSpaceBody(title, onClose, modifier, liveSlot, actions, floating, onBack, hint, bottomBar, ownsBottomEdge, content)
            }
        }
    } else {
        KeryxSpaceBody(title, onClose, modifier, liveSlot, actions, floating, onBack, hint, bottomBar, ownsBottomEdge, content)
    }
}

/**
 * The choice control (2.10): a small, mutually-exclusive set — theme mode, bubble style, text
 * size — as one segmented row. Replaces the piles of FilterChips that each section grew on its
 * own; one primitive, so a choice reads the same everywhere it is offered.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeryxSegmented(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Up to four, the row divides the width evenly. Past that an even division is narrower than
    // the labels, so the set wraps into a grid (3.0): it used to scroll sideways, which hid the
    // fifth option past the edge where nobody looked for it.
    if (options.size > 4) {
        KeryxChoiceGrid(options, selected, onSelect, modifier)
        return
    }
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        options.forEachIndexed { i, (id, label) ->
            SegmentedButton(
                selected = id == selected,
                onClick = { onSelect(id) },
                shape = SegmentedButtonDefaults.itemShape(index = i, count = options.size),
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                    activeContentColor = MaterialTheme.colorScheme.onSurface,
                    inactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
                icon = {},
            ) {
                Text(label, fontSize = KeryxType.caption, maxLines = 1, softWrap = false)
            }
        }
    }
}

/**
 * [KeryxSegmented] past four options: equal cells, three to a row, so every name is on screen.
 * Same fill and outline as a segment; the chosen one is also set in SemiBold, so the choice
 * doesn't rest on the tint alone.
 */
@Composable
private fun KeryxChoiceGrid(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    columns: Int = 3,
) {
    val shape = RoundedCornerShape(KeryxRadius.field)
    Column(
        modifier = modifier.fillMaxWidth().selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (id, label) ->
                    val on = id == selected
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(shape)
                            .background(if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent)
                            .border(1.dp, MaterialTheme.colorScheme.outline, shape)
                            .selectable(selected = on, role = Role.RadioButton, onClick = { onSelect(id) })
                            .padding(horizontal = 8.dp),
                    ) {
                        Text(
                            label,
                            fontSize = KeryxType.caption,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                }
                // A short last row keeps the cells the same width as the rows above it.
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * A hub's row (2.10): glyph, title, one line of what is behind it, a chevron. Settings' section
 * list and the Gateway's spokes are the same row — one primitive, so "a place with rooms in it"
 * reads the same wherever the app has one. [badge] pins a count to the glyph's corner.
 *
 * Inside a [KeryxHubGroup] (makeover) the row drops its own tile and lies flat in the group's
 * card; the group draws the ground and the hairlines. [trailing] is a short value or count
 * that sits before the chevron ("12", "Off"). The row sinks under the finger either way.
 */
@Composable
fun KeryxHubRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    badge: Int = 0,
    trailing: String? = null,
    onClick: () -> Unit,
) {
    val grouped = LocalHubGroup.current
    val source = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .let { if (grouped) it else it.padding(vertical = KeryxSpacing.xs) }
            .keryxPressScale(source, scale = if (grouped) GROUPED_PRESS_SCALE else KeryxMotion.PRESS_SCALE)
            .let {
                if (grouped) it.clip(RoundedCornerShape(KeryxRadius.field))
                else it.keryxRaised(RoundedCornerShape(KeryxRadius.card))
            }
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), onClick = onClick)
            .heightIn(min = KeryxSpacing.rowMin)
            .padding(horizontal = KeryxSpacing.m, vertical = if (grouped) KeryxSpacing.m else KeryxSpacing.l),
    ) {
        Box(modifier = Modifier.size(22.dp)) {
            Icon(
                icon, contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxSize(),
            )
            if (badge > 0) Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 8.dp, y = (-6).dp)
                    .requiredHeight(16.dp)
                    .requiredWidthIn(min = 16.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .padding(horizontal = 4.dp),
            ) {
                Text(
                    text = if (badge > 99) "99+" else badge.toString(),
                    color = contrastColorFor(MaterialTheme.colorScheme.primary),
                    fontSize = KeryxType.micro,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.width(KeryxSpacing.l))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = KeryxType.title, color = MaterialTheme.colorScheme.onSurface)
            if (subtitle.isNotBlank()) Text(
                subtitle, fontSize = KeryxType.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        if (!trailing.isNullOrBlank()) {
            Spacer(Modifier.width(KeryxSpacing.s))
            Text(
                trailing, fontSize = KeryxType.body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(KeryxSpacing.xs))
        Icon(
            KeryxGlyphs.ChevronRight, contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.size(20.dp),
        )
    }
}

/** A row inside a group is part of a larger surface, so it sinks less than a lone tile. */
internal const val GROUPED_PRESS_SCALE = 0.985f

/** True inside a [KeryxHubGroup]: rows lie flat in the group's card instead of wearing their own. */
internal val LocalHubGroup = staticCompositionLocalOf { false }

/**
 * Rows that belong together, in one card under one small heading (makeover). Nine identical
 * tiles read as nine equal things; three or four labelled cards read as a map. The rows inside
 * are plain [KeryxHubRow]s, separated with [KeryxHubDivider].
 */
@Composable
fun KeryxHubGroup(
    label: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth().padding(top = if (label != null) KeryxSpacing.xl else KeryxSpacing.m)) {
        // The label starts where the rows' icons start, so the group reads as one column.
        if (label != null) KeryxSectionHeader(label, modifier = Modifier.padding(start = KeryxSpacing.l, bottom = KeryxSpacing.s))
        val shape = RoundedCornerShape(KeryxRadius.sheet)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .keryxRaised(shape)
                .padding(4.dp),
        ) {
            CompositionLocalProvider(LocalHubGroup provides true) { content() }
        }
    }
}

/** The hairline between two rows of a [KeryxHubGroup], inset to start under the titles. */
@Composable
fun KeryxHubDivider() {
    androidx.compose.material3.HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
        // Starts under the titles: group inset + row inset + icon + gap.
        modifier = Modifier.padding(start = KeryxSpacing.xs + KeryxSpacing.m + 22.dp + KeryxSpacing.l, end = KeryxSpacing.m),
    )
}

@Composable
private fun KeryxSpaceBody(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    liveSlot: @Composable () -> Unit = {},
    actions: @Composable () -> Unit = {},
    floating: (@Composable () -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    hint: String? = null,
    bottomBar: (@Composable () -> Unit)? = null,
    ownsBottomEdge: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    // The bottom bar steps aside while the keyboard is up: the keyboard is the bottom edge then.
    val imeUp = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    val bar = bottomBar?.takeIf { !imeUp }
    val edge = (bar != null || ownsBottomEdge) && !imeUp
    // Arrival breath (2.0): the space's contents rise the last few dp into place just behind the
    // nav transition — a trailing second layer of the same motion, so arriving reads as depth.
    val reduced by rememberReducedMotion()
    val arrival = remember { androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (reduced) arrival.snapTo(1f) else arrival.animateTo(1f, KeryxMotion.settle)
    }
    Box(Modifier.fillMaxSize().keryxDuskSky()) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .then(
                    // The keyboard counts as a bar: a search field's results end above it, not under it.
                    if (!edge) Modifier.padding(bottom = 12.dp).windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.ime))
                    // With a bottom bar the bar owns the bottom edge and its inset.
                    else Modifier.windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                )
                .graphicsLayer {
                    alpha = 0.4f + 0.6f * arrival.value
                    translationY = (1f - arrival.value) * 10.dp.toPx()
                },
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                // 3.2 "Ordered": the seat's icon and the close button's icon both sit on the
                // gutter, in line with the content's edge below them.
                modifier = Modifier.padding(start = KeryxSpacing.xs, end = KeryxSpacing.xs, top = KeryxSpacing.s),
            ) {
                // The emblem's seat: the snake on a hub, the way back on a spoke. Same 48dp,
                // so the title does not shift when you step in or out.
                if (onBack != null) {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(
                            androidx.compose.material.icons.Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.chat_back),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else Box(modifier = Modifier.size(48.dp)) {
                    BrailleSnakeAnimation(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.primary,
                        color2 = MaterialTheme.colorScheme.tertiary,
                        snakeLength = 12,
                        periodMillis = 3600,
                        glyphSize = 8f,
                    )
                }
                Column(
                    modifier = Modifier.padding(start = KeryxSpacing.m).weight(1f)
                        .then(if (hint != null) Modifier.tourTarget(hint) else Modifier),
                ) {
                    // One line, shrinking to fit: a space with a full row of actions (the artifact
                    // viewer has five) left its title so little room it broke mid-word ("ARTIF / ACT").
                    Text(
                        title.uppercase(),
                        fontWeight = FontWeight.SemiBold,
                        // 5 sp at the full 18 sp, shrinking with the type (a fixed 5 sp alone
                        // still clipped "ARTIFACT" at the smallest size).
                        letterSpacing = 0.28.em,
                        fontFamily = chat.keryx.app.theme.CinzelFamily,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(
                            minFontSize = 11.sp, maxFontSize = KeryxType.headline, stepSize = 0.5.sp,
                        ),
                    )
                    liveSlot()
                }
                actions()
                IconButton(onClick = onClose) {
                    Icon(
                        KeryxGlyphs.Close,
                        contentDescription = stringResource(R.string.chat_close_named, title),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (bar == null) content()
            else {
                Column(Modifier.weight(1f).fillMaxWidth(), content = content)
                bar()
            }
        }
        if (floating != null) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .windowInsetsPadding(WindowInsets.systemBars)
                    .padding(KeryxSpacing.gutter),
            ) { floating() }
        }
    }
}

// --- Sheet chrome ------------------------------------------------------------------------------

/**
 * A hard fling in a sheet's list used to reach the top with velocity left over; the sheet took
 * it, dragged a few px and sprang back — the bounce (1.13 fixed it in the Hub; the Hub's rewrite
 * dropped it and the Missions card sheet grew it back). Swallow what a fling or its overscroll
 * side effect leaves.
 *
 * But only a fling the LIST threw (3.0). It used to swallow every fling, including the one that
 * ends a finger dragging the sheet itself down from its content: the sheet then settled with no
 * speed at all and sprang back up unless it had been dragged past half way, so a card took
 * swipe after swipe to put away. When the finger has pulled the sheet (a drag the list could
 * not take, downward), the fling that follows is the sheet's, and passes.
 */
internal class SheetFlingTamer(
    /** Fling speed (px/s, downward) that closes a sheet the finger has been pulling. */
    private val closeSpeed: Float,
    /** Puts the sheet away (hide, then dismiss). */
    private val close: suspend () -> Unit,
) : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
    /** This gesture moved the sheet, not only the list. */
    private var pulledSheet = false

    /*
     * 3.1 (11-16): passing the fling on in onPostFling was not enough. By then the list had
     * already spent it: the list flings first, every frame of that fling is a SideEffect scroll
     * this tamer swallows, so the list counts it as consumed and runs the fling out to nothing.
     * The sheet got ~0 speed and settled by distance alone, and a short quick flick (the usual
     * thumb swipe, shorter than the threshold) sprang back — swipe after swipe on Missions cards
     * and the new-job editor. So the sheet's fling is taken BEFORE the list sees it.
     */
    override suspend fun onPreFling(available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity {
        if (pulledSheet && available.y >= closeSpeed) {
            pulledSheet = false
            close()
            return available
        }
        return androidx.compose.ui.unit.Velocity.Zero
    }

    override fun onPostScroll(
        consumed: androidx.compose.ui.geometry.Offset,
        available: androidx.compose.ui.geometry.Offset,
        source: androidx.compose.ui.input.nestedscroll.NestedScrollSource,
    ): androidx.compose.ui.geometry.Offset {
        if (source == androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput) {
            if (available.y > 0f) pulledSheet = true
            return androidx.compose.ui.geometry.Offset.Zero
        }
        return if (source == androidx.compose.ui.input.nestedscroll.NestedScrollSource.SideEffect) available
        else androidx.compose.ui.geometry.Offset.Zero
    }

    override suspend fun onPostFling(
        consumed: androidx.compose.ui.unit.Velocity,
        available: androidx.compose.ui.unit.Velocity,
    ): androidx.compose.ui.unit.Velocity {
        val pass = pulledSheet
        pulledSheet = false
        return if (pass) androidx.compose.ui.unit.Velocity.Zero else available
    }
}

/**
 * The one bottom-sheet shell: [KeryxRadius.sheet] corners, surface color, an optional
 * letter-spaced title row in the section voice. Every ModalBottomSheet in the app wears this.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeryxSheet(
    onDismiss: () -> Unit,
    title: String? = null,
    // Open or closed, no half-way stop (3.0): with one, a swipe down from a tall sheet only
    // halved it and a second swipe was needed to put it away.
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    content: @Composable ColumnScope.() -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val accent2 = MaterialTheme.colorScheme.tertiary
    // Arrival breath (2.8.1): the sheet's contents rise the last few dp into place behind the
    // sheet's own slide — the same trailing second layer every space arrives with.
    val reduced by rememberReducedMotion()
    val arrival = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (reduced) arrival.snapTo(1f) else arrival.animateTo(1f, KeryxMotion.settle)
    }
    val closeSpeed = with(androidx.compose.ui.platform.LocalDensity.current) { 200.dp.toPx() }
    val currentDismiss by androidx.compose.runtime.rememberUpdatedState(onDismiss)
    val tamer = remember(sheetState, closeSpeed) {
        SheetFlingTamer(closeSpeed) {
            sheetState.hide()
            currentDismiss()
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = KeryxRadius.sheet, topEnd = KeryxRadius.sheet),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = {
            // The handle in the app's own light: a short accent hairline, not Material's grey pill.
            Box(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.width(36.dp).size(width = 36.dp, height = 3.dp).clip(CircleShape)
                        .background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.7f), accent2.copy(alpha = 0.55f)))),
                )
            }
        },
    ) {
        // A sheet is its own window: notices raised while it is open are drawn on it, where
        // an Undo can still be tapped, not under its scrim (2.16).
        KeryxSnackLayer(Modifier.fillMaxWidth()) {
        Column(
            // 3.0 depth: the sheet's crown catches the light, so it reads as a plane laid over
            // the page rather than the page changing colour.
            Modifier.fillMaxWidth().keryxTopLight().nestedScroll(tamer).graphicsLayer {
                alpha = 0.4f + 0.6f * arrival.value
                translationY = (1f - arrival.value) * 10.dp.toPx()
            },
        ) {
            if (title != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = KeryxSpacing.gutter),
                ) {
                    KeryxSectionHeader(title)
                }
            }
            content()
        }
        }
    }
}


/**
 * Rows of soft bars standing in for a list that is on its way (makeover) — the page has its
 * shape before it has its words, instead of a line of "Loading…" that then jumps. The bars
 * breathe on the app's one rhythm (still under Battery Saver), and say "Loading" to TalkBack.
 */
@Composable
fun KeryxSkeleton(rows: Int = 4, modifier: Modifier = Modifier) {
    val breath = breathingAlphaState(active = true, low = 0.45f, periodMillis = 1100)
    val ink = MaterialTheme.colorScheme.onSurface
    Column(
        modifier = modifier
            .fillMaxWidth()
            .keryxLoadingSemantics(),
    ) {
        repeat(rows) { i ->
            // Ragged widths so it reads as text, not a progress bar.
            val first = listOf(0.42f, 0.55f, 0.36f, 0.48f)[i % 4]
            val second = listOf(0.86f, 0.72f, 0.80f, 0.66f)[i % 4]
            Column(Modifier.fillMaxWidth().padding(vertical = 9.dp)) {
                Box(
                    Modifier.fillMaxWidth(first).height(12.dp).clip(RoundedCornerShape(6.dp))
                        .drawBehind { drawRect(ink.copy(alpha = 0.10f * breath.value)) },
                )
                Spacer(Modifier.height(7.dp))
                Box(
                    Modifier.fillMaxWidth(second).height(8.dp).clip(RoundedCornerShape(4.dp))
                        .drawBehind { drawRect(ink.copy(alpha = 0.07f * breath.value)) },
                )
            }
        }
    }
}

/** One breathing bar for a single line still on its way (a headline being read), where a full
 *  [KeryxSkeleton] would be taller than the line it stands in for. */
@Composable
fun KeryxSkeletonLine(fraction: Float = 0.6f, height: Dp = 10.dp, modifier: Modifier = Modifier) {
    val breath = breathingAlphaState(active = true, low = 0.45f, periodMillis = 1100)
    val ink = MaterialTheme.colorScheme.onSurface
    Box(
        modifier
            .fillMaxWidth(fraction)
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .drawBehind { drawRect(ink.copy(alpha = 0.10f * breath.value)) }
            .keryxLoadingSemantics(),
    )
}

@Composable
private fun Modifier.keryxLoadingSemantics(): Modifier {
    val loading = stringResource(R.string.chat_loading_a11y)
    return semantics { contentDescription = loading }
}


/** "›" in left-to-right languages, "‹" in Arabic and Hebrew: a text chevron that points onward. */
@androidx.compose.runtime.Composable
fun forwardChevron(): String =
    if (androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) "‹" else "›"
