package chat.keryx.app.presentation.ui

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import chat.keryx.app.R
import chat.keryx.app.presentation.tour.KeryxTour
import chat.keryx.app.presentation.tour.tourTarget
import chat.keryx.app.presentation.ui.components.roomCrossing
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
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
import chat.keryx.app.presentation.ui.components.keryxPop
import chat.keryx.app.presentation.ui.components.keryxVanish
import chat.keryx.app.presentation.ui.components.keryxPressScale
import chat.keryx.app.presentation.ui.components.keryxArrival
import chat.keryx.app.presentation.ui.components.KeryxSpacing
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
import chat.keryx.app.presentation.ui.components.keryxEdgeFade
import chat.keryx.app.presentation.ui.components.WorkingStatusBar
import chat.keryx.app.presentation.ui.components.replyPreviewText
import chat.keryx.app.presentation.ui.components.shortSender
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import chat.keryx.app.presentation.ui.components.KeryxType
import chat.keryx.app.presentation.ui.components.KeryxRadius

/**
 * Qwen3-VL patches images on a 32px grid (patch_size 16 * merge_size 2). Images whose
 * dimensions aren't a multiple of 32 hit a rounding mismatch between vLLM's placeholder-token
 * estimate and the HF processor's actual patch count, which vLLM rejects with a 400. Rounding
 * down to the nearest 32px avoids the mismatch at the source.
 */
private fun normalizeImageBytes(bytes: ByteArray, contentType: String): Pair<ByteArray, String> {
    // An animation re-encoded as JPEG would arrive as one still frame.
    if (contentType == "image/gif") return bytes to contentType
    // Size first, pixels later (2.19.1): a 50 MP photo decoded whole is ~200 MB, twice over.
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return bytes to contentType
    // Cameras store a portrait shot sideways plus a rotation tag; the re-encode drops the tag,
    // so turn the pixels upright first.
    val rotation = runCatching {
        when (android.media.ExifInterface(java.io.ByteArrayInputStream(bytes))
            .getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
    }.getOrDefault(0f)
    val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
    val aligned = bounds.outWidth % 32 == 0 && bounds.outHeight % 32 == 0
    if (rotation == 0f && aligned && longEdge <= MAX_IMAGE_EDGE) return bytes to contentType
    var sample = 1
    while (longEdge / (sample * 2) >= MAX_IMAGE_EDGE) sample *= 2
    val decoded = runCatching {
        android.graphics.BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample },
        )
    }.getOrNull() ?: return bytes to contentType
    return runCatching {
        val upright = if (rotation == 0f) decoded else android.graphics.Bitmap.createBitmap(
            decoded, 0, 0, decoded.width, decoded.height,
            android.graphics.Matrix().apply { postRotate(rotation) }, true,
        )
        val scale = minOf(1f, MAX_IMAGE_EDGE / maxOf(upright.width, upright.height).toFloat())
        val gridSize = 32
        val targetWidth = ((upright.width * scale).toInt() / gridSize) * gridSize
        val targetHeight = ((upright.height * scale).toInt() / gridSize) * gridSize
        if (targetWidth <= 0 || targetHeight <= 0) return bytes to contentType
        val scaled = if (targetWidth == upright.width && targetHeight == upright.height) upright
            else android.graphics.Bitmap.createScaledBitmap(upright, targetWidth, targetHeight, true)
        val out = java.io.ByteArrayOutputStream()
        scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out)
        out.toByteArray() to "image/jpeg"
    }.getOrDefault(bytes to contentType)
}

/** The longest side a photo is sent at; vision models scale down past this anyway. */
private const val MAX_IMAGE_EDGE = 2560

/** The biggest file Keryx reads into memory to send. */
private const val MAX_ATTACHMENT_BYTES = 50L * 1024 * 1024

