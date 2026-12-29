package chat.keryx.app.presentation.ui.components

import androidx.compose.ui.res.stringResource
import chat.keryx.app.R
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.core.model.Message
import chat.keryx.core.model.MessageReaction
import chat.keryx.core.model.SenderType
import kotlinx.coroutines.launch

private val QUICK_REACTIONS = listOf("👍", "❤️", "😂", "🎉", "🙏", "🔥", "👀", "✅")

/**
 * The arrival mark (2.3 §3): a hairline in the herald's own light, its sigil, and the plain fact
 * that nobody asked. Sits above the bubble it announces.
 *
 * Deliberately quiet — the *bubble* below carries the one focal effect (a single light sweep), and
 * two competing attention-grabs in the same beat would spend the room's whole attention budget on
 * one message.
 */
@Composable
internal fun ArrivalMark(message: Message) {
    val light = heraldLightFor(message.senderId, message.senderName)
    val clock = remember(message.timestamp) {
        java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date(message.timestamp))
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 10.dp, bottom = 2.dp),
    ) {
        HeraldSigil(light, fontSize = KeryxType.micro)
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = stringResource(R.string.chat_arrival_mark, light.name, clock),
            color = light.accent.copy(alpha = 0.85f),
            fontSize = KeryxType.micro,
            fontWeight = FontWeight.Medium,
        )
        Spacer(modifier = Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(light.accent.copy(alpha = 0.45f), Color.Transparent)
                    )
                )
        )
    }
}

/** Settled real tok/s of finished turns, by message id and answer text (2.16; core TokenRate). */
val LocalTurnRates = androidx.compose.runtime.compositionLocalOf<Map<String, Double>> { emptyMap() }

