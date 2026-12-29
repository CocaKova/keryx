package chat.keryx.app.presentation.ui.components

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.viewinterop.AndroidView
import chat.keryx.app.R
import chat.keryx.core.model.MediaKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min

/**
 * One thing the viewer can show: its cache key, its name, and how to fetch its bytes. A still
 * by default; [animated] makes it a moving picture (GIF, animated WebP) that plays in place,
 * and [video] a video on the phone that plays with its transport controls, [poster] standing
 * in for it while it grows out of its bubble and shrinks back.
 */
data class ViewerPhoto(
    val key: String,
    val fileName: String,
    val loader: suspend () -> ByteArray?,
    val animated: ByteArray? = null,
    val video: java.io.File? = null,
    val poster: ImageBitmap? = null,
) {
    internal val kind: MediaKind get() = if (video != null) MediaKind.VIDEO else MediaKind.IMAGE

    /** The name save and share use, never blank. */
    internal val saveName: String
        get() = fileName.ifBlank {
            when {
                video != null -> "video"
                animated != null -> "animated image"
                else -> "image"
            }
        }
}

/**
 * The app's one photo viewer (3.2, docs/FEEL.md rules 1–3). A photo grows out of the spot it
 * was tapped in, the pictures it came with are a swipe away, and it goes back by a drag down,
 * a back swipe or a tap on ✕ — shrinking into the spot it came from.
 *
 * Hosted once at the app root ([PhotoViewerLayer]) instead of a Dialog per bubble: a Dialog is
 * its own window, so nothing in it can start where the thumbnail is.
 */
@Stable
class PhotoViewerState {
    internal class Opening(
        val photos: List<ViewerPhoto>,
        val start: Int,
        val origin: Rect?,
        val onPage: (Int) -> Unit,
        /** A stack: whichever photo you close on goes back to the top of the stack, so every
         *  page's way home is the origin. A lone photo only has a home for itself. */
        val stack: Boolean,
    )

    internal var opening by mutableStateOf<Opening?>(null)
        private set

    /** Opens [photos] at [start], growing out of [origin] (window coordinates; null = from the
     *  middle). [onPage] hears the page the viewer closes on, so a stack can show that photo on top. */
    fun show(
        photos: List<ViewerPhoto>,
        start: Int,
        origin: Rect?,
        stack: Boolean = false,
        onPage: (Int) -> Unit = {},
    ) {
        if (photos.isEmpty()) return
        opening = Opening(photos, start.coerceIn(0, photos.lastIndex), origin, onPage, stack)
    }

    internal fun closed() { opening = null }
}

val LocalPhotoViewer = compositionLocalOf<PhotoViewerState?> { null }

/** Where a composable sits in the window, kept current for whoever opens the viewer from it. */
class OriginTracker {
    var rect: Rect? = null
        private set

    fun modifier(): Modifier = Modifier.onGloballyPositioned { c ->
        val p = c.positionInWindow()
        rect = Rect(p.x, p.y, p.x + c.size.width, p.y + c.size.height)
    }
}

