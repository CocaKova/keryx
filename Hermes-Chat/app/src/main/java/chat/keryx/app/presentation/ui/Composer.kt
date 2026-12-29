package chat.keryx.app.presentation.ui

import chat.keryx.app.presentation.ui.components.keryxCastShadow
import chat.keryx.app.presentation.ui.components.keryxTopLight
import androidx.compose.ui.res.stringResource
import chat.keryx.app.R
import chat.keryx.app.presentation.tour.tourTarget
import chat.keryx.app.presentation.tour.KeryxTour
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import chat.keryx.app.presentation.ui.components.keryxShimmerBorder
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.core.model.Message
import chat.keryx.core.model.RoomType
import chat.keryx.core.model.SenderType
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.app.presentation.ui.components.ChatRenderItem
import chat.keryx.app.presentation.ui.components.ToolTheaterRun
import chat.keryx.app.presentation.ui.components.keryxLightSweep
import chat.keryx.app.presentation.ui.components.KeryxMotion
import chat.keryx.app.presentation.ui.components.keryxReveal
import chat.keryx.app.presentation.ui.components.keryxConceal
import chat.keryx.app.presentation.ui.components.keryxPressScale
import chat.keryx.app.presentation.ui.components.keryxPopOnce
import androidx.compose.ui.draw.drawBehind
import chat.keryx.app.presentation.ui.components.rememberSweepProgress
import androidx.compose.ui.text.font.FontFamily
import chat.keryx.app.presentation.ui.components.GroupedTimeline
import chat.keryx.app.presentation.ui.components.groupChatItemsIncremental
import chat.keryx.app.presentation.ui.components.withLiveTheater
import chat.keryx.app.presentation.ui.components.ArrivalMark
import chat.keryx.app.presentation.ui.components.MessageBubble
import chat.keryx.app.presentation.ui.components.PendingSendBubble
import chat.keryx.app.presentation.ui.components.StreamingBubble
import chat.keryx.app.presentation.ui.components.TelemetryMessageRow
import chat.keryx.app.presentation.ui.components.WaitingIndicator
import chat.keryx.app.presentation.ui.components.WorkingStatusBar
import chat.keryx.app.presentation.ui.components.replyPreviewText
import chat.keryx.app.presentation.ui.components.shortSender
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import chat.keryx.app.presentation.ui.components.KeryxType

// The composer and what hangs off it — the reply bar, attachments, the attach bloom, the
// wake glyph. Split out of ChatScreen.kt in 2.10 (Phase E): a move, zero behaviour change.

/** Where the composer's voice dictation currently is. */
internal enum class DictationPhase { IDLE, RECORDING, TRANSCRIBING }

