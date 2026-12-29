package chat.keryx.app.presentation.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.app.R
import chat.keryx.core.model.Delegation
import chat.keryx.core.model.DelegationState
import chat.keryx.core.model.HelperNode
import chat.keryx.core.model.HelperSource
import chat.keryx.core.model.HelperTree
import chat.keryx.core.model.Heralds
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Helpers as threads (3.2, design B "Branches", owner 12-11).
 *
 * A turn's helpers hang off a hairline trunk under the reply, each a fine branch in its own
 * herald colour: written on the page, never boxed, because the agent writes on the page and this
 * is its work happening somewhere else at the same time. While a helper works a mote of light
 * travels along the short line under its goal and its newest step sits below; when it lands the
 * mote stops as a knot and its answer arrives in its place. That landing is this surface's one
 * signature moment (FEEL.md "Restraint"): a knot that pops, one ring that spreads once, and one
 * completion buzz when everything this phone watched fly has come home.
 *
 * Five or more helpers in one batch braid into a single strand with a count and a dot each
 * ([HelperTree.BRAID_AT]); a tap fans the threads out in place. Fewer each get their own thread.
 * The same rule in both themes and every chat — the theme only swaps the palette.
 *
 * Every producer's helpers render through here: a turn's live dispatch, the store's flying row,
 * a landed row, a background report, `/review`, `/bg`, `/moa`, `/refine`.
 */

/** Opens the Crew place, where the chat provides one (null hides the way in). */
val LocalOpenCrew = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * Which helpers this process has watched fly, so a landing composed in a NEW row (the store moves
 * a landed helper out of the flying row into its own) still gets its moment — and only once.
 */
internal object HelperLandings {
    private val flown = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
    fun sawFlying(key: String) { flown += key }
    /** True exactly once for a helper that was watched flying, at its landing. */
    fun takeLanding(key: String): Boolean = flown.remove(key)
    val anyFlying: Boolean get() = flown.isNotEmpty()
}

/** The herald palette for the ground we're on: the void's six, or the same six for paper. */
@Composable
internal fun helperPalette(): List<Pair<Long, Long>> =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Heralds.PALETTE else Heralds.PALETTE_PAPER

/** Each helper's colour within a group, the same way everywhere that group is drawn. */
@Composable
internal fun rememberHelperHues(keys: List<String>): Map<String, Color> {
    val palette = helperPalette()
    return remember(keys, palette) {
        HelperTree.hueSlots(keys, palette.size).mapValues { (_, slot) -> Color(palette[slot].first.toInt()) }
    }
}

/** A helper's thread colour: its hue, the error ink once it failed, gilt while picked up again. */
@Composable
internal fun helperInk(d: Delegation, hue: Color?): Color {
    val cs = MaterialTheme.colorScheme
    return when {
        d.state == DelegationState.FAILED -> cs.error
        d.resumed && d.running -> Color(helperPalette()[GILT].first.toInt())
        else -> hue ?: cs.primary
    }
}

/** The palette slot of gilt → ember: the "picked up again" amber. */
private const val GILT = 5

