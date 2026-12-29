package chat.keryx.app.presentation.ui.components

import androidx.compose.ui.res.stringResource
import chat.keryx.app.R
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import chat.keryx.app.audio.CallController
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.app.theme.CinzelFamily
import chat.keryx.core.model.DotFace
import chat.keryx.core.model.DotFaces
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.sin

/**
 * The Call (1.22; redrawn in pen for 3.2) — a full-screen voice conversation with the agent.
 * Its one signature moment (docs/FEEL.md): the agent's own face sits in an orb that answers both
 * voices. Around it an astrolabe dial: hairline rings and tick marks that lift outward in ink with
 * YOUR voice and reach inward in amber with the agent's, a small star tracing a constellation
 * round the rim while it thinks, the rim breaking into dashes while you are muted.
 *
 * Choreography, every move on a [KeryxMotion] spring:
 *  - **Entering.** The page grows out of what opened it (the menu row), the orb blooms up on
 *    [KeryxMotion.float], the dial's ink draws itself round, the header settles down from above
 *    and the controls rise from below.
 *  - **Living.** Each phase is a weight that glides to its target, so listening, thinking,
 *    speaking and muted flow into each other instead of cutting. Voice levels ride a spring, so a
 *    word swells and falls with mass.
 *  - **Leaving.** Sound stops at the tap; the dial un-draws, the orb and controls drop, and the page
 *    folds back into what opened it. A drag down leaves the same way (it is the same as the red
 *    button: the call ends).
 *
 * Half-duplex; tap the orb to interrupt the agent. Reduce motion snaps every arrival and stills
 * every loop; the reactive half (the dial and the face on the voices) stays.
 */
