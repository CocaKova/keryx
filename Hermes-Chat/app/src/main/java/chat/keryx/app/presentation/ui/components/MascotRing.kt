package chat.keryx.app.presentation.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import chat.keryx.app.R
import chat.keryx.app.buttons.ButtonBoard
import chat.keryx.app.theme.CinzelFamily
import chat.keryx.core.model.ButtonGroups
import chat.keryx.core.model.ButtonStates
import chat.keryx.core.model.DotFaces
import chat.keryx.core.model.RingGeometry
import chat.keryx.core.model.RingRank
import chat.keryx.core.model.WaxSeal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The mascot's ring (3.2): hold the agent's face by the composer and your buttons fan out above
 * it on an ink arc, like a hand of cards. Slide to one (it becomes a wax seal) and let go to run
 * it; let go on More for all of them; let go anywhere else and nothing runs. A long-press and
 * lift with no slide leaves the ring open for taps (TalkBack, one hand).
 *
 * Drawn in pen and wax, never glass: hairlines, tick marks, small four-point stars, a dotted
 * pencil line, the user's accent only on the seal. The face's trigger ([MascotRingTrigger])
 * follows the finger; the layer ([MascotRingOverlay]) covers the whole window so the ring can
 * sit at the screen's middle whatever the trigger's corner. Nothing here runs while it is shut.
 */
@Stable
class MascotRingState {
    /** The ring is up (or folding away after this turns false). */
    var open by mutableStateOf(false)
        private set
    /** The finger that opened it is still down. */
    var held by mutableStateOf(false)
        private set
    /** Where that finger is, in root pixels; null when nothing is held. */
    var finger by mutableStateOf<Offset?>(null)
        private set
    /** The finger left the spot it pressed: a lift then is a let-go, not a lift-to-tap. */
    var moved by mutableStateOf(false)
        private set
    /** Bumps on every let-go of a held ring. */
    var releases by mutableIntStateOf(0)
        private set
    /** Bumps on every opening, so each one deals its coins afresh. */
    var openings by mutableIntStateOf(0)
        private set
    /** Whose face sits in the middle (the chat's agent). */
    var face by mutableStateOf<WorkingFace?>(null)
    /** The composer's top edge, in root pixels: the ring stands just above it. */
    var composerTop by mutableFloatStateOf(Float.NaN)
    /** The More sheet (every button, by what it acts on) is up. */
    var moreOpen by mutableStateOf(false)

    private var downAt: Offset? = null

    fun openHeld(at: Offset, face: WorkingFace?) {
        this.face = face
        finger = at; downAt = at; moved = false; held = true
        open = true
        openings++
    }

    fun openForTaps(face: WorkingFace? = this.face) {
        this.face = face
        finger = null; downAt = null; moved = false; held = false
        moreOpen = false
        open = true
        openings++
    }

    internal fun move(to: Offset, slopPx: Float) {
        finger = to
        val from = downAt ?: return
        if (!moved && (to - from).getDistance() > slopPx) moved = true
    }

    internal fun release() {
        if (!held) return
        held = false
        releases++
    }

    internal fun forgetFinger() { finger = null }

    fun close() {
        open = false
        held = false
        finger = null
    }

    fun openMore() {
        close()
        moreOpen = true
    }
}

/** The window's one ring; null where nothing provides it (a preview, the tile's sheet). */
val LocalMascotRing = staticCompositionLocalOf<MascotRingState?> { null }

/**
 * The agent's face at the composer's edge, and the way into the ring: hold it and slide (a
 * tick on the hold), or tap it for a ring you tap. With no buttons yet, either one says how
 * to make the first ([onHint]).
 */