/** An attachment the user has picked but not yet sent. */
internal data class PendingAttachment(
    val bytes: ByteArray,
    val name: String,
    val contentType: String,
    val isImage: Boolean,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun Composer(
    composerField: TextFieldState,
    /** A pasted/inserted image; true = staged as the attachment (consumed), false = not ours. */
    onPasteImage: (android.net.Uri) -> Boolean = { false },
    onSend: () -> Unit,
    onPickGallery: () -> Unit,
    onPickFile: () -> Unit,
    /** Take a photo with the system camera (2.16). Null hides the pill. */
    onCamera: (() -> Unit)? = null,
    atBottom: () -> Boolean,
    hasMessages: Boolean,
    onFocusedAtBottom: () -> Unit,
    focusRequester: FocusRequester,
    sttEnabled: Boolean = false,
    dictation: DictationPhase = DictationPhase.IDLE,
    onMicTap: () -> Unit = {},
    // The footer line (2.2, the Talaria treatment): model · reasoning · context ring, docked
    // inside the composer surface. All null/empty when Hermes Link is off — pure-Matrix rooms
    // keep the plain bar.
    caps: chat.keryx.app.data.remote.HermesStreamClient.ReasoningCaps? = null,
    contextUsage: ChatViewModel.ContextUsage? = null,
    /** 2.16 ring: prefix cache warm (gilded edge), and a compaction's drain. */
    ringCacheWarm: Boolean = false,
    ringDrainSince: Long? = null,
    ringDrainSeconds: Int? = null,
    roomId: String? = null,
    brains: chat.keryx.app.data.remote.HermesStreamClient.Brains? = null,
    catalog: chat.keryx.core.model.ModelCatalog? = null,
    catalogLoading: Boolean = false,
    modelRecents: List<String> = emptyList(),
    onReasoningCommand: (String) -> Unit = {},
    onBrainSelect: (String) -> Unit = {},
    onModelSelect: (chat.keryx.core.model.ModelChoice, Boolean) -> Unit = { _, _ -> },
    onRefreshCaps: () -> Unit = {},
    onRefreshCatalog: () -> Unit = {},
    /** The picker's own refresh button: past the catalog's TTL, straight to the wire. */
    onRefreshCatalogHard: () -> Unit = onRefreshCatalog,
    // The busy tree: null = normal send; "steer" | "queue" | "stop" while a turn runs.
    busyAction: String? = null,
    onContextTap: (() -> Unit)? = null,
    /** Who summarizes this chat, for the chat-memory sheet's sentence; null = "the agent". */
    agentName: String? = null,
    /** The model picker's Agent tab (3.1); null keeps the sheet models only. */
    agents: chat.keryx.app.presentation.ui.components.AgentChoice? = null,
    /** The agent's face at the head of the status line, the way into the buttons' ring (3.2). */
    ringFace: (@Composable () -> Unit)? = null,
    onSteer: () -> Unit = {},
    onQueue: () -> Unit = {},
    onStop: () -> Unit = {},
    onStopHint: () -> Unit = {},
    /** 2.16: what a long-press on Steer offers instead (queue, ask aside, redirect), as
     *  (label, action). Null keeps the old long-press: queue. */
    busyMenu: List<Pair<String, () -> Unit>>? = null,
) {
    var attachMenu by remember { mutableStateOf(false) }
    var busyMenuOpen by remember { mutableStateOf(false) }
    val composerReduced by chat.keryx.app.presentation.ui.components.rememberReducedMotion()
    // The dream attach options bloom in just above the composer pill (rendered inline rather than in
    // a Popup — Popup positioning at the screen edge was unreliable and hid the menu entirely).
    Column {
        DreamAttachBloom(
            visible = attachMenu,
            onPhoto = { attachMenu = false; onPickGallery() },
            onFile = { attachMenu = false; onPickFile() },
            onCamera = onCamera?.let { c -> { attachMenu = false; c() } },
        )
    // One hairline surface holds everything (the Talaria treatment): near-square, matte,
    // gilt-adjacent border — the input row on top, the status footer beneath.
    val composerShape = RoundedCornerShape(chat.keryx.app.presentation.ui.components.KeryxRadius.card)
    // The rim tells state (2.14): a neutral hairline at rest, the accent→accent2 gilt when the
    // field has focus ("you are writing here"), and while a turn runs, the slow shimmer the live
    // cards wear — the bar you type into is visibly the one the agent is working behind.
    var focused by remember { mutableStateOf(false) }
    val focusGlow by animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = chat.keryx.app.presentation.ui.components.KeryxMotion.settle,
        label = "composerFocus",
    )
    val restRim = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
    val rimBrush = Brush.horizontalGradient(
        listOf(
            lerp(restRim, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f), focusGlow),
            lerp(restRim, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.6f), focusGlow),
        ),
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .tourTarget(KeryxTour.COMPOSER)
            // The buttons' ring stands just above the composer, wherever the keyboard put it.
            .then(
                chat.keryx.app.presentation.ui.components.LocalMascotRing.current?.let { ring ->
                    Modifier.onGloballyPositioned { ring.composerTop = it.positionInRoot().y }
                } ?: Modifier
            )
            // It floats over the transcript (3.0 depth): it casts a shadow onto the bubbles
            // under it, and its crown catches the light.
            .keryxCastShadow(composerShape, chat.keryx.app.presentation.ui.components.KeryxDepth.Height.Lifted)
            .clip(composerShape)
            // Floats over the transcript, so it stands on its own floor first and takes its tint
            // second: the tint alone let whatever scrolled underneath read through the draft.
            .background(MaterialTheme.colorScheme.surface.copy(alpha = ComposerFloor.ALPHA))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = ComposerFloor.TINT_ALPHA))
            .keryxTopLight(reach = 40.dp)
            .then(
                if (busyAction != null) Modifier.keryxShimmerBorder(
                    active = true,
                    baseColor = lerp(restRim, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), focusGlow),
                    shape = composerShape,
                )
                else Modifier.border(1.dp, rimBrush, composerShape)
            )
            .padding(start = 2.dp, end = 4.dp, top = 2.dp, bottom = 0.dp),
    ) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // The bar grows with the draft and gives the room back after a send on the glide
            // spring, instead of jumping a line at a time. Still under reduced motion.
            .then(
                if (composerReduced) Modifier
                else Modifier.animateContentSize(chat.keryx.app.presentation.ui.components.KeryxGlideSize)
            ),
        verticalAlignment = Alignment.Bottom
    ) {
        Box {
            // The + gently rotates to an × while the dream menu is open.
            val addRotation by animateFloatAsState(
                targetValue = if (attachMenu) 135f else 0f,
                animationSpec = if (composerReduced) snap<Float>() else KeryxMotion.settle,
                label = "add_rotate",
            )
            IconButton(onClick = { attachMenu = !attachMenu }, modifier = Modifier.size(48.dp)) {
                Icon(
                    chat.keryx.app.presentation.ui.components.KeryxGlyphs.Plus,
                    contentDescription = stringResource(R.string.chat_attach),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp).graphicsLayer { rotationZ = addRotation },
                )
            }
        }
        OutlinedTextField(
            state = composerField,
            modifier = Modifier
                .weight(1f)
                // Images offered to the field — clipboard paste, the keyboard's clipboard strip or
                // image/GIF insert, drag-and-drop — become the attachment instead of URI text. One
                // attachment slot: the first image wins and any others in the same clip are dropped.
                .contentReceiver { content ->
                    if (!content.hasMediaType(MediaType.Image)) return@contentReceiver content
                    var staged = false
                    content.consume { item ->
                        val uri = item.uri ?: return@consume false
                        if (staged) true else onPasteImage(uri).also { staged = it }
                    }
                }
                .focusRequester(focusRequester)
                .onFocusChanged { focus ->
                    focused = focus.isFocused
                    if (focus.isFocused && hasMessages && atBottom()) onFocusedAtBottom()
                },
            placeholder = {
                Text(
                    // Mid-turn the placeholder IS the teacher: the affordance reached for was
                    // /steer because nothing said the composer could do it.
                    when (busyAction) {
                        null -> stringResource(R.string.chat_composer_hint)
                        "stop" -> stringResource(R.string.chat_composer_hint_steer_stop)
                        else -> stringResource(R.string.chat_composer_hint_steer)
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            shape = RoundedCornerShape(chat.keryx.app.presentation.ui.components.KeryxRadius.sheet),
            lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 6),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                focusedBorderColor = Color.Transparent,
                unfocusedBorderColor = Color.Transparent,
                focusedTextColor = MaterialTheme.colorScheme.onSurface,
                unfocusedTextColor = MaterialTheme.colorScheme.onSurface
            )
        )
        if (sttEnabled) {
            val recording = dictation == DictationPhase.RECORDING
            // A slow breathing pulse while the mic is hot — unmistakable "it's listening".
            // The transition used to exist whenever the composer did, animating 1f → 1f while idle:
            // no visible motion, one frame-clock client held open for every second the app was on
            // screen. It now exists only while the mic is actually hot, and not under Battery Saver
            // — where a hot mic reads from the icon's error tint instead of from its scale.
            val reducedMotion by chat.keryx.app.presentation.ui.components.rememberReducedMotion()
            val pulse = if (recording && !reducedMotion) {
                rememberInfiniteTransition(label = "mic_pulse").animateFloat(
                    initialValue = 1f,
                    targetValue = 1.3f,
                    animationSpec = infiniteRepeatable(tween(480), RepeatMode.Reverse),
                    label = "mic_pulse_scale",
                ).value
            } else 1f
            IconButton(onClick = onMicTap, modifier = Modifier.size(48.dp)) {
                // The mic and its transcribing spinner are one control changing its mind: the
                // new state pops in as the old one vanishes, instead of a hard swap.
                AnimatedContent(
                    targetState = dictation == DictationPhase.TRANSCRIBING,
                    transitionSpec = {
                        if (composerReduced) EnterTransition.None togetherWith ExitTransition.None
                        else chat.keryx.app.presentation.ui.components.keryxPop()
                            .togetherWith(chat.keryx.app.presentation.ui.components.keryxVanish())
                    },
                    contentAlignment = Alignment.Center,
                    label = "micState",
                ) { transcribing ->
                    if (transcribing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        Icon(
                            chat.keryx.app.presentation.ui.components.KeryxGlyphs.Mic,
                            contentDescription = if (recording) stringResource(R.string.chat_dictate_stop) else stringResource(R.string.chat_dictate),
                            tint = if (recording) MaterialTheme.colorScheme.error
                                   else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.graphicsLayer { scaleX = pulse; scaleY = pulse },
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.width(6.dp))
        // The send ritual (2.1): the message lifts off with a puff of magic sand and the button
        // itself flicks like a wing — a snap back-and-under, then a spring home with mass — while
        // a haptic tick marks the moment of departure. Only when something real leaves.
        var sendPuffTick by remember { mutableStateOf(0) }
        val sendHaptics = chat.keryx.app.presentation.ui.components.LocalKeryxHaptics.current
        val wing = remember { androidx.compose.animation.core.Animatable(0f) }
        LaunchedEffect(sendPuffTick) {
            if (sendPuffTick > 0) {
                wing.snapTo(1f)
                wing.animateTo(0f, chat.keryx.app.presentation.ui.components.KeryxMotion.settle)
            }
        }
        // The primary circle is desktop's whole submit tree in one control: send when idle;
        // while a turn runs it becomes steer (text), queue (payload/compacting; also steer's
        // long-press), or stop (empty). One button, states legible by glyph.
        val (glyph, label) = when (busyAction) {
            "steer" -> chat.keryx.app.presentation.ui.components.KeryxGlyphs.Steer to stringResource(R.string.chat_send_steer)
            "queue" -> chat.keryx.app.presentation.ui.components.KeryxGlyphs.Stack to stringResource(R.string.chat_send_queue)
            "stop" -> chat.keryx.app.presentation.ui.components.KeryxGlyphs.StopSquare to stringResource(R.string.chat_send_stop)
            // Arrow-up, the desktop's send — never a paper plane among hand-drawn glyphs.
            else -> chat.keryx.app.presentation.ui.components.KeryxGlyphs.ArrowUp to stringResource(R.string.chat_send)
        }
        val armed = composerField.text.isNotBlank() || busyAction == "stop"
        // Idle, the circle was the accent at 55% ALPHA and the arrow on it was hard white. On
        // parchment that wash composites to #E79961 and white on it measures **2.24:1** — under
        // the 3:1 WCAG asks even of a graphical object, so the send arrow was a ghost sitting on
        // a peach coin. The quiet state now composites to an OPAQUE ground (same colour to the
        // eye, no alpha-on-alpha) and takes the glyph that actually reads on it: 7.4:1 on paper,
        // 7.5:1 on the void. Armed keeps the white arrow on full accent — 3.62:1, past the bar an
        // icon is held to, and the button everyone already knows.
        val armedGround = MaterialTheme.colorScheme.primary
        val quietGround = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
            .compositeOver(MaterialTheme.colorScheme.surfaceVariant)
        val quietInk = chat.keryx.app.presentation.ui.components.contrastColorFor(quietGround)
        // Armed, the coin takes a whisper of accent2 across its face (2.14) — never more than a
        // third of the way, so the white arrow keeps the contrast measured above on both stops.
        val armedTertiary = MaterialTheme.colorScheme.tertiary
        val armedBrush = remember(armedGround, armedTertiary) {
            Brush.linearGradient(listOf(armedGround, lerp(armedGround, armedTertiary, 0.33f)))
        }
        // The coin inks up as the draft starts and pales when it empties: one settle from the quiet
        // coin to the armed one, read only where it is drawn (the coin's floor, the glyph's tint),
        // so the composer itself never recomposes for it. Instant under reduced motion.
        val armedInk = androidx.compose.runtime.rememberUpdatedState(quietInk)
        val armedT = animateFloatAsState(
            targetValue = if (armed) 1f else 0f,
            animationSpec = if (composerReduced) snap<Float>() else KeryxMotion.settle,
            label = "sendArmed",
        )
        // A pressed coin sinks under the thumb, under the wing's flick.
        val sendPress = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        Box {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .graphicsLayer {
                        val p = wing.value
                        scaleX = 1f + 0.12f * p
                        scaleY = 1f + 0.12f * p
                        rotationZ = -22f * p
                    }
                    .keryxPressScale(sendPress)
                    .clip(RoundedCornerShape(50))
                    .drawBehind {
                        val t = armedT.value.coerceIn(0f, 1f)
                        if (t < 1f) drawRect(quietGround)
                        if (t > 0f) drawRect(armedBrush, alpha = t)
                    }
                    .combinedClickable(
                        interactionSource = sendPress,
                        indication = androidx.compose.material3.ripple(),
                        // Spoken as what this press does right now (2.16): the glyph changes its
                        // mind with the turn, and a screen reader has no glyph to go on.
                        onClickLabel = label,
                        onLongClickLabel = when (busyAction) {
                            "steer" -> if (busyMenu != null) stringResource(R.string.chat_send_hold_menu) else stringResource(R.string.chat_send_hold_queue)
                            "stop" -> stringResource(R.string.chat_send_hold_stop)
                            else -> null
                        },
                        onClick = {
                            when (busyAction) {
                                "steer" -> { if (composerField.text.isNotBlank()) sendHaptics.commit(); onSteer() }
                                "queue" -> { if (composerField.text.isNotBlank()) sendHaptics.commit(); onQueue() }
                                "stop" -> { sendHaptics.commit(); onStop() }
                                else -> {
                                    if (composerField.text.isNotBlank()) {
                                        sendPuffTick++
                                        sendHaptics.commit()
                                    }
                                    onSend()
                                }
                            }
                        },
                        // Desktop's ⌘⏎, translated: long-press while steerable queues instead.
                        // Long-press on STOP teaches (it was the first thing tried, and silence
                        // read as broken).
                        onLongClick = when (busyAction) {
                            "steer" -> if (busyMenu != null) ({ busyMenuOpen = true }) else onQueue
                            "stop" -> onStopHint
                            else -> null
                        },
                    ),
            ) {
                // The other hands on a running turn (2.16), one hold away from Steer.
                androidx.compose.material3.DropdownMenu(
                    expanded = busyMenuOpen && busyMenu != null && busyAction == "steer",
                    onDismissRequest = { busyMenuOpen = false },
                ) {
                    busyMenu?.forEach { (label, action) ->
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(label, fontSize = chat.keryx.app.presentation.ui.components.KeryxType.body) },
                            onClick = { busyMenuOpen = false; sendHaptics.commit(); action() },
                        )
                    }
                }
                // Send → steer → queue → stop is one button changing its mind; the glyph pops
                // into the new one instead of snapping, so the change itself is noticed.
                AnimatedContent(
                    targetState = glyph,
                    transitionSpec = {
                        if (composerReduced) EnterTransition.None togetherWith ExitTransition.None
                        else chat.keryx.app.presentation.ui.components.keryxPop()
                            .togetherWith(chat.keryx.app.presentation.ui.components.keryxVanish())
                    },
                    label = "sendGlyph",
                ) { g ->
                    // The tint follows the coin's inking in this small scope only.
                    Icon(
                        g,
                        contentDescription = label,
                        tint = lerp(armedInk.value, Color.White, armedT.value.coerceIn(0f, 1f)),
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            chat.keryx.app.presentation.ui.components.KeryxPuffBurst(
                tick = sendPuffTick,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
    ComposerFooter(
        caps = caps,
        contextUsage = contextUsage,
        ringCacheWarm = ringCacheWarm,
        ringDrainSince = ringDrainSince,
        ringDrainSeconds = ringDrainSeconds,
        roomId = roomId,
        brains = brains,
        catalog = catalog,
        catalogLoading = catalogLoading,
        modelRecents = modelRecents,
        onReasoningCommand = onReasoningCommand,
        onBrainSelect = onBrainSelect,
        onModelSelect = onModelSelect,
        onRefreshCaps = onRefreshCaps,
        onRefreshCatalog = onRefreshCatalog,
        onRefreshCatalogHard = onRefreshCatalogHard,
        busyAction = busyAction,
        onContextTap = onContextTap,
        agentName = agentName,
        agents = agents,
        leading = ringFace,
    )
    } // end composer surface Column
    } // end Column (attach bloom + composer row)
}

/**
 * The composer's own status line: model pill (tap = pick from the gateway's routes), reasoning
 * pill (the full effort menu, gated by what the active brain declares), and the context ring.
 * Mono and tiny on purpose — it's an instrument readout, not chrome. Renders nothing when the
 * gateway link is absent.
 */
@Composable
internal fun ComposerFooter(
    caps: chat.keryx.app.data.remote.HermesStreamClient.ReasoningCaps?,
    contextUsage: ChatViewModel.ContextUsage?,
    ringCacheWarm: Boolean = false,
    ringDrainSince: Long? = null,
    ringDrainSeconds: Int? = null,
    roomId: String?,
    brains: chat.keryx.app.data.remote.HermesStreamClient.Brains?,
    catalog: chat.keryx.core.model.ModelCatalog?,
    catalogLoading: Boolean,
    modelRecents: List<String>,
    onReasoningCommand: (String) -> Unit,
    onBrainSelect: (String) -> Unit,
    onModelSelect: (chat.keryx.core.model.ModelChoice, Boolean) -> Unit,
    onRefreshCaps: () -> Unit,
    onRefreshCatalog: () -> Unit,
    onRefreshCatalogHard: () -> Unit = onRefreshCatalog,
    busyAction: String?,
    /** "What's using it" in the chat-memory sheet (2.10's breakdown). Null where the door cannot itemise. */
    onContextTap: (() -> Unit)? = null,
    agentName: String? = null,
    agents: chat.keryx.app.presentation.ui.components.AgentChoice? = null,
    /** Drawn first on the line (the agent's face, 3.2), and keeps the line even with no readouts. */
    leading: (@Composable () -> Unit)? = null,
) {
    val usage = contextUsage?.takeIf { roomId != null && it.roomId == roomId }
    // This room's recent readings (3.0), for "about N replies left": the ring's estimate is the
    // chat's own growth per turn. A compaction (a lower reading) starts the count over.
    var readings by remember(roomId) { mutableStateOf(emptyList<Long>()) }
    LaunchedEffect(roomId, usage?.used) {
        usage?.used?.let { readings = chat.keryx.core.model.ContextOutlook.record(readings, it) }
    }
    var memorySheet by remember(roomId) { mutableStateOf(false) }
    // The pill reads this room's route on arrival (2.10) — within the catalog's TTL this is
    // free, and a new session's sticky model shows without a tap on the pill.
    LaunchedEffect(roomId) { if (roomId != null) onRefreshCatalog() }
    if (caps == null && usage == null) {
        // No readouts yet (the gateway hasn't said): the line keeps just the agent's face.
        if (leading != null) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp)) { leading() }
        return
    }
    val meta = MaterialTheme.colorScheme.onSurfaceVariant
    // The footer is an instrument readout, but two of its three readouts are the app's most-used
    // controls after Send — the model picker and the reasoning dial. At `padding(vertical = 2.dp)`
    // round a 10.5sp line they were **~17dp** tall: a target you aim at rather than hit, on the
    // control that decides which brain answers. The row is a 40dp band now and the pills fill it,
    // so the readouts sit exactly where they sat and the taps land. The composer's own bottom
    // padding is given back to the band so the growth is ~17dp, not 21.
    val pillShape = RoundedCornerShape(
        chat.keryx.app.presentation.ui.components.KeryxRadius.chip
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(start = if (leading != null) 0.dp else 8.dp, end = 4.dp),
    ) {
        leading?.invoke()
        // Model pill — the live brain by name, ▾ inside the same hit target.
        var modelMenu by remember { mutableStateOf(false) }
        val modelName = (usage?.model ?: "").ifBlank { catalog?.model.orEmpty() }
            .ifBlank { caps?.model.orEmpty() }.ifBlank { stringResource(R.string.chat_reasoning_model) }.substringAfter('/')
        val modelPillLabel = stringResource(R.string.chat_model_label, modelName)
        // The model pill is the one readout that gives way when the line is short (12-03): a Row
        // measures its unweighted children in order, so the ring, last, got whatever width was
        // left — on a phone with a long model name that was less than its label, and the ring was
        // pressed against the bar's edge. Weighted (fill = false), the pill is measured after the
        // reasoning pill and the ring, keeps its natural width when there is room, and ellipsizes
        // its name when there is not.
        Box(Modifier.weight(1f, fill = false)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .heightIn(min = 36.dp)
                    .tourTarget(KeryxTour.MODEL)
                    .clip(pillShape)
                    .clickable(onClickLabel = stringResource(R.string.chat_choose_model)) { modelMenu = true; onRefreshCaps(); onRefreshCatalog() }
                    // Read as the model, not the menu's triangle.
                    .semantics { contentDescription = modelPillLabel }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                // The name rises into place when the brain changes — the readout answers the pick.
                AnimatedContent(
                    targetState = modelName,
                    transitionSpec = {
                        (fadeIn(KeryxMotion.settle) + slideInVertically(KeryxMotion.settleInt) { it / 2 })
                            .togetherWith(fadeOut(KeryxMotion.leave) + slideOutVertically(KeryxMotion.leaveInt) { -it / 2 })
                    },
                    label = "modelPill",
                    // The name gives way inside the pill, so the ▾ stays whole when it is short.
                    modifier = Modifier.weight(1f, fill = false),
                ) { name ->
                    Text(
                        name,
                        fontSize = KeryxType.micro,
                        fontFamily = FontFamily.Monospace,
                        color = meta,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 150.dp),
                    )
                }
                Text(" ▾", fontSize = KeryxType.micro, color = chat.keryx.app.theme.quietInk(alpha = 0.7f))
            }
            if (modelMenu) chat.keryx.app.presentation.ui.components.ModelPickerSheet(
                catalog = catalog,
                loading = catalogLoading,
                recents = modelRecents,
                brains = brains,
                onDismiss = { modelMenu = false },
                onPick = onModelSelect,
                onBrainPick = onBrainSelect,
                onRefresh = { onRefreshCaps(); onRefreshCatalogHard() },
                agents = agents,
            )
        }
        Spacer(modifier = Modifier.width(4.dp))
        // Reasoning pill — the relocated top-bar menu, now living where the thinking happens.
        var reasoningMenu by remember { mutableStateOf(false) }
        val reasoningWord = stringResource(R.string.chat_reasoning)
        val levelLabel = caps?.let { c -> chat.keryx.core.model.ReasoningEffort.label(c.current, c.labels).ifBlank { reasoningWord } } ?: reasoningWord
        Box {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .heightIn(min = 36.dp)
                    .clip(pillShape)
                    .clickable { reasoningMenu = true; onRefreshCaps() }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    levelLabel,
                    fontSize = KeryxType.micro,
                    fontFamily = FontFamily.Monospace,
                    color = meta,
                    maxLines = 1,
                )
                Text(" ▾", fontSize = KeryxType.micro, color = chat.keryx.app.theme.quietInk(alpha = 0.7f))
            }
            chat.keryx.app.presentation.ui.ReasoningMenu(
                expanded = reasoningMenu,
                caps = caps,
                onDismiss = { reasoningMenu = false },
                onCommand = { arg -> reasoningMenu = false; onReasoningCommand(arg) },
            )
        }
        // The ring rides with the pills, not at the far end: there it sat directly under the
        // send/stop button, and a reach for the context sheet mid-turn could land on Stop
        // (device, 10-03: "deathly close to the stop run button").
        if (usage != null) Spacer(Modifier.width(6.dp))
        usage?.let {
            val trigger = it.compactAt.takeIf { t -> t in 1..it.max } ?: it.max
            val replies = chat.keryx.core.model.ContextOutlook.repliesLeft((trigger - it.used).coerceAtLeast(0L), readings)
            // One tap target (3.0): the ring opens the chat-memory sheet, and the breakdown is a
            // button in it. Two handlers on one 15dp mark used to race for the same tap.
            chat.keryx.app.presentation.ui.components.KeryxContextRing(
                it.used, it.max, compactAt = it.compactAt,
                cacheWarm = ringCacheWarm,
                drainSince = ringDrainSince,
                drainSeconds = ringDrainSeconds,
                repliesLeft = replies,
                onTap = { memorySheet = true },
            )
            if (memorySheet) chat.keryx.app.presentation.ui.components.ChatMemorySheet(
                used = it.used, max = it.max, compactAt = it.compactAt,
                repliesLeft = replies,
                agent = agentName,
                onWhatsUsing = onContextTap?.let { open -> { memorySheet = false; open() } },
                onDismiss = { memorySheet = false },
            )
        }
        // The hint fades in with the steerable turn and out with it, rather than snapping.
        AnimatedVisibility(
            visible = busyAction == "steer",
            enter = fadeIn(KeryxMotion.settle),
            exit = fadeOut(KeryxMotion.leave),
            // Yields first when the line is tight — the pills are controls, this is a hint.
            modifier = Modifier.weight(1f, fill = false),
        ) {
            Text(
                stringResource(R.string.chat_steer_hint),
                fontSize = KeryxType.micro,
                color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = chat.keryx.app.presentation.ui.components.KeryxSpacing.s),
            )
        }
    }
}