@Composable
internal fun DelegationWings(
    runs: List<Delegation>,
    live: Boolean,
    baseColor: Color,
    onOpen: ((Delegation) -> Unit)?,
    /** How far above this block the thing it hangs from ends (the tool card's bottom edge),
     *  so the trunk can start at that edge instead of a gap under it. 0 = nothing above. */
    attachTop: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val hues = rememberHelperHues(runs.map { it.key })
    val flying = runs.count { it.running }
    for (d in runs) if (d.running) HelperLandings.sawFlying(d.key)
    // One clock for the whole batch, and only while something flies.
    val ticking = flying > 0
    val now by produceState(0L, ticking) {
        value = if (ticking) System.currentTimeMillis() else 0L
        while (ticking && isActive) {
            delay(1_000)
            value = System.currentTimeMillis()
        }
    }
    val openCrew = LocalOpenCrew.current
    Column(Modifier.fillMaxWidth().padding(top = KeryxSpacing.xs)) {
        // A lone landed helper (the store gives each landed one its own row) needs no count over it.
        val counted = runs.size > 1 || flying > 0
        if (counted) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 24.dp)) {
            Text(
                if (flying > 0) pluralStringResource(R.plurals.h37_helpers_working, flying, flying)
                else pluralStringResource(R.plurals.h37_helpers, runs.size, runs.size),
                color = baseColor.copy(alpha = 0.6f),
                fontSize = KeryxType.caption,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (openCrew != null && flying > 0) {
                Spacer(Modifier.width(KeryxSpacing.s))
                Text(
                    stringResource(R.string.h37_crew) + " ›",
                    color = keryxAccentInk(),
                    fontSize = KeryxType.caption,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .heightIn(min = 24.dp)
                        .clickable(role = Role.Button, onClick = openCrew)
                        .padding(horizontal = KeryxSpacing.xs),
                )
            }
        }
        // The trunk: one hairline the whole batch hangs from. It runs from the card above (when
        // nothing sits between) down to the bend of the LAST branch and no further, so the last
        // helper reads as the trunk turning (└), not a hook hung on a pole (device, beta.42).
        val trunk = baseColor.copy(alpha = 0.18f)
        val braidKey = runs.firstOrNull()?.key.orEmpty()
        var fanned by rememberSaveable(braidKey) { mutableStateOf(false) }
        val rows = remember(runs.map { it.key }, fanned) { TrunkRows() }
        val lift = if (counted || attachTop == 0.dp) 0.dp else attachTop + KeryxSpacing.xs
        Column(
            Modifier
                .fillMaxWidth()
                .padding(start = KeryxSpacing.xs)
                .onGloballyPositioned { rows.top = it.positionInRoot().y }
                .drawBehind {
                    val elbow = rows.lastElbow()
                    val end = if (elbow != null) elbow + ELBOW.toPx() else size.height - 18.dp.toPx()
                    // On the start edge, where the branches leave from: the right in RTL.
                    val x = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) size.width else 0f
                    drawLine(trunk, Offset(x, -lift.toPx()), Offset(x, end), strokeWidth = 1.5.dp.toPx())
                },
        ) { androidx.compose.runtime.CompositionLocalProvider(LocalTrunkRows provides rows) {
            if (HelperTree.braids(runs.size) && !fanned) {
                Braid(runs, hues, baseColor) { fanned = true }
            } else {
                val tree = remember(runs) { HelperTree.build(runs) }
                tree.forEachIndexed { i, node ->
                    NodeRows(node, hues, baseColor, now, onOpen, depth = 0, stagger = if (fanned) i else -1)
                }
                if (HelperTree.braids(runs.size)) {
                    Text(
                        stringResource(R.string.h37_braid_again),
                        color = baseColor.copy(alpha = 0.6f),
                        fontSize = KeryxType.caption,
                        modifier = Modifier
                            .heightIn(min = KeryxSpacing.rowMin)
                            .clickable(role = Role.Button) { fanned = false }
                            .padding(start = KeryxSpacing.l, top = KeryxSpacing.m),
                    )
                }
            }
        } }
    }
}

/** A helper and, a level in, the helpers it sent out (Hermes stops at two levels). */
@Composable
private fun NodeRows(
    node: HelperNode,
    hues: Map<String, Color>,
    baseColor: Color,
    now: Long,
    onOpen: ((Delegation) -> Unit)?,
    depth: Int,
    stagger: Int,
) {
    val body = @Composable {
        ThreadRow(node.delegation, node.source, hues[node.delegation.key], baseColor, now, onOpen, depth)
        // Deeper than one level in still hangs one level in: the tree never gets deep on a phone.
        fun flatten(n: HelperNode): List<HelperNode> = n.children.flatMap { listOf(it) + flatten(it) }
        flatten(node).forEach { child ->
            ThreadRow(child.delegation, child.source, hues[child.delegation.key] ?: hues[node.delegation.key], baseColor, now, onOpen, depth = 1)
        }
    }
    if (stagger < 0) {
        body()
    } else {
        // Fanning out of the braid: each thread arrives in turn, the reveal pair, staggered.
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { delay(stagger * FAN_STAGGER_MS); shown = true }
        AnimatedVisibility(visible = shown, enter = keryxReveal(), exit = keryxConceal()) { Column { body() } }
    }
}

