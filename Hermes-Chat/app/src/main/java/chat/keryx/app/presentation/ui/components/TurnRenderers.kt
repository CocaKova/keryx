package chat.keryx.app.presentation.ui.components

import androidx.compose.ui.res.stringResource
import chat.keryx.app.R
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.core.model.Message

@Composable
internal fun WorkingStatusBar(
    visible: Boolean,
    label: String,
    startedAt: Long?,
    /** The live generation rate (2.16): labelled by core TokenRate — "≈41 tok/s", through a
     *  calibrated ratio once a real count exists and the default before; gone during a stall. */
    rate: chat.keryx.core.model.LiveRate? = null,
    /** The running tool's family tint (2.16): the cloud's rim takes it while the tool runs. */
    toolTint: androidx.compose.ui.graphics.Color? = null,
    /** Heralds typing right now — in a council room the bar wears one sigil each, so you can see
     *  *who* is working without waiting for the bubble (2.3 §1). */
    typingAgentIds: List<String> = emptyList(),
    /** Context compaction is running: the label already says so; the glyph makes it legible at a
     *  glance from across the room, since the wait it explains is minutes long. */
    compacting: Boolean = false,
    modifier: Modifier = Modifier,
    /** Tap-In (2.12): the banner is the door onto the turn in flight. Null leaves it a banner. */
    onTapIn: (() -> Unit)? = null,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(KeryxMotion.settle) + slideInVertically(KeryxMotion.settleInt) { -it },
        exit = fadeOut(KeryxMotion.leave) + slideOutVertically(KeryxMotion.leaveInt) { -it },
        modifier = modifier,
    ) {
        var now by remember { mutableStateOf(System.currentTimeMillis()) }
        LaunchedEffect(startedAt) {
            while (true) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(1000) }
        }
        val elapsed = startedAt?.let { ((now - it).coerceAtLeast(0L)) / 1000 } ?: 0L
        val clock = "${elapsed / 60}:${"%02d".format(elapsed % 60)}"
        val tapInLabel = stringResource(R.string.chat_tap_in_turn)
        val rim by androidx.compose.animation.animateColorAsState(
            toolTint ?: MaterialTheme.colorScheme.primary, label = "cloudRim",
        )
        val accent = MaterialTheme.colorScheme.primary
        val council = LocalHeraldConfig.current.council
        // The banner itself is the cloud: bumpy orbiting edges + a gentle bob, with the label inside.
        chat.keryx.app.presentation.ui.components.CloudBanner(
            // Opaque fill so the scalloped edge stays crisp (translucency made the bumps ghost
            // through each other, which is what read as "circles" in light mode).
            fill = MaterialTheme.colorScheme.surfaceVariant,
            border = rim.copy(alpha = 0.85f),
            border2 = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.85f),
            // No floor (2.16.1): the clearing [CloudFloor] drew around the cloud read as a halo
            // of after-effects on the real chat ground, so the cloud stands on the sky again.
            // No clip: the cloud's scallops, glow and thought trail are drawn PAST the banner's
            // box on purpose, and the 2.12 rounded-rect clip (added for the tap-in ripple) sheared
            // them off. The press answers with a sink instead of a ripple, which needs no bounds.
            modifier = (if (onTapIn != null) {
                val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                Modifier
                    .keryxPressScale(source, scale = 0.96f)
                    .clickable(
                        interactionSource = source,
                        indication = null,
                        onClickLabel = tapInLabel,
                        onClick = onTapIn,
                    )
            } else Modifier)
                // Said aloud when the work changes (2.16), politely: the label alone, never the
                // clock or the tok/s beside it, which tick every second and would be read every
                // second. The tap stays, as a named action.
                .clearAndSetSemantics {
                    liveRegion = LiveRegionMode.Polite
                    contentDescription = label
                    if (onTapIn != null) onClick(label = tapInLabel) { onTapIn(); true }
                },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (council && typingAgentIds.isNotEmpty()) {
                    typingAgentIds.forEach { id ->
                        HeraldSigil(heraldLightFor(id, ""), fontSize = KeryxType.caption)
                        Spacer(modifier = Modifier.width(KeryxSpacing.xs))
                    }
                    Spacer(modifier = Modifier.width(KeryxSpacing.xs))
                }
                Text(
                    text = buildString {
                        if (compacting) append("🗜 ")
                        append("$label · $clock")
                        // Live generation speed while text streams; decays on a stall.
                        rate?.label(now)?.let { append(" · $it") }
                    },
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = KeryxType.caption,
                    fontWeight = FontWeight.Medium,
                )
                // The door's handle: one glyph, so a tappable banner looks like one.
                if (onTapIn != null) {
                    Spacer(modifier = Modifier.width(KeryxSpacing.s))
                    Text("⤢", color = accent, fontSize = KeryxType.caption)
                }
            }
        }
    }
}