@Composable
internal fun ReplyBar(target: Message, onDismiss: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(chat.keryx.app.presentation.ui.components.KeryxRadius.field))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .height(IntrinsicSize.Min)
            .padding(end = 4.dp),
    ) {
        Box(modifier = Modifier.width(3.dp).fillMaxHeight().background(accent))
        Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.chat_replying_to, shortSender(target.senderName)), color = accent, fontSize = KeryxType.caption, fontWeight = FontWeight.SemiBold)
            Text(
                text = replyPreviewText(target, stringResource(R.string.chat_reply_attachment), stringResource(R.string.chat_reply_message)),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = KeryxType.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
            Icon(chat.keryx.app.presentation.ui.components.KeryxGlyphs.Close, contentDescription = stringResource(R.string.chat_cancel_reply), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun AttachmentPreview(att: PendingAttachment, onRemove: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            // A staged file pops in as itself, once, when it is picked.
            .keryxPopOnce()
            .clip(RoundedCornerShape(chat.keryx.app.presentation.ui.components.KeryxRadius.field))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
    ) {
        // A real thumbnail of the staged image (downsampled), not a stand-in emoji.
        val thumb = if (att.isImage) remember(att.bytes) {
            chat.keryx.app.presentation.ui.components.decodeSampled(att.bytes, targetPx = 128, longEdge = false)
        } else null
        if (thumb != null) {
            androidx.compose.foundation.Image(
                bitmap = thumb,
                contentDescription = att.name,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(chat.keryx.app.presentation.ui.components.KeryxRadius.chip)),
            )
        } else {
            Icon(
                if (att.isImage) chat.keryx.app.presentation.ui.components.KeryxGlyphs.Image
                else chat.keryx.app.presentation.ui.components.KeryxGlyphs.FileClip,
                contentDescription = if (att.isImage) stringResource(R.string.chat_image_attached) else stringResource(R.string.chat_file_attached),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = att.name,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = KeryxType.body,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false).widthIn(max = 220.dp),
        )
        IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
            Icon(chat.keryx.app.presentation.ui.components.KeryxGlyphs.Close, contentDescription = stringResource(R.string.chat_remove_attachment), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun DreamAttachBloom(visible: Boolean, onPhoto: () -> Unit, onFile: () -> Unit, onCamera: (() -> Unit)? = null) {
    val accent = MaterialTheme.colorScheme.primary
    val reduced by chat.keryx.app.presentation.ui.components.rememberReducedMotion()
    AnimatedVisibility(
        visible = visible,
        // Rises and blooms up out of the + that opened it rather than dropping down like a stock
        // menu, and folds back into it. A plain fade under reduced motion.
        enter = if (reduced) fadeIn(KeryxMotion.settle) else fadeIn(KeryxMotion.settle) + expandVertically(
            animationSpec = KeryxMotion.settleSize,
            expandFrom = Alignment.Bottom,
        ) + scaleIn(animationSpec = KeryxMotion.settle, initialScale = 0.85f, transformOrigin = TransformOrigin(0.12f, 1f)),
        exit = if (reduced) fadeOut(KeryxMotion.leave) else fadeOut(KeryxMotion.leave) +
            shrinkVertically(animationSpec = KeryxMotion.leaveSize, shrinkTowards = Alignment.Bottom) +
            scaleOut(animationSpec = KeryxMotion.leave, targetScale = 0.9f, transformOrigin = TransformOrigin(0.12f, 1f)),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(start = 8.dp, bottom = 10.dp),
        ) {
            DreamPill(stringResource(R.string.chat_attach_photo), chat.keryx.app.presentation.ui.components.KeryxGlyphs.Image, accent, delayMs = 0) { onPhoto() }
            DreamPill(stringResource(R.string.chat_attach_file), chat.keryx.app.presentation.ui.components.KeryxGlyphs.FileClip, accent, delayMs = 55) { onFile() }
            if (onCamera != null) {
                DreamPill(stringResource(R.string.chat_attach_camera), chat.keryx.app.presentation.ui.components.KeryxGlyphs.Scope, accent, delayMs = 110) { onCamera() }
            }
        }
    }
}

@Composable
internal fun DreamPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: Color,
    delayMs: Long,
    onClick: () -> Unit,
) {
    // Dealt one after another out of the +, each rising on the float spring. Under reduced motion
    // they are simply there.
    val reduced by chat.keryx.app.presentation.ui.components.rememberReducedMotion()
    var shown by remember { mutableStateOf(reduced) }
    LaunchedEffect(Unit) { if (!shown) { kotlinx.coroutines.delay(delayMs); shown = true } }
    val t = animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = if (reduced) snap<Float>() else KeryxMotion.float,
        label = "pill",
    )
    val shape = RoundedCornerShape(50)
    val pillPress = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        shadowElevation = 8.dp,
        modifier = Modifier
            .graphicsLayer {
                val p = t.value
                alpha = p.coerceIn(0f, 1f)
                translationY = (1f - p) * 24f
                scaleX = 0.85f + 0.15f * p
                scaleY = 0.85f + 0.15f * p
            }
            .keryxPressScale(pillPress)
            .border(
                1.dp,
                Brush.verticalGradient(
                    listOf(accent.copy(alpha = 0.45f), MaterialTheme.colorScheme.tertiary.copy(alpha = 0.22f)),
                ),
                shape,
            )
            .clip(shape)
            .clickable(interactionSource = pillPress, indication = androidx.compose.material3.ripple()) { onClick() },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
            Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = KeryxType.bodyLarge, fontWeight = FontWeight.Medium)
        }
    }
}