@Composable
fun MascotRingTrigger(face: WorkingFace, hasButtons: Boolean, onHint: () -> Unit, modifier: Modifier = Modifier) {
    val ring = LocalMascotRing.current ?: return
    val haptics = LocalKeryxHaptics.current
    val label = stringResource(R.string.ring32_open)
    val slop = with(LocalDensity.current) { RING_SLOP.toPx() }
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val enabled by rememberUpdatedState(hasButtons)
    val hint by rememberUpdatedState(onHint)
    val who by rememberUpdatedState(face)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            // The status line's own height: its pills are a little shorter still.
            .size(TRIGGER_TARGET)
            .onGloballyPositioned { coords[0] = it }
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = label
                onClick(label) { if (enabled) ring.openForTaps(who) else hint(); true }
            }
            .pointerInput(ring) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val long = awaitLongPressOrCancellation(down.id)
                    if (long == null) {
                        // Lifted before the hold: a tap opens the ring for taps.
                        val up = currentEvent.changes.firstOrNull { it.id == down.id }
                        if (up != null && up.changedToUp() && !up.isConsumed) {
                            up.consume()
                            if (enabled) { haptics.commit(); ring.openForTaps(who) } else hint()
                        }
                        return@awaitEachGesture
                    }
                    haptics.press()
                    if (!enabled) { hint(); return@awaitEachGesture }
                    val c = coords[0] ?: return@awaitEachGesture
                    long.consume()
                    ring.openHeld(c.localToRoot(long.position), who)
                    try {
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            ch.consume()
                            if (!ch.pressed) break
                            ring.move(c.localToRoot(ch.position), slop)
                        }
                    } catch (e: CancellationException) {
                        ring.release()
                        throw e
                    }
                    ring.release()
                }
            },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(TRIGGER_FACE)
                .clip(CircleShape)
                .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f), CircleShape),
        ) {
            DotMascot(face.face, face.accent, TRIGGER_FACE, animate = false)
        }
    }
}

/**
 * The ring's layer, once per window, over everything: the ring while it is up, the More sheet,
 * and the confirm a destructive button asks for (it outlives the ring that asked).
 */
@Composable
fun MascotRingOverlay(ring: MascotRingState) {
    val board = rememberButtonBoard() ?: return
    val tap = rememberButtonTap(board, onDeclined = { ring.close() })
    if (ring.moreOpen) RingMoreSheet(
        board = board,
        face = ring.face,
        onBack = { ring.openForTaps() },
        onDismiss = { ring.moreOpen = false },
    )
    var present by remember { mutableStateOf(false) }
    LaunchedEffect(ring.open) { if (ring.open) present = true }
    if (ring.open || present) RingLayer(ring, board, tap, onGone = { present = false })
}

private val RING_SLOP = 24.dp
private val TRIGGER_FACE = 28.dp
private val TRIGGER_TARGET = 40.dp
private val COIN = 52.dp
private val COIN_BOX = 72.dp
private val FACE = 72.dp
private val MAX_RADIUS = 150.dp
/** The inner stars: where along the fan (0 = first slot side) and how deep (in radii). */
private val STAR_FRACTIONS = listOf(0.04f, 0.2f, 0.33f, 0.5f, 0.64f, 0.8f, 0.96f)
private val STAR_DEPTHS = listOf(0.9f, 0.7f, 0.98f, 0.78f, 0.95f, 0.68f, 0.88f)
/** How long a run's good news stays before the ring folds away. */
private const val RESULT_HOLD_MS = 1_600L