/**
 * The tier-1 live response: tokens streaming over the Hermes side-channel, rendered as an agent
 * bubble with a softly pulsing accent border. On `stop` it holds perfectly still (AWAITING_SYNC)
 * until the identical committed Matrix event replaces it — same text, same layout, so the swap is
 * invisible. A mid-stream drop keeps the partial text and shows a quiet recovery alert instead of
 * losing what was already read.
 */
@Composable
internal fun StreamingBubble(
    stream: chat.keryx.app.presentation.LiveStream,
    bubbleStyle: String,
    textScale: Float,
) {
    val appearance = bubbleAppearance(isMine = false, style = bubbleStyle)
    val accent = MaterialTheme.colorScheme.primary
    val accent2 = MaterialTheme.colorScheme.tertiary
    val interrupted = stream.status == chat.keryx.app.presentation.LiveStreamStatus.INTERRUPTED
    val streaming = stream.status == chat.keryx.app.presentation.LiveStreamStatus.STREAMING

    // The live reply wears a quiet, steady border — the life is in the magic sand rising off
    // its edge while tokens flow (2.0, the owner's call: real sand over a breathing gleam). This is
    // THE streaming bubble users actually see (the side-channel path); MessageBubble's
    // isStreaming dust is the Matrix-sync fallback twin.
    val glow = 0.3f

    // Open (3.2): the words grow on the page at the width they will settle at, so the
    // finished message takes over without a jump.
    val open = bubbleStyle == BubbleStyles.OPEN
    val shape = if (open) RoundedCornerShape(KeryxRadius.field)
    else RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 4.dp, bottomEnd = 16.dp)
    val baseDensity = LocalDensity.current
    Column(horizontalAlignment = Alignment.Start, modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .then(if (open) Modifier.fillMaxWidth() else Modifier.widthIn(max = 340.dp))
                .keryxMagicDust(active = streaming, shape = shape)
                .clip(shape)
                .background(appearance.brush)
                .then(
                    if (open) Modifier.padding(KeryxSpacing.xs)
                    else Modifier
                        .border(
                            1.dp,
                            Brush.verticalGradient(listOf(accent.copy(alpha = glow), accent2.copy(alpha = glow * 0.7f))),
                            shape,
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp) // feel: matches MessageBubble so the hand-off is invisible
                )
        ) {
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, baseDensity.fontScale * textScale)
            ) {
                Column {
                    // Live reasoning, thinking rendered AS it happens: auto-expanded while the
                    // model is still purely thinking, folding to the "💭 Reasoning" chip the
                    // moment answer tokens start (same canvas the committed message uses, so the
                    // handoff swap keeps the identical visual).
                    if (stream.reasoning.isNotBlank()) {
                        chat.keryx.app.presentation.ui.components.ReasoningCanvas(
                            text = stream.reasoning,
                            baseColor = appearance.textColor,
                            active = streaming && stream.text.isBlank(),
                        )
                    }
                    // No tool theater in here (3.1 §A2). What the agent is DOING belongs to the
                    // transcript, where the run already is — this bubble is what it is SAYING.
                    // The stage used to draw the same calls a second time, a few dp under the run
                    // that was drawing them properly, in a different vocabulary.
                    if (stream.text.isNotBlank()) chat.keryx.app.presentation.ui.components.MessageContent(
                        content = stream.text,
                        textColor = appearance.textColor,
                        isStreaming = streaming,
                    )
                    if (streaming) {
                        // A quiet blinking caret marks "still writing" without a layout-shifting
                        // spinner; its blink crossfades accent 1 → accent 2. Stilled, the caret
                        // holds solid rather than blinking — the text growing above it is the
                        // liveness signal. (The "≈ chars÷4 tok/s" that sat beside it until 2.16
                        // was a character count dressed as tokens; the working banner carries the
                        // honest rate now.)
                        val reducedMotion by chat.keryx.app.presentation.ui.components.rememberReducedMotion()
                        val a = if (!reducedMotion) {
                            rememberInfiniteTransition(label = "caret").animateFloat(
                                initialValue = 0.15f, targetValue = 0.9f,
                                animationSpec = infiniteRepeatable(tween(520), RepeatMode.Reverse),
                                label = "caretAlpha",
                            ).value
                        } else 0.9f
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("▍", color = lerp(accent2, accent, a).copy(alpha = a), fontSize = KeryxType.body)
                        }
                    }
                }
            }
        }
        if (interrupted) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .padding(top = 4.dp)
                    .clip(RoundedCornerShape(KeryxRadius.field))
                    .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f))
                    .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.xs),
            ) {
                Text("⚡", fontSize = KeryxType.micro)
                Spacer(modifier = Modifier.width(KeryxSpacing.s))
                Text(
                    text = stringResource(R.string.chat_stream_dropped),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    fontSize = KeryxType.micro,
                )
            }
        }
    }
}