private const val FAN_STAGGER_MS = 50L

@Composable
private fun ThreadRow(
    d: Delegation,
    source: HelperSource,
    hue: Color?,
    baseColor: Color,
    now: Long,
    onOpen: ((Delegation) -> Unit)?,
    depth: Int,
) {
    val ink = helperInk(d, hue)
    val failed = d.state == DelegationState.FAILED
    val stopped = d.state == DelegationState.INTERRUPTED
    val canOpen = onOpen != null && d.hasRecord
    val reduced by rememberReducedMotion()
    // Its landing, if this phone watched it fly: the knot pops and one ring spreads, once.
    val landingFresh = remember(d.key, d.running) { !d.running && HelperLandings.takeLanding(d.key) }
    val haptics = LocalKeryxHaptics.current
    LaunchedEffect(landingFresh) {
        // One buzz when everything watched flying has landed, not one per helper.
        if (landingFresh && !HelperLandings.anyFlying) haptics.completion()
    }
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = KeryxSpacing.rowMin)
            .padding(start = if (depth > 0) KeryxSpacing.l else 0.dp)
            .then(if (depth == 0) Modifier.trunkRow(d.key) else Modifier)
            .then(if (canOpen) Modifier.clickable(role = Role.Button) { onOpen!!(d) } else Modifier)
            .padding(vertical = KeryxSpacing.xs),
    ) {
        Branch(
            ink,
            trunk = baseColor.copy(alpha = 0.18f),
            dashed = stopped || (d.resumed && d.running),
            // On the trunk the trunk is the stem; a nested helper hangs from no trunk, so it
            // keeps a short stem of its own.
            stem = depth > 0,
            modifier = Modifier.width(20.dp).height(18.dp),
        )
        Column(Modifier.weight(1f).padding(start = KeryxSpacing.s)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (source == HelperSource.REVIEW) {
                    Text(
                        stringResource(R.string.h37_review),
                        color = ink,
                        fontSize = KeryxType.micro,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.8.sp,
                    )
                    Spacer(Modifier.width(KeryxSpacing.s))
                }
                Text(
                    d.goal.ifBlank { stringResource(R.string.chat_delegated_task_lower) },
                    color = baseColor.copy(alpha = 0.9f),
                    fontSize = KeryxType.body,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (!d.running) {
                    Spacer(Modifier.width(KeryxSpacing.s))
                    Knot(ink, fresh = landingFresh && !reduced)
                }
            }
            if (d.running) {
                Travel(ink, reduced = reduced, modifier = Modifier.fillMaxWidth().padding(vertical = KeryxSpacing.xs).height(KeryxSpacing.s))
                val step = d.activity.ifBlank { d.lastTool }
                if (step.isNotBlank()) {
                    AnimatedContent(
                        targetState = step,
                        transitionSpec = {
                            if (reduced) {
                                androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                            } else {
                                (slideInVertically(KeryxMotion.settleInt) { it } + fadeIn(KeryxMotion.settle)) togetherWith
                                    (slideOutVertically(KeryxMotion.leaveInt) { -it } + fadeOut(KeryxMotion.leave))
                            }
                        },
                        label = "threadStep",
                    ) { line ->
                        Text(
                            line,
                            color = baseColor.copy(alpha = 0.6f),
                            fontSize = KeryxType.caption,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                var expanded by rememberSaveable(d.key) { mutableStateOf(false) }
                val answer = d.summary.trim()
                if (answer.isNotBlank() && expanded) {
                    Box(
                        Modifier
                            .padding(top = KeryxSpacing.xs)
                            .clickable(role = Role.Button) { expanded = false },
                    ) {
                        MessageContent(
                            content = answer,
                            textColor = if (failed) MaterialTheme.colorScheme.error else baseColor.copy(alpha = 0.75f),
                        )
                    }
                } else if (answer.isNotBlank()) {
                    Text(
                        plainPreview(answer),
                        color = if (failed) MaterialTheme.colorScheme.error else baseColor.copy(alpha = 0.75f),
                        fontSize = KeryxType.caption,
                        lineHeight = 17.sp,
                        maxLines = if (expanded) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(top = KeryxSpacing.xs)
                            .inkArrive(key = "thread-answer:" + d.key, enabled = landingFresh)
                            .clickable(role = Role.Button) { expanded = !expanded },
                    )
                }
            }
            val meta = buildList {
                durationLabel(d.elapsedSeconds(now))?.let { add(it) }
                if (d.totalTokens > 0) add(stringResource(R.string.chat_tokens_k, (d.totalTokens / 1000).toInt()))
                if (stopped) add(stringResource(R.string.chat_interrupted))
            }
            if (d.resumed) {
                Text(
                    stringResource(R.string.h37_picked_up),
                    color = Color(helperPalette()[GILT].first.toInt()),
                    fontSize = KeryxType.micro,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (meta.isNotEmpty() && !d.running) {
                Text(
                    meta.joinToString(" · "),
                    color = baseColor.copy(alpha = 0.45f),
                    fontSize = KeryxType.micro,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/** The branch off the trunk: down, a soft corner, then along to the goal. A soft glow under it. */
@Composable
private fun Branch(
    ink: Color,
    dashed: Boolean,
    modifier: Modifier,
    trunk: Color = ink,
    stem: Boolean = true,
) {
    // Grown out of the trunk, not laid on it (device, beta.41/42: "a bit detached"). On the
    // trunk the branch draws no upright of its own: it leaves the trunk's line at the bend,
    // tangent to it, in the trunk's own grey and stroke, and colours into the helper's ink as
    // it turns. The halo fades in the same way, so there is no cap or blob at the joint.
    Canvas(modifier) { mirroredForRtl {
        val stroke = 1.5.dp.toPx()
        val r = 8.dp.toPx()
        val y = size.height - 2.dp.toPx()
        val effect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null
        val limb = Path().apply {
            moveTo(0f, if (stem) 0f else y - r)
            lineTo(0f, y - r)
            quadraticTo(0f, y, r, y)
            lineTo(size.width, y)
        }
        val into = androidx.compose.ui.graphics.Brush.horizontalGradient(
            0f to trunk, 1f to ink, startX = 0f, endX = r * 1.6f,
        )
        val glow = androidx.compose.ui.graphics.Brush.horizontalGradient(
            0f to Color.Transparent, 1f to ink.copy(alpha = 0.18f), startX = r * 0.4f, endX = r * 1.8f,
        )
        drawPath(limb, glow, style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round, pathEffect = effect))
        drawPath(limb, if (stem) androidx.compose.ui.graphics.SolidColor(ink) else into,
            style = Stroke(width = stroke, cap = StrokeCap.Butt, pathEffect = effect))
    } }
}

/** Drawn as for left-to-right, flipped in a right-to-left layout: the threads leave the trunk on
 *  the start edge and the motes travel the way the words read. */
private inline fun DrawScope.mirroredForRtl(block: DrawScope.() -> Unit) {
    if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) {
        scale(scaleX = -1f, scaleY = 1f, pivot = center, block = block)
    } else block()
}

/** Where the trunk's branches sit, so it can stop at the last one's bend. */
private class TrunkRows {
    var top by mutableStateOf(0f)
    val rows = androidx.compose.runtime.mutableStateMapOf<String, Float>()
    fun lastElbow(): Float? = rows.values.maxOrNull()?.minus(top)
}

private val LocalTrunkRows = androidx.compose.runtime.staticCompositionLocalOf<TrunkRows?> { null }

/** A row's branch leaves the trunk [ELBOW] below the row's top: its top padding plus the
 *  branch's height less the bend radius and the baseline inset (18 - 8 - 2). */
private val ELBOW = KeryxSpacing.xs + 8.dp

@Composable
private fun Modifier.trunkRow(key: String): Modifier {
    val rows = LocalTrunkRows.current ?: return this
    androidx.compose.runtime.DisposableEffect(rows, key) { onDispose { rows.rows.remove(key) } }
    return this.onGloballyPositioned { rows.rows[key] = it.positionInRoot().y }
}

/** A collapsed answer reads as words: no stray `**`, `#` or link syntax in two lines. */
private fun plainPreview(md: String): String = md
    .replace(Regex("""!?\[([^\]]*)]\([^)]*\)"""), "$1")
    .replace(Regex("""(\*\*|__|~~|`)"""), "")
    .replace(Regex("""(?m)^\s{0,3}(#{1,6}\s+|>\s?|[-*+]\s+)"""), "")
    .replace(Regex("""\s*\n+\s*"""), " ")
    .trim()

/** The line under a working helper's goal, with a mote of light travelling along it. */
@Composable
private fun Travel(ink: Color, reduced: Boolean, modifier: Modifier) {
    val phase = if (reduced) null else rememberInfiniteTransition(label = "travel").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(TRAVEL_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "travelPhase",
    )
    Canvas(modifier) { mirroredForRtl {
        val y = size.height / 2
        drawLine(ink.copy(alpha = 0.18f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1.5.dp.toPx())
        val t = phase?.value ?: 0.6f
        // Eased so the mote gathers speed and slows, and fades in and out at the ends.
        val eased = (1 - kotlin.math.cos(t * Math.PI).toFloat()) / 2
        val x = eased * size.width
        val a = if (reduced) 1f else kotlin.math.sin(t * Math.PI).toFloat().coerceIn(0f, 1f)
        drawCircle(ink.copy(alpha = 0.25f * a), radius = 5.dp.toPx(), center = Offset(x, y))
        drawCircle(ink.copy(alpha = a), radius = 3.dp.toPx(), center = Offset(x, y))
    } }
}

private const val TRAVEL_MS = 2_400

/** Where a landed helper's mote came to rest. [fresh]: it just landed, so it pops and rings. */
@Composable
private fun Knot(ink: Color, fresh: Boolean) {
    val pop = remember { Animatable(if (fresh) 0f else 1f) }
    val ring = remember { Animatable(if (fresh) 0f else 1f) }
    LaunchedEffect(fresh) {
        if (fresh) {
            kotlinx.coroutines.coroutineScope {
                launch { pop.animateTo(1f, KeryxMotion.float) }
                launch { ring.animateTo(1f, KeryxMotion.glide) }
            }
        }
    }
    Canvas(Modifier.size(8.dp)) {
        val c = center
        val base = size.minDimension / 2
        if (ring.value < 1f) {
            drawCircle(ink.copy(alpha = 0.6f * (1f - ring.value)), radius = base * (1f + 2.4f * ring.value), center = c, style = Stroke(1.dp.toPx()))
        }
        drawCircle(ink.copy(alpha = 0.25f), radius = base * 1.6f * pop.value, center = c)
        drawCircle(ink, radius = base * pop.value, center = c)
    }
}

/**
 * Five or more helpers, braided: three strands woven in the first helpers' colours, a mote along
 * them while any work, the count, and a dot per helper. A tap fans the threads out.
 */
@Composable
private fun Braid(runs: List<Delegation>, hues: Map<String, Color>, baseColor: Color, onFan: () -> Unit) {
    val reduced by rememberReducedMotion()
    val summary = remember(runs) { HelperTree.summarize(runs) }
    val strandColors = runs.take(3).map { helperInk(it, hues[it.key]) }
    val anyRunning = summary.running > 0
    val phase = if (reduced || !anyRunning) null else rememberInfiniteTransition(label = "braid").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(TRAVEL_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "braidPhase",
    )
    val error = MaterialTheme.colorScheme.error
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = KeryxSpacing.rowMin)
            .trunkRow("braid")
            .clickable(role = Role.Button, onClick = onFan)
            .padding(vertical = KeryxSpacing.xs),
    ) {
        Branch(
            strandColors.firstOrNull() ?: baseColor,
            dashed = false,
            modifier = Modifier.width(20.dp).height(18.dp),
            trunk = baseColor.copy(alpha = 0.18f),
            stem = false,
        )
        Column(Modifier.weight(1f).padding(start = KeryxSpacing.s)) {
            Canvas(Modifier.fillMaxWidth().height(24.dp)) { mirroredForRtl {
                strandColors.forEachIndexed { i, c -> drawWave(c, offset = i / 3f) }
                phase?.let { p ->
                    val x = p.value * size.width
                    val c = strandColors.firstOrNull() ?: baseColor
                    drawCircle(c.copy(alpha = 0.25f), 5.dp.toPx(), Offset(x, size.height / 2))
                    drawCircle(c, 3.dp.toPx(), Offset(x, size.height / 2))
                }
            } }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = KeryxSpacing.xs)) {
                val line = buildString {
                    append(pluralStringResource(R.plurals.h37_helpers, summary.total, summary.total))
                    append(" · ").append(stringResource(R.string.h37_done, summary.done))
                }
                Text(
                    if (summary.failed > 0) stringResource(R.string.app_crew_landed_failed, line, summary.failed) else line,
                    color = baseColor.copy(alpha = 0.9f),
                    fontSize = KeryxType.body,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(KeryxSpacing.s))
                runs.take(MAX_DOTS).forEach { d ->
                    Dot(helperInk(d, hues[d.key]), state = d.state, error = error, still = reduced)
                    Spacer(Modifier.width(KeryxSpacing.xs))
                }
            }
            Text(
                stringResource(R.string.h37_fan_out),
                color = baseColor.copy(alpha = 0.55f),
                fontSize = KeryxType.caption,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

private const val MAX_DOTS = 12

private fun DrawScope.drawWave(c: Color, offset: Float) {
    val mid = size.height / 2
    val amp = size.height * 0.35f
    val p = Path()
    val steps = 48
    for (i in 0..steps) {
        val x = size.width * i / steps
        val y = mid + amp * kotlin.math.sin((i.toFloat() / steps * 4f + offset) * Math.PI).toFloat()
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    drawPath(p, c.copy(alpha = 0.22f), style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round))
    drawPath(p, c, style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round))
}

/** One helper in the braid: filled when done, breathing while it works, red when it failed. */
@Composable
private fun Dot(ink: Color, state: DelegationState, error: Color, still: Boolean) {
    val running = state == DelegationState.RUNNING || state == DelegationState.SPAWNING
    val alpha = breathingAlphaState(active = running && !still, low = 0.3f, periodMillis = 1400).value
    Canvas(Modifier.size(7.dp)) {
        when {
            state == DelegationState.FAILED -> drawCircle(error)
            running -> drawCircle(ink.copy(alpha = alpha), style = Stroke(1.5.dp.toPx()))
            else -> drawCircle(ink)
        }
    }
}

@Composable
private fun durationLabel(seconds: Double?): String? {
    val s = seconds ?: return null
    if (s <= 0.0) return null
    return if (s < 60.0) stringResource(R.string.chat_duration_seconds, s.toInt())
    else stringResource(R.string.chat_duration_min_sec_compact, (s / 60).toInt(), (s % 60).toInt())
}

/** A follow-up you sent a finished helper, as a small note: "Asked <goal>: <text>". */
@Composable
internal fun FollowUpNote(f: chat.keryx.core.protocol.CrewWire.FollowUp) {
    val hue = rememberHelperHues(listOf(f.subagentId))[f.subagentId] ?: MaterialTheme.colorScheme.primary
    val base = MaterialTheme.colorScheme.onSurface
    val who = f.goal.ifBlank { stringResource(R.string.h37_asked_helper) }
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier.fillMaxWidth().padding(horizontal = KeryxSpacing.gutter, vertical = KeryxSpacing.xs),
    ) {
        Branch(hue, dashed = false, modifier = Modifier.width(14.dp).height(12.dp))
        Text(
            stringResource(R.string.h37_asked, who, f.message),
            color = base.copy(alpha = 0.7f),
            fontSize = KeryxType.caption,
            lineHeight = 17.sp,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = KeryxSpacing.s),
        )
    }
}