@OptIn(ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun MessageBubble(
    message: Message,
    replyTo: Message?,
    bubbleStyle: String,
    animationStyle: String = "Mascot",
    textScale: Float,
    showSender: Boolean,
    /** This bubble was announced by an [ChatRenderItem.Arrival] — it gets one light sweep as it
     *  first composes, the focal beat that says a herald just walked in (2.3 §3). */
    arrival: Boolean = false,
    reactionsFlow: kotlinx.coroutines.flow.Flow<List<MessageReaction>>,
    mediaLoader: suspend () -> ByteArray?,
    onReply: () -> Unit,
    onReact: (String) -> Unit,
    onQuoteClick: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    /** Take back this reply and the message that asked for it (2.10, direct door, last reply only). */
    onUndoTurn: (() -> Unit)? = null,
    /** Take the exchange back, then say it again — the Desktop's /retry (2.11.9). Same gate. */
    onRetry: (() -> Unit)? = null,
    /** 2.16: a new session holding the history up to and including this message. */
    onBranch: (() -> Unit)? = null,
    /** 3.2: make what the agent ran for this turn a one-tap button. */
    onMakeButton: (() -> Unit)? = null,
    /** 2.16: put this message of yours back in the composer to edit and send again (the last
     *  exchange is taken back first, where the gateway allows it). */
    onEdit: (() -> Unit)? = null,
    /** True while this message is being read aloud (or its speech is being fetched). */
    speaking: Boolean = false,
    /** Read this message aloud / stop reading it. Null hides the affordance (non-agent senders). */
    onSpeak: (() -> Unit)? = null,
    /** Whether this message is kept in the Archive's Saved list; null hides the affordance. */
    kept: Boolean? = null,
    onToggleKeep: (() -> Unit)? = null,
    /** The clock line under the message. Off for every piece of a turn but its last (3.2): one
     *  turn, one time, the way a reply with two files reads as one reply. */
    showFooter: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val isMine = message.sender == SenderType.ME
    val isAgent = message.sender == SenderType.HERMES
    // 2.3 §1: an agent bubble carries its herald's light. Humans and I keep the theme's own
    // accents, and so does the primary herald — a 1:1 room looks exactly like 2.2.
    val herald = if (isAgent) heraldLightFor(message.senderId, message.senderName) else null
    val heraldRim = herald != null && !herald.primary
    var showReactionPicker by remember { mutableStateOf(false) }
    var confirmUndo by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    // Select text (2.16): the long-press belongs to the action bar, so selection gets its own
    // sheet where every gesture is the text's.
    var selectOpen by remember { mutableStateOf(false) }

    val reactions by reactionsFlow.collectAsState(initial = emptyList())

    // Swipe-to-reply: pull the message toward the START edge (left, or right in a right-to-left
    // language) and let go — a reply arrow condenses behind it at the end edge as you pull, haptic
    // ticks at the commit point, then the bubble springs home. The same way for every message (mine
    // and agent) so a swipe away from the start edge is always free to open the navigation drawer,
    // which lives on that edge — agent bubbles used to pull the other way and swallowed that gesture.
    // [dragX] is how far it is pulled, always positive; [toStart] turns it into screen pixels.
    val dragX = remember { Animatable(0f) }
    val dragScope = rememberCoroutineScope()
    val haptics = chat.keryx.app.presentation.ui.components.LocalKeryxHaptics.current
    val replyThresholdPx = with(LocalDensity.current) { 56.dp.toPx() }
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val toStart = if (rtl) 1f else -1f

    Box(modifier = modifier.fillMaxWidth()) {
        // The arrow that materializes as you pull.
        Icon(
            KeryxGlyphs.Reply,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary.copy(
                alpha = (dragX.value / replyThresholdPx).coerceIn(0f, 0.9f)
            ),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(horizontal = 6.dp)
                .graphicsLayer {
                    val p = (dragX.value / replyThresholdPx).coerceIn(0f, 1f)
                    scaleX = 0.5f + 0.5f * p; scaleY = 0.5f + 0.5f * p
                },
        )
    Column(
        horizontalAlignment = if (isMine) Alignment.End else Alignment.Start,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { translationX = toStart * dragX.value }
            .pointerInput(message.id, rtl) {
                // Claim the gesture ONLY once the drag proves to head for the start edge at touch
                // slop (leftward; rightward in a right-to-left language). The old
                // detectHorizontalDragGestures consumed the slop-crossing event for either
                // direction, which cancelled the drawer's own drag detector — that's why the
                // right-swipe-to-open-drawer only landed when the finger happened to start on
                // the sliver of screen not covered by a bubble. A rightward slop is now left
                // completely unconsumed, so the drawer sees a virgin gesture and opens.
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var fired = false
                    // The pull as this gesture last set it. The snaps below are launched, so
                    // dragX.value can still lag a move behind: the buzz and the reply both read
                    // this, so one never happens without the other.
                    var pulled = dragX.value
                    fun apply(amount: Float): Float {
                        val next = (pulled + amount * toStart * 0.62f).coerceIn(0f, replyThresholdPx * 1.5f)
                        pulled = next
                        if (!fired && next >= replyThresholdPx) {
                            fired = true
                            haptics.commit()
                        }
                        dragScope.launch { dragX.snapTo(next) }
                        return next
                    }
                    val first = awaitHorizontalTouchSlopOrCancellation(down.id) { change, overSlop ->
                        if (overSlop * toStart > 0f) {
                            change.consume()
                            apply(overSlop)
                        }
                        // Away from the start edge: never consume — the drawer takes it. (If the
                        // finger later reverses past slop toward it, this callback re-fires and we
                        // claim it.)
                    }
                    if (first != null) {
                        horizontalDrag(first.id) { change ->
                            val next = apply(change.positionChange().x)
                            if (next > 0f) change.consume()
                        }
                        if (pulled >= replyThresholdPx) onReply()
                        dragScope.launch { dragX.animateTo(0f, KeryxMotion.settle) }
                    } else if (dragX.value > 0f) {
                        dragScope.launch { dragX.animateTo(0f, KeryxMotion.settle) }
                    }
                }
            }
    ) {
        // 2.3 §2: this account is relaying another agent — say so before the words, so a delivery
        // is never mistaken for the courier speaking.
        message.agentDelivery?.let { delivery ->
            AgentDeliveryNotice(
                delivery = delivery,
                accent = herald?.accent,
            )
        }

        if (showSender && !isMine && message.senderName.isNotBlank()) {
            if (herald != null && LocalHeraldConfig.current.council) {
                // In a council room the name is the only thing that says *which* agent spoke, so
                // it gets the sigil and the herald's own colour.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
                ) {
                    HeraldSigil(herald, fontSize = KeryxType.micro)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = shortSender(message.senderName),
                        color = herald.accent,
                        fontSize = KeryxType.micro,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            } else {
                Text(
                    text = shortSender(message.senderName),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = KeryxType.micro,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
                )
            }
        }

        // Double-tap-to-❤️ bloom: a heart swells out of the tap and exhales away.
        var heartBloomTick by remember { mutableStateOf(0) }

        if (message.isStreaming && message.content.isEmpty() && message.mediaKind == null) {
            HermesThinkingAnimation(
                style = animationStyle,
                modifier = Modifier.padding(8.dp),
                accent = herald?.accent,
                accent2 = herald?.accent2,
            )
        } else if (message.content.isNotEmpty() || message.mediaKind != null) {
            val appearance = bubbleAppearance(
                isMine = isMine,
                style = bubbleStyle,
                accent = herald?.accent ?: MaterialTheme.colorScheme.primary,
                accent2 = herald?.accent2 ?: MaterialTheme.colorScheme.tertiary,
                heraldRim = heraldRim,
            )
            // Open (3.2): the agent's words sit on the page, full width, with no bubble round
            // them; yours are a soft pill. The other styles keep their tailed bubbles.
            val openStyle = bubbleStyle == BubbleStyles.OPEN
            val open = openStyle && !isMine
            val shape = if (openStyle) RoundedCornerShape(if (open) KeryxRadius.field else KeryxRadius.sheet) else RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (isMine) 16.dp else 4.dp,
                bottomEnd = if (isMine) 4.dp else 16.dp
            )
            val baseDensity = LocalDensity.current
            // Held, the bubble sinks under the finger (FEEL.md "Touchable"), so the long-press menu
            // reads as coming out of the thing you are pressing.
            val bubblePress = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
            // The arrival's one focal beat: a single pass of light across the bubble as it first
            // composes. One-shot by construction (the Animatable never resets), and skipped
            // outright under reduced motion — an arrival still reads from the mark above it.
            val reducedMotion by chat.keryx.app.presentation.ui.components.rememberReducedMotion()
            val arrivalSweep = remember(message.id) { Animatable(0f) }
            LaunchedEffect(message.id, arrival, reducedMotion) {
                if (arrival && !reducedMotion && arrivalSweep.value == 0f) {
                    arrivalSweep.animateTo(1f, tween(1100, easing = LinearEasing))
                }
            }
            Box {
            Box(
                modifier = Modifier
                    .then(if (open) Modifier.fillMaxWidth() else Modifier.widthIn(max = 340.dp))
                    .keryxPressScale(bubblePress)
                    .keryxLightSweep(
                        herald?.accent ?: MaterialTheme.colorScheme.primary,
                        herald?.accent2 ?: MaterialTheme.colorScheme.tertiary,
                        core = chat.keryx.app.presentation.ui.components.keryxSweepCore(),
                    ) { arrivalSweep.value }
                    // While the agent's reply is still growing, magic sand rises off the bubble's
                    // edge and sifts back down — the dreaming made visible, in the user's own
                    // accents. Sits BEFORE clip() so the dust lives outside the shape; the last
                    // grains finish falling after the words land (2.0, the owner's call: real sand
                    // over a border gleam).
                    .keryxMagicDust(active = isAgent && message.isStreaming, shape = shape)
                    .clip(shape)
                    .background(appearance.brush)
                    .then(
                        when {
                            appearance.edgeBrush != null -> Modifier.border(1.5.dp, appearance.edgeBrush, shape)
                            appearance.border != null -> Modifier.border(1.dp, appearance.border, shape)
                            else -> Modifier
                        }
                    )
                    .combinedClickable(
                        interactionSource = bubblePress,
                        indication = androidx.compose.material3.ripple(),
                        onClick = {},
                        // TalkBack's "double-tap and hold" names what the hold opens (2.16).
                        onLongClickLabel = stringResource(R.string.chat_bubble_hold_label),
                        onLongClick = { showReactionPicker = true },
                        onDoubleClick = { heartBloomTick++; onReact("❤️") },
                    )
                    .then(
                        if (open) Modifier.padding(horizontal = KeryxSpacing.xs, vertical = KeryxSpacing.xs)
                        else if (openStyle) Modifier.padding(horizontal = KeryxSpacing.l, vertical = KeryxSpacing.m)
                        else Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
            ) {
                Column {
                    if (replyTo != null) ReplyQuote(replyTo, appearance.textColor, onClick = onQuoteClick)
                    val mediaKind = message.mediaKind
                    if (message.outputs.isNotEmpty()) {
                        // The files the turn's tools wrote (3.2), handed over without being asked.
                        TurnOutputsRow(message.outputs, appearance.textColor, message.roomId)
                    } else if (mediaKind != null) {
                        MessageMedia(
                            loadKey = message.id,
                            kind = mediaKind,
                            fileName = message.fileName,
                            textColor = appearance.textColor,
                            loader = mediaLoader,
                            roomId = message.roomId,
                            // A `MEDIA:` path on the direct door is the file's address on the
                            // host; an mxc:// or a linked URL is not, and the viewer reads
                            // those by their bytes instead (2.13).
                            mediaPath = message.mediaUrl?.takeIf { it.startsWith("/") },
                        )
                        // MSC2530 caption: the body carries the sender's words (a bare filename
                        // body is just the upload name — not worth a text block).
                        val caption = message.content.takeIf { it.isNotBlank() && it != message.fileName }
                        if (caption != null) {
                            Spacer(modifier = Modifier.height(6.dp))
                            CompositionLocalProvider(
                                LocalDensity provides Density(baseDensity.density, baseDensity.fontScale * textScale)
                            ) {
                                MessageContent(
                                    content = caption,
                                    textColor = appearance.textColor,
                                    isStreaming = message.isStreaming,
                                    isAgent = message.sender == SenderType.HERMES,
                                )
                            }
                        }
                    } else {
                        CompositionLocalProvider(
                            LocalDensity provides Density(baseDensity.density, baseDensity.fontScale * textScale)
                        ) {
                            MessageContent(
                                content = message.content,
                                textColor = appearance.textColor,
                                isStreaming = message.isStreaming,
                                isAgent = message.sender == SenderType.HERMES,
                            )
                        }
                        // A reply that names a page by its path gets a way to open it (2.13).
                        // Not while streaming: a half-typed path is not a file yet, the same
                        // rule the MEDIA: splitter keeps.
                        if (isAgent && !message.isStreaming) {
                            chat.keryx.app.presentation.artifact.ArtifactPathChips(
                                content = message.content,
                                roomId = message.roomId,
                                textColor = appearance.textColor,
                            )
                        }
                    }
                }
            }
            // The one flourish in this file with no Battery-Saver gate — the double-tap heart
            // still bloomed 34sp across the bubble under reduced motion. It carries no
            // information the reaction chip below doesn't already carry, so it simply doesn't
            // happen: `snapTo(1f)` retires the animatable without ever drawing a frame.
            if (heartBloomTick > 0) {
                val bloomReduced by chat.keryx.app.presentation.ui.components.rememberReducedMotion()
                val bloom = remember(heartBloomTick) { Animatable(0f) }
                LaunchedEffect(heartBloomTick, bloomReduced) {
                    if (bloomReduced) bloom.snapTo(1f)
                    else bloom.animateTo(1f, KeryxMotion.glide)
                }
                if (bloom.value < 1f) {
                    Text(
                        "❤️",
                        fontSize = KeryxType.splash,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .graphicsLayer {
                                val p = bloom.value
                                val sc = 0.5f + 1.1f * p
                                scaleX = sc; scaleY = sc
                                alpha = (1f - p) * 0.95f
                                translationY = -p * 26.dp.toPx()
                            },
                    )
                }
            }
            } // end bloom wrapper
        }

        if (showReactionPicker) {
            val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
            val copySnack = LocalKeryxSnack.current
            val copiedWord = stringResource(R.string.chat_copied)
            ReactionPickerRow(
                fromEnd = isMine,
                onPick = { emoji -> showReactionPicker = false; onReact(emoji) },
                onReply = { showReactionPicker = false; onReply() },
                onCopy = {
                    showReactionPicker = false
                    // Smart copy (2.11.9): the same normalized prose the bubble drew — markers
                    // gone, cite refs as superscripts — so what lands on the clipboard matches
                    // what the eye saw. The raw body is the second-best answer.
                    clipboard.setText(
                        androidx.compose.ui.text.AnnotatedString(
                            chat.keryx.core.protocol.MessageParser.extractKeryx(message.content).text,
                        ),
                    )
                    copySnack.show(copiedWord)
                },
                onDelete = onDelete?.let { { showReactionPicker = false; confirmDelete = true } },
                onUndoTurn = onUndoTurn?.let { { showReactionPicker = false; confirmUndo = true } },
                onRetry = onRetry?.let { r -> { showReactionPicker = false; r() } },
                onBranch = onBranch?.let { b -> { showReactionPicker = false; b() } },
                onMakeButton = onMakeButton?.let { m -> { showReactionPicker = false; m() } },
                onSelect = if (message.content.isNotBlank()) ({ showReactionPicker = false; selectOpen = true }) else null,
                onEdit = onEdit?.let { e -> { showReactionPicker = false; e() } },
                onSpeak = onSpeak?.let { speak -> { showReactionPicker = false; speak() } },
                speaking = speaking,
                kept = kept,
                onToggleKeep = onToggleKeep?.let { toggle -> { showReactionPicker = false; toggle() } },
                onDismiss = { showReactionPicker = false },
            )
        }

        if (confirmUndo) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { confirmUndo = false },
                title = { Text(stringResource(R.string.chat_undo_title), fontSize = KeryxType.titleLarge) },
                text = { Text(stringResource(R.string.chat_undo_body), fontSize = KeryxType.body) },
                confirmButton = {
                    TextButton(onClick = { confirmUndo = false; onUndoTurn?.invoke() }) {
                        Text(stringResource(R.string.chat_undo_confirm), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmUndo = false }) { Text(stringResource(R.string.chat_keep)) }
                },
            )
        }

        if (selectOpen) {
            KeryxSheet(onDismiss = { selectOpen = false }, title = stringResource(R.string.chat_select_text)) {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(
                        chat.keryx.core.protocol.MessageParser.extractKeryx(message.content).text,
                        fontSize = KeryxType.body,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .padding(horizontal = 18.dp, vertical = 8.dp)
                            .heightIn(max = 520.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                }
            }
        }

        if (confirmDelete) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { confirmDelete = false },
                title = { Text(stringResource(R.string.chat_delete_message_title), fontSize = KeryxType.titleLarge) },
                text = { Text(stringResource(R.string.chat_delete_message_body), fontSize = KeryxType.body) },
                confirmButton = {
                    TextButton(onClick = { confirmDelete = false; onDelete?.invoke() }) {
                        Text(stringResource(R.string.chat_delete), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.chat_cancel)) }
                },
            )
        }

        if (reactions.isNotEmpty()) {
            ReactionChips(reactions, isMine, onReact)
        }

        if (showFooter || speaking) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp, start = 4.dp, end = 4.dp)) {
            if (message.timestamp > 0L) {
                // ⚠️ The secondary ink is tuned to land at 5.24:1 on parchment — there is no
                // headroom in it. `alpha = 0.7f` spent headroom it did not have and put the
                // clock at **2.89:1**. 10sp on the transcript is quiet enough on its own.
                Text(
                    text = formatClock(message.timestamp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = KeryxType.micro,
                )
            }
            // The finished turn's speed, settled (2.16): the gateway's real output count over
            // the time the text was flowing — so no "≈". Only on the bubble that ended a turn
            // this app watched; quiet, beside the clock.
            if (!isMine) {
                val rates = LocalTurnRates.current
                val tps = remember(rates, message.id, message.content) {
                    chat.keryx.core.model.TokenRate.lookup(rates, message.id, message.roomId, message.content)
                }
                if (tps != null) {
                    Text(
                        text = " · " + chat.keryx.core.model.TokenRate.settledLabel(tps),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = KeryxType.micro,
                    )
                }
            }
            if (isMine) {
                Spacer(modifier = Modifier.width(4.dp))
                // Sent indicator (Element-style). The message is a real timeline event, so it's
                // delivered. Accent at 0.8 measured 2.62:1 on paper; keryxAccentInk is the same
                // hue pressed into it (and the raw accent back again on the void).
                val sentLabel = stringResource(R.string.chat_sent)
                Text(
                    "✓", color = keryxAccentInk(), fontSize = KeryxType.micro,
                    modifier = Modifier.semantics { contentDescription = sentLabel },
                )
            }
            if (speaking && onSpeak != null) {
                Spacer(modifier = Modifier.width(6.dp))
                // Breathing speaker while the voice is live (dimmer while speech is being fetched);
                // tapping it stops playback without reopening the long-press bar.
                val reducedMotion by chat.keryx.app.presentation.ui.components.rememberReducedMotion()
                val pulse = if (!reducedMotion) {
                    rememberInfiniteTransition(label = "ttsPulse").animateFloat(
                        initialValue = 0.45f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
                        label = "ttsPulseAlpha",
                    ).value
                } else 1f
                // The tap was ON the 15dp glyph. Held to 32dp rather than the full 44 on
                // purpose: this row only exists while speech is playing, and a 44dp box here
                // would shove every bubble down the moment playback starts. The long-press bar
                // carries the same stop at full size, so this is the convenience, not the door.
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable(onClickLabel = stringResource(R.string.chat_stop_speaking)) { onSpeak() },
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = stringResource(R.string.chat_stop_speaking),
                        tint = MaterialTheme.colorScheme.primary.copy(alpha = pulse),
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
    }
    } // end swipe wrapper Box
}