@Composable
fun CallScreen(
    viewModel: ChatViewModel,
    roomName: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var permitted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var denied by remember { mutableStateOf(false) }
    val askPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> permitted = granted; denied = !granted }
    LaunchedEffect(Unit) { if (!permitted) askPermission.launch(Manifest.permission.RECORD_AUDIO) }

    // The ViewModel keeps the live call across rotation; the screen only attaches to it. It ends
    // on the red button or back — never because the Activity was rebuilt under us.
    val controller = remember { viewModel.callController(context) }
    LaunchedEffect(permitted) { if (permitted) controller.start() }

    val ui by controller.ui.collectAsState()
    // The levels are never read in composition: they ride springs and are read in the draw phase,
    // so a 20 ms voice sample redraws the dial and recomposes nothing.
    val voiceRaw = controller.voiceLevel.collectAsState()
    var mutedUi by remember { mutableStateOf(controller.isMuted()) }
    val haptics = LocalKeryxHaptics.current
    val reduced by rememberReducedMotion()
    val scope = rememberCoroutineScope()
    val micLevel = rememberVoiceFollower(controller.micLevel, reduced)
    val voiceLevel = rememberVoiceFollower(controller.voiceLevel, reduced)

    // Whose face sits in the orb: this chat's agent, else the gateway's own (as in the chat).
    val currentRoom by viewModel.currentRoom.collectAsState()
    val botRoster by viewModel.bots.roster.collectAsState()
    val botLocalFaces by viewModel.bots.localFaces.collectAsState()
    val agentBot = remember(currentRoom?.id, botRoster) {
        viewModel.bots.agentOf(currentRoom?.id) ?: botRoster.data?.bots?.firstOrNull { it.isDefault }
    }
    val cs = MaterialTheme.colorScheme
    val faceAccent = agentBot?.let { botLightFor(it.name, it.label, it.isDefault).accent } ?: cs.primary
    val face = remember(agentBot, botLocalFaces) {
        agentBot?.let { viewModel.bots.chosenFace(it, botLocalFaces) ?: DotFaces.forName(it.name) }
            ?: DotFaces.forName("keryx")
    }

    // Pen and paper: the theme's own ground and ink, one amber accent for the agent's voice.
    val paper = cs.background
    val disc = cs.surface
    val pen = cs.onBackground
    val quiet = cs.onSurfaceVariant
    val accent = cs.primary
    val ink = rememberCallInk()

    // ── Entering / leaving ───────────────────────────────────────────────────────
    // What opened the call (a fresh press, window coordinates), so the page grows out of it.
    val origin = remember { KeryxPress.pressedBounds() }
    // The rect is window coordinates of the screen it was pressed on: once the host changes size
    // (a rotation or resize the activity rode out) it points at the wrong spot, so the page then
    // leaves by the plain fade instead of folding into it.
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val openedOn = remember { configuration.screenWidthDp to configuration.screenHeightDp }
    val liveOrigin = origin?.takeIf { openedOn == (configuration.screenWidthDp to configuration.screenHeightDp) }
    val presence = remember { Animatable(0f) } // the page
    val orb = remember { Animatable(0f) }      // the orb's bloom
    val dial = remember { Animatable(0f) }     // the dial's ink, drawing itself
    val rise = remember { Animatable(0f) }     // header and controls
    val dragY = remember { Animatable(0f) }    // a pull down, to leave
    LaunchedEffect(Unit) {
        if (reduced) {
            presence.snapTo(1f); orb.snapTo(1f); dial.snapTo(1f); rise.snapTo(1f)
            return@LaunchedEffect
        }
        launch { presence.animateTo(1f, KeryxMotion.settle) }
        launch { delay(60); orb.animateTo(1f, KeryxMotion.float) }
        // Critically damped: an overshoot would un-draw the last ticks on the way back.
        launch { delay(140); dial.animateTo(1f, KeryxMotion.glide) }
        launch { delay(200); rise.animateTo(1f, KeryxMotion.settle) }
    }
    var closing by remember { mutableStateOf(false) }
    val close: () -> Unit = {
        if (!closing) {
            closing = true
            viewModel.endCall() // sound stops at the tap; the picture takes its bow after
        }
    }
    LaunchedEffect(closing) {
        if (!closing) return@LaunchedEffect
        if (!reduced) coroutineScope {
            launch { dial.animateTo(0f, KeryxMotion.leave) }
            launch { orb.animateTo(0f, KeryxMotion.leave) }
            launch { rise.animateTo(0f, KeryxMotion.leave) }
            launch { presence.animateTo(0f, KeryxMotion.leave) }
        }
        onDismiss()
    }

    // A layer at the app root (3.2 continuity), beside the photo viewer: above the drawer and
    // every place, under the tour. It used to be a Dialog because it was composed inside the
    // drawer's shell, where a place or the edge swipe would cover it.
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { keyboard?.hide() }
    val workLabel by viewModel.workLabel.collectAsState()
    val awaiting by viewModel.awaitingReply.collectAsState()
    val lightPaper = paper.luminance() > 0.5f
    CallLayer(onBack = close, lightPaper = lightPaper) {
        val clock = rememberCallClock(running = !reduced)
        val density = LocalDensity.current
        val dismissPx = with(density) { 140.dp.toPx() }
        val cornerPx = with(density) { KeryxRadius.sheet.toPx() }
        val pulledShape = remember { RoundedCornerShape(KeryxRadius.sheet) }
        // The finger is tracked synchronously (FlickRow's rule): snaps are queued coroutines, so
        // dragY.value at release could miss the last deltas, and a snap landing after the
        // spring-back started would cancel it and leave the page pulled down with round corners.
        var pulled by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
        val dragState = rememberDraggableState { dy ->
            if (!closing) {
                pulled = (pulled + dy).coerceAtLeast(0f)
                val to = pulled
                scope.launch { dragY.snapTo(to) }
            }
        }
        // The page grows out of what opened it and folds back into it; opened with no fresh press
        // (a rotation reattaching), it fades and settles up from a touch smaller instead.
        val reveal = if (liveOrigin != null) {
            Modifier.containerReveal(
                progress = { presence.value },
                from = liveOrigin,
                hostAt = { Offset.Zero },
                surface = paper,
                cornerPx = cornerPx,
            )
        } else {
            Modifier.graphicsLayer {
                alpha = presence.value.coerceIn(0f, 1f)
                val s = 0.94f + 0.06f * presence.value
                scaleX = s; scaleY = s
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                // Pulled down, the page follows the finger 1:1, rounds its corners and shrinks a
                // touch, so the chat shows behind it like a card being lifted off.
                .graphicsLayer {
                    val pull = dragY.value
                    val k = (pull / size.height.coerceAtLeast(1f)).coerceIn(0f, 1f)
                    translationY = pull
                    val s = 1f - 0.08f * k
                    scaleX = s; scaleY = s
                    transformOrigin = TransformOrigin(0.5f, 0f)
                    shape = pulledShape
                    clip = pull > 0f
                }
                .then(reveal)
                .background(paper)
                // Swallow taps so nothing underneath (the chat) reacts while the call is up.
                .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) {}
                .draggable(
                    state = dragState,
                    orientation = Orientation.Vertical,
                    enabled = !closing,
                    onDragStarted = { pulled = dragY.value },
                    onDragStopped = { velocity ->
                        val at = pulled
                        if (at > dismissPx || velocity > 2_200f) {
                            // A pull down ends the call, like the red button.
                            haptics.commit()
                            close()
                        } else {
                            pulled = 0f
                            // Launched on the snaps' scope, so it queues behind any still pending.
                            scope.launch {
                                if (reduced) dragY.snapTo(0f)
                                else dragY.animateTo(0f, KeryxMotion.settle, initialVelocity = velocity)
                            }
                        }
                    },
                ),
        ) {
            CallMotes(clock = clock, ink = quiet.copy(alpha = 0.22f))

            val caption = when (ui.phase) {
                CallController.Phase.LISTENING -> stringResource(R.string.chat_call_listening)
                CallController.Phase.TRANSCRIBING -> stringResource(R.string.chat_call_hearing)
                // The chat's own work label already names the tool in the shared
                // grammar ("Reading notes.md", "Running terminal") — say it here too.
                CallController.Phase.THINKING ->
                    if (awaiting && workLabel != "Working") workLabel.lowercase() else stringResource(R.string.chat_call_thinking)
                CallController.Phase.SPEAKING -> stringResource(R.string.chat_call_interrupt)
                CallController.Phase.MUTED -> stringResource(R.string.chat_call_muted)
                CallController.Phase.ENDED -> stringResource(R.string.chat_call_ended)
            }

            @Composable
            fun Grip() {
                // A hairline grip: the page can be pulled down and away.
                Spacer(Modifier.height(KeryxSpacing.s))
                Canvas(
                    Modifier
                        .size(width = KeryxSpacing.xxl, height = KeryxSpacing.xs)
                        .graphicsLayer { alpha = rise.value.coerceIn(0f, 1f) },
                ) {
                    drawLine(
                        quiet.copy(alpha = 0.5f),
                        start = Offset(0f, size.height / 2f), end = Offset(size.width, size.height / 2f),
                        strokeWidth = ink.hair.width * 1.5f, cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    )
                }
            }

            @Composable
            fun Header() {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.graphicsLayer {
                        translationY = -KeryxSpacing.l.toPx() * (1f - rise.value)
                        alpha = rise.value.coerceIn(0f, 1f)
                    },
                ) {
                    Text(
                        stringResource(R.string.chat_call_header),
                        fontSize = KeryxType.micro, letterSpacing = 6.sp, fontWeight = FontWeight.SemiBold,
                        color = quiet,
                    )
                    Spacer(Modifier.height(KeryxSpacing.xs))
                    Text(
                        roomName,
                        fontSize = KeryxType.headline, fontWeight = FontWeight.Medium, color = pen,
                        fontFamily = CinzelFamily,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(KeryxSpacing.xs))
                    CallClock(startedAt = ui.startedAt, color = quiet)
                }
            }

            @Composable
            fun Centre() {
                when {
                    denied -> Text(
                        stringResource(R.string.chat_call_mic_needed),
                        color = pen, fontSize = KeryxType.bodyLarge,
                        textAlign = TextAlign.Center,
                    )
                    else -> CallOrb(
                        label = caption,
                        phase = ui.phase,
                        mic = micLevel,
                        voice = voiceLevel,
                        voiceRaw = voiceRaw,
                        clock = clock,
                        appear = { orb.value },
                        inkIn = { dial.value },
                        face = face,
                        faceAccent = faceAccent,
                        ink = ink,
                        disc = disc,
                        pen = pen,
                        quiet = quiet,
                        accent = accent,
                        onTap = {
                            haptics.commit()
                            controller.interrupt()
                        },
                    )
                }
            }

            @Composable
            fun Caption() {
                CallLine(
                    target = caption,
                    reduced = reduced,
                    modifier = Modifier.graphicsLayer { alpha = rise.value.coerceIn(0f, 1f) },
                ) { text ->
                    Text(
                        text,
                        fontSize = KeryxType.caption, letterSpacing = 2.5.sp,
                        color = quiet,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            @Composable
            fun Exchange() {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.graphicsLayer { alpha = rise.value.coerceIn(0f, 1f) },
                ) {
                    if (awaiting && workLabel != "Working" && ui.phase == CallController.Phase.SPEAKING) {
                        Text(
                            workLabel.lowercase(),
                            fontSize = KeryxType.caption,
                            color = quiet,
                            textAlign = TextAlign.Center,
                        )
                    }
                    // The exchange, whispered: what it heard from you, what it's saying back.
                    CallLine(target = ui.heard, reduced = reduced) { heard ->
                        if (heard.isNotBlank()) {
                            Text(
                                stringResource(R.string.chat_call_heard, heard),
                                fontSize = KeryxType.body, color = quiet,
                                textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    val spoken = if (ui.phase == CallController.Phase.SPEAKING) ui.speaking else ""
                    CallLine(target = spoken, reduced = reduced) { text ->
                        if (text.isNotBlank()) {
                            Text(
                                text,
                                fontSize = KeryxType.body, color = pen,
                                textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth().padding(top = KeryxSpacing.s),
                            )
                        }
                    }
                    ui.error?.let {
                        Spacer(Modifier.height(KeryxSpacing.s))
                        Text(
                            it, fontSize = KeryxType.micro, color = cs.error,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }

            @Composable
            fun Controls() {
                val muteFill by animateFloatAsState(
                    targetValue = if (mutedUi) 1f else 0f,
                    animationSpec = if (reduced) snap() else KeryxMotion.glide,
                    label = "callMuteFill",
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(80.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    // A notice sits above Mute and End, never on them.
                    modifier = Modifier.then(keryxSnackClearance()).graphicsLayer {
                        translationY = KeryxSpacing.xxl.toPx() * 1.5f * (1f - rise.value)
                        alpha = rise.value.coerceIn(0f, 1f)
                    },
                ) {
                    // Mute — the mic stays yours. A hairline ring that fills with ink while muted.
                    CallButton(
                        diameter = 60.dp,
                        contentDescription = if (mutedUi) stringResource(R.string.chat_call_unmute) else stringResource(R.string.chat_call_mute),
                        onClick = {
                            haptics.commit()
                            mutedUi = !mutedUi
                            controller.setMuted(mutedUi)
                        },
                        paint = {
                            drawCircle(pen, alpha = muteFill)
                            drawCircle(
                                quiet,
                                radius = size.minDimension / 2f - ink.hair.width,
                                alpha = 1f - muteFill,
                                style = ink.hair,
                            )
                        },
                    ) {
                        Icon(
                            if (mutedUi) Icons.Default.MicOff else Icons.Default.Mic,
                            contentDescription = null,
                            tint = lerp(pen, paper, muteFill),
                        )
                    }
                    // End call: a solid seal.
                    CallButton(
                        diameter = 76.dp,
                        contentDescription = stringResource(R.string.chat_call_end),
                        onClick = {
                            haptics.press()
                            close()
                        },
                        paint = { drawCircle(cs.error) },
                    ) {
                        Icon(
                            Icons.Default.Call, contentDescription = null,
                            tint = cs.onError,
                            modifier = Modifier.rotate(135f).size(KeryxSpacing.xxl),
                        )
                    }
                }
            }

            // The call hosts its own notices: it is drawn over the app's, which sat hidden behind it.
            KeryxSnackLayer(Modifier.fillMaxSize()) {
                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
                    // A phone on its side has no height for one column: Mute and End were pushed off
                    // the bottom. The dial takes one half there, the words and the controls the other.
                    if (maxWidth > maxHeight && maxHeight < SIDEWAYS_BELOW) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxSize()
                                .safeDrawingPadding()
                                .padding(horizontal = KeryxSpacing.xl),
                        ) {
                            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) { Centre() }
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.weight(1f).fillMaxHeight().padding(vertical = KeryxSpacing.s),
                            ) {
                                Grip()
                                Spacer(Modifier.height(KeryxSpacing.s))
                                Header()
                                // What is left between the name and the controls, which always fit.
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                    modifier = Modifier.weight(1f).clipToBounds(),
                                ) {
                                    Caption()
                                    Exchange()
                                }
                                Controls()
                            }
                        }
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.fillMaxSize().padding(KeryxSpacing.xl),
                        ) {
                            Grip()
                            Spacer(Modifier.height(KeryxSpacing.l))
                            Header()
                            Spacer(Modifier.weight(1f))
                            Centre()
                            Spacer(Modifier.height(KeryxSpacing.xxl))
                            Caption()
                            Spacer(Modifier.weight(1f))
                            Exchange()
                            Spacer(Modifier.height(KeryxSpacing.xxl + KeryxSpacing.l))
                            Controls()
                            Spacer(Modifier.height(KeryxSpacing.xxl + KeryxSpacing.xl))
                        }
                    }
                }
            }
        }
    }
}

