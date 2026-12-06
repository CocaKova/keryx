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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import chat.keryx.app.R
import chat.keryx.core.model.MediaKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min

/** One picture the viewer can show: its cache key, its name, and how to fetch its bytes. */
data class ViewerPhoto(
    val key: String,
    val fileName: String,
    val loader: suspend () -> ByteArray?,
)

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
                .draggable(
                    state = dragState,
                    orientation = Orientation.Vertical,
                    enabled = !zoomed,
                    onDragStopped = { velocity ->
                        if (abs(dragY.value) > dismissPx || abs(velocity) > 2_200f) dismiss()
                        else scope.launch { dragY.animateTo(0f, KeryxMotion.settle, initialVelocity = velocity) }
                    },
                ),
        ) { page ->
            val photo = opening.photos[page]
            val isHome = opening.stack || page == opening.start
            ViewerPage(
                photo = photo,
                onZoomed = { if (page == pager.currentPage) zoomed = it },
                onTap = { chrome = !chrome },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p = presence.value
                        val origin = opening.origin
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
                    },
            )
        }

        val total = opening.photos.size
        AnimatedVisibility(
            visible = chrome && presence.value > 0.6f && abs(dragY.value) < dismissPx / 2,
            enter = keryxPop(),
            exit = keryxVanish(),
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp),
        ) {
            if (total > 1) {
                Text(
                    text = stringResource(R.string.chat_photo_counter, pager.currentPage + 1, total),
                    color = Color.White,
                    fontSize = KeryxType.caption,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.45f))
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }
        AnimatedVisibility(
            visible = chrome && presence.value > 0.6f && abs(dragY.value) < dismissPx / 2,
            enter = keryxPop(),
            exit = keryxVanish(),
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding(),
        ) {
            val photo = opening.photos[pager.currentPage.coerceIn(0, total - 1)]
            MediaActionBar(
                fileName = photo.fileName.ifBlank { "image" },
                kind = MediaKind.IMAGE,
                bytesProvider = photo.loader,
                onDismiss = ::dismiss,
            )
        }
    }
}

/** One page: the sharp decode (the chat's smaller copy until it lands), pinch and double-tap zoom. */
@Composable
private fun ViewerPage(
    photo: ViewerPhoto,
    onZoomed: (Boolean) -> Unit,
    onTap: () -> Unit,
    modifier: Modifier,
) {
    val small = remember(photo.key) { KeryxBitmapCache.get(photo.key) }
    val image by produceState<ImageBitmap?>(initialValue = small, photo.key) {
        val bytes = photo.loader() ?: return@produceState
        decodeSampledAsync(bytes, targetPx = 1_080, longEdge = false)?.let { value = it }
    }
    val scope = rememberCoroutineScope()
    val zoom = remember(photo.key) { Animatable(1f) }
    var pan by remember(photo.key) { mutableStateOf(Offset.Zero) }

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
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        if (fingers >= 2 || zoom.value > 1.01f) {
                            val next = (zoom.value * event.calculateZoom()).coerceIn(1f, 6f)
                            scope.launch { zoom.snapTo(next) }
                            pan = if (next <= 1.01f) Offset.Zero else pan + event.calculatePan()
                            onZoomed(next > 1.01f)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                    if (zoom.value < 1.05f) {
                        scope.launch { zoom.animateTo(1f, KeryxMotion.settle) }
                        pan = Offset.Zero
                        onZoomed(false)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val bmp = image
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = photo.fileName.ifBlank { stringResource(R.string.chat_image) },
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = zoom.value; scaleY = zoom.value
                        translationX = pan.x; translationY = pan.y
                    },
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