@Composable
private fun ReplyQuote(replyTo: Message, textColor: Color, onClick: (() -> Unit)? = null) {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .padding(bottom = 6.dp)
            .clip(RoundedCornerShape(KeryxRadius.chip))
            .background(accent.copy(alpha = 0.10f))
            .then(if (onClick != null) Modifier.clickable(onClickLabel = stringResource(R.string.chat_go_to_quoted)) { onClick() } else Modifier)
            .height(IntrinsicSize.Min),
    ) {
        Box(modifier = Modifier.width(3.dp).fillMaxHeight().background(accent.copy(alpha = 0.7f)))
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
            Text(shortSender(replyTo.senderName), color = accent, fontSize = KeryxType.micro, fontWeight = FontWeight.SemiBold)
            Text(
                text = replyPreviewText(replyTo, stringResource(R.string.chat_reply_attachment), stringResource(R.string.chat_reply_message)),
                color = textColor.copy(alpha = 0.7f),
                fontSize = KeryxType.caption,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ReactionChips(reactions: List<MessageReaction>, isMine: Boolean, onReact: (String) -> Unit) {
    // FlowRow, not Row: once the agent starts reacting too, >5 distinct emoji overflow a bubble width.
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.padding(top = 4.dp),
    ) {
        reactions.forEach { r ->
            val bg = if (r.mine) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
            else MaterialTheme.colorScheme.surfaceVariant
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(KeryxRadius.field))
                    .background(bg)
                    .clickable(onClickLabel = if (r.mine) stringResource(R.string.chat_reaction_take_back) else stringResource(R.string.chat_reaction_add)) { onReact(r.emoji) }
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(r.emoji, fontSize = KeryxType.body)
                if (r.count > 1) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        r.count.toString(),
                        fontSize = KeryxType.micro,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ReactionPickerRow(
    /** The message sits at the end edge (yours): the menu grows from that side. */
    fromEnd: Boolean = false,
    onPick: (String) -> Unit,
    onReply: () -> Unit,
    onCopy: () -> Unit,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null,
    onUndoTurn: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    onBranch: (() -> Unit)? = null,
    onMakeButton: (() -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
    onSelect: (() -> Unit)? = null,
    onSpeak: (() -> Unit)? = null,
    speaking: Boolean = false,
    kept: Boolean? = null,
    onToggleKeep: (() -> Unit)? = null,
) {
    // A focusable Popup so a tap anywhere outside (or the back gesture) reliably dismisses it —
    // the inline version was hard to get rid of once it was up.
    androidx.compose.ui.window.Popup(
        alignment = Alignment.TopStart,
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.PopupProperties(focusable = true),
    ) {
        // The menu comes out of the message: it unfolds from the corner where it meets the bubble
        // it was held on, on the settle spring, rather than snapping in like a stock menu. Each
        // emoji is then dealt in with a small stagger. Under reduced motion it simply appears.
        val visible = remember { MutableTransitionState(false).apply { targetState = true } }
        val accent = MaterialTheme.colorScheme.primary
        val accent2 = MaterialTheme.colorScheme.tertiary
        // Under reduced motion the stagger's 8 frame-clock clients are pure cost: the emoji
        // start at their final scale instead of popping in one by one (2.11.9).
        val reduced by chat.keryx.app.presentation.ui.components.rememberReducedMotion()
        AnimatedVisibility(
            visibleState = visible,
            enter = if (reduced) EnterTransition.None else fadeIn(KeryxMotion.settle) +
                scaleIn(
                    animationSpec = KeryxMotion.settle,
                    initialScale = 0.82f,
                    transformOrigin = TransformOrigin(if (fromEnd) 0.85f else 0.15f, 0f),
                ),
            exit = keryxVanish(),
        ) {
            Surface(
                shape = RoundedCornerShape(KeryxRadius.sheet),
                // Solid (2.19.1): at 92% the bubble under it read through the labels.
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 10.dp,
                modifier = Modifier
                    .padding(vertical = 4.dp)
                    .border(
                        width = 1.dp,
                        brush = Brush.verticalGradient(
                            listOf(accent.copy(alpha = 0.45f), accent2.copy(alpha = 0.22f)),
                        ),
                        shape = RoundedCornerShape(KeryxRadius.sheet),
                    ),
            ) {
                // Two stacked rows (2.11.9): the emoji strip over the action strip, hairline
                // between. One row of 8 emoji + divider + up-to-7 icons clipped the tail icons
                // (undo/delete — the useful half) on narrow phones; a phone's thumb reads two
                // short rows faster than one wide one anyway.
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    QUICK_REACTIONS.forEachIndexed { i, emoji ->
                        var shown by remember { mutableStateOf(if (reduced) true else false) }
                        if (!reduced) LaunchedEffect(i) { kotlinx.coroutines.delay(40L * i); shown = true }
                        val scale by animateFloatAsState(
                            targetValue = if (shown) 1f else 0.4f,
                            animationSpec = KeryxMotion.float,
                            label = "emoji_pop",
                        )
                        Text(
                            emoji,
                            fontSize = KeryxType.display,
                            modifier = Modifier
                                .graphicsLayer { scaleX = scale; scaleY = scale; alpha = scale.coerceIn(0f, 1f) }
                                .clip(RoundedCornerShape(KeryxRadius.chip))
                                .clickable(onClickLabel = stringResource(R.string.chat_react)) { onPick(emoji) }
                                .padding(4.dp),
                        )
                    }
                }
                Box(
                    modifier = Modifier.fillMaxWidth().height(1.dp)
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f)),
                )
                // Each action wears its name (2.19.1): eight bare icons asked you to remember
                // what a curved arrow meant. Two rows of up to five, under the emoji.
                val primary = MaterialTheme.colorScheme.primary
                val danger = MaterialTheme.colorScheme.error.copy(alpha = 0.85f)
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    maxItemsInEachRow = 5,
                ) {
                    PickerAction(KeryxGlyphs.Reply, stringResource(R.string.chat_action_reply), stringResource(R.string.chat_action_reply), primary, onReply)
                    PickerAction(KeryxGlyphs.Copy, stringResource(R.string.chat_action_copy), stringResource(R.string.chat_action_copy_text), primary, onCopy)
                    if (onToggleKeep != null) {
                        PickerAction(
                            if (kept == true) KeryxGlyphs.BookmarkFilled else KeryxGlyphs.Bookmark,
                            if (kept == true) stringResource(R.string.chat_action_saved) else stringResource(R.string.chat_action_save),
                            if (kept == true) stringResource(R.string.chat_action_unsave) else stringResource(R.string.chat_action_keep_archive),
                            primary, onToggleKeep,
                        )
                    }
                    if (onSpeak != null) {
                        PickerAction(
                            if (speaking) KeryxGlyphs.StopSquare else KeryxGlyphs.Volume,
                            if (speaking) stringResource(R.string.chat_action_stop) else stringResource(R.string.chat_action_read_aloud),
                            if (speaking) stringResource(R.string.chat_stop_speaking) else stringResource(R.string.chat_action_read_aloud),
                            primary, onSpeak,
                        )
                    }
                    if (onSelect != null) {
                        PickerAction(androidx.compose.material.icons.Icons.Filled.TextFields, stringResource(R.string.chat_action_select), stringResource(R.string.chat_select_text), primary, onSelect)
                    }
                    if (onEdit != null) {
                        PickerAction(androidx.compose.material.icons.Icons.Filled.Edit, stringResource(R.string.chat_action_edit), stringResource(R.string.chat_action_edit_desc), primary, onEdit)
                    }
                    if (onRetry != null) {
                        PickerAction(KeryxGlyphs.Refresh, stringResource(R.string.chat_action_retry), stringResource(R.string.chat_action_retry_desc), primary, onRetry)
                    }
                    if (onBranch != null) {
                        PickerAction(KeryxGlyphs.GitBranch, stringResource(R.string.chat_action_branch), stringResource(R.string.chat_action_branch_desc), primary, onBranch)
                    }
                    if (onMakeButton != null) {
                        PickerAction(KeryxGlyphs.Play, stringResource(R.string.btn32_action), stringResource(R.string.btn32_make), primary, onMakeButton)
                    }
                    if (onUndoTurn != null) {
                        PickerAction(androidx.compose.material.icons.Icons.AutoMirrored.Filled.Undo, stringResource(R.string.chat_action_undo), stringResource(R.string.chat_action_undo_desc), danger, onUndoTurn)
                    }
                    if (onDelete != null) {
                        PickerAction(KeryxGlyphs.Trash, stringResource(R.string.chat_delete), stringResource(R.string.chat_action_delete_desc), danger, onDelete)
                    }
                }
            }
            }
            }
            }
            }

/** One action in the long-press menu: its icon over its name, one tap target. */
@Composable
private fun PickerAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    description: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(58.dp)
            .clip(RoundedCornerShape(KeryxRadius.chip))
            .clickable(onClickLabel = description, onClick = onClick)
            .padding(vertical = 6.dp),
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(3.dp))
        Text(
            label,
            fontSize = KeryxType.micro,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
}

/** [attachment] and [empty] are the fallbacks' words; composables pass the translated ones. */
internal fun replyPreviewText(m: Message, attachment: String = "attachment", empty: String = "message"): String = when {
    m.content.isNotBlank() -> m.content.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: m.content.trim()
    m.mediaKind != null -> "📎 ${m.fileName.ifBlank { attachment }}"
    else -> empty
}

/** MXIDs compact to their localpart; a resolved display name passes through untouched
 *  ("Anna K." must not truncate at some incidental colon). */
internal fun shortSender(id: String): String =
    if (id.startsWith("@") && ':' in id) id.trimStart('@').substringBefore(':') else id

internal fun formatClock(ts: Long): String =
    java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, java.util.Locale.getDefault()).format(java.util.Date(ts))