/** Below this height a wide window lays the call out side by side. */
private val SIDEWAYS_BELOW = 560.dp

/** The call's running time. Its own scope, so the once-a-second tick recomposes one line. */
@Composable
private fun CallClock(startedAt: Long, color: Color) {
    var elapsed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(startedAt) {
        while (true) {
            elapsed = (System.currentTimeMillis() - startedAt) / 1000
            delay(1_000)
        }
    }
    Text(
        "%d:%02d".format(elapsed / 60, elapsed % 60),
        fontSize = KeryxType.caption, color = color,
        style = TextStyle(fontFeatureSettings = "tnum"),
    )
}

/** A line of the call that changes: the new words rise in on [KeryxMotion.settle] as the old
 *  ones leave. Reduce motion swaps them in place. */
@Composable
private fun CallLine(
    target: String,
    reduced: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable (String) -> Unit,
) {
    AnimatedContent(
        targetState = target,
        transitionSpec = {
            if (reduced) {
                ContentTransform(EnterTransition.None, ExitTransition.None, sizeTransform = null)
            } else {
                ContentTransform(
                    targetContentEnter = fadeIn(KeryxMotion.settle) +
                        slideInVertically(KeryxMotion.settleInt) { it / 3 },
                    initialContentExit = fadeOut(KeryxMotion.leave),
                )
            }
        },
        contentAlignment = Alignment.Center,
        label = "callLine",
        modifier = modifier.fillMaxWidth(),
    ) { text -> content(text) }
}