@Composable
fun PhotoViewerLayer(state: PhotoViewerState) {
    val opening = state.opening ?: return
    val reduced by rememberReducedMotion()
    val scope = rememberCoroutineScope()
    val haptics = LocalKeryxHaptics.current
    // 0 = sitting in its origin, 1 = full screen. Drives the grow, the shrink home and the scrim.
    val presence = remember(opening) { Animatable(0f) }
    // The drag-down: follows the finger 1:1, and the photo shrinks a little as it travels.
    val dragY = remember(opening) { Animatable(0f) }
    var backProgress by remember(opening) { mutableFloatStateOf(0f) }
    var chrome by remember(opening) { mutableStateOf(true) }
    var zoomed by remember(opening) { mutableStateOf(false) }
    var hostAt by remember { mutableStateOf(Offset.Zero) }
    val pager = rememberPagerState(initialPage = opening.start) { opening.photos.size }

    LaunchedEffect(opening) {
        if (reduced) presence.snapTo(1f) else presence.animateTo(1f, KeryxMotion.settle)
    }
    LaunchedEffect(pager) {
        var first = true
        snapshotFlow { pager.settledPage }.collect {
            if (!first) haptics.commit()
            first = false
        }
    }

    var leaving by remember(opening) { mutableStateOf(false) }
    fun dismiss() {
        if (leaving) return
        leaving = true
        scope.launch {
            opening.onPage(pager.currentPage)
            coroutineScope {
                launch { dragY.animateTo(0f, KeryxMotion.leave) }
                if (reduced) presence.snapTo(0f) else presence.animateTo(0f, KeryxMotion.leave)
            }
            state.closed()
        }
    }

    PredictiveBackHandler(enabled = true) { progress ->
        try {
            progress.collect { backProgress = it.progress }
            dismiss()
        } catch (e: CancellationException) {
            backProgress = 0f
            throw e
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { hostAt = it.positionInWindow() },
    ) {
        val heightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val dismissPx = with(LocalDensity.current) { 110.dp.toPx() }
        // How far gone the photo is, from every way of leaving at once.
        val away = { min(1f, abs(dragY.value) / (heightPx * 0.55f)) + backProgress * 0.6f }
        // Read through derived state, so the frames of the grow and the drag repaint layers
        // instead of recomposing the viewer: these flip a handful of times per opening.
        val chromeUp by remember(opening, dismissPx) {
            derivedStateOf { presence.value > 0.6f && abs(dragY.value) < dismissPx / 2 }
        }
        // A video's live surface is up only while nothing is moving: a platform surface can't be
        // scaled with the rest, so its poster does the growing, the dragging and the going home.
        val still by remember(opening) {
            derivedStateOf { presence.value > 0.98f && !leaving && dragY.value == 0f && backProgress == 0f }
        }
        val onVideo = opening.photos.getOrNull(pager.currentPage)?.video != null
        // The spot it grew from was measured at open. The activity turns with the phone without
        // being rebuilt, so after a rotation that spot is somewhere else (or off screen): a
        // viewer whose size has changed since it opened goes home by the plain fade instead.
        val openedSize = remember(opening) { IntArray(2) } // a plain holder: never asks for a pass
        if (openedSize[0] == 0) { openedSize[0] = constraints.maxWidth; openedSize[1] = constraints.maxHeight }
        val origin = opening.origin.takeIf {
            openedSize[0] == constraints.maxWidth && openedSize[1] == constraints.maxHeight
        }

        fun release(velocity: Float) {
            if (abs(dragY.value) > dismissPx || abs(velocity) > 2_200f) dismiss()
            else scope.launch { dragY.animateTo(0f, KeryxMotion.settle, initialVelocity = velocity) }
        }

        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = (presence.value * (1f - away())).coerceIn(0f, 1f) }
                .background(Color.Black),
        )

        val dragState = rememberDraggableState { dy -> scope.launch { dragY.snapTo(dragY.value + dy) } }
        HorizontalPager(
            state = pager,
            userScrollEnabled = !zoomed,
            beyondViewportPageCount = 1,
            modifier = Modifier
                .fillMaxSize()
                // A video's player takes every touch, so its drag down is caught on the way in.
                .dragDownOverViews(
                    key = opening,
                    enabled = onVideo,
                    onDelta = { dy -> scope.launch { dragY.snapTo(dragY.value + dy) } },
                    onRelease = { velocity -> release(velocity) },
                )
                .draggable(
                    state = dragState,
                    orientation = Orientation.Vertical,
                    enabled = !zoomed && !onVideo,
                    onDragStopped = { velocity -> release(velocity) },
                ),
        ) { page ->
            val photo = opening.photos[page]
            val isHome = opening.stack || page == opening.start
            val grow = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = presence.value
                    val shrink = 1f - 0.22f * away()
                    translationY = dragY.value
                    if (origin != null && isHome) {
                        // Grow out of the origin: scale from its width, centre from its centre.
                        val startScale = (origin.width / widthPx).coerceIn(0.05f, 1f)
                        val s = lerp(startScale, 1f, p) * shrink
                        scaleX = s; scaleY = s
                        translationX = lerp(origin.center.x - hostAt.x - widthPx / 2f, 0f, p)
                        translationY += lerp(origin.center.y - hostAt.y - heightPx / 2f, 0f, p)
                    } else {
                        val s = lerp(0.9f, 1f, p) * shrink
                        scaleX = s; scaleY = s
                        alpha = p
                    }
                    transformOrigin = TransformOrigin.Center
                }
            if (photo.video != null) {
                VideoPage(
                    photo = photo,
                    current = page == pager.currentPage,
                    live = still && page == pager.currentPage,
                    grow = grow,
                )
            } else {
                ViewerPage(
                    photo = photo,
                    onZoomed = { if (page == pager.currentPage) zoomed = it },
                    onTap = { chrome = !chrome },
                    modifier = grow,
                )
            }
        }

        val total = opening.photos.size
        AnimatedVisibility(
            visible = chrome && chromeUp,
            enter = keryxPop(),
            exit = keryxVanish(),
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = KeryxSpacing.s),
        ) {
            if (total > 1) {
                Text(
                    text = stringResource(R.string.chat_photo_counter, pager.currentPage + 1, total),
                    color = Color.White,
                    fontSize = KeryxType.caption,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.45f))
                        .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.xs),
                )
            }
        }
        AnimatedVisibility(
            visible = chrome && chromeUp,
            enter = keryxPop(),
            exit = keryxVanish(),
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding(),
        ) {
            val photo = opening.photos[pager.currentPage.coerceIn(0, total - 1)]
            MediaActionBar(
                fileName = photo.saveName,
                kind = photo.kind,
                bytesProvider = photo.loader,
                onDismiss = ::dismiss,
            )
        }
    }
}