/** [input] read whole, or null when it runs past [max] bytes. */
private fun readBounded(input: java.io.InputStream, max: Long): ByteArray? {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val n = input.read(buf)
        if (n < 0) break
        total += n
        if (total > max) return null
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

/** Reads [rate] in its own scope, so a rate tick recomposes [content] and not its caller. */
@Composable
private fun ReadRate(
    rate: androidx.compose.runtime.State<chat.keryx.core.model.LiveRate?>,
    content: @Composable (chat.keryx.core.model.LiveRate?) -> Unit,
) = content(rate.value)

/** A turn shorter than this ends without the completion tick — you never looked away. */
private const val COMPLETION_TICK_MIN_MS = 1_500L

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    modifier: Modifier = Modifier
) {
    // 3.0 perf step 3: the transcript is held as State and read only where it is drawn (the
    // list's builder, derived state, effects' snapshotFlows). Read in this body, it re-ran the
    // whole screen (~50 state reads, ~40 effects) on every streamed publish, ~10 a second.
    //
    // Only the open room's own list (3.0): the timeline follows a switch a beat late, and drawn
    // in that beat it put the room being left under the new one's title (10-16).
    val currentRoomState = viewModel.currentRoom.collectAsState()
    val timelineState = viewModel.timeline.collectAsState()
    val messagesState = remember {
        derivedStateOf { timelineState.value.of(currentRoomState.value?.id) ?: emptyList() }
    }
    // The open room's first page is still on its way: not an empty room, so no fresh-session
    // starters over it.
    val transcriptLoading by remember {
        derivedStateOf { timelineState.value.of(currentRoomState.value?.id) == null }
    }
    // The newest reply — the one exchange the gateway can take back (2.10).
    val lastAgentId by remember { derivedStateOf { messagesState.value.lastOrNull { it.sender == SenderType.HERMES }?.id } }
    // The ring, itemised (2.10): a sheet over the chat, opened from the composer's ring.
    var showContext by remember { mutableStateOf(false) }
    if (showContext) chat.keryx.app.presentation.ui.components.ContextBreakdownSheet(
        viewModel = viewModel, onDismiss = { showContext = false },
    )
    val rooms by viewModel.rooms.collectAsState()
    val currentRoom by currentRoomState
    val bubbleStyle by viewModel.prefs.bubbleStyle.collectAsState()
    val animationStyle by viewModel.prefs.animationStyle.collectAsState()
    val messageTextScale by viewModel.prefs.messageTextScale.collectAsState()
    val awaitingReply by viewModel.awaitingReply.collectAsState()
    val liveTurnSigns by viewModel.liveTurnSigns.collectAsState()
    // The agent finished (2.8.1): the completion tick — defined with the vocabulary in 2.0 and
    // never fired — lands when a turn you waited on ends. Waited-on means the wait was long
    // enough to have looked away (an instant echo gets no ceremony), and only for the room on
    // screen: a turn ending elsewhere is that room's news, not a buzz in your hand.
    val turnHaptics = chat.keryx.app.presentation.ui.components.LocalKeryxHaptics.current
    var awaitingSince by remember { mutableStateOf(0L) }
    var awaitingRoom by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(awaitingReply, currentRoom?.id) {
        val now = System.currentTimeMillis()
        val room = currentRoom?.id
        when {
            // A room switch mid-wait is not a completion: forget the wait, no tick.
            room != awaitingRoom -> { awaitingRoom = room; awaitingSince = if (awaitingReply) now else 0L }
            awaitingReply -> if (awaitingSince == 0L) awaitingSince = now
            else -> {
                if (awaitingSince != 0L && now - awaitingSince >= COMPLETION_TICK_MIN_MS) turnHaptics.completion()
                awaitingSince = 0L
            }
        }
    }
    val typingHumans by viewModel.typingHumans.collectAsState()
    val typingAgentIds by viewModel.typingAgentIds.collectAsState()
    // Read in the list's builder; the body asks the derived questions below instead.
    val liveStreamState = viewModel.liveStream.collectAsState()
    val liveStream by liveStreamState
    // Held as State, read only where drawn: a by-delegate read here recomposed the whole
    // screen on every rate tick (about 4/s through a turn).
    val liveRateState = viewModel.liveRate.collectAsState()
    // Read only inside the pagination check's snapshotFlow.
    val loadingMoreState = viewModel.isLoadingMore.collectAsState()
    val sessionControl by viewModel.turns.sessionControl.collectAsState()
    val asides by viewModel.turns.asides.collectAsState()
    val redirectAvailable by viewModel.turns.redirectAvailable.collectAsState()
    val turnRates by viewModel.turnRates.collectAsState()
    val pendingSend by viewModel.pendingSend.collectAsState()
    val showTelemetry by viewModel.prefs.showTelemetry.collectAsState()
    val workStartedAt by viewModel.workStartedAt.collectAsState()
    val workLabel by viewModel.workLabel.collectAsState()
    val sessionStatus by viewModel.sessionStatus.collectAsState()
    // The compaction banner's size and "usually ~N s" (2.13.11): the ring's reading is what is
    // being summarized, and this phone's own record of the brain says how long that takes.
    val contextUsageNow by viewModel.contextUsage.collectAsState()
    val compactionTypical by viewModel.compactionTypicalSeconds.collectAsState()
    val replyTarget by viewModel.replyTarget.collectAsState()
    val savedIds by viewModel.archive.savedIds.collectAsState()
    // One per room (3.0): the list's item animations live in its state, and a shared one faded
    // the room being left out over the room arriving, two chats' rows at once. A room also
    // opens at its own newest message, not wherever the last room was scrolled.
    val listState = androidx.compose.runtime.saveable.rememberSaveable(currentRoom?.id, saver = LazyListState.Saver) { LazyListState() }
    val scope = rememberCoroutineScope()
    // I sent something and have not moved the list since: it belongs at the bottom, whatever rows
    // came in under it. Read by effects only, never in composition.
    val holdBottom = remember(listState) { mutableStateOf(false) }
    /** A tool run is opening or shutting: the transcript's rows stop gliding until it settles. */
    var runReveal by remember { mutableStateOf(false) }
    var runRevealJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    /** The sub-pixel part of a run's growth, carried to the next frame. */
    var runGrowCarry by remember { mutableStateOf(0f) }
    /** A run (or a folded turn) is opening or shutting: hold the rows' glide until it settles. */
    fun onRunToggle() {
        runRevealJob?.cancel()
        holdBottom.value = false // the header stays under the finger
        runReveal = true
        runRevealJob = scope.launch {
            kotlinx.coroutines.delay(RUN_REVEAL_SETTLE_MS)
            runReveal = false
        }
    }
    // Asked of the list's NEXT layout, not dispatched now: a scroll now is bounded by the
    // heights before the growth, and near the top of a short chat most of it was refused, so
    // the header rose anyway. The transcript moves by exactly what the run grows, in the same
    // frame, so the header stays where it was tapped and the steps unroll beneath it (3.0).
    fun onRunGrow(grew: Float) {
        runGrowCarry += grew
        val px = runGrowCarry.toInt()
        runGrowCarry -= px
        if (px != 0) listState.requestScrollToItem(
            listState.firstVisibleItemIndex,
            (listState.firstVisibleItemScrollOffset + px).coerceAtLeast(0),
        )
    }
    val context = LocalContext.current
    val density = LocalDensity.current
    val focusRequester = remember { FocusRequester() }
    val composerPrefill by viewModel.composerPrefill.collectAsState()
    // The harvest's instruments (plan §5) — quiet nulls on the Matrix path.
    val pendingApproval by viewModel.pendingApproval.collectAsState()
    val pendingBlocking by viewModel.pendingBlocking.collectAsState()
    // "Waiting on you" (2.16): one distinct tick pattern the moment a request lands on screen —
    // not when one is merely still there, and not for a room switch that reveals an old one.
    val waitingNow = pendingApproval != null || pendingBlocking != null
    var waitingSeen by remember(currentRoom?.id) { mutableStateOf(waitingNow) }
    LaunchedEffect(waitingNow) {
        if (waitingNow && !waitingSeen) turnHaptics.waiting()
        waitingSeen = waitingNow
    }
    val flightPlan by viewModel.flightPlan.collectAsState()

    // Several at once (2.16): a photo set, a few files, a camera shot — sent as one message.
    // One tray per room: photos staged in one chat never ride along into the next one's send.
    // (The activity handles rotation itself, so a plain remember already outlives one.)
    var pendingAttachments by remember(currentRoom?.id) { mutableStateOf<List<PendingAttachment>>(emptyList()) }
    var composerHeightPx by remember { mutableStateOf(0) }
    // The top instrument rail's height (plan, find, goal, the working cloud). The composer column
    // keeps below it, so a tall ask card can't run up under the cloud (11-05, device).
    var topRailHeightPx by remember { mutableStateOf(0) }

    // Read and shrink off the main thread (2.19.1): a full-size photo decoded in the picker's
    // callback froze the screen, and several at once could run out of memory. In order, so a
    // photo set keeps the order it was picked in.
    fun stageAll(uris: List<android.net.Uri>, fallbackType: String) {
        if (uris.isEmpty()) return
        // Staging takes a moment per file: what finishes after a room switch belongs to the room
        // it was picked in, not the one now open, so it is dropped.
        val room = viewModel.currentRoom.value?.id
        scope.launch {
            for (uri in uris) {
                val staged = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        val rawBytes = context.contentResolver.openInputStream(uri)
                            ?.use { readBounded(it, MAX_ATTACHMENT_BYTES) }
                            ?: return@runCatching null
                        // Trust the resolver's mime: the gallery hands out videos too now, and a
                        // video forced through the image normalizer would come out corrupted.
                        val rawType = context.contentResolver.getType(uri) ?: fallbackType
                        val isImage = rawType.startsWith("image")
                        val (bytes, type) = if (isImage) normalizeImageBytes(rawBytes, rawType) else rawBytes to rawType
                        PendingAttachment(bytes, queryDisplayName(context, uri), type, isImage = isImage)
                    }.getOrNull()
                }
                if (viewModel.currentRoom.value?.id != room) return@launch
                if (staged == null) {
                    viewModel.toast(context.getString(R.string.chat_attach_failed))
                    continue
                }
                pendingAttachments = (pendingAttachments + staged).takeLast(MAX_ATTACHMENTS)
            }
        }
    }

    fun stageFromUri(uri: android.net.Uri?, fallbackType: String): Boolean {
        if (uri == null) return false
        stageAll(listOf(uri), fallbackType)
        return true
    }

    // A pasted image (long-press → Paste, the keyboard's clipboard strip, a GIF/sticker from the
    // keyboard, a drag from another app) lands in the same attachment chip as a gallery pick.
    // False = not an image, so the field is left to handle it as it would anything else.
    fun stagePastedImage(uri: android.net.Uri): Boolean {
        val type = context.contentResolver.getType(uri) ?: return false
        if (!type.startsWith("image")) return false
        return stageFromUri(uri, fallbackType = type)
    }

    val galleryPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_ATTACHMENTS)) { uris ->
        stageAll(uris, fallbackType = "image/jpeg")
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        stageAll(uris.take(MAX_ATTACHMENTS), fallbackType = "application/octet-stream")
    }
    // Camera (2.16): the system camera writes into our cache through the FileProvider. Keryx
    // never opens the camera itself, but since QR pairing (3.0) the manifest declares CAMERA, and
    // Android then refuses ACTION_IMAGE_CAPTURE with a SecurityException until it is granted.
    // So ask first, and only blame a missing camera app when there really is none.
    // Saveable: the camera app often outlives a rotation, or this process, while it is up.
    var cameraUri by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<android.net.Uri?>(null) }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val uri = cameraUri
        if (saved && uri != null) stageFromUri(uri, fallbackType = "image/jpeg")
        cameraUri = null
    }
    fun openCameraApp() {
        val dir = java.io.File(context.cacheDir, "camera").apply { mkdirs() }
        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000L }?.forEach { it.delete() }
        val file = java.io.File(dir, "keryx-${System.currentTimeMillis()}.jpg")
        val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        cameraUri = uri
        runCatching { cameraLauncher.launch(uri) }
            .onFailure { e ->
                cameraUri = null
                viewModel.toast(context.getString(
                    if (e is SecurityException) R.string.chat_camera_permission else R.string.chat_no_camera
                ))
            }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) openCameraApp()
        else viewModel.toast(context.getString(R.string.chat_camera_permission))
    }
    fun launchCamera() {
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.CAMERA
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) openCameraApp()
        else cameraPermission.launch(android.Manifest.permission.CAMERA)
    }

    // Composer state. A TextFieldState (2.13.12), not a TextFieldValue: only the state-based field
    // can take content from the keyboard and the clipboard, which is how a pasted image gets in.
    val composerField = rememberTextFieldState()
    // What the ViewModel last heard. Programmatic writes report synchronously (the draft is keyed to
    // the room they happen in); the collector below reports typing, and skips what was already said.
    val composerReported = remember { object { var text = "" } }
    // [typed]: the user's own doing (a picked mention or command), which tells the room you are
    // typing. A restored draft, a prefill or a transcript is Keryx's, and says nothing.
    fun setComposer(text: String, caret: Int = text.length, typed: Boolean = false) {
        composerField.edit {
            replace(0, length, text)
            selection = TextRange(caret.coerceIn(0, text.length))
        }
        composerReported.text = text
        viewModel.composer.onComposerTextChanged(text, typed)
    }
    LaunchedEffect(composerField) {
        snapshotFlow { composerField.text.toString() }.collect { t ->
            if (t != composerReported.text) {
                composerReported.text = t
                viewModel.composer.onComposerTextChanged(t)
            }
        }
    }
    val commandMenuVisible by viewModel.composer.commandMenuVisible.collectAsState()
    val recentCommands by viewModel.composer.recentCommands.collectAsState()
    val commandFilter by viewModel.composer.commandFilter.collectAsState()

    val isGroupRoom = rooms.firstOrNull { it.id == currentRoom?.id }?.type == RoomType.SHARED_GROUP
    // Quote lookups only: the old full id→message map was rebuilt on every emission and held
    // every message for the rare quoted-reply render; only actual reply targets are needed.
    val byId by remember {
        derivedStateOf {
            val messages = messagesState.value
            val targets = messages.mapNotNullTo(HashSet()) { it.replyToId }
            if (targets.isEmpty()) emptyMap()
            else messages.filter { it.id in targets }.associateBy { it.id }
        }
    }
    // Collapse runs of consecutive tool-only messages into one expandable "Ran N tools" group.
    // Incremental: during a streamed turn every sync tick re-emits the list with only the tail
    // changed, so the grouped prefix is spliced from the previous pass and only the trailing
    // agent block is re-walked (O(changed block), not O(timeline)). Plain holder, not snapshot
    // state — renderItems is already keyed on [messages].
    val groupCache = remember { arrayOfNulls<GroupedTimeline>(1) }
    // reverseLayout: index 0 is the newest message, pinned to the bottom.
    val groupedItems by remember {
        derivedStateOf {
            val grouped = groupChatItemsIncremental(messagesState.value.asReversed(), groupCache[0])
            groupCache[0] = grouped
            grouped.items
        }
    }
    // The turn's theater: the live one while it runs, then the record of the one just watched.
    //
    // Keyed on the TheaterState itself, NOT on `liveStream` — the stream object is rebuilt ~10×/s
    // by the token dispatch and carries the same TheaterState instance between tool frames, so
    // this re-runs a handful of times per turn instead of ten times a second.
    val lastTurn by viewModel.lastTurnTheater.collectAsState()
    val liveTheater by remember {
        derivedStateOf { liveStream?.takeIf { it.roomId == currentRoom?.id }?.theater?.takeUnless { it.isEmpty } }
    }
    val turnTheater by remember {
        derivedStateOf { liveTheater ?: lastTurn?.takeIf { it.first == currentRoom?.id }?.second }
    }
    // 3.1 §A1: the side-channel's tool frames are a PRODUCER, not a second renderer. Calls the
    // committed transcript already carries get enriched below (`structured`); calls it doesn't
    // carry yet land as live rows in the same run. One grammar, live and settled.
    val renderItems by remember {
        derivedStateOf {
            withLiveTheater(
                groupedItems,
                beats = turnTheater?.beats.orEmpty(),
                delegations = turnTheater?.delegations.orEmpty(),
                live = liveTheater != null,
            )
        }
    }
    // What the list draws: photos sent together fold into one stack (3.2). Display-only, so
    // find, Tap-In and the theater still see one bubble per photo; anything that turns an index
    // into a scroll position reads this list.
    val shownItems by remember {
        derivedStateOf { chat.keryx.app.presentation.ui.components.gatherAlbums(renderItems) }
    }
    // "Worked for 33 s" (3.2, Hermes 1.0): each settled turn's steps ride in one row above its
    // answer, folded under an ink line. Display-only, like the albums: find, Tap-In and the theater
    // still read the unfolded items. A live turn has no fold (TurnFolds gives none while anything
    // streams), so nothing here moves during streaming; the turn you watched live settles OPEN,
    // and turns that were already settled when they loaded start folded. Fold state lives as
    // long as the chat stays open.
    val turnFolds by remember {
        derivedStateOf {
            val msgs = messagesState.value
            val folds = chat.keryx.core.model.TurnFolds.of(msgs)
            // While a turn runs, its interim words can look like a settled answer between two
            // tool calls: the newest turn never folds until the turn has ended.
            if (awaitingReply || liveTurnSigns) {
                val newestPrompt = msgs.lastOrNull { it.sender == SenderType.ME && it.mark == null }?.id
                folds.filter { it.promptId != newestPrompt }
            } else folds
        }
    }
    val transcriptRows by remember {
        derivedStateOf { chat.keryx.app.presentation.ui.components.foldTranscript(shownItems, turnFolds) }
    }
    val foldOpen = remember(currentRoom?.id) { androidx.compose.runtime.mutableStateMapOf<String, Boolean>() }
    // Prompts whose turn was live while this chat was open: their fold starts open. A plain
    // holder, read only when the fold first appears (after the turn settles).
    val watchedLive = remember(currentRoom?.id) { HashSet<String>() }
    LaunchedEffect(currentRoom?.id) {
        snapshotFlow {
            val msgs = messagesState.value
            val live = awaitingReply || liveTurnSigns || msgs.lastOrNull()?.isStreaming == true
            if (live) msgs.lastOrNull { it.sender == SenderType.ME && it.mark == null }?.id else null
        }.collect { id -> if (id != null) watchedLive += id }
    }
    fun foldIsOpen(promptId: String): Boolean = foldOpen[promptId] ?: (promptId in watchedLive)
    // Which bubbles an arrival announced — they get the single light sweep as they first compose.
    val arrivalIds by remember {
        derivedStateOf { renderItems.filterIsInstance<ChatRenderItem.Arrival>().mapTo(HashSet()) { it.message.id } }
    }
    // The run the theater's record belongs to (2.4). renderItems is newest-first under
    // reverseLayout, so the first ToolRun in it IS the newest one.
    val newestToolRunKey by remember {
        derivedStateOf { renderItems.firstOrNull { it is ChatRenderItem.ToolRun }?.key }
    }
    val lastTurnBeats by remember { derivedStateOf { turnTheater?.beats.orEmpty() } }
    // A landed subagent the reader asked to see inside (2.4).
    var openSubagent by remember { mutableStateOf<chat.keryx.core.model.Delegation?>(null) }
    // The room the open helper belongs to. A room switch under the sheet (a notice tap) closes
    // it: every run it could re-resolve against, and every verb it sends, belong to that room.
    var openSubagentRoom by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(currentRoom?.id) {
        if (openSubagentRoom != null && openSubagentRoom != currentRoom?.id) openSubagent = null
    }
    // Tap-In (2.12): the turn in flight, full screen. Opened from the working banner, a long
    // press on the newest run, or the run notice in the shade; closed by the back gesture. It
    // reads the same render items the transcript draws, so both doors are already reconciled.
    // 2.16: Tap-In is a layer on the nav stack now (predictive back, the cloud-grown arrival);
    // the screen hands it the same reconciled items through the ViewModel and asks for it there.
    LaunchedEffect(Unit) {
        snapshotFlow { renderItems to lastTurnBeats }.collect { (items, beats) -> viewModel.publishTapInFeed(items, beats) }
    }
    fun openTapIn() { currentRoom?.id?.let(viewModel::requestTapIn) }

    // Restore this room's unsent draft when it opens (and swap drafts when switching rooms) so
    // half-typed thoughts survive room hops and app restarts.
    LaunchedEffect(currentRoom?.id) {
        // The room left behind stops hearing that we are typing in it.
        viewModel.composer.onRoomChanged(currentRoom?.id)
        val roomId = currentRoom?.id ?: return@LaunchedEffect
        val draft = viewModel.composer.draftFor(roomId)
        setComposer(draft)
    }

    // A send that failed puts its words back, unless something new has been typed since.
    LaunchedEffect(Unit) {
        viewModel.unsent.collect { (roomId, text) ->
            if (roomId == viewModel.currentRoom.value?.id && composerField.text.isBlank()) setComposer(text)
        }
    }

    // Dream dissolve on room switch: the timeline re-materializes through a soft blur+fade while
    // the arriving room's light streams across it as a braille wake — the app's signature
    // "crossing rooms" beat. Skipped on first open (no jarring boot blur), and skipped entirely
    // under Battery Saver, which is where KeryxSpaceBody's arrival already stands.
    var lastRoomForDissolve by remember { mutableStateOf<String?>(null) }
    val dissolve = remember { Animatable(1f) }
    val dissolveReduced by chat.keryx.app.presentation.ui.components.rememberReducedMotion()
    // The crossing style (3.0, Appearance). Dissolve keeps the path below; the other four are
    // drawn by roomCrossing on the transcript, from a photo of the room taken while the drawer
    // covered it.
    val roomTransition by viewModel.prefs.roomTransition.collectAsState()
    val roomTransitionSpeed by viewModel.prefs.roomTransitionSpeed.collectAsState()
    val crossing = chat.keryx.app.presentation.ui.components.rememberRoomCrossing()
    chat.keryx.app.presentation.ui.components.RoomCrossingEffect(
        crossing, currentRoom?.id, roomTransition, reduced = dissolveReduced,
        arrived = { key -> timelineState.value.of(key) != null },
        speed = roomTransitionSpeed,
    )
    LaunchedEffect(currentRoom?.id) {
        val id = currentRoom?.id
        if (dissolveReduced || roomTransition != chat.keryx.app.presentation.ui.components.RoomTransition.DISSOLVE) {
            dissolve.snapTo(1f)
            lastRoomForDissolve = id
            return@LaunchedEffect
        }
        if (lastRoomForDissolve != null && id != null && id != lastRoomForDissolve) {
            dissolve.snapTo(0f)
            // Hold while the drawer clears the stage — the old 560ms version played almost
            // entirely BEHIND the closing drawer, which is why it read as "a slight blur". And
            // wait for the room's first page (3.0), as the other crossings do: started without
            // it, the room re-formed out of a blank and then popped in (or, before the room
            // guard, out of the room being left).
            val waited = System.currentTimeMillis()
            kotlinx.coroutines.withTimeoutOrNull(900) {
                snapshotFlow { timelineState.value.of(id) != null }.first { it }
            }
            val left = 230 - (System.currentTimeMillis() - waited)
            if (left > 0) kotlinx.coroutines.delay(left)
            // feel: the crossing's length is the user's own setting (Appearance, crossing speed)
            dissolve.animateTo(1f, tween(roomTransitionSpeed.scaled(1050), easing = LinearOutSlowInEasing))
        }
        lastRoomForDissolve = id
    }

    // Drop a Steer (or other) prefill into the composer and focus it.
    LaunchedEffect(composerPrefill) {
        composerPrefill?.let { prefill ->
            setComposer(prefill)
            runCatching { focusRequester.requestFocus() }
            viewModel.consumeComposerPrefill()
        }
    }

    // The assist gesture lands here: composer focused, draft untouched (2.0 Phase 5).
    val assistSummon by viewModel.assistSummon.collectAsState()
    LaunchedEffect(assistSummon) {
        if (assistSummon > viewModel.assistConsumed) {
            viewModel.assistConsumed = assistSummon
            runCatching { focusRequester.requestFocus() }
        }
    }

    // Voice dictation: mic tap → record m4a → POST to the configured STT endpoint → transcript
    // appends to whatever's already typed. The mic only appears once an endpoint is configured.
    val sttUrl by viewModel.voice.sttUrl.collectAsState()
    val voiceRecorder = remember { chat.keryx.app.audio.VoiceRecorder(context) }
    var dictation by remember { mutableStateOf(DictationPhase.IDLE) }
    DisposableEffect(Unit) { onDispose { voiceRecorder.cancel() } }
    // The bar's working line belongs to this screen's turn: gone with the screen.
    DisposableEffect(Unit) { onDispose { viewModel.barWork.value = null; viewModel.barHelpers.value = emptyList() } }
    // The helpers in flight here, for the top bar's strands (3.2). Watched through snapshotFlow:
    // read in this body, renderItems re-ran the whole screen on every streamed tick.
    LaunchedEffect(Unit) {
        snapshotFlow {
            renderItems.asSequence()
                .filterIsInstance<ChatRenderItem.ToolRun>()
                .flatMap { it.entries.asSequence() }
                .filterIsInstance<chat.keryx.app.presentation.ui.components.ToolRunEntry.Delegated>()
                .map { it.run }
                .filter { it.running }
                .distinctBy { it.key }
                .toList()
        }.collect { viewModel.barHelpers.value = it }
    }

    fun insertTranscript(transcript: String) {
        val t = transcript.trim()
        if (t.isEmpty()) return
        val base = composerField.text.toString()
        val sep = if (base.isEmpty() || base.endsWith(" ") || base.endsWith("\n")) "" else " "
        val merged = base + sep + t
        setComposer(merged)
    }

    fun startDictation() {
        runCatching { voiceRecorder.start() }
            .onSuccess { dictation = DictationPhase.RECORDING }
            .onFailure {
                dictation = DictationPhase.IDLE
                viewModel.toast(context.getString(R.string.chat_mic_unavailable))
            }
    }

    fun finishDictation() {
        val take = voiceRecorder.stop()
        if (take == null) {
            dictation = DictationPhase.IDLE
            return
        }
        dictation = DictationPhase.TRANSCRIBING
        // Words spoken in one chat land only in that chat: a transcript back after a switch is dropped.
        val room = viewModel.currentRoom.value?.id
        viewModel.voice.transcribe(take) { result ->
            dictation = DictationPhase.IDLE
            if (viewModel.currentRoom.value?.id != room) return@transcribe
            result.onSuccess(::insertTranscript).onFailure {
                viewModel.toast(context.getString(R.string.chat_transcription_failed, it.message.orEmpty()))
            }
        }
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startDictation()
        else viewModel.toast(context.getString(R.string.chat_mic_permission))
    }

    fun onMicTap() {
        when (dictation) {
            DictationPhase.RECORDING -> finishDictation()
            DictationPhase.TRANSCRIBING -> {} // hands off; the callback resets us
            DictationPhase.IDLE -> {
                val granted = androidx.core.content.ContextCompat.checkSelfPermission(
                    context, android.Manifest.permission.RECORD_AUDIO
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                if (granted) startDictation()
                else micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    // Voice replies: agent messages read aloud — the device's built-in voice when no TTS server
    // is configured, otherwise the user's /v1/audio/speech endpoint. One voice at a time; leaving
    // the screen, switching rooms, or sending all silence it.
    val ttsUrl by viewModel.voice.ttsUrl.collectAsState()
    val tts = remember {
        chat.keryx.app.audio.TtsController(context) { error ->
            viewModel.toast(error)
        }
    }
    val ttsState by tts.state.collectAsState()
    DisposableEffect(Unit) { onDispose { tts.shutdown() } }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) tts.stop()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(currentRoom?.id) { tts.stop() }

    fun speakMessage(message: Message) {
        val text = chat.keryx.app.presentation.TtsText.speakable(message.content)
        if (text.isBlank()) {
            viewModel.toast(context.getString(R.string.chat_nothing_to_read))
            return
        }
        if (ttsUrl.isBlank()) {
            tts.speakSystem(message.id, text)
        } else {
            // Streams PCM and starts talking on the first bytes; falls back to a whole mp3 for
            // servers that cannot stream. Failures surface through the controller's onError.
            tts.speakRemote(
                message.id,
                context.cacheDir,
                openStream = { viewModel.voice.openSpeechStream(text) },
                synthesizeFile = { file -> viewModel.voice.synthesizeBlocking(text, file) },
            )
        }
    }

    // Auto-speak: the ViewModel emits each settled agent reply in the open room (opt-in setting).
    LaunchedEffect(Unit) { viewModel.speakRequests.collect { speakMessage(it) } }

    // Follow new messages / edits ONLY while the user is actually at the bottom. Two past bugs
    // live here: (1) "at bottom" must be index 0 with a small pixel offset — `index <= 1` stayed
    // true a full screen up inside the tall growing stream bubble; (2) the old "or the last
    // message is mine" clause locked scrolling for entire streamed turns, because while the agent
    // streams the newest COMMITTED message is your own command — every 100ms token dispatch
    // yanked the list back down. Own sends get their own effect below instead.
    val bottomThresholdPx = with(density) { 56.dp.toPx() }
    val atBottom by remember(listState) {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset <= bottomThresholdPx
        }
    }
    // Signature changes on streamed edits AND live side-channel tokens (content length / tool
    // state / stream length) so the view keeps following the stream while pinned.
    // snapshotFlow, NOT composition-scope reads: per-token signature changes (and atBottom
    // flips) must nudge this effect without recomposing the whole screen — the old plain-val
    // form re-ran ChatScreen top to bottom on every streamed token.
    LaunchedEffect(listState) {
        snapshotFlow {
            val sig = (messagesState.value.lastOrNull()?.let { "${it.id}:${it.content.length}:${it.toolCalls.size}" } ?: "") +
                ":${liveStream?.text?.length ?: 0}"
            sig to awaitingReply
        }.collect {
            // Never fight an active user drag/fling — that's what made scroll-up impossible mid-stream.
            // Asked of the NEXT layout: a scroll now lays out the rows as they were, so a row landing
            // under them left the list holding the old newest one, no longer at the bottom.
            if ((atBottom || holdBottom.value) && !listState.isScrollInProgress) listState.requestScrollToItem(0)
        }
    }
    // A message I just sent always snaps to the newest, wherever I was scrolled.
    val lastMineId by remember { derivedStateOf { messagesState.value.lastOrNull()?.takeIf { it.sender == SenderType.ME }?.id } }
    val ownSends by viewModel.ownSends.collectAsState()
    val gliding = remember(listState) { mutableStateOf(false) }
    LaunchedEffect(listState) {
        var seen = Triple(viewModel.ownSends.value, null as Long?, null as String?)
        // Not keyed on what it watches: the answer's first row (my message no longer the last)
        // restarted the effect and cancelled the glide before its first frame, and with the list
        // off the bottom nothing followed the answer either. Now a missed glide is caught up by
        // the follow above, on the answer's next words.
        snapshotFlow { Triple(ownSends, pendingSend?.sentAt, lastMineId) }.collect { now ->
            // What is new since last time, each send once: the answer arriving is news too, and it
            // must not take back a list you have scrolled up in the meantime.
            val sent = now.first != seen.first || (now.second != null && now.second != seen.second)
            val landed = now.third != null && now.third != seen.third
            seen = now
            if (sent) holdBottom.value = true
            if (!sent && !landed) return@collect
            // A child job, so a finger landing on the list cancels this glide and not the effect.
            launch {
                gliding.value = true
                try {
                    // The new row has to be laid out first: before that the list is already at 0.
                    withFrameMillis { }
                    listState.animateScrollToItem(0)
                    listState.requestScrollToItem(0)
                } finally {
                    gliding.value = false
                }
            }.join()
        }
    }
    // Anything else that moves the list off the bottom (a finger, a jump, TalkBack) ends the hold.
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress && !gliding.value && !atBottom }
            .collect { movedAway -> if (movedAway) holdBottom.value = false }
    }

    // Timeline-window decay: tell the ViewModel when the viewport is (and stays) at the bottom so
    // a deep-scrolled history window can shrink back after a dwell instead of pinning hundreds of
    // resolved events for the rest of the session. (snapshotFlow: an atBottom flip as an effect
    // KEY is still a composition-scope read — it restarted the whole screen twice per swipe.)
    LaunchedEffect(listState) { snapshotFlow { atBottom }.collect { viewModel.onViewportAtBottom(it) } }

    // Pagination: when the oldest loaded item scrolls into view, request more history. The
    // loading flag is part of the check: an older page can fold into a row already drawn and add
    // no row at all, and without it the check never ran again while you sat at the top.
    LaunchedEffect(listState) {
        snapshotFlow {
            Triple(listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0, transcriptRows.size, loadingMoreState.value)
        }
            .distinctUntilChanged()
            .collect { (lastVisible, size, loading) ->
                if (!loading && size > 0 && lastVisible >= size - 3) {
                    viewModel.loadOlderMessages()
                }
            }
    }

    // A turn settling into its fold while you read it scrolled up (3.2): its step rows' keys go
    // into the one fold row, and the list, no longer finding the row it was anchored on, kept the
    // index instead and jumped to an older message. When the row at the foot of the screen is
    // one that just went into a fold, the list is pointed at the fold, with the step where it was
    // when the fold is open (the step heights below it are the ones last seen on screen).
    // Never at the very bottom, where following the tail already lands right.
    LaunchedEffect(listState) {
        val gapPx = with(density) { 10.dp.roundToPx() } // the transcript's row gap
        val seenHeights = HashMap<Any, Int>()
        var last: FoldAnchor? = null
        snapshotFlow {
            val first = listState.firstVisibleItemIndex
            FoldAnchor(
                rows = transcriptRows,
                index = first,
                offset = listState.firstVisibleItemScrollOffset,
                key = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == first }?.key,
            )
        }.collect { now ->
            val prev = last
            last = now
            if (seenHeights.size > 512) seenHeights.clear()
            listState.layoutInfo.visibleItemsInfo.forEach { seenHeights[it.key] = it.size }
            if (prev == null || prev.rows === now.rows || prev.index <= 0) return@collect
            val key = prev.key ?: return@collect
            val was = prev.rows.indexOfFirst { it.key == key }
            if (was < 0 || now.rows.any { it.key == key }) return@collect
            val foldAt = now.rows.indexOfFirst { row ->
                row is chat.keryx.app.presentation.ui.components.TranscriptRow.Folded &&
                    row.steps.any { it.first.key == key }
            }
            if (foldAt < 0) return@collect
            val fold = now.rows[foldAt] as chat.keryx.app.presentation.ui.components.TranscriptRow.Folded
            // Steps are newest first: the ones before the anchor sit below it, inside the fold.
            var offset = 0
            if (foldIsOpen(fold.fold.promptId)) {
                var below = prev.offset
                for ((step, _) in fold.steps) {
                    if (step.key == key) { offset = below; break }
                    below += (seenHeights[step.key] ?: break) + gapPx
                }
            }
            // The rows above the transcript (the live slot, a pending send) keep their count.
            listState.requestScrollToItem(prev.index - was + foldAt, offset)
        }
    }

    // 2.8 — parse ahead of the scroll. Every settled, long agent body in the loaded window
    // gets its markdown tree built off the main thread as soon as it is known, so when the
    // user swipes up into it the bubble composes from a cache hit instead of a blocking
    // parse. Bounded by what is loaded; the cache itself is bounded and content-keyed.
    LaunchedEffect(Unit) {
        snapshotFlow { messagesState.value }.collectLatest { messages ->
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            for (m in messages) {
                if (m.isStreaming || m.sender != SenderType.HERMES) continue
                if (m.content.length < chat.keryx.app.presentation.ui.components.MarkdownCache.MIN_CHARS) continue
                chat.keryx.app.presentation.ui.components.MarkdownWarmer.warm(m.content)
            }
        }
        }
    }

    // Send a read receipt for the latest message while viewing this room (clears unread).
    // Not while the tail is still streaming: a live reply keeps one id from its first token
    // to its fold, so a mark taken mid-turn is the only one that id ever gets — and the
    // gateway's watermark would sit before the answer it then called "read". Keying on the
    // streaming flag re-asks the moment the reply settles.
    val tail by remember { derivedStateOf { messagesState.value.lastOrNull()?.let { it.id to it.isStreaming } } }
    LaunchedEffect(currentRoom?.id, tail) {
        val roomId = currentRoom?.id
        val (tailId, tailStreaming) = tail ?: return@LaunchedEffect
        if (roomId != null && !tailStreaming) viewModel.markRoomRead(roomId, tailId)
    }

    // Tap a reply-quote → sail to the original message and flash it briefly.
    var flashMessageId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(flashMessageId) {
        if (flashMessageId != null) { kotlinx.coroutines.delay(1500); flashMessageId = null }
    }
    // Find in chat (2.16): hits over the loaded transcript, newest first; the bar walks them.
    val findOpen by viewModel.findOpen.collectAsState()
    var findQuery by remember { mutableStateOf("") }
    var findIndex by remember { mutableStateOf(0) }
    val findHits by remember {
        derivedStateOf {
            if (!findOpen) emptyList() else chat.keryx.core.model.FindInChat.hits(
                renderItems.mapNotNull { (it as? ChatRenderItem.Single)?.message?.let { m -> m.id to m.content } },
                findQuery,
            )
        }
    }
    LaunchedEffect(currentRoom?.id) { viewModel.setFindOpen(false); findQuery = "" }

    fun jumpToMessage(id: String) {
        fun hit(it: ChatRenderItem) = (it is ChatRenderItem.Single && it.message.id == id) ||
            (it is ChatRenderItem.Album && it.photos.any { p -> p.id == id })
        val idx = transcriptRows.indexOfFirst { row ->
            when (row) {
                is chat.keryx.app.presentation.ui.components.TranscriptRow.Plain -> hit(row.item)
                // A message inside a folded turn: the turn opens so the jump has somewhere to land.
                is chat.keryx.app.presentation.ui.components.TranscriptRow.Folded ->
                    row.steps.any { hit(it.first) }.also { found -> if (found) foldOpen[row.fold.promptId] = true }
            }
        }
        if (idx >= 0) {
            flashMessageId = id
            scope.launch { listState.animateScrollToItem(idx) }
        }
    }

    /** What Send does once a room is open: the attachments, then the words. */
    fun deliver(roomId: String, text: String, attachments: List<PendingAttachment>) {
        val attachment = attachments.firstOrNull()
        // Text sent alongside an attachment rides in the same event as its caption (one Matrix
        // event, one agent turn) — except slash commands, which must reach the gateway as text.
        val caption = text.takeIf { attachment != null && it.isNotBlank() && !it.startsWith("/") }
        if (attachment != null) {
            viewModel.sendAttachments(
                attachments.map { chat.keryx.app.presentation.OutgoingFile(it.bytes, it.name, it.contentType) },
                caption,
            )
        }
        if (text.isNotBlank()) {
            if (caption == null) {
                if (text.startsWith("/")) viewModel.composer.recordCommandUse(text)
                // 2.3 §4: the herald carries news back. Senses appends its marker here, on the way
                // out and inside the message body, so it is E2EE-wrapped like everything else and
                // the gateway needs no change. Self-guards: off by default, never on a slash
                // command, at most once per room per half hour unless something actually changed.
                viewModel.sendMessage(chat.keryx.app.senses.KeryxSenses.decorateOutgoing(context, roomId, text))
            }
        }
    }

    fun doSend() {
        tts.stop()
        val attachments = pendingAttachments
        val text = composerField.text.toString()
        val roomId = currentRoom?.id
        // No chat open (the first screen after a sign-in): the words start one. They stay in the
        // composer until it opens, and the room's own empty draft then takes their place.
        if (roomId == null) {
            if (text.isNotBlank() || attachments.isNotEmpty()) {
                viewModel.startSessionAndSend { id -> deliver(id, text, attachments) }
            }
            return
        }
        deliver(roomId, text, attachments)
        pendingAttachments = emptyList()
        if (text.isNotBlank()) setComposer("")
    }

    // Row inputs (3.0 perf §1): values a row compares by equality, plus one remembered actions
    // object whose callbacks read the moving state when tapped (MessageRowActions). Before this,
    // every row's callbacks captured `messages` and no bubble on screen skipped a streaming tick.
    val isDirect = viewModel.transportIsDirect
    val transcriptEmpty by remember { derivedStateOf { messagesState.value.isEmpty() } }
    val streamIdle by remember { derivedStateOf { liveStreamState.value == null } }
    val streamInRoom by remember {
        derivedStateOf { liveStreamState.value?.roomId.let { it != null && it == currentRoom?.id } }
    }
    val canDeleteMessages = viewModel.matrixRooms.canDeleteMessages
    val archiveAvailable = viewModel.archive.available
    val canRetryLast by remember { derivedStateOf { ChatViewModel.retryPromptOf(messagesState.value) != null } }
    val latestAwaiting = rememberUpdatedState(awaitingReply)
    val latestTts = rememberUpdatedState(ttsState)
    val latestSpeak = rememberUpdatedState<(Message) -> Unit>({ speakMessage(it) })
    val latestJump = rememberUpdatedState<(String) -> Unit>({ jumpToMessage(it) })
    val buttonBoard = chat.keryx.app.presentation.ui.components.rememberButtonBoard()
    val rowActions = remember(viewModel, tts, buttonBoard) {
        MessageRowActions(viewModel, tts, messagesState, latestAwaiting, latestTts, latestSpeak, latestJump, buttonBoard)
    }
    // "Make this a button" (3.2): the sheet a message's Button action opens.
    chat.keryx.app.presentation.ui.components.MakeButtonHost(onMade = { viewModel.toast(it) }, onNotice = { viewModel.notice(it) })

    // Background is supplied app-wide (gradient lives in HermesApp); keep this surface transparent.
    Box(modifier = modifier.fillMaxSize().imePadding()) {
        if (currentRoom == null) {
            EmptyChat(viewModel = viewModel, modifier = Modifier.align(Alignment.Center))
        }
        // The instrument rail (flight plan + working banner) is composed at the END of this Box —
        // see "TOP INSTRUMENTS" below. Both are pinned to the top edge and both float over the
        // transcript, so drawing them as two independently-aligned children put them in the same
        // 28dp of screen.
        // Reserve space at the bottom equal to the (growing) composer height so messages never
        // slide underneath it as the user types a multi-line message.
        val bottomReserve = with(density) { composerHeightPx.toDp() } + 28.dp
        // Honest sand (2.16): the pour reads the live rate each frame through State, so it
        // follows the stream (and stops on a stall) without recomposing anything.
        val sandPour = remember {
            { chat.keryx.app.presentation.ui.components.sandPour(liveRateState.value, System.currentTimeMillis()) }
        }
        // One function for the life of the screen: a static local re-provided with a new
        // reference would recompose every row under it.
        val toolShotLoader: suspend (chat.keryx.core.model.ToolCall) -> ByteArray? =
            remember(viewModel) { { call -> viewModel.media.loadToolShot(call) } }
        val outputAccess = remember(viewModel) {
            object : chat.keryx.app.presentation.ui.components.OutputAccess {
                override suspend fun size(output: chat.keryx.core.model.TurnOutput) = viewModel.media.outputSize(output)
                override fun peek(output: chat.keryx.core.model.TurnOutput) = viewModel.media.peekOutputSize(output)
                override suspend fun file(output: chat.keryx.core.model.TurnOutput, maxBytes: Long) =
                    viewModel.media.outputFile(output, maxBytes)
            }
        }
        // Whose face works in this chat (3.2): the session's agent, else the gateway's own bot.
        val botRoster by viewModel.bots.roster.collectAsState()
        val botLocalFaces by viewModel.bots.localFaces.collectAsState()
        val workingBot = remember(currentRoom?.id, botRoster) {
            viewModel.bots.agentOf(currentRoom?.id) ?: botRoster.data?.bots?.firstOrNull { it.isDefault }
        }
        val workingFace = workingBot?.let { b ->
            val accent = chat.keryx.app.presentation.ui.components.botLightFor(b.name, b.label, b.isDefault).accent
            remember(b, botLocalFaces, accent) {
                chat.keryx.app.presentation.ui.components.WorkingFace(
                    face = viewModel.bots.chosenFace(b, botLocalFaces) ?: chat.keryx.core.model.DotFaces.forName(b.name),
                    accent = accent,
                )
            }
        }
        // The agent's slot under the newest message (3.2, docs/FEEL.md "Chat: the agent working").
        // With the Mascot style, the chat's agent leans in while you write, works while it thinks,
        // and hops off when the turn shows its first sign of life.
        val mascotStyle = workingFace != null &&
            chat.keryx.app.presentation.ui.components.thinkingStyleOf(animationStyle) == "Mascot"
        // Derived, not read here: the stream object is rebuilt on every token, and this body
        // only needs to know when the bubble comes and goes.
        val streamShown by remember {
            derivedStateOf {
                liveStreamState.value?.let { st ->
                    st.roomId == currentRoom?.id && (st.text.isNotBlank() || st.reasoning.isNotBlank() ||
                        st.status == chat.keryx.app.presentation.LiveStreamStatus.INTERRUPTED)
                } == true
            }
        }
        val waitingShown = awaitingReply && liveTheater == null && !liveTurnSigns && !streamShown
        val drafting by remember { derivedStateOf { composerField.text.isNotBlank() } }
        var hopRoom by remember { mutableStateOf<String?>(null) }
        val lastWaiting = remember { object { var room: String? = null; var on = false } }
        LaunchedEffect(waitingShown, currentRoom?.id) {
            val room = currentRoom?.id
            val was = lastWaiting.on && lastWaiting.room == room
            lastWaiting.room = room; lastWaiting.on = waitingShown
            if (was && !waitingShown && mascotStyle) {
                hopRoom = room
                try { kotlinx.coroutines.delay(chat.keryx.app.presentation.ui.components.MASCOT_HOP_MS) }
                finally { if (hopRoom == room) hopRoom = null }
            } else {
                hopRoom = null
            }
        }
        val hopping = hopRoom != null && hopRoom == currentRoom?.id && !waitingShown
        val listening = mascotStyle && drafting && !awaitingReply && !streamShown &&
            typingHumans.isEmpty() && currentRoom != null
        val heardDraft: () -> Int = remember(composerField) { { composerField.text.length } }
        val openCrew: (() -> Unit)? = if (viewModel.transportIsDirect) remember { { viewModel.requestSpace("crew") } } else null
        androidx.compose.runtime.CompositionLocalProvider(
            chat.keryx.app.presentation.ui.components.LocalTurnRates provides turnRates,
            chat.keryx.app.presentation.ui.components.LocalSandPour provides sandPour,
            // A waiting bubble says what the cloud says (3.0), read only where it's drawn.
            chat.keryx.app.presentation.ui.components.LocalWorkLabel provides viewModel.workLabel,
            // Screenshots under the calls that took them (3.1).
            chat.keryx.app.presentation.ui.components.LocalToolShotLoader provides toolShotLoader,
            // Files the turn's tools wrote, at the end of the turn (3.2).
            chat.keryx.app.presentation.ui.components.LocalOutputAccess provides outputAccess,
            // The helper trunk's way into Crew (3.2); direct door only, where Crew has data.
            chat.keryx.app.presentation.ui.components.LocalOpenCrew provides openCrew,
            // The Mascot loading style wears this chat's agent (3.2).
            chat.keryx.app.presentation.ui.components.LocalWorkingFace provides workingFace,
        ) {
        // One transcript row: a display item, as it always drew. A local function so a folded
        // turn draws its steps with exactly the same code the list does.
        @Composable
        fun TranscriptItem(item: ChatRenderItem, index: Int) {
            when (item) {
                is ChatRenderItem.DayHeader -> DaySeparator(item.epochMillis)
                is ChatRenderItem.Arrival -> ArrivalMark(item.message)
                is ChatRenderItem.Album -> chat.keryx.app.presentation.ui.components.PhotoStack(
                    album = item,
                    load = { m -> rowActions.media(m) },
                )
                is ChatRenderItem.ToolRun -> ToolTheaterRun(
                    run = item,
                    // Only the newest run, and only in the room it was watched in: the
                    // record is of one turn, and putting it on an older run would be
                    // attaching one turn's diffs to another's calls.
                    structured = if (item.key == newestToolRunKey) lastTurnBeats else emptyList(),
                    onOpenSubagent = { openSubagent = it; openSubagentRoom = currentRoom?.id },
                    onTapIn = if (item.key == newestToolRunKey) ({ openTapIn() }) else null,
                    // The newest item (index 0 under reverseLayout) is "running" while we
                    // still await Hermes' reply; older runs are settled ("Ran N tools").
                    active = index == 0 && awaitingReply,
                    baseColor = MaterialTheme.colorScheme.onSurface,
                    // Opening a run is ONE motion (3.0): the transcript moves by exactly what
                    // the run grows, in the same frame, so the header stays where it was
                    // tapped and the steps unroll beneath it. It used to scroll to the run
                    // while the run grew, and the two motions fought.
                    onToggle = { onRunToggle() },
                    onGrow = ::onRunGrow,
                )
                is ChatRenderItem.Single -> {
                    val message = item.message
                    val below = shownItems.getOrNull(index - 1)
                    // A turn's files row below this one draws only once a file is confirmed; until
                    // then (and for good, when none is) this piece keeps the turn's clock.
                    val filesBelow = ((below as? ChatRenderItem.Single)?.message?.outputs).orEmpty()
                    val filesBelowShown = filesBelow.isNotEmpty() &&
                        chat.keryx.app.presentation.ui.components.rememberAnyOutputPresent(filesBelow)
                    // A turn's files (3.2) take a row only once one of them is known to be there.
                    if (message.outputs.isNotEmpty() &&
                        !chat.keryx.app.presentation.ui.components.rememberAnyOutputPresent(message.outputs)
                    ) return
                    MessageRow(
                        item = item,
                        replyTo = message.replyToId?.takeUnless { item.suppressQuote }?.let { byId[it] },
                        bubbleStyle = bubbleStyle,
                        animationStyle = animationStyle,
                        textScale = messageTextScale,
                        showSender = isGroupRoom,
                        showTelemetry = showTelemetry,
                        arrival = message.id in arrivalIds,
                        flashed = flashMessageId == message.id,
                        kept = savedIds.contains(message.id),
                        speaking = ttsState.messageId == message.id &&
                            ttsState.phase != chat.keryx.app.audio.TtsController.Phase.IDLE,
                        isDirect = isDirect,
                        canDeleteMessages = canDeleteMessages,
                        archiveAvailable = archiveAvailable,
                        canUndo = isDirect && message.id == lastAgentId && !awaitingReply,
                        canRetry = isDirect && message.id == lastAgentId && !awaitingReply && canRetryLast,
                        actions = rowActions,
                        viewModel = viewModel,
                        // One clock per turn (3.2): a piece with more of the same
                        // sender's turn right below it leaves the time to the last.
                        showFooter = !continuesBelow(message, below) || (filesBelow.isNotEmpty() && !filesBelowShown),
                    )
                }
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                // 3.2 edges: older messages fade as they slide up under the bar instead of
                // being sliced off by it.
                .keryxEdgeFade(top = 20.dp)
                .then(
                    if (roomTransition == chat.keryx.app.presentation.ui.components.RoomTransition.DISSOLVE) Modifier
                        .graphicsLayer {
                            alpha = 0.12f + 0.88f * dissolve.value
                            translationY = (1f - dissolve.value) * 26.dp.toPx()
                            val sc = 0.985f + 0.015f * dissolve.value
                            scaleX = sc; scaleY = sc
                        }
                        .then(
                            if (dissolve.value < 1f)
                                Modifier.blur(((1f - dissolve.value) * 12f).dp)
                            else Modifier
                        )
                    else Modifier.roomCrossing(
                        crossing, roomTransition,
                        amber = MaterialTheme.colorScheme.primary,
                        violet = MaterialTheme.colorScheme.tertiary,
                    )
                ),
            reverseLayout = true,
            contentPadding = PaddingValues(top = 16.dp, bottom = bottomReserve, start = 16.dp, end = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // reverseLayout: this first item sits at the very bottom, below the newest message.
            // While side-channel tokens are visible the streaming bubble takes the slot. The
            // quips indicator fires only BEFORE the turn's first sign of life (3.1 §C3): once
            // tool beats exist, the live run row in the transcript already names the tool, and
            // quips beneath it were a fourth "working" signal saying less than the row above.
            // Asides (2.16) sit at the very foot, newest lowest: answered outside the chat, so
            // below everything that is in it.
            asides.asReversed().forEach { aside ->
                item(key = "aside-${aside.taskId}") {
                    Box(modifier = Modifier.animateItem()) {
                        chat.keryx.app.presentation.ui.components.AsideBubble(
                            aside, onDismiss = { viewModel.turns.dismissAside(aside.taskId) },
                        )
                    }
                }
            }
            val stream = liveStream
            val streamVisible = stream != null && stream.roomId == currentRoom?.id &&
                (stream.text.isNotBlank() || stream.reasoning.isNotBlank() ||
                    stream.status == chat.keryx.app.presentation.LiveStreamStatus.INTERRUPTED)
            // Asked here, with the same fresh reads as everything below: `hopping` is from the last
            // composition, and a message sent during the hop put the working row beside the hopping
            // one before the next. Two rows with one key end the app (3.2.1).
            val working = !streamVisible && awaitingReply && liveTheater == null && !liveTurnSigns
            val hopsNow = hopping && !working
            // The mascot hopping off: below everything, in the slot it worked in, until it lands.
            if (hopsNow) {
                item(key = "waiting") {
                    Box(modifier = Modifier.animateItem()) {
                        WaitingIndicator(animationStyle, pose = chat.keryx.app.presentation.ui.components.MascotPose.HOP)
                    }
                }
            }
            if (streamVisible && stream != null) {
                item(key = "livestream") {
                    // animateItem so the handoff reads as a soft cross-fade: this bubble fades out
                    // the same beat the committed Matrix bubble animates in — no pop, no jump.
                    // The reply's first words rise the last few dp into place, once per stream
                    // (never when scrolled back to); the layer only, so tail-follow is untouched.
                    val streamFresh = chat.keryx.app.presentation.ui.components.rememberFreshArrival(
                        "stream-${stream.roomId}-${stream.startedAt}", stream.startedAt,
                    )
                    Box(modifier = Modifier.animateItem().keryxArrival(streamFresh)) {
                        StreamingBubble(
                            stream = stream,
                            bubbleStyle = bubbleStyle,
                            textScale = messageTextScale,
                        )
                    }
                }
            } else if (working) {
                // liveTheater covers the Matrix side-channel; liveTurnSigns covers the direct
                // door, whose live overlay and tool rows render inside the transcript itself —
                // without it the quips ran the whole turn there (3.1 §C3, device-caught).
                item(key = "waiting") { Box(modifier = Modifier.animateItem()) { WaitingIndicator(animationStyle) } }
            } else if (listening && !hopsNow) {
                // Same key as the working slot: sending turns this mascot to work in place.
                item(key = "waiting") {
                    Box(modifier = Modifier.animateItem()) {
                        WaitingIndicator(
                            animationStyle,
                            pose = chat.keryx.app.presentation.ui.components.MascotPose.LISTENING,
                            heard = heardDraft,
                        )
                    }
                }
            } else if (typingHumans.isNotEmpty()) {
                // Humans typing get a plain low-contrast line in the same slot — never the
                // agent's working cloud.
                item(key = "humantyping") {
                    Box(modifier = Modifier.animateItem()) {
                        Text(
                            text = when (typingHumans.size) {
                                1 -> stringResource(R.string.chat_typing_one, typingHumans[0])
                                2 -> stringResource(R.string.chat_typing_two, typingHumans[0], typingHumans[1])
                                else -> stringResource(R.string.chat_typing_many)
                            },
                            fontSize = KeryxType.caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            // Optimistic send: my message blooms into the chat the instant Send is tapped, instead
            // of waiting for the homeserver echo. Hidden the frame the real event is in the list.
            val pending = pendingSend
            val echoLanded = pending != null && ChatViewModel.pendingLanded(messagesState.value, pending)
            if (pending != null && pending.roomId == currentRoom?.id && !echoLanded) {
                item(key = "pendingsend") {
                    Box(modifier = Modifier.animateItem()) {
                        PendingSendBubble(
                            text = pending.text,
                            bubbleStyle = bubbleStyle,
                            textScale = messageTextScale,
                        )
                    }
                }
            }
            items(
                items = transcriptRows,
                key = { row -> row.key },
                // Heterogeneous rows: telling Lazy layout which kind each item is lets it reuse
                // compositions within a kind during scroll instead of across unrelated shapes.
                contentType = { row ->
                    when (row) {
                        is chat.keryx.app.presentation.ui.components.TranscriptRow.Folded -> "fold"
                        is chat.keryx.app.presentation.ui.components.TranscriptRow.Plain -> when (row.item) {
                            is ChatRenderItem.DayHeader -> "day"
                            is ChatRenderItem.ToolRun -> "run"
                            is ChatRenderItem.Single -> "single"
                            is ChatRenderItem.Arrival -> "arrival"
                            is ChatRenderItem.Album -> "album"
                        }
                    }
                },
            ) { row ->
                // While a tool run opens or shuts, the rows around it follow it in the same frame
                // (3.0): their placement glide chased the growing run a few frames behind, and for
                // those frames the run's steps were drawn over the message above it.
                // New agent words arrive with a quiet rise, once: only a reply that is streaming the
                // first time it is seen. History, a scroll back, and the committed twin of a
                // side-channel stream (never streaming) arrive still.
                val liveAgent = ((row as? chat.keryx.app.presentation.ui.components.TranscriptRow.Plain)?.item as? ChatRenderItem.Single)?.message
                    ?.takeIf { it.isStreaming && it.sender == SenderType.HERMES }
                val arriving = if (liveAgent != null) {
                    chat.keryx.app.presentation.ui.components.rememberFreshArrival("live-${liveAgent.id}", System.currentTimeMillis())
                } else false
                Box(
                    modifier = (if (runReveal) Modifier.animateItem(placementSpec = null)
                    // A fold appears when a watched turn settles, around steps already on screen:
                    // it must not fade in over them.
                    else if (row is chat.keryx.app.presentation.ui.components.TranscriptRow.Folded) Modifier.animateItem(fadeInSpec = null)
                    else Modifier.animateItem()).keryxArrival(arriving),
                ) {
                    when (row) {
                        is chat.keryx.app.presentation.ui.components.TranscriptRow.Plain -> TranscriptItem(row.item, row.index)
                        is chat.keryx.app.presentation.ui.components.TranscriptRow.Folded -> Column {
                            val promptId = row.fold.promptId
                            val open = foldIsOpen(promptId)
                            chat.keryx.app.presentation.ui.components.WorkedForLine(row.fold, open) {
                                onRunToggle()
                                foldOpen[promptId] = !open
                            }
                            // The steps open in place under the line, by the same reveal a tool run
                            // uses: the transcript moves by what it grows in the same frame, so the
                            // line stays under the finger. Folded, nothing below the line composes.
                            chat.keryx.app.presentation.ui.components.RunReveal(expanded = open, onGrow = ::onRunGrow) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(10.dp), // feel: the transcript's own row gap, so an open fold reads as the rows it holds
                                    modifier = Modifier.padding(top = KeryxSpacing.s),
                                ) {
                                    row.steps.asReversed().forEach { (step, index) ->
                                        androidx.compose.runtime.key(step.key) { TranscriptItem(step, index) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        }

        // A fresh session (2.16): a few ways in instead of a blank page. A tap fills the composer —
        // your words to change — rather than sending on your behalf. Drawn AFTER the transcript
        // (2.17.3): the empty LazyColumn fills the screen and, composed on top, took every tap.
        // 2.17.3: reminders lead (things already waiting on you, no model call), then prompts the
        // gateway's title model wrote from what you talk about — each part switchable in Settings.
        val startersOn by viewModel.starters.starterSuggestions.collectAsState()
        if (startersOn && currentRoom != null && transcriptEmpty && !transcriptLoading && !awaitingReply && pendingSend == null && streamIdle) {
            val aiOn by viewModel.starters.starterAiPrompts.collectAsState()
            val remindersOn by viewModel.starters.starterReminders.collectAsState()
            val aiStarters by viewModel.starters.aiStarters.collectAsState()
            val roomId = currentRoom?.id
            LaunchedEffect(roomId, aiOn) { if (aiOn) viewModel.starters.loadStarters(roomId) }
            val prompts = aiStarters[viewModel.starters.starterKey(roomId)]?.takeIf { aiOn && it.isNotEmpty() } ?: starterPrompts()
            val needsYou by viewModel.missions.needsYouCount.collectAsState()
            val jobsPanel by viewModel.hub.jobs.collectAsState()
            LaunchedEffect(remindersOn) { if (remindersOn && jobsPanel.data == null) viewModel.hub.refreshJobs() }
            val reminders = if (!remindersOn) emptyList() else remember(needsYou, rooms, jobsPanel.data, roomId) {
                chat.keryx.core.model.StarterReminders.pick(
                    needsYou = needsYou,
                    rooms = rooms,
                    currentRoomId = roomId,
                    routines = jobsPanel.data.orEmpty().map {
                        chat.keryx.core.model.StarterReminders.Routine(it.name, it.nextRunAt, it.enabled)
                    },
                    nowMs = System.currentTimeMillis(),
                )
            }
            StarterPrompts(
                prompts = prompts.take(STARTERS_SHOWN),
                reminders = reminders,
                onPick = { setComposer(it) },
                onReminder = { action ->
                    when (action) {
                        chat.keryx.core.model.StarterReminders.Action.Missions -> viewModel.requestSpace("missions")
                        chat.keryx.core.model.StarterReminders.Action.Runs -> viewModel.requestSpace("runs")
                        is chat.keryx.core.model.StarterReminders.Action.Room -> viewModel.openSessionById(action.id, action.title)
                    }
                },
                modifier = Modifier.align(Alignment.Center),
            )
        }

        // Jump-to-now: while scrolled up into history, a frosted chip floats above the composer;
        // it counts agent messages that landed meanwhile and sails back to the newest on tap.
        var missedWhileAway by remember { mutableStateOf(0) }
        val lastId by remember { derivedStateOf { messagesState.value.lastOrNull()?.id } }
        LaunchedEffect(lastId) {
            val last = messagesState.value.lastOrNull() ?: return@LaunchedEffect
            if (!atBottom && last.sender != SenderType.ME) missedWhileAway++
        }
        LaunchedEffect(listState) { snapshotFlow { atBottom }.collect { if (it) missedWhileAway = 0 } }
        val showJump by remember(listState) { derivedStateOf { listState.firstVisibleItemIndex > 4 } }
        // It pops in as itself when you scroll away and vanishes when you are back; a plain fade
        // under reduced motion.
        val jumpReduced by chat.keryx.app.presentation.ui.components.rememberReducedMotion()
        AnimatedVisibility(
            visible = showJump,
            enter = if (jumpReduced) fadeIn(KeryxMotion.settle) else keryxPop(),
            exit = if (jumpReduced) fadeOut(KeryxMotion.leave) else keryxVanish(),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(bottom = bottomReserve + KeryxSpacing.m, end = KeryxSpacing.gutter),
        ) {
            val accent = MaterialTheme.colorScheme.primary
            val accent2 = MaterialTheme.colorScheme.tertiary
            val jumpPress = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
            Surface(
                shape = RoundedCornerShape(KeryxRadius.sheet),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .keryxPressScale(jumpPress)
                    .border(
                        width = 1.dp,
                        color = accent.copy(alpha = 0.4f),
                        shape = RoundedCornerShape(KeryxRadius.sheet),
                    ),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clickable(
                            interactionSource = jumpPress,
                            indication = androidx.compose.material3.ripple(),
                            onClickLabel = stringResource(R.string.chat_jump_newest),
                        ) { scope.launch { listState.animateScrollToItem(0) } }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    if (missedWhileAway > 0) {
                        Text(
                            text = if (missedWhileAway > 9) "9+" else "$missedWhileAway",
                            color = accent,
                            fontSize = KeryxType.caption,
                            fontWeight = FontWeight.SemiBold,
                            // Spoken once, with the arrow's words, not as a bare number first.
                            modifier = Modifier.padding(end = KeryxSpacing.xs).clearAndSetSemantics { },
                        )
                    }
                    Icon(
                        chat.keryx.app.presentation.ui.components.KeryxGlyphs.ChevronDown,
                        contentDescription = if (missedWhileAway > 0) pluralStringResource(R.plurals.chat_jump_newest_count, missedWhileAway, missedWhileAway) else stringResource(R.string.chat_jump_newest),
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        // Floating Command Palette
        val gatewayCommands by viewModel.hub.gatewayCommands.collectAsState()
        LaunchedEffect(commandMenuVisible) {
            // Opening "/" refreshes the live registry (throttled in the VM); the preset list
            // covers the gap until the first successful fetch.
            if (commandMenuVisible) viewModel.refreshCommands()
        }
        // Rises out of the composer the "/" was typed in and sinks back into it; a fade under
        // reduced motion.
        val paletteReduced by chat.keryx.app.presentation.ui.components.rememberReducedMotion()
        AnimatedVisibility(
            visible = commandMenuVisible,
            enter = if (paletteReduced) fadeIn(KeryxMotion.settle)
            else slideInVertically(KeryxMotion.settleInt, initialOffsetY = { it }) + fadeIn(KeryxMotion.settle),
            exit = if (paletteReduced) fadeOut(KeryxMotion.leave)
            else slideOutVertically(KeryxMotion.leaveInt, targetOffsetY = { it }) + fadeOut(KeryxMotion.leave),
            // Sits on top of the composer as MEASURED, not a guessed 90dp: the composer grows
            // (the Matrix door's rows, a reply target, a multi-line draft) and a fixed offset
            // left the palette's lower rows under it, down by the keyboard. The measure is
            // taken inside the composer column's own 16dp padding, so that goes back on before
            // the 8dp gap — without it the palette sat 8dp into the text box (2.13.10).
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = with(density) { composerHeightPx.toDp() } + 16.dp + 8.dp)
        ) {
            CommandPaletteMenu(
                filter = commandFilter,
                recents = recentCommands,
                live = gatewayCommands,
                onCommandSelected = { command, takesArgs ->
                    if (takesArgs) {
                        // Fill the composer and let the user type arguments (palette hides on the space).
                        val withSpace = "$command "
                        setComposer(withSpace, typed = true)
                        runCatching { focusRequester.requestFocus() }
                    } else {
                        // No arguments -> send immediately and clear.
                        viewModel.composer.recordCommandUse(command)
                        viewModel.sendMessage(command)
                        setComposer("")
                    }
                }
            )
        }

        // Composer column: optional reply bar + attachment preview, then the pill.
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                // Never taller than the space under the top rail: the ask card below is weighted
                // and scrolls inside whatever height this leaves it.
                .padding(top = with(density) { topRailHeightPx.toDp() })
                .padding(horizontal = 12.dp, vertical = 16.dp)
                .fillMaxWidth()
                .onSizeChanged { composerHeightPx = it.height }
                // Notices (2.16) float above this edge, never on the draft.
                .then(chat.keryx.app.presentation.ui.components.keryxSnackClearance()),
        ) {
            // Bot Mode (2.8): typing `@` in a bot's chat offers the roster. A tap completes
            // the handle; on send the ViewModel appends the note that tells the agent whom the
            // tag means, so it can hand off with message_agent. Only where the tool exists.
            val mentionRoster = viewModel.bots.roster.collectAsState().value.data
            val mentionable = remember(currentRoom?.id, mentionRoster) {
                if (currentRoom != null && mentionRoster != null && mentionRoster.messagingArmed &&
                    viewModel.bots.isCanonicalChat(currentRoom?.id)
                ) mentionRoster.bots.filter { !it.hidden } else emptyList()
            }
            if (mentionable.isNotEmpty()) {
                ComposerMentionChips(
                    field = composerField,
                    bots = mentionable,
                    self = viewModel.bots.botForSession(currentRoom?.id)?.name,
                    onPick = { replaced, caret ->
                        setComposer(replaced, caret, typed = true)
                    },
                )
            }
            // The agent is STOPPED waiting on a human — loudest thing on screen, right above
            // the composer where the answer happens (merge dowry, plan §5).
            // Weighted like the question card below (see there): the composer is measured first.
            androidx.compose.animation.AnimatedVisibility(
                visible = pendingApproval != null,
                enter = keryxReveal(),
                exit = keryxConceal(),
                modifier = Modifier.weight(1f, fill = false),
            ) {
                pendingApproval?.let { approval ->
                    Box(Modifier.tourTarget(KeryxTour.APPROVAL).padding(bottom = 6.dp)) {
                        chat.keryx.app.presentation.ui.components.ApprovalCard(approval) { choice, reason ->
                            viewModel.respondApproval(choice, reason)
                        }
                    }
                }
            }
            // A text the agent drafted (3.1): nothing sends without the tap on this card or the shade's.
            val textsHere = remember { chat.keryx.app.texts.TextsCoordinator.of(context) }
            if (textsHere != null) {
                val allDrafts by textsHere.drafts.collectAsState()
                val roomDrafts = allDrafts.filter { it.sessionId == currentRoom?.id }
                roomDrafts.forEach { d ->
                    androidx.compose.runtime.key(d.callId) {
                        Column {
                            chat.keryx.app.presentation.ui.components.TextDraftCard(d, textsHere)
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                    }
                }
            }
            // Weighted (fill = false): the column measures the composer and the rest first, and the
            // question gets what height is left, scrolling inside it. Unweighted it was measured
            // first, took the whole column, squeezed the composer (and its ring) flat, and
            // expandVertically's bottom alignment cut the question's top off with no way to
            // scroll to it (11-05, device). The card's own scroll is bounded by this weight; no
            // ancestor here scrolls vertically.
            androidx.compose.animation.AnimatedVisibility(
                visible = pendingBlocking != null,
                enter = keryxReveal(),
                exit = keryxConceal(),
                modifier = Modifier.weight(1f, fill = false),
            ) {
                pendingBlocking?.let { request ->
                    Box(Modifier.padding(bottom = 6.dp)) {
                        chat.keryx.app.presentation.ui.components.BlockingRequestCard(request) {
                            viewModel.respondBlocking(request, it)
                        }
                    }
                }
            }
            androidx.compose.animation.AnimatedVisibility(visible = replyTarget != null, enter = keryxReveal(), exit = keryxConceal()) {
                replyTarget?.let { target ->
                    Column {
                        ReplyBar(target = target, onDismiss = { viewModel.clearReplyTarget() })
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                }
            }
            androidx.compose.animation.AnimatedVisibility(visible = pendingAttachments.isNotEmpty(), enter = keryxReveal(), exit = keryxConceal()) {
                Column {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                    ) {
                        pendingAttachments.forEachIndexed { i, att ->
                            AttachmentPreview(att, onRemove = {
                                pendingAttachments = pendingAttachments.filterIndexed { j, _ -> j != i }
                            })
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }
            // After Stop, on a gateway that holds the queue (Hermes 1.0): what you queued waits,
            // and says so, until Resume or your next send.
            val queueHeld by viewModel.queueHeld.collectAsState()
            val cronChat by viewModel.cronChat.collectAsState()
            androidx.compose.animation.AnimatedVisibility(visible = queueHeld && !cronChat, enter = keryxReveal(), exit = keryxConceal()) {
                chat.keryx.app.presentation.ui.components.QueuePausedBar(onResume = { viewModel.resumeQueue() })
            }
            val composerCaps by viewModel.hub.reasoningCaps.collectAsState()
            val composerUsage by viewModel.contextUsage.collectAsState()
            val hubBrainsPanel by viewModel.hub.brains.collectAsState()
            val modelCatalog by viewModel.models.catalog.collectAsState()
            val modelCatalogLoading by viewModel.models.loading.collectAsState()
            val modelRecents by viewModel.models.recents.collectAsState()
            // Desktop's busy-state submit tree, the Talaria way: text typed mid-turn STEERS
            // the live turn (no interrupt), payloads/compacting/blocked QUEUE for the next
            // turn, an empty composer stops. Slash commands keep their console path.
            // Every live-turn sign counts, not just our own awaiting flag: a turn steered from
            // the desktop, entered mid-flight, or running across a relaunch never set ours —
            // and a plain send against it would interrupt the work on the direct door.
            val compactingNow = sessionStatus?.isCompacting == true
            // Only THIS room's stream counts: the overlay is app-wide and a turn running in the
            // session you just left made a fresh session read "steer" until you visited an ended
            // room and came back (device-caught 2026-09-06, the fleet walk).
            val agentLive = streamInRoom ||
                typingAgentIds.isNotEmpty() || liveTurnSigns
            val busyNow = awaitingReply || agentLive || compactingNow
            // Derived: read here, the field's text re-ran this whole screen on every keystroke.
            val slashTyped by remember { derivedStateOf { composerField.text.trimStart().startsWith("/") } }
            val composerBlank by remember { derivedStateOf { composerField.text.isBlank() } }
            val steerable = busyNow && !compactingNow && pendingApproval == null &&
                pendingBlocking == null && pendingAttachments.isEmpty() && !slashTyped
            val busyAction = when {
                !busyNow -> null
                slashTyped -> null // slash runs inline even mid-turn
                composerBlank && pendingAttachments.isEmpty() ->
                    if (viewModel.turns.canInterruptTurn) "stop" else null
                steerable -> "steer"
                else -> "queue"
            }
            fun takeComposerText(): String {
                val t = composerField.text.toString().trim()
                setComposer("")
                return t
            }
            // The ring's 2.16 readings: a warm prefix cache gilds it, a compaction drains it.
            val cacheHit by viewModel.cacheHitPct.collectAsState()
            var drainSince by remember { mutableStateOf<Long?>(null) }
            LaunchedEffect(compactingNow) { drainSince = if (compactingNow) System.currentTimeMillis() else null }
            // Who summarizes this chat, for the chat-memory sheet (3.0): the room's own bot when it
            // runs as one, else the install's friendly name for its agent; null says "the agent".
            val botRoster by viewModel.bots.roster.collectAsState()
            val chatAgentName = remember(currentRoom?.id, botRoster) {
                val bots = botRoster.data?.bots.orEmpty()
                viewModel.bots.agentOf(currentRoom?.id)
                    ?.let { chat.keryx.app.presentation.MissionStory.agentName(it.name, bots) }
                    ?: bots.firstOrNull { it.isDefault }?.let { chat.keryx.app.presentation.MissionStory.friendlyName(it) }
            }
            // The model picker's Agent tab (3.1): direct door only, where a chat is a session on
            // one profile. Picking another agent opens a new chat with it; this one stays put.
            val agentChoice = if (!viewModel.transportIsDirect) null else remember(currentRoom?.id, botRoster) {
                val current = viewModel.bots.agentOf(currentRoom?.id)?.let { chat.keryx.core.model.AgentLens.keyOf(it) }.orEmpty()
                val bots = chat.keryx.core.model.AgentLens.startable(botRoster.data?.bots.orEmpty(), current)
                chat.keryx.app.presentation.ui.components.AgentChoice(
                    bots = bots,
                    current = current,
                    face = { bot -> chat.keryx.app.presentation.ui.components.BotFace(bot = bot, viewModel = viewModel, size = 32.dp, animate = false) },
                    onNewChat = { bot ->
                        viewModel.sessions.createSession("", profile = bot.takeIf { !it.isDefault }) { err ->
                            if (err != null) viewModel.toast(context.getString(R.string.chat_new_session_failed, chat.keryx.core.model.FriendlyError.of(err)))
                        }
                    },
                )
            }
            // The agent's face on the status line opens the buttons' ring (3.2): direct door only,
            // where buttons live. With none yet, holding it says how to make the first.
            val ringFace: (@Composable () -> Unit)? = if (isDirect && workingFace != null && buttonBoard != null) ({
                val ringButtons by buttonBoard.buttons.collectAsState()
                chat.keryx.app.presentation.ui.components.MascotRingTrigger(
                    face = workingFace,
                    hasButtons = ringButtons.isNotEmpty(),
                    onHint = { viewModel.toast(context.getString(R.string.btn32_none)) },
                )
            }) else null
            // Remembered: a list built fresh each pass is a new argument every time, and the
            // composer recomposed with the screen.
            val busyMenu = remember(redirectAvailable, context) {
                if (viewModel.transportIsDirect) buildList<Pair<String, () -> Unit>> {
                    add(context.getString(R.string.chat_busy_queue) to {
                        if (composerField.text.isNotBlank()) viewModel.turns.queueMessage(takeComposerText())
                    })
                    add(context.getString(R.string.chat_busy_aside) to {
                        if (composerField.text.isNotBlank()) viewModel.turns.askAside(takeComposerText())
                    })
                    if (redirectAvailable) add(context.getString(R.string.chat_busy_redirect) to {
                        if (composerField.text.isNotBlank()) viewModel.turns.redirectTurn(takeComposerText())
                    })
                } else null
            }
            // The recovery card's Choose a model (3.2): the same picker the composer's model pill opens.
            val modelPickerAsked by viewModel.modelPickerAsked.collectAsState()
            LaunchedEffect(modelPickerAsked) {
                if (modelPickerAsked) {
                    viewModel.models.refreshReasoningCaps(); viewModel.hub.refreshBrains(); viewModel.models.refresh()
                }
            }
            if (modelPickerAsked) chat.keryx.app.presentation.ui.components.ModelPickerSheet(
                catalog = modelCatalog,
                loading = modelCatalogLoading,
                recents = modelRecents,
                brains = hubBrainsPanel.data,
                onDismiss = { viewModel.modelPickerAskHandled() },
                onPick = { choice, global -> viewModel.models.select(choice, global) },
                onBrainPick = { viewModel.hub.brainSelect(it) },
                onRefresh = { viewModel.models.refreshReasoningCaps(); viewModel.hub.refreshBrains(); viewModel.models.refresh(force = true) },
                agents = agentChoice,
            )
            // A scheduled job's chat (3.2): the job owns it and a typed message would only be
            // refused, so in the composer's seat there is the way on instead of a dead end.
            if (cronChat) chat.keryx.app.presentation.ui.components.CronChatBar { note, done ->
                viewModel.continueCronInNewChat(note, done)
            } else Composer(
                ringFace = ringFace,
                agents = agentChoice,
                agentName = chatAgentName,
                ringCacheWarm = (cacheHit ?: 0) >= 80,
                ringDrainSince = drainSince,
                ringDrainSeconds = compactionTypical,
                onContextTap = if (viewModel.transportIsDirect) ({ showContext = true }) else null,
                composerField = composerField,
                onPasteImage = ::stagePastedImage,
                onSend = ::doSend,
                busyAction = busyAction,
                onSteer = {
                    if (composerField.text.isNotBlank()) viewModel.turns.steerTurn(takeComposerText())
                },
                onQueue = {
                    if (pendingAttachments.isNotEmpty()) {
                        viewModel.toast(context.getString(R.string.chat_attachments_cant_queue))
                    } else if (composerField.text.isNotBlank()) {
                        viewModel.turns.queueMessage(takeComposerText())
                    }
                },
                onStop = { viewModel.turns.interruptTurn() },
                onStopHint = {
                    viewModel.toast(context.getString(R.string.chat_stop_hint))
                },
                busyMenu = busyMenu,
                onPickGallery = { galleryPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
                onPickFile = { filePicker.launch("*/*") },
                onCamera = ::launchCamera,
                // Deferred read: Composer only consults this inside its focus callback, and a
                // plain Boolean param recomposed the composer (and this whole screen) on every
                // bottom-threshold crossing during scroll.
                atBottom = { atBottom },
                hasMessages = !transcriptEmpty,
                onFocusedAtBottom = { scope.launch { listState.animateScrollToItem(0) } },
                focusRequester = focusRequester,
                sttEnabled = sttUrl.isNotBlank(),
                dictation = dictation,
                onMicTap = ::onMicTap,
                caps = composerCaps,
                contextUsage = composerUsage,
                roomId = currentRoom?.id,
                brains = hubBrainsPanel.data,
                catalog = modelCatalog,
                catalogLoading = modelCatalogLoading,
                modelRecents = modelRecents,
                onReasoningCommand = { viewModel.models.sendReasoningCommand(it) },
                onBrainSelect = { viewModel.hub.brainSelect(it) },
                onModelSelect = { choice, global -> viewModel.models.select(choice, global) },
                onRefreshCaps = { viewModel.models.refreshReasoningCaps(); viewModel.hub.refreshBrains() },
                onRefreshCatalog = { viewModel.models.refresh() },
                onRefreshCatalogHard = { viewModel.models.refresh(force = true) },
            )
        }

        // Light travel (2.2): the accent band crosses the room with the dissolve — arriving
        // somewhere reads as light moving with you. Under the braille wisps, over the content.
        // Mounted unconditionally: the sweep now runs on its own clock, which outlives a fast
        // dissolve, and gating the node on `dissolve < 1f` would tear the light down mid-cross.
        // Idle costs nothing — the draw returns immediately at rest, and the node takes no input.
        val sweepCore = chat.keryx.app.presentation.ui.components.keryxSweepCore()
        // One light for the whole beat: the gleam and the wake below it are the same hue, the one
        // the arriving room wears in the drawer. Two different accents crossing the same 1.2s was
        // most of why this read as assembled rather than composed.
        val arrivingRoom = currentRoom?.name.orEmpty()
        val arrivingLight =
            if (arrivingRoom.isNotBlank()) chat.keryx.app.presentation.ui.components.roomLight(arrivingRoom)
            else MaterialTheme.colorScheme.primary
        Box(
            Modifier.fillMaxSize().then(
                Modifier.keryxLightSweep(
                    arrivingLight,
                    MaterialTheme.colorScheme.tertiary,
                    core = sweepCore,
                    progress = rememberSweepProgress { dissolve.value },
                )
            )
        )
        // The wake rides the room-switch dissolve, carrying the light of the room you are
        // arriving in — the same hue its avatar wears in the drawer, so the light you tapped is
        // the light that travels. Falls back to the theme accents before a room is known.
        if (dissolve.value < 1f) {
            BrailleWake(
                progress = dissolve.value,
                color = arrivingLight,
                color2 = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // TalkBack hears the reply as it is written, a sentence at a time (2.16). Inert without
        // a screen reader.
        chat.keryx.app.presentation.ui.components.StreamAnnouncer(
            sideStream = { liveStreamState.value?.takeIf { it.roomId == currentRoom?.id } },
            messages = { messagesState.value },
            roomKey = currentRoom?.id,
            modifier = Modifier.align(Alignment.TopStart),
        )

        // TOP INSTRUMENTS — the flight plan and the working banner, stacked.
        //
        // They were two separate TopCenter children of this Box and they occupied the SAME
        // pixels: the plan strip is ~28dp tall with a 94%-opaque floor and rode a zIndex(1f)
        // above everything, while the cloud banner sits 6dp from the same top edge and stands
        // ~46dp tall. So exactly when both were live — and a flight plan exists precisely
        // *because* a turn is running — the plan ate the banner's crown, and an opened plan ate
        // the banner whole. One column, so the rail reads top-down: the pinned instrument flush
        // to the edge, the transient cloud beneath it.
        //
        // Compact top "working" counter: a small spinner + what the agent is doing + elapsed clock,
        // plus the live rate while text is flowing (2.16: "≈ tok/s", through the calibrated ratio
        // or the default one before a real count exists; it falls toward zero during a stall).
        // Pinned at the top so it stays put for the whole run, unlike the per-message tool labels.
        // The cloud wears the running tool's colour (2.16): the newest call still executing in
        // this turn, by its family's tint — the same tint its row in the run wears.
        val runningTool by remember {
            derivedStateOf { chat.keryx.app.presentation.tapin.TurnSlice.of(renderItems).calls.lastOrNull { it.running }?.name }
        }
        val toolTint = runningTool?.let {
            chat.keryx.app.presentation.ui.components.KeryxToolTint.of(chat.keryx.core.model.ToolGrammar.familyOf(it))
        }
        // Compaction takes the banner over while it runs: the gateway's own count of what it is
        // summarizing, in place of a verb it is not doing (2.5.7). Everything else it says stays
        // where it was — the clock keeps counting, the cloud keeps its shape.
        val compacting = sessionStatus?.takeIf { it.isCompacting }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().zIndex(1f)
                .onSizeChanged { topRailHeightPx = it.height },
        ) {
            // FLIGHT PLAN: pinned with the instruments — the transcript scrolls, the plan doesn't.
            // Lifted above its sibling inside the column so the banner slides out from UNDER the
            // rail rather than across it.
            flightPlan?.takeIf { it.total > 0 }?.let { plan ->
                Box(Modifier.zIndex(1f).tourTarget(KeryxTour.FLIGHT_PLAN)) {
                    chat.keryx.app.presentation.ui.components.FlightPlanStrip(plan)
                }
            }
            // FIND (2.16): above everything else in the rail while it is open. It unrolls into
            // the rail and rolls back up, rather than snapping.
            androidx.compose.animation.AnimatedVisibility(
                visible = findOpen,
                enter = keryxReveal(),
                exit = keryxConceal(),
                modifier = Modifier.zIndex(1f),
            ) {
                Box {
                    chat.keryx.app.presentation.ui.components.FindBar(
                        query = findQuery,
                        onQuery = { q ->
                            findQuery = q
                            findIndex = 0
                            chat.keryx.core.model.FindInChat.hits(
                                renderItems.mapNotNull { (it as? ChatRenderItem.Single)?.message?.let { m -> m.id to m.content } }, q,
                            ).firstOrNull()?.let(::jumpToMessage)
                        },
                        index = findIndex,
                        total = findHits.size,
                        onOlder = {
                            if (findHits.isNotEmpty()) {
                                findIndex = (findIndex + 1) % findHits.size
                                jumpToMessage(findHits[findIndex])
                            }
                        },
                        onNewer = {
                            if (findHits.isNotEmpty()) {
                                findIndex = (findIndex - 1 + findHits.size) % findHits.size
                                jumpToMessage(findHits[findIndex])
                            }
                        },
                        onClose = { viewModel.setFindOpen(false); findQuery = "" },
                    )
                }
            }
            // GOAL STRIP (2.16): the session's standing goal, under the plan on the same floor.
            sessionControl?.takeIf { !it.isEmpty }?.let { control ->
                Box(Modifier.zIndex(1f)) {
                    chat.keryx.app.presentation.ui.components.GoalStrip(control, onAction = viewModel.turns::goalAction)
                }
            }
            // The working cloud's job moved to the top bar (3.2): its second line says what is
            // happening, and a line in the tool's colour slides along its edge. The chat itself
            // keeps all its room. Tap-In now opens from the bar.
            ReadRate(liveRateState) { topRate ->
                val shows = awaitingReply || (topRate?.cps ?: 0f) > 0f || compacting != null
                val label = compacting?.headline(
                    fallbackTokens = contextUsageNow?.takeIf { it.roomId == currentRoom?.id }?.used,
                    typicalSeconds = compactionTypical,
                ) ?: workLabel
                val work = if (shows) ChatViewModel.BarWork(label, toolTint, compacting != null) else null
                LaunchedEffect(work) { viewModel.barWork.value = work }
            }
        }
    }

    openSubagent?.let { picked ->
        // Re-resolved by key on every recomposition rather than shown as the snapshot that was
        // tapped: a sheet opened over a FLYING wing has to keep growing as that wing's frames
        // land, and has to notice the moment it settles so it can fetch the real transcript.
        // Falls back to the snapshot when the run is no longer in the list (scrolled out of the
        // window, or a new turn replaced it) — a frozen record beats a sheet that empties.
        val live = renderItems.asSequence()
            .filterIsInstance<ChatRenderItem.ToolRun>()
            .flatMap { it.entries.asSequence() }
            .filterIsInstance<chat.keryx.app.presentation.ui.components.ToolRunEntry.Delegated>()
            .map { it.run }
            .firstOrNull { it.key == picked.key }
            ?: picked
        // The colour it wears in its batch (3.2): the sheet is the thread it grew from.
        val batch = renderItems.asSequence()
            .filterIsInstance<ChatRenderItem.ToolRun>()
            .map { run -> run.entries.filterIsInstance<chat.keryx.app.presentation.ui.components.ToolRunEntry.Delegated>().map { it.run.key } }
            .firstOrNull { picked.key in it } ?: listOf(picked.key)
        val hue = chat.keryx.app.presentation.ui.components.rememberHelperHues(batch)[picked.key]
        chat.keryx.app.presentation.ui.components.SubagentSessionSheet(
            run = live,
            fetch = { id -> viewModel.hub.sessionMessages(id) },
            onDismiss = { openSubagent = null },
            crew = viewModel.turns.crewControls(openSubagentRoom),
            hue = hue,
            resolveChild = { d ->
                val room = openSubagentRoom
                // A report row's key is the helper's own id once the dispatch named it; the
                // "<delegation>#<n>" fallback key names nothing Hermes can look up.
                when {
                    room == null -> null
                    d.canLookUp -> viewModel.crew.childSessionOf(room, d.key)
                    // The dispatch that named it was outside the loaded page (a long chat): read
                    // the chat from its start for it, then look the helper up as usual.
                    '#' in d.key -> viewModel.hub.dispatchedHelperId(room, d.key.substringBefore('#'), d.taskIndex)
                        ?.let { viewModel.crew.childSessionOf(room, it) }
                    else -> null
                }
            },
        )
    }
}

/** The `@` roster over the composer. Its own scope, so the field's text and caret are read here
 *  and a keystroke recomposes these chips, not the chat screen around them. */
@Composable
private fun ComposerMentionChips(
    field: androidx.compose.foundation.text.input.TextFieldState,
    bots: List<chat.keryx.core.model.BotProfile>,
    self: String?,
    onPick: (String, Int) -> Unit,
) {
    chat.keryx.app.presentation.ui.components.MentionChips(
        text = field.text.toString(),
        cursor = field.selection.end,
        bots = bots,
        self = self,
        onPick = onPick,
    )
}

private fun queryDisplayName(context: android.content.Context, uri: android.net.Uri): String {
    var name = "attachment"
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) c.getString(idx)?.let { name = it }
            }
        }
    }
    return name
}

@Composable
private fun EmptyChat(viewModel: ChatViewModel, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(modifier = Modifier.size(120.dp)) {
            chat.keryx.app.presentation.ui.components.BrailleSnakeAnimation(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.primary,
                color2 = MaterialTheme.colorScheme.tertiary,
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        // With the gateway down there is nothing to open, and only the drawer said so. Held through
        // the redials (they read as untested), so the line doesn't flicker between the two.
        val health by viewModel.linkHealth.collectAsState()
        var down by remember { mutableStateOf(false) }
        LaunchedEffect(health) {
            when (health) {
                chat.keryx.app.presentation.LinkHealth.UNREACHABLE -> down = viewModel.transportIsDirect
                chat.keryx.app.presentation.LinkHealth.OK, chat.keryx.app.presentation.LinkHealth.LIVE -> down = false
                else -> Unit
            }
        }
        Text(
            text = if (down) stringResource(R.string.p2_core_err_refused) else viewModel.lexicon.emptyChat,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = KeryxType.title,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        // Direct door: the empty pane is also the front door for a fresh install — nothing to
        // select yet is the common case, so the way to make one is right here, not two taps
        // away behind the drawer.
        if (viewModel.transportIsDirect) {
            var showNewSession by remember { mutableStateOf(false) }
            Spacer(modifier = Modifier.height(10.dp))
            TextButton(onClick = { showNewSession = true }) {
                Icon(
                    chat.keryx.app.presentation.ui.components.KeryxGlyphs.Plus,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.chat_new_session))
            }
            if (showNewSession) {
                chat.keryx.app.presentation.ui.components.NewChatSheet(
                    viewModel = viewModel,
                    onDismiss = { showNewSession = false },
                )
            }
        }
    }
}

/** Ways into an empty session (2.16) — the generic set, for any user on any gateway: shown when
 *  AI starters are off, not yet written, or the gateway has no `/keryx/suggestions`. */
@Composable
internal fun starterPrompts(): List<String> = listOf(
    stringResource(R.string.chat_starter_1),
    stringResource(R.string.chat_starter_2),
    stringResource(R.string.chat_starter_3),
    stringResource(R.string.chat_starter_4),
)

/** A fresh page is a page first (12-28): it was up to six chips under two lines of heading. */
private const val STARTERS_SHOWN = 2

@Composable
private fun StarterPrompts(
    prompts: List<String>,
    reminders: List<chat.keryx.core.model.StarterReminders.Reminder>,
    onPick: (String) -> Unit,
    onReminder: (chat.keryx.core.model.StarterReminders.Action) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.chat_fresh_page),
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = KeryxType.title,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(KeryxSpacing.m))
        // Reminders read as status, not as words to send: an outlined chip that GOES somewhere.
        reminders.forEach { r ->
            Text(
                "● " + r.label,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = KeryxType.caption,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(vertical = 3.dp)
                    .clip(RoundedCornerShape(KeryxRadius.chip))
                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), RoundedCornerShape(KeryxRadius.chip))
                    .clickable { onReminder(r.action) }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            )
        }
        if (reminders.isNotEmpty()) Spacer(Modifier.height(8.dp))
        prompts.forEach { prompt ->
            Text(
                prompt,
                color = chat.keryx.app.presentation.ui.components.keryxAccentInk(),
                fontSize = KeryxType.body,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(vertical = 3.dp)
                    .clip(RoundedCornerShape(KeryxRadius.chip))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                    .clickable { onPick(prompt) }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            )
        }
    }
}

/** A quiet centered chip marking a day boundary ("Today", "Yesterday", "Wednesday, Jul 2"). */
@Composable
fun DaySeparator(epochMillis: Long) {
    val today = stringResource(R.string.chat_today)
    val yesterdayWord = stringResource(R.string.chat_yesterday)
    val label = remember(epochMillis, today, yesterdayWord) {
        val now = java.util.Calendar.getInstance()
        val then = java.util.Calendar.getInstance().apply { timeInMillis = epochMillis }
        val sameDay = { a: java.util.Calendar, b: java.util.Calendar ->
            a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR) &&
                a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR)
        }
        val yesterday = (now.clone() as java.util.Calendar).apply { add(java.util.Calendar.DAY_OF_YEAR, -1) }
        when {
            sameDay(now, then) -> today
            sameDay(yesterday, then) -> yesterdayWord
            now.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR) ->
                java.text.SimpleDateFormat(
                    android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "EEEEMMMd"),
                    java.util.Locale.getDefault(),
                ).format(then.time)
            else ->
                java.text.SimpleDateFormat(
                    android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "yMMMd"),
                    java.util.Locale.getDefault(),
                ).format(then.time)
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
    ) {
        val line = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.18f)
        Box(Modifier.weight(1f).height(1.dp).background(line))
        Text(
            text = label,
            color = chat.keryx.app.theme.quietInk(alpha = 0.7f),
            fontSize = KeryxType.micro,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        Box(Modifier.weight(1f).height(1.dp).background(line))
    }
}

/** Where the list stood, for the fold re-anchor: identity, never equality, so each read emits. */
private class FoldAnchor(
    val rows: List<chat.keryx.app.presentation.ui.components.TranscriptRow>,
    val index: Int,
    val offset: Int,
    val key: Any?,
)

/** How many attachments one message carries (2.16). */
private const val MAX_ATTACHMENTS = 6

/** How long a tool run's reveal takes to settle before the list checks its header is on screen. */
private const val RUN_REVEAL_SETTLE_MS = 420L

/** A minute and a half: pieces of one reply (its words, then its files) land within seconds. */
private const val TURN_PIECE_GAP_MS = 90_000L

/**
 * The item just below [message] (newer, under reverseLayout) is more of the same turn: the
 * same sender, a plain message, close in time. That piece carries the turn's clock instead.
 */
internal fun continuesBelow(message: Message, below: ChatRenderItem?): Boolean {
    val next = (below as? ChatRenderItem.Single)?.message ?: return false
    if (next.sender != message.sender || next.senderId != message.senderId) return false
    if (message.timestamp <= 0L || next.timestamp <= 0L) return false
    return next.timestamp - message.timestamp in 0..TURN_PIECE_GAP_MS
}