@Composable
private fun RingLayer(
    ring: MascotRingState,
    board: ButtonBoard,
    tap: (ButtonBoard.Button) -> Unit,
    onGone: () -> Unit,
) {
    val density = LocalDensity.current
    val haptics = LocalKeryxHaptics.current
    val reduced by rememberReducedMotion()
    val cs = MaterialTheme.colorScheme
    val ink = cs.onSurface
    val quiet = cs.onSurfaceVariant
    val paper = cs.surface
    val accent = cs.primary
    val buttons by board.buttons.collectAsState()
    val pins by board.pins.collectAsState()
    val uses by board.uses.collectAsState()
    val states by board.states.collectAsState()
    val checking by board.checking.collectAsState()
    val runs by board.runs.collectAsState()
    val now = rememberMinuteClock()
    val openings = ring.openings
    // Dealt once per opening: a run that bumps a tap count must not reshuffle the hand.
    val picks = remember(openings, buttons) { board.ring(buttons, pins, uses) }
    val slots = remember(picks.size) { RingGeometry.slots(picks.size) }
    val fallbackFace = remember(accent) { WorkingFace(DotFaces.forName("keryx"), accent) }
    val face = ring.face ?: fallbackFace

    var origin by remember { mutableStateOf(Offset.Zero) }
    var layer by remember { mutableStateOf(Size.Zero) }
    val radius = with(density) { minOf(MAX_RADIUS.toPx(), layer.width / 2f - (KeryxSpacing.gutter + COIN / 2 + KeryxSpacing.xs).toPx()) }
        .coerceAtLeast(with(density) { 96.dp.toPx() })
    val anchor = with(density) {
        val top = if (ring.composerTop.isNaN()) layer.height - 96.dp.toPx() else ring.composerTop - origin.y
        val y = top - KeryxSpacing.m.toPx() - FACE.toPx() / 2f
        // Room above for the coins and the readout, whatever the keyboard did to the composer.
        Offset(layer.width / 2f, y.coerceAtLeast(radius + 220.dp.toPx()))
    }
    val slotPoints = slots.map { a -> RingGeometry.point(a, radius).let { (x, y) -> anchor + Offset(x, y) } }

    // --- What the finger is doing ------------------------------------------------------------
    var fired by remember(openings) { mutableStateOf<Int?>(null) }
    /** What the fired button said when it was let go on ("Sleep office-pc"), kept through its run. */
    var firedTitle by remember(openings) { mutableStateOf("") }
    var aimedOnce by remember(openings) { mutableStateOf(false) }
    var over by remember(openings) { mutableStateOf<ButtonBoard.Run.Over?>(null) }
    val aim = if (fired != null) null else ring.finger?.let { f ->
        val l = f - origin
        RingGeometry.aim(l.x - anchor.x, l.y - anchor.y, radius, slots)
    }
    val shown = fired ?: aim
    LaunchedEffect(aim) {
        if (aim != null && ring.held) { haptics.commit(); aimedOnce = true }
    }
    val firedButton = fired?.let { picks.getOrNull(it) }
    fun fire(i: Int) {
        val b = picks.getOrNull(i) ?: return
        fired = i
        firedTitle = b.face(states[b.id])
        tap(b)
    }
    val releasesAtOpen = remember(openings) { ring.releases }
    LaunchedEffect(ring.releases) {
        if (ring.releases == releasesAtOpen || !ring.open) return@LaunchedEffect
        val l = ring.finger?.let { it - origin }
        val at = l?.let { RingGeometry.aim(it.x - anchor.x, it.y - anchor.y, radius, slots) }
        ring.forgetFinger()
        when {
            at == null -> if (ring.moved || aimedOnce) ring.close()
            at == slots.lastIndex -> { haptics.commit(); ring.openMore() }
            else -> fire(at ?: return@LaunchedEffect)
        }
    }
    // The run's answer: good news for a moment, then the ring folds; a failure stays put.
    val run = firedButton?.let { runs[it.id] }
    LaunchedEffect(run) { if (run is ButtonBoard.Run.Over) over = run }
    LaunchedEffect(over) {
        val o = over ?: return@LaunchedEffect
        if (o.ok) { haptics.completion(); delay(RESULT_HOLD_MS); ring.close() }
    }
    BackHandler(enabled = ring.open) { ring.close() }

    // --- Motion ---------------------------------------------------------------------------------
    val presence = remember { Animatable(0f) }
    val arc = remember { Animatable(0f) }
    val deal = remember { List(RingRank.MAX + 1) { Animatable(0f) } }
    LaunchedEffect(ring.open, openings) {
        if (ring.open) {
            board.freshen(picks.map { it.id })
            if (reduced) {
                arc.snapTo(1f)
                deal.forEach { it.snapTo(1f) }
                presence.animateTo(1f, KeryxMotion.settle)
            } else coroutineScope {
                launch { presence.animateTo(1f, KeryxMotion.glide) }
                launch { arc.animateTo(1f, KeryxMotion.glide) }
                // Dealt out of the face one after another, like a hand of cards.
                deal.forEachIndexed { i, a -> launch { delay(DEAL_STAGGER_MS * i); a.animateTo(1f, KeryxMotion.float) } }
            }
        } else {
            if (!reduced) coroutineScope {
                // Folded back into the face.
                deal.forEach { a -> launch { a.animateTo(0f, KeryxMotion.leave) } }
                launch { arc.animateTo(0f, KeryxMotion.leave) }
            }
            presence.animateTo(0f, KeryxMotion.leave)
            onGone()
        }
    }
    // Breathing while it is up: the stars twinkle, the coins float a little. Still for reduced
    // motion, where the loop is never started at all. Read only in the draw and placement phases
    // (through [twinkle]), so each beat redraws the stars and moves the coins without recomposing
    // the ring.
    val twinkleAnim: State<Float>? = if (reduced) null else {
        val breath = androidx.compose.animation.core.rememberInfiniteTransition(label = "ringBreath")
        breath.animateFloat(
            initialValue = 0f, targetValue = 1f, animationSpec =
            androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(BREATH_MS, easing = androidx.compose.animation.core.LinearEasing)),
            label = "ringTwinkle",
        )
    }
    val twinkle: () -> Float = { twinkleAnim?.value ?: 0f }
    val swell = List(RingRank.MAX + 1) { i ->
        animateFloatAsState(if (shown == i) 1f else 0f, if (reduced) snap() else KeryxMotion.settle, label = "ringSeal$i").value
    }
    val pencil = remember { Animatable(0f) }
    LaunchedEffect(shown) {
        pencil.snapTo(0f)
        if (shown != null) { if (reduced) pencil.snapTo(1f) else pencil.animateTo(1f, KeryxMotion.glide) }
    }
    val stamp = remember { Animatable(0f) }
    val motes = remember { Animatable(0f) }
    val hop = remember { Animatable(0f) }
    LaunchedEffect(fired) {
        if (fired == null || reduced) return@LaunchedEffect
        coroutineScope {
            // Pressed like a stamp: a short squash and settle; ink motes drift up; the face hops.
            launch { stamp.animateTo(1f, KeryxMotion.leave); stamp.animateTo(0f, KeryxMotion.settle) }
            launch { motes.snapTo(0f); motes.animateTo(1f, KeryxMotion.settle) }
            launch { hop.animateTo(1f, KeryxMotion.leave); hop.animateTo(0f, KeryxMotion.settle) }
        }
    }

    // --- Drawing ------------------------------------------------------------------------------------
    val closeLabel = stringResource(R.string.chat_close)
    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { origin = it.positionInRoot(); layer = Size(it.size.width.toFloat(), it.size.height.toFloat()) }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClickLabel = closeLabel,
                enabled = ring.open && !ring.held,
            ) { ring.close() },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val p = presence.value.coerceIn(0f, 1f)
            drawRect(cs.background.copy(alpha = 0.8f * p))
            val span = slots.first() + ARC_MARGIN to slots.last() - ARC_MARGIN
            drawSoftArc(anchor, radius, span, arc.value.coerceIn(0f, 1f), ink.copy(alpha = 0.35f * p))
            drawInnerStars(anchor, radius * 0.72f, span, arc.value.coerceIn(0f, 1f), quiet.copy(alpha = p), twinkle(), shown?.let { slots.getOrNull(it) }, shown?.let { swell.getOrNull(it) } ?: 0f)
            shown?.let { i ->
                val target = slotPoints.getOrNull(i) ?: return@let
                val dir = (target - anchor).let { it / it.getDistance().coerceAtLeast(1f) }
                val from = anchor + dir * (FACE.toPx() / 2f + 4.dp.toPx())
                val to = target - dir * (COIN.toPx() / 2f * 1.25f)
                val end = from + (to - from) * pencil.value.coerceIn(0f, 1f)
                drawLine(
                    accent.copy(alpha = 0.8f * p), from, end, strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.1f, 6.dp.toPx())),
                )
                drawStar(end, 5.dp.toPx(), accent.copy(alpha = p * pencil.value.coerceIn(0f, 1f)))
            }
            val m = motes.value
            val at = fired?.let { slotPoints.getOrNull(it) }
            if (at != null && m > 0f && m < 1f) {
                repeat(7) { k ->
                    val a = (k * 51f + 18f) * PI.toFloat() / 180f
                    val start = at + Offset(cos(a), sin(a)) * (COIN.toPx() * 0.45f)
                    val drift = Offset((k - 3) * 4.dp.toPx() * m, -(30 + 6 * (k % 3)).dp.toPx() * m)
                    drawCircle(lerp(accent, ink, (k % 2) * 0.5f).copy(alpha = (1f - m).coerceIn(0f, 1f) * 0.85f), radius = (1.2f + (k % 2) * 0.6f).dp.toPx(), center = start + drift)
                }
            }
        }

        // The face, in the middle of it all.
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .offset { IntOffset((anchor.x - FACE.toPx() / 2f).roundToInt(), (anchor.y - FACE.toPx() / 2f).roundToInt()) }
                .size(FACE)
                .graphicsLayer {
                    alpha = presence.value.coerceIn(0f, 1f)
                    translationY = -hop.value * 16.dp.toPx()
                    scaleX = 1f + hop.value * 0.05f
                    scaleY = 1f - hop.value * 0.05f
                }
                .clip(CircleShape)
                .background(paper)
                .border(1.25.dp, ink.copy(alpha = 0.45f), CircleShape),
        ) {
            DotMascot(face.face, face.accent, FACE - KeryxSpacing.s, backdrop = false)
        }

        // The coins, and More after the gap.
        val tapsOn = ring.open && !ring.held && fired == null
        slots.indices.forEach { i ->
            val more = i == slots.lastIndex
            val b = picks.getOrNull(i)
            if (!more && b == null) return@forEach
            val known = b?.let { states[it.id] }
            val faceLabel = b?.face(known) ?: stringResource(R.string.ring32_more)
            val d = deal[i].value
            val still = reduced || ring.held || fired != null
            val bobPx = with(density) { 2.5.dp.toPx() }
            val center = anchor + (slotPoints[i] - anchor) * d
            val description = if (b == null) stringResource(R.string.ring32_more_all)
            else listOfNotNull(faceLabel, stateLine(known, b.id in checking, now)).joinToString(", ")
            RingCoin(
                center = center,
                bob = { if (still) 0f else sin((twinkle() + i * 0.17f) * 2f * PI.toFloat()) * bobPx },
                scale = 0.3f + 0.7f * d.coerceIn(0f, 1.15f),
                alpha = (d * presence.value).coerceIn(0f, 1f),
                swell = swell[i],
                stamp = if (fired == i) stamp.value else 0f,
                icon = b?.icon(known)?.glyph ?: KeryxGlyphs.DotGrid,
                more = more,
                seed = b?.id?.hashCode() ?: 0,
                label = faceLabel.takeIf { shown != i },
                description = description,
                enabled = tapsOn,
                onClick = {
                    if (more) { haptics.commit(); ring.openMore() } else fire(i)
                },
            )
        }

        // The readout: what letting go does, then what it did.
        val readTitle: String?
        val readLine: String?
        var failed = false
        when {
            firedButton != null -> {
                readTitle = firedTitle
                val o = over
                readLine = when {
                    o != null -> {
                        failed = !o.ok
                        overLine(o) + if (!o.ok) "\n" + stringResource(R.string.ring32_tap_close) else ""
                    }
                    run == ButtonBoard.Run.Going -> stringResource(R.string.ring32_running)
                    else -> null
                }
            }
            shown == slots.lastIndex -> {
                readTitle = stringResource(R.string.ring32_more_all)
                readLine = stringResource(R.string.ring32_let_go_more)
            }
            shown != null -> {
                val b = picks[shown]
                val known = states[b.id]
                readTitle = b.face(known)
                readLine = listOfNotNull(stateLine(known, b.id in checking, now), stringResource(R.string.ring32_let_go)).joinToString(". ")
            }
            else -> {
                readTitle = null
                readLine = stringResource(if (ring.held) R.string.ring32_hint_drag else R.string.ring32_hint_tap)
            }
        }
        val readoutBottom = with(density) { anchor.y - radius - (COIN / 2 + KeryxSpacing.xl + KeryxSpacing.xl).toPx() }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = KeryxSpacing.xl)
                .layout { measurable, constraints ->
                    val pl = measurable.measure(constraints.copy(minHeight = 0))
                    layout(pl.width, pl.height) { pl.place(0, (readoutBottom - pl.height).roundToInt().coerceAtLeast(0)) }
                }
                .graphicsLayer { alpha = presence.value.coerceIn(0f, 1f) }
                // Read out as it changes: what letting go does, then how the run went.
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        ) {
            if (readTitle != null) Row(verticalAlignment = Alignment.CenterVertically) {
                ReadoutStar(accent)
                Spacer(Modifier.width(KeryxSpacing.m))
                Text(
                    readTitle,
                    fontFamily = CinzelFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = KeryxType.display,
                    color = ink,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(KeryxSpacing.m))
                ReadoutStar(accent)
            }
            if (readLine != null) Text(
                readLine,
                fontSize = KeryxType.bodyLarge,
                color = if (failed) cs.error else quiet,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = KeryxSpacing.s),
            )
        }
    }
}