/**
 * One picture: the sharp decode (the chat's smaller copy until it lands), pinch and double-tap
 * zoom. A moving picture plays under the same zoom: the transform is a layer over its view, so
 * the animation never learns it is being zoomed.
 */
@Composable
private fun ViewerPage(
    photo: ViewerPhoto,
    onZoomed: (Boolean) -> Unit,
    onTap: () -> Unit,
    modifier: Modifier,
) {
    val moving = photo.animated
    val small = remember(photo.key) { if (moving == null) KeryxBitmapCache.get(photo.key) else null }
    val image by produceState<ImageBitmap?>(initialValue = small, photo.key) {
        if (moving != null) return@produceState
        val bytes = photo.loader() ?: return@produceState
        decodeSampledAsync(bytes, targetPx = 1_080, longEdge = false)?.let { value = it }
    }
    // A picture that had nothing to show first fades up as it lands, instead of switching on.
    val arrival by rememberArrival(photo.key, alreadyThere = small != null, arrived = image != null)
    val scope = rememberCoroutineScope()
    val zoom = remember(photo.key) { Animatable(1f) }
    var pan by remember(photo.key) { mutableStateOf(Offset.Zero) }
    // How far a zoomed photo can be pushed: until its edge meets the screen's, no further.
    fun bounded(p: Offset, z: Float, w: Int, h: Int): Offset {
        val bx = (z - 1f).coerceAtLeast(0f) * w / 2f
        val by = (z - 1f).coerceAtLeast(0f) * h / 2f
        return Offset(p.x.coerceIn(-bx, bx), p.y.coerceIn(-by, by))
    }

    Box(
        modifier = modifier
            .pointerInput(photo.key) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { at ->
                        scope.launch {
                            if (zoom.value > 1.01f) {
                                pan = Offset.Zero
                                zoom.animateTo(1f, KeryxMotion.settle)
                                onZoomed(false)
                            } else {
                                onZoomed(true)
                                pan = (Offset(size.width / 2f, size.height / 2f) - at) * 1.5f
                                zoom.animateTo(2.5f, KeryxMotion.settle)
                            }
                        }
                    },
                )
            }
            .pointerInput(photo.key) {
                // Pinch (two fingers) or pan a zoomed photo. One finger on an unzoomed photo is
                // left alone, so the pager and the drag-down get it.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    // The gesture's own zoom: each step builds on the last one it made, not on
                    // zoom.value, whose snap is launched and may not have landed yet (a fast
                    // pinch lost steps).
                    var z = zoom.value
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        if (fingers >= 2 || z > 1.01f) {
                            val next = (z * event.calculateZoom()).coerceIn(1f, 6f)
                            z = next
                            scope.launch { zoom.snapTo(next) }
                            pan = if (next <= 1.01f) Offset.Zero
                                else bounded(pan + event.calculatePan(), next, size.width, size.height)
                            onZoomed(next > 1.01f)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                    if (z < 1.05f) {
                        scope.launch { zoom.animateTo(1f, KeryxMotion.settle) }
                        pan = Offset.Zero
                        onZoomed(false)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val zoomed = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = zoom.value; scaleY = zoom.value
                translationX = pan.x; translationY = pan.y
            }
        val bmp = image
        if (moving != null) {
            AnimatedImage(
                bytes = moving,
                contentDescription = photo.fileName.ifBlank { stringResource(R.string.chat_animated_image) },
                textColor = Color.White,
                constrainAspect = false,
                modifier = zoomed,
            )
        } else if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = photo.fileName.ifBlank { stringResource(R.string.chat_image) },
                contentScale = ContentScale.Fit,
                modifier = zoomed.graphicsLayer { alpha = arrival },
            )
        } else {
            Text(
                stringResource(R.string.chat_loading_lower),
                color = Color.White.copy(alpha = 0.6f),
                fontSize = KeryxType.caption,
                modifier = Modifier.semantics { contentDescription = photo.fileName },
            )
        }
    }
}

