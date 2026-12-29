package chat.keryx.app.presentation.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import chat.keryx.app.R
import chat.keryx.core.model.Message
import chat.keryx.core.model.SenderType
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

private val CARD_W = 228.dp
private val CARD_H = 286.dp
private const val DEPTHS = 3

/**
 * Photos sent together, as a stack of prints (3.2, docs/FEEL.md: the chat's photo moment).
 *
 * Flick the top photo either way and it flies off and tucks in at the back; the ones behind
 * step forward into its place. Tap opens the viewer, growing out of the stack, on that photo;
 * whichever photo the viewer closes on comes back as the top of the stack.
 */
@Composable
fun PhotoStack(
    album: ChatRenderItem.Album,
    load: suspend (Message) -> ByteArray?,
    modifier: Modifier = Modifier,
) {
    val photos = album.photos
    val n = photos.size
    var front by rememberSaveable(album.key) { mutableIntStateOf(0) }
    if (front >= n) front = 0
    val reduced by rememberReducedMotion()
    val haptics = LocalKeryxHaptics.current
    val viewer = LocalPhotoViewer.current
    val scope = rememberCoroutineScope()
    val origin = remember { OriginTracker() }
    val widthPx = with(LocalDensity.current) { CARD_W.toPx() }
    // The top card's ride under the finger. Snaps back to 0 once the card has gone to the back.
    val dx = remember(album.key) { Animatable(0f) }
    // The card just flicked away, gliding back in under the pile from where it was let go, so
    // it tucks in at the back instead of blinking there.
    var tucking by remember(album.key) { mutableStateOf<String?>(null) }
    val tuck = remember(album.key) { Animatable(0f) }
    // From a flick's release until the card is at the back, the finger can't catch it: a drag's
    // snap would cancel the flight partway and the card would never go to the back.
    var flying by remember(album.key) { mutableStateOf(false) }
    // The finger's ride, tracked synchronously: the snaps are queued, so dx.value at release can
    // miss the last deltas.
    var x by remember(album.key) { mutableFloatStateOf(0f) }
    var pressed by remember(album.key) { mutableStateOf(false) }
    val press by animateFloatAsState(
        if (pressed && !reduced) KeryxMotion.PRESS_SCALE else 1f,
        KeryxMotion.settle,
        label = "stackPress",
    )
    val mine = photos.first().sender == SenderType.ME
    val context = LocalContext.current

    fun next() { front = (front + 1) % n; haptics.commit() }

    fun open() {
        viewer?.show(
            photos = photos.map { m -> ViewerPhoto(m.id, m.fileName, { load(m) }) },
            start = front,
            origin = origin.rect,
            stack = true,
            onPage = { front = it },
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = KeryxSpacing.gutter, vertical = KeryxSpacing.xs),
        contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .size(CARD_W + 24.dp, CARD_H + 20.dp)
                .semantics(mergeDescendants = true) {
                    contentDescription = context.getString(R.string.chat_photo_stack, front + 1, n)
                    onClick { open(); true }
                    customActions = listOf(
                        CustomAccessibilityAction(context.getString(R.string.chat_photo_next)) { next(); true },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            // Back to front, so the top card draws last. Each card is keyed by its photo, so a
            // card stepping forward animates from where it was instead of being redrawn there.
            for (depth in (DEPTHS - 1).coerceAtMost(n - 1) downTo 0) {
                val photo = photos[(front + depth) % n]
                key(photo.id) {
                    StackCard(
                        photo = photo,
                        depth = depth,
                        reduced = reduced,
                        load = load,
                        modifier = if (depth != 0) {
                            if (photo.id != tucking) Modifier
                            else Modifier.graphicsLayer {
                                translationX = tuck.value
                                rotationZ = if (reduced) 0f else tuck.value / widthPx * 14f
                            }
                        } else origin.modifier()
                            // The finger is read here, outside the card's own moving layer: a
                            // pointer under a translated layer reads its own ride back as zero.
                            .pointerInput(album.key, front) {
                                detectTapGestures(
                                    onPress = {
                                        pressed = true
                                        tryAwaitRelease()
                                        pressed = false
                                    },
                                    onTap = { open() },
                                )
                            }
                            .pointerInput(album.key, front) {
                                val tracker = VelocityTracker()
                                detectHorizontalDragGestures(
                                    onDragStart = { tracker.resetTracking(); x = dx.value },
                                    onHorizontalDrag = drag@{ change, amount ->
                                        change.consume()
                                        if (flying) return@drag
                                        tracker.addPosition(change.uptimeMillis, change.position)
                                        x += amount
                                        val to = x
                                        scope.launch { dx.snapTo(to) }
                                    },
                                    onDragCancel = {
                                        if (!flying) {
                                            x = 0f
                                            scope.launch { dx.animateTo(0f, KeryxMotion.settle) }
                                        }
                                    },
                                    onDragEnd = end@{
                                        if (flying) return@end
                                        val v = tracker.calculateVelocity().x
                                        val at = x
                                        x = 0f
                                        val flung = abs(at) > widthPx * 0.33f || abs(v) > 1_100f
                                        if (flung && n > 1) flying = true
                                        // Launched on the same scope as the snaps, so it queues behind any still pending.
                                        scope.launch {
                                            if (flung && n > 1) {
                                                val gone = photos[front].id
                                                try {
                                                    val dir = if (at != 0f) sign(at) else sign(v)
                                                    // Out past the pile's edge, carrying the flick's speed...
                                                    dx.animateTo(dir * widthPx * 0.9f, KeryxMotion.leave, initialVelocity = v)
                                                    // ...then the card goes to the back and glides home under the others.
                                                    // (A tuck still gliding from the flick before is finished here.)
                                                    tuck.snapTo(dx.value)
                                                    tucking = gone
                                                    next()
                                                    dx.snapTo(0f)
                                                } finally {
                                                    flying = false
                                                }
                                                try {
                                                    if (reduced) tuck.snapTo(0f) else tuck.animateTo(0f, KeryxMotion.glide)
                                                } finally {
                                                    if (tucking == gone) tucking = null
                                                }
                                            } else {
                                                dx.animateTo(0f, KeryxMotion.settle, initialVelocity = v)
                                            }
                                        }
                                    },
                                )
                            }
                            .graphicsLayer {
                                translationX = dx.value
                                rotationZ = if (reduced) 0f else dx.value / widthPx * 14f
                                scaleX = press; scaleY = press
                            },
                    )
                }
            }
            Text(
                text = stringResource(R.string.chat_photo_counter, front + 1, n),
                color = Color.White,
                fontSize = KeryxType.micro,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 20.dp, bottom = KeryxSpacing.l)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.5f))
                    .padding(horizontal = KeryxSpacing.s, vertical = KeryxSpacing.xs),
            )
        }
    }
}