private const val DEAL_STAGGER_MS = 45L
/** One slow breath of the open ring: the stars' twinkle and the coins' float. */
private const val BREATH_MS = 3_600
/** How far the arc runs past the first and last slot, in degrees. */
private const val ARC_MARGIN = 14f

/** The readout's small star, beside the title. */
@Composable
private fun ReadoutStar(color: Color) {
    Canvas(Modifier.size(KeryxSpacing.m)) { drawStar(center, size.minDimension / 2f, color) }
}

/** One coin on the ring; aimed, it swells into a wax seal. */
@Composable
private fun RingCoin(
    center: Offset,
    /** The breathing float (px, down), read at placement so a beat moves the coin without recomposing it. */
    bob: () -> Float,
    scale: Float,
    alpha: Float,
    swell: Float,
    stamp: Float,
    icon: ImageVector,
    more: Boolean,
    seed: Int,
    label: String?,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val ink = cs.onSurface
    val paper = cs.surface
    val accent = cs.primary
    val edge = remember(seed) { WaxSeal.edge(seed) }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .offset { IntOffset((center.x - COIN_BOX.toPx() / 2f).roundToInt(), (center.y + bob() - COIN_BOX.toPx() / 2f).roundToInt()) }
            .size(COIN_BOX)
            .graphicsLayer {
                this.alpha = alpha
                val s = scale * (1f + 0.2f * swell) * (1f - 0.12f * stamp)
                scaleX = s
                scaleY = s * (1f - 0.06f * stamp)
            }
            .clip(CircleShape)
            .then(
                if (enabled) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier,
            )
            .semantics { contentDescription = description },
    ) {
        Canvas(Modifier.size(COIN_BOX)) {
            val r = COIN.toPx() / 2f
            val c = this.center
            if (swell < 1f) {
                drawCircle(paper, r, c)
                drawCircle(
                    (if (more) cs.onSurfaceVariant else ink).copy(alpha = 0.55f), r - 0.5.dp.toPx(), c,
                    style = Stroke(
                        width = 1.dp.toPx(),
                        pathEffect = if (more) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null,
                    ),
                )
            }
            if (swell > 0f) {
                val seal = sealPath(c, r, edge)
                drawPath(seal, accent.copy(alpha = swell))
                drawPath(seal, ink.copy(alpha = 0.4f * swell), style = Stroke(1.dp.toPx(), join = StrokeJoin.Round))
                drawCircle(paper.copy(alpha = 0.75f * swell), r * 0.8f, c, style = Stroke(1.dp.toPx()))
            }
        }
        Icon(
            icon,
            contentDescription = null,
            tint = lerp(ink, paper, swell.coerceIn(0f, 1f)),
            modifier = Modifier.size(20.dp),
        )
    }
    if (label != null) Text(
        label,
        fontSize = KeryxType.caption,
        fontWeight = FontWeight.Medium,
        color = if (more) cs.onSurfaceVariant else ink,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .offset { IntOffset((center.x - LABEL_W.toPx() / 2f).roundToInt(), (center.y + COIN.toPx() / 2f + KeryxSpacing.xs.toPx()).roundToInt()) }
            .width(LABEL_W)
            .graphicsLayer { this.alpha = alpha * (1f - swell).coerceIn(0f, 1f) },
    )
}