/**
 * The centrepiece: the agent's face on a paper disc inside the astrolabe dial. Phases are
 * weights that glide, so one mood hands over to the next; the voices are springs read in the
 * draw phase. The whole disc is the interrupt button and sinks under the finger.
 */
@Composable
private fun CallOrb(
    /** What the dial says for a screen reader: the line under it. */
    label: String,
    phase: CallController.Phase,
    mic: Animatable<Float, AnimationVector1D>,
    voice: Animatable<Float, AnimationVector1D>,
    /** The agent's voice as it leaves the speaker; -1 = no meter (mp3 path), breathe instead. */
    voiceRaw: State<Float>,
    clock: State<Float>,
    appear: () -> Float,
    inkIn: () -> Float,
    face: DotFace,
    faceAccent: Color,
    ink: CallInk,
    disc: Color,
    pen: Color,
    quiet: Color,
    accent: Color,
    onTap: () -> Unit,
) {
    val reduced by rememberReducedMotion()
    val spec: AnimationSpec<Float> = if (reduced) snap() else KeryxMotion.glide
    val listenW = animateFloatAsState(
        targetValue = when (phase) {
            CallController.Phase.LISTENING -> 1f
            CallController.Phase.TRANSCRIBING -> 0.6f
            else -> 0f
        },
        animationSpec = spec, label = "callListen",
    )
    val thinkW = animateFloatAsState(
        targetValue = when (phase) {
            CallController.Phase.THINKING -> 1f
            CallController.Phase.TRANSCRIBING -> 0.5f
            else -> 0f
        },
        animationSpec = spec, label = "callThink",
    )
    val speakW = animateFloatAsState(
        targetValue = if (phase == CallController.Phase.SPEAKING) 1f else 0f,
        animationSpec = spec, label = "callSpeak",
    )
    val muteW = animateFloatAsState(
        targetValue = if (phase == CallController.Phase.MUTED || phase == CallController.Phase.ENDED) 1f else 0f,
        animationSpec = spec, label = "callMute",
    )
    // Read only inside draw and layer blocks below.
    val you = { mic.value * listenW.value }
    val agent = {
        val raw = voiceRaw.value
        val t = clock.value
        val level = if (raw >= 0f) voice.value else 0.4f + 0.25f * sin(t * 3.1f) + 0.1f * sin(t * 5.3f)
        level.coerceIn(0f, 1f) * speakW.value
    }
    val thinking = phase == CallController.Phase.THINKING || phase == CallController.Phase.TRANSCRIBING
    val dialQuiet = quiet.copy(alpha = 0.55f)
    val interaction = remember { MutableInteractionSource() }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            // Its own size whatever the room: sideways, a squeezed field drew the dial off centre.
            .requiredSize(ORB_FIELD)
            .graphicsLayer {
                val a = appear()
                val s = 0.6f + 0.4f * a
                scaleX = s; scaleY = s
                alpha = a.coerceIn(0f, 1f)
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawCallDial(
                ink = ink,
                radius = DIAL_RADIUS.toPx(),
                draw = inkIn(),
                t = clock.value,
                you = you(),
                agent = agent(),
                think = thinkW.value,
                mute = muteW.value,
                pen = pen,
                quiet = dialQuiet,
                accent = accent,
            )
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(ORB_SIZE)
                .keryxPressScale(interaction, scale = 0.94f)
                // The orb answers both voices: it swells with the agent's words and with yours.
                .graphicsLayer {
                    val s = 1f + 0.06f * agent() + 0.035f * you()
                    scaleX = s; scaleY = s
                }
                .clip(CircleShape)
                .background(disc)
                .drawBehind {
                    drawCircle(
                        dialQuiet,
                        radius = size.minDimension / 2f - ink.hair.width / 2f,
                        style = ink.hair,
                    )
                }
                .semantics { contentDescription = label }
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = androidx.compose.ui.semantics.Role.Button,
                    onClick = onTap,
                ),
        ) {
            DotMascot(
                face = face,
                accent = faceAccent,
                size = ORB_FACE,
                mood = if (thinking) MascotMood.WORKING else MascotMood.IDLE,
                backdrop = false,
                modifier = Modifier.graphicsLayer {
                    // Leans up toward you while you talk, bobs on its own words, dims when muted.
                    translationY = (-you() * 6f + agent() * 3f) * density
                    alpha = 1f - 0.5f * muteW.value
                },
            )
            Icon(
                Icons.Default.MicOff, contentDescription = null,
                tint = quiet,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = KeryxSpacing.l)
                    .size(KeryxSpacing.l + KeryxSpacing.xs)
                    .graphicsLayer {
                        val m = muteW.value
                        alpha = m
                        val s = 0.8f + 0.2f * m
                        scaleX = s; scaleY = s
                    },
            )
        }
    }
}