/**
 * The optimistic own-message bubble: appears the instant Send is tapped and blooms into place —
 * rising from the composer with a soft spring, unfurling from 92% scale, while an accent glow
 * flares on its border and exhales away as it settles. A faint breathing "sending" tick sits where
 * the ✓ will be until the homeserver echo replaces this bubble with the real event (same frame).
 */
@Composable
internal fun PendingSendBubble(text: String, bubbleStyle: String, textScale: Float) {
    val accent = MaterialTheme.colorScheme.primary
    val appearance = bubbleAppearance(isMine = true, style = bubbleStyle)
    val open = bubbleStyle == BubbleStyles.OPEN
    val shape = if (open) RoundedCornerShape(KeryxRadius.sheet)
    else RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 4.dp)

    val reducedMotion by chat.keryx.app.presentation.ui.components.rememberReducedMotion()
    // The bloom: one-shot entrance driven by a single progress animatable (0 → 1), rising on
    // the float spring (a thing coming up out of the composer). Reduced motion: it is just there.
    val bloom = remember { androidx.compose.animation.core.Animatable(if (reducedMotion) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (bloom.value < 1f) bloom.animateTo(1f, KeryxMotion.float)
    }
    // Breathing "sending" indicator, alive until the echo swap retires this bubble.
    val tickAlpha = if (!reducedMotion) {
        rememberInfiniteTransition(label = "sendBreathe").animateFloat(
            initialValue = 0.25f, targetValue = 0.9f,
            animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
            label = "sendTickAlpha",
        ).value
    } else 0.9f

    val baseDensity = LocalDensity.current
    Column(horizontalAlignment = Alignment.End, modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .graphicsLayer {
                    val p = bloom.value
                    alpha = p.coerceIn(0f, 1f)
                    translationY = (1f - p) * 34.dp.toPx()
                    scaleX = 0.92f + 0.08f * p
                    scaleY = 0.92f + 0.08f * p
                    transformOrigin = TransformOrigin(0.9f, 1f)
                }
                .widthIn(max = 340.dp)
                .clip(shape)
                .background(appearance.brush)
                // The hairline brightens as it lands and exhales as it settles; read while
                // drawing, so the bloom never recomposes the bubble.
                .drawnBorder(1.dp, shape) { accent.copy(alpha = ((1f - bloom.value) * 0.55f + 0.12f).coerceIn(0f, 1f)) }
                .then(
                    if (open) Modifier.padding(horizontal = KeryxSpacing.l, vertical = KeryxSpacing.m)
                    else Modifier.padding(horizontal = 14.dp, vertical = 10.dp) // feel: matches MessageBubble so the echo swap is invisible
                )
        ) {
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, baseDensity.fontScale * textScale)
            ) {
                chat.keryx.app.presentation.ui.components.MessageContent(
                    content = text,
                    textColor = appearance.textColor,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = KeryxSpacing.xs, end = 4.dp)) {
            // The pending tick breathes; the real bubble's steady ✓ takes over after the swap.
            Text("✓", color = accent.copy(alpha = tickAlpha), fontSize = KeryxType.micro)
        }
    }
}

/** A pure-telemetry agent message: no chat bubble, just the low-contrast machine-voice block. */
@Composable
internal fun TelemetryMessageRow(message: Message, textScale: Float) {
    val baseDensity = LocalDensity.current
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        CompositionLocalProvider(
            LocalDensity provides Density(baseDensity.density, baseDensity.fontScale * textScale)
        ) {
            chat.keryx.app.presentation.ui.components.MessageContent(
                content = message.content,
                textColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (message.timestamp > 0L) {
            Text(
                text = formatClock(message.timestamp),
                color = chat.keryx.app.theme.quietInk(alpha = 0.45f),
                fontSize = KeryxType.micro,
                modifier = Modifier.padding(start = 4.dp, top = 1.dp),
            )
        }
    }
}

@Composable
internal fun WaitingIndicator(
    style: String,
    pose: MascotPose = MascotPose.WORKING,
    heard: (() -> Int)? = null,
) {
    // Before the turn's first sign of life: the user's own thinking style and the turn's own
    // words, as the waiting bubble shows them (3.0). Its rotating quips ("Catching the dropped
    // thread…") went with the bubble's on 10-16 (the owner's pick: say what is happening); this
    // row kept them until it was seen in the demo.
    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        HermesThinkingAnimation(style = style, pose = pose, heard = heard)
    }
}