private val LABEL_W = 88.dp

/** The seal's melted edge: [edge] radii joined by curves through their midpoints. */
private fun sealPath(c: Offset, r: Float, edge: List<Float>): Path {
    val n = edge.size
    val pts = edge.mapIndexed { i, k ->
        val a = 2.0 * PI * i / n
        Offset(c.x + (cos(a) * r * k).toFloat(), c.y + (sin(a) * r * k).toFloat())
    }
    fun mid(i: Int): Offset = (pts[i] + pts[(i + 1) % n]) / 2f
    return Path().apply {
        val start = mid(n - 1)
        moveTo(start.x, start.y)
        for (i in 0 until n) {
            val m = mid(i)
            quadraticTo(pts[i].x, pts[i].y, m.x, m.y)
        }
        close()
    }
}

/** A small four-point star. */
private fun DrawScope.drawStar(c: Offset, r: Float, color: Color) {
    if (color.alpha <= 0f) return
    val path = Path().apply {
        for (k in 0 until 8) {
            val a = (k * 45f - 90f) * PI.toFloat() / 180f
            val rr = if (k % 2 == 0) r else r * 0.3f
            val x = c.x + cos(a) * rr
            val y = c.y + sin(a) * rr
            if (k == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
    drawPath(path, color)
}

/** A faint dotted arc over the fan, [span] = (from, to) in ring degrees, drawn in from the left. */
private fun DrawScope.drawSoftArc(c: Offset, r: Float, span: Pair<Float, Float>, progress: Float, ink: Color) {
    if (progress <= 0f) return
    val (from, to) = span
    drawArc(
        ink, startAngle = -from, sweepAngle = (from - to) * progress, useCenter = false,
        topLeft = c - Offset(r, r), size = Size(2 * r, 2 * r),
        style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.1f, 7.dp.toPx()))),
    )
}