/**
 * A full-screen dream-field of braille glyphs that condenses out of the blur mid-transition and
 * scatters again — dots switching patterns as they drift, like thoughts crossing between rooms.
 * Peak visibility at the middle of [progress]; fully gone at both ends, so it never obstructs.
 */
@Composable
internal fun BrailleWake(
    progress: Float,
    color: Color,
    color2: Color,
    modifier: Modifier = Modifier,
) {
    // The room-switch beat, rebuilt for 2.5.
    //
    // What was here (2026-07-02, seven weeks before the gilded void gave the app a visual
    // language) was 72 hash-scattered glyphs at random sizes mutating on a counter. Every other
    // living thing in Keryx is *ordered* — the snake traces a path, the sand obeys physics, the
    // sweep is one specular pass — so a field of noise read as a different app's idea, and light
    // mode exposed it because noise had no darkness left to hide in.
    //
    // So: a wake, not a scatter. Braille streams in lanes from the edge you came from, a bright
    // leading edge with a fading tail, in the DESTINATION room's own light. That is 2.2's
    // endorsed-but-never-built vision — "room-to-room navigation as light traveling with you" —
    // and it says something true: this room has its own life, and you have just walked into it.
    val measurer = androidx.compose.ui.text.rememberTextMeasurer(cacheSize = 128)
    // sin envelope: nothing at either end, fullest mid-flight.
    val envelope = kotlin.math.sin(progress.coerceIn(0f, 1f) * Math.PI.toFloat())
    if (envelope <= 0.01f) return

    androidx.compose.foundation.Canvas(modifier = modifier) {
        // The front runs past the right edge by the tail's length so the last lane empties out
        // instead of being cut off mid-stream when progress lands.
        val front = progress * (1f + WAKE_TAIL)
        val laneH = size.height / WAKE_LANES
        val stepPx = size.width * WAKE_STEP

        for (lane in 0 until WAKE_LANES) {
            val laneF = lane / (WAKE_LANES - 1f)
            // A deterministic per-lane lead so the front is a soft diagonal rather than a wall —
            // the difference between a curtain and something moving through the room.
            val lead = ((lane * 37) % 11) / 11f * WAKE_SKEW
            val laneFront = (front - lead) * size.width
            if (laneFront <= 0f) continue

            // Lanes breathe apart slightly as they travel, so the stream has depth.
            val drift = kotlin.math.sin((progress * Math.PI.toFloat()) + lane) * laneH * 0.18f
            val y = lane * laneH + laneH * 0.5f + drift
            val laneColor = androidx.compose.ui.graphics.lerp(color, color2, laneF)

            var i = 0
            while (true) {
                val gx = laneFront - i * stepPx
                if (gx < -stepPx) break
                // Distance behind the leading edge, 0 at the front -> 1 at the tail's end.
                val behind = (i * stepPx) / (size.width * WAKE_TAIL)
                if (behind > 1f) break
                i++
                if (gx > size.width) continue

                // An ordered ring of dot patterns, advanced along the lane: consecutive glyphs
                // read as one thing streaming past, which is the conga line the snake walks —
                // not the per-glyph randomness this replaced.
                val glyph = (0x2800 + WAKE_DOTS[(i + lane) % WAKE_DOTS.size]).toChar()
                // Bright at the edge, fading back. Squared so the head stays crisp and the tail
                // gives up quickly rather than smearing halfway across the screen.
                val fade = (1f - behind) * (1f - behind)
                val a = (fade * envelope * 0.85f).coerceIn(0f, 1f)
                if (a < 0.02f) continue

                val layout = measurer.measure(
                    text = glyph.toString(),
                    style = androidx.compose.ui.text.TextStyle(fontSize = WAKE_GLYPH_SP.sp),
                )
                drawText(
                    textLayoutResult = layout,
                    color = laneColor.copy(alpha = a),
                    topLeft = androidx.compose.ui.geometry.Offset(
                        x = gx - layout.size.width / 2f,
                        y = y - layout.size.height / 2f,
                    ),
                )
            }
        }
    }
}