/** One print in the stack. Its tilt, offset and size come from how deep it sits, on springs. */
@Composable
private fun StackCard(
    photo: Message,
    depth: Int,
    reduced: Boolean,
    load: suspend (Message) -> ByteArray?,
    modifier: Modifier,
) {
    // Alternate tilts so the stack reads as a loose pile, not a deck squared off by machine.
    val tilt = when (depth) { 0 -> 0f; 1 -> 4.5f; else -> -3.5f }
    val shift = when (depth) { 0 -> 0f; 1 -> 10f; else -> -8f }
    val scale = 1f - depth * 0.045f
    val rot by animateFloatAsState(if (reduced) 0f else tilt, KeryxMotion.settle, label = "stackTilt")
    val off by animateFloatAsState(shift, KeryxMotion.settle, label = "stackShift")
    val s by animateFloatAsState(scale, KeryxMotion.settle, label = "stackScale")
    val density = LocalDensity.current
    val cached = remember(photo.id) { KeryxBitmapCache.get(photo.id) }
    val bitmap by produceState<ImageBitmap?>(initialValue = cached, photo.id) {
        if (cached != null) return@produceState
        val bytes = load(photo) ?: return@produceState
        value = decodeSampledAsync(bytes, targetPx = 1_024)?.also { KeryxBitmapCache.put(photo.id, it) }
    }
    // A print still developing fades up on its card rather than switching on.
    val arrival by rememberArrival(photo.id, alreadyThere = cached != null, arrived = bitmap != null)
    val shape = RoundedCornerShape(KeryxRadius.card)
    Box(
        modifier
            .graphicsLayer {
                rotationZ += rot
                translationX += with(density) { off.dp.toPx() }
                scaleX = s; scaleY = s
            }
            .size(CARD_W, CARD_H)
            .shadow(if (depth == 0) 6.dp else 2.dp, shape)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = arrival },
            )
        }
    }
}