/**
 * Small stars scattered inside the fan, each twinkling on its own beat ([twinkle] is the ring's
 * breath, 0..1). For the aimed slot ([aimAngle]) the three stars nearest it join into a small
 * constellation, as strong as the seal is swollen ([join]).
 */
private fun DrawScope.drawInnerStars(
    c: Offset, r: Float, span: Pair<Float, Float>, progress: Float, quiet: Color, twinkle: Float, aimAngle: Float?, join: Float,
) {
    if (progress <= 0f) return
    val (from, to) = span
    val angles = STAR_FRACTIONS.map { f -> from + (to - from) * f }
    fun at(i: Int): Offset {
        val a = angles[i] * PI.toFloat() / 180f
        val rr = r * STAR_DEPTHS[i]
        return c + Offset(cos(a), -sin(a)) * rr
    }
    angles.indices.forEach { i ->
        val beat = 0.55f + 0.45f * sin((twinkle * 2f + i * 0.37f) * 2f * PI.toFloat())
        drawStar(at(i), (if (i % 2 == 0) 2.4.dp else 3.4.dp).toPx(), quiet.copy(alpha = quiet.alpha * progress * beat))
    }
    if (aimAngle != null && join > 0f) {
        val near = angles.indices.sortedBy { abs(angles[it] - aimAngle) }.take(3).sortedBy { angles[it] }
        val path = Path().apply {
            near.forEachIndexed { k, i -> val p = at(i); if (k == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
        }
        drawPath(path, quiet.copy(alpha = quiet.alpha * 0.6f * join), style = Stroke(0.75.dp.toPx(), cap = StrokeCap.Round))
    }
}

// --- More: every button, filed under what it acts on ---------------------------------------------

/**
 * Every button (3.2, from the ring's More): the face (back to the ring) and "Find a button" on
 * top, then the buttons under what they act on — the target in Cinzel over an ink rule, with
 * its latest state — as ruled rows. A tap runs one; a long-press keeps it on the ring (or
 * takes it off), or opens it to rename or delete.
 */
@OptIn(ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun RingMoreSheet(board: ButtonBoard, face: WorkingFace?, onBack: () -> Unit, onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val haptics = LocalKeryxHaptics.current
    val buttons by board.buttons.collectAsState()
    val states by board.states.collectAsState()
    val checking by board.checking.collectAsState()
    val runs by board.runs.collectAsState()
    val pins by board.pins.collectAsState()
    val now = rememberMinuteClock()
    LaunchedEffect(Unit) { board.refresh(); board.freshen() }
    var query by remember { mutableStateOf("") }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<ButtonBoard.Button?>(null) }
    val tap = rememberButtonTap(board)
    val other = stringResource(R.string.ring32_other)
    KeryxSheet(onDismiss = onDismiss) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = KeryxSpacing.gutter),
        ) {
            val back = stringResource(R.string.ring32_back)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .border(1.5.dp, cs.onSurface, CircleShape)
                    .clickable(role = Role.Button, onClickLabel = back) { haptics.commit(); onBack() }
                    .semantics { contentDescription = back },
            ) {
                val f = face ?: WorkingFace(DotFaces.forName("keryx"), cs.primary)
                DotMascot(f.face, f.accent, 40.dp, animate = false, backdrop = false)
            }
            Spacer(Modifier.width(KeryxSpacing.m))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.ring32_find)) },
                leadingIcon = { Icon(KeryxGlyphs.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                singleLine = true,
                shape = RoundedCornerShape(KeryxRadius.field),
                modifier = Modifier.weight(1f),
            )
        }
        val shown = buttons.filter { b ->
            ButtonGroups.matches(query, listOf(b.label, b.face(states[b.id]), b.target) + b.toggle?.labels?.values.orEmpty())
        }
        val groups = ButtonGroups.group(shown) { it.target }
        LazyColumn(
            modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = KeryxSpacing.gutter, vertical = KeryxSpacing.s),
        ) {
            groups.forEach { g ->
                item(key = "g:" + (g.target?.lowercase() ?: "")) {
                    val latest = g.items.filter { it.toggle != null }.mapNotNull { states[it.id] }.maxByOrNull { it.atMs }
                    GroupHead(
                        name = g.target ?: other,
                        state = latest?.let { stateLine(it, g.items.any { b -> b.id in checking }, now) },
                    )
                }
                itemsIndexed(g.items, key = { _, b -> b.id }) { i, b ->
                    val known = states[b.id]
                    val run = runs[b.id]
                    val t = b.toggle
                    val sub = when {
                        run == ButtonBoard.Run.Going -> stringResource(R.string.ring32_running)
                        run is ButtonBoard.Run.Over -> overLine(run)
                        t != null -> stateLine(known, b.id in checking, now)
                            ?: t.states.getOrNull(1)?.let { s -> stringResource(R.string.ring32_becomes, t.labels[s].orEmpty(), s) }
                        else -> b.meta?.summary?.ifBlank { null } ?: b.command.lineSequence().firstOrNull().orEmpty()
                    }
                    Box {
                        MoreRow(
                            icon = b.icon(known).glyph,
                            title = b.face(known),
                            sub = sub.orEmpty(),
                            failed = (run as? ButtonBoard.Run.Over)?.ok == false,
                            pinned = b.id in pins,
                            divider = i < g.items.lastIndex,
                            onClick = { tap(b) },
                            onLongClick = { haptics.press(); menuFor = b.id },
                        )
                        KeryxMenu(expanded = menuFor == b.id, onDismiss = { menuFor = null }) {
                            KeryxMenuRow(
                                icon = if (b.id in pins) KeryxGlyphs.PinFilled else KeryxGlyphs.Pin,
                                label = stringResource(if (b.id in pins) R.string.ring32_unkeep else R.string.ring32_keep),
                            ) { menuFor = null; haptics.commit(); board.togglePin(b.id) }
                            KeryxMenuRow(icon = KeryxGlyphs.Sliders, label = stringResource(R.string.ring32_edit)) {
                                menuFor = null; editing = b
                            }
                        }
                    }
                }
            }
            if (shown.isEmpty()) item(key = "none") {
                Text(
                    stringResource(if (buttons.isEmpty()) R.string.btn32_none else R.string.ring32_no_match),
                    fontSize = KeryxType.body,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = KeryxSpacing.l),
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = KeryxSpacing.gutter, vertical = KeryxSpacing.l),
        ) {
            Box(Modifier.size(KeryxSpacing.s).clip(CircleShape).background(cs.primary))
            Spacer(Modifier.width(KeryxSpacing.s))
            Text(stringResource(R.string.ring32_footer), fontSize = KeryxType.body, color = cs.onSurfaceVariant)
        }
    }
    editing?.let { b -> ButtonSheet(board, b, onDismiss = { editing = null }) }
}