/** Lanes the wake streams along. Odd, so one runs through the middle of the screen. */
private const val WAKE_LANES = 9

/** Tail length as a fraction of screen width — how far the stream trails its leading edge. */
private const val WAKE_TAIL = 0.42f

/** Gap between glyphs along a lane, as a fraction of width. */
private const val WAKE_STEP = 0.052f

/** How far lanes lead or lag each other, as a fraction of the crossing. Enough to read as a
 *  diagonal, little enough that it never reads as ragged. */
private const val WAKE_SKEW = 0.22f

private const val WAKE_GLYPH_SP = 15f

/**
 * One ordered turn of the braille dot ring — the same six-step conga the spinner walks, so the
 * wake and the emblem are visibly the same alphabet.
 */
internal val WAKE_DOTS = intArrayOf(0x19, 0x38, 0x34, 0x26, 0x07, 0x0B)

/**
 * How opaque the composer's ground is. Pure numbers, apart from the composable so the contrast
 * test can do the arithmetic, the same way [chat.keryx.app.presentation.ui.components.FlightPlanFloor]
 * does for the strip at the other edge: the composer is pinned OVER the transcript, the list only
 * reserves room for it at rest, and a scrolled-up transcript passes underneath it.
 */
object ComposerFloor {
    /** Surface opacity of the floor under the tint. Solid since 3.0: at 0.94 a bubble passing
     *  underneath still showed as faint type behind the draft, and so did a room crossing. */
    const val ALPHA = 1f
    /** The surfaceVariant tint laid on the floor (the composer's matte look). */
    const val TINT_ALPHA = 0.72f
}