private val ORB_FIELD = 300.dp
private val DIAL_RADIUS = 112.dp
private val ORB_SIZE = 152.dp
private val ORB_FACE = 104.dp

/** A round control: [paint] draws its face (a hairline ring, a solid seal), it sinks on press. */
@Composable
private fun CallButton(
    diameter: Dp,
    contentDescription: String,
    onClick: () -> Unit,
    paint: DrawScope.() -> Unit,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(diameter)
            .keryxPressScale(interaction, scale = 0.92f)
            .clip(CircleShape)
            .drawBehind(paint)
            .semantics { this.contentDescription = contentDescription }
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = androidx.compose.ui.semantics.Role.Button,
                onClick = onClick,
            ),
    ) {
        content()
    }
}

/**
 * The call's place in the window: the whole screen, back ends the call, the screen stays on for
 * as long as it shows (a timed-out screen would close the ears with it), and the navigation bar
 * follows the call's paper (the status bar already does: the app keeps it on the theme). Everything the window had before comes back when the call leaves.
 */
@Composable
private fun CallLayer(onBack: () -> Unit, lightPaper: Boolean, content: @Composable () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onBack)
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(view) {
        val wasOn = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = wasOn }
    }
    androidx.compose.runtime.DisposableEffect(view, lightPaper) {
        var ctx = view.context
        while (ctx is android.content.ContextWrapper && ctx !is android.app.Activity) ctx = ctx.baseContext
        val window = (ctx as? android.app.Activity)?.window
        val bars = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        val nav = bars?.isAppearanceLightNavigationBars
        bars?.isAppearanceLightNavigationBars = lightPaper
        onDispose {
            if (nav != null) bars?.isAppearanceLightNavigationBars = nav
        }
    }
    Box(Modifier.fillMaxSize()) { content() }
}