/** A target's name in Cinzel over an ink rule, its latest state on the right. */
@Composable
private fun GroupHead(name: String, state: String?) {
    val ink = MaterialTheme.colorScheme.onSurface
    Row(
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = KeryxSpacing.l)
            .drawBehind { drawLine(ink, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.25.dp.toPx()) }
            .padding(bottom = KeryxSpacing.xs),
    ) {
        Text(
            name,
            fontFamily = CinzelFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = KeryxType.title,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (state != null) Text(state, fontSize = KeryxType.body, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MoreRow(
    icon: ImageVector,
    title: String,
    sub: String,
    failed: Boolean,
    pinned: Boolean,
    divider: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val rule = cs.outlineVariant
    val onRing = stringResource(R.string.ring32_on_ring)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClickLabel = title,
                onLongClickLabel = stringResource(R.string.ring32_keep),
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .drawBehind {
                if (divider) drawLine(rule, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
            }
            .heightIn(min = 56.dp)
            .padding(horizontal = KeryxSpacing.xs, vertical = KeryxSpacing.s),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(36.dp).border(1.25.dp, cs.onSurface, CircleShape),
        ) {
            Icon(icon, contentDescription = null, tint = cs.onSurface, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(KeryxSpacing.m))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = KeryxType.title, fontWeight = FontWeight.Medium, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotBlank()) Text(
                sub,
                fontSize = KeryxType.body,
                color = if (failed) cs.error else cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(KeryxSpacing.s))
        if (pinned) Box(
            Modifier
                .size(KeryxSpacing.s)
                .clip(CircleShape)
                .background(cs.primary)
                .semantics { contentDescription = onRing },
        ) else Spacer(Modifier.size(KeryxSpacing.s))
    }
}