/**
 * A video, played here with the standard transport controls (3.2: it used to open in a Dialog
 * of its own, which could neither grow from the bubble nor be dragged away). The player starts
 * as the viewer opens; its surface joins once the poster has finished growing ([live]) and
 * steps aside whenever the viewer moves, so the poster can travel and the sound plays on.
 */
@Composable
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private fun VideoPage(photo: ViewerPhoto, current: Boolean, live: Boolean, grow: Modifier) {
    val file = photo.video ?: return
    val context = LocalContext.current
    val player = remember(file) {
        androidx.media3.exoplayer.ExoPlayer.Builder(context)
            // A movie's sound: it takes the audio focus (and gives it back), ducks or pauses for
            // a call, and stops when the headphones come out.
            .setAudioAttributes(
                androidx.media3.common.AudioAttributes.Builder()
                    .setUsage(androidx.media3.common.C.USAGE_MEDIA)
                    .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
                setMediaItem(androidx.media3.common.MediaItem.fromUri(android.net.Uri.fromFile(file)))
                prepare()
            }
    }
    // Only the page you are on plays: the pager keeps its neighbours composed, and they used to
    // play along unseen.
    LaunchedEffect(player, current) { player.playWhenReady = current }
    DisposableEffect(player) {
        onDispose { player.release() }
    }
    // Home, the lock button, another app on top: the video stops with the app, as the system's
    // own players do. It waits paused for you to come back.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, player) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) player.pause()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // A video handed over without a poster (a turn's file) still needs a picture to grow, drag
    // and shrink with while its live surface steps aside: one frame, taken once.
    val posterFrame by produceState(initialValue = photo.poster, file) {
        if (value == null) value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { videoPosterFrame(file) }
    }
    val description = photo.fileName.ifBlank { stringResource(R.string.chat_video) }
    Box(Modifier.fillMaxSize()) {
        Box(grow, contentAlignment = Alignment.Center) {
            val poster = posterFrame
            if (poster != null) {
                Image(
                    bitmap = poster,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        if (live) {
            AndroidView(
                factory = { ctx ->
                    androidx.media3.ui.PlayerView(ctx).apply {
                        // See-through until the first frame, so the poster under it holds the
                        // picture instead of a black flash.
                        setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                        this.player = player
                        setShowNextButton(false)
                        setShowPreviousButton(false)
                    }
                },
                onRelease = { it.player = null },
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = description },
            )
        }
    }
}
