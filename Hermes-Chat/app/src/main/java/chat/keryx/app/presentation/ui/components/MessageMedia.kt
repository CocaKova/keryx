package chat.keryx.app.presentation.ui.components

import androidx.compose.runtime.collectAsState
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.foundation.layout.height
import androidx.compose.ui.res.stringResource
import chat.keryx.app.R
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.widget.ImageView
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import chat.keryx.app.util.mediaMimeFor
import chat.keryx.app.util.saveMediaToDevice
import chat.keryx.app.util.shareMedia
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.remember
import chat.keryx.core.model.ImageFormat
import chat.keryx.core.model.MediaKind

/**
 * Process-wide cache of decoded bitmaps keyed by media id / mxc URL. The chat list re-enters
 * composition often, so without this the same image re-downloads/re-decodes and flickers between the
 * placeholder and the picture. Sized by BYTES, not count: 40 full-resolution photos (the old
 * count-bound) could dwarf the whole heap budget. Registered with CacheRegistry so memory
 * pressure sheds decoded pixels first — they re-decode from the byte cache on demand.
 */
object KeryxBitmapCache {
    private val cache = object : android.util.LruCache<String, ImageBitmap>(
        (Runtime.getRuntime().maxMemory() / 8).coerceAtMost(48L shl 20).toInt(),
    ) {
        override fun sizeOf(key: String, value: ImageBitmap) =
            value.asAndroidBitmap().allocationByteCount
    }

    init {
        chat.keryx.app.util.CacheRegistry.register { aggressive ->
            if (aggressive) cache.evictAll() else cache.trimToSize(cache.maxSize() / 2)
        }
    }

    fun get(key: String): ImageBitmap? = cache.get(key)
    fun put(key: String, bitmap: ImageBitmap) { cache.put(key, bitmap) }
}

/**
 * Decode [bytes] sampled down toward [targetPx] — the two-pass bounds-then-inSampleSize pattern.
 * The display path used to decode at source resolution for a ≤260×320dp bubble: one 12 MP photo
 * is ~48 MB of ARGB the bubble then scales away. [longEdge] picks which edge honors the target:
 * true for Fit-rendered bubbles (the long edge is what the layout bounds), false when the SHORT
 * edge must stay sharp (fullscreen zoom, cropped square thumbs) — a 1080×12000 terminal
 * screenshot must keep its width readable under pinch-zoom even though its long edge is huge.
 */
fun decodeSampled(bytes: ByteArray, targetPx: Int, longEdge: Boolean = true): ImageBitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    val edge =
        if (longEdge) maxOf(bounds.outWidth, bounds.outHeight)
        else minOf(bounds.outWidth, bounds.outHeight)
    var sample = 1
    while (edge / (sample * 2) >= targetPx) sample *= 2
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        // inSampleSize only halves, so a 1500px screenshot stayed 1500px (6 MB of ARGB) for a
        // 1024px budget, and eight of them filled KeryxBitmapCache — scrolling back re-decoded.
        // The density pair finishes the job in the same decode: an exact scale to the target.
        val sampled = edge / sample
        if (sampled > targetPx) {
            inScaled = true
            inDensity = sampled
            inTargetDensity = targetPx
        }
    }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        // Start the GPU upload now, off the frame that first draws it.
        ?.also { it.prepareToDraw() }
        ?.asImageBitmap()
}.getOrNull()

/**
 * [decodeSampled] off the main thread. Every list cell that decodes on its way into view must
 * use this: produceState runs on the UI dispatcher, and a ~1500px PNG decode there is the
 * stutter you feel when a picture scrolls onto the screen.
 */
suspend fun decodeSampledAsync(bytes: ByteArray, targetPx: Int, longEdge: Boolean = true): ImageBitmap? =
    withContext(Dispatchers.Default) { decodeSampled(bytes, targetPx, longEdge) }

/**
 * Whether a moving picture can be played here, and whether these bytes are one.
 *
 * Two separate questions, deliberately answered together at the one call site that cares.
 * [ImageFormat] reads the header; ImageDecoder — the platform's only animator — arrives at
 * API 28, two releases above minSdk. Below that a GIF is not lost: it falls through to the
 * still path, where BitmapFactory hands back frame one. A frozen picture is a poor showing
 * of a reaction GIF, but it is the right picture, and it is not a hole in the transcript.
 */
private object AnimatedImageSupport {

    fun canPlay(bytes: ByteArray): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && ImageFormat.mayAnimate(bytes)

    /** Decode to a playable drawable, or null if the header promised more than the file had. */
    @RequiresApi(Build.VERSION_CODES.P)
    fun decode(bytes: ByteArray): Drawable? = runCatching {
        ImageDecoder.decodeDrawable(
            ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes)),
        ) { decoder, info, _ ->
            // The same pixel budget the still path keeps — and it matters more here, because
            // every frame pays it, not one.
            val edge = maxOf(info.size.width, info.size.height)
            var sample = 1
            while (edge / (sample * 2) >= 1_024) sample *= 2
            decoder.setTargetSampleSize(sample)
        }
    }.getOrNull()
}

/**
 * A picture that moves: GIF and animated WebP.
 *
 * Rendered through an ImageView rather than a Compose painter because Compose has no animated
 * image type, and AnimatedImageDrawable already owns frame timing, the file's own loop count,
 * and its own invalidation — reimplementing that in a painter would be a worse clock.
 *
 * Nothing is cached here, and that is the point: a decoded animation is every frame of itself,
 * so it is decoded per call site and released when the bubble leaves. The BYTES behind it are
 * cached (ChatViewModel.mediaBytesCache), so scrolling back re-decodes without re-downloading.
 *
 * It plays under reduced motion. Everywhere else in Keryx motion is chrome and yields; here the
 * motion IS the message the agent chose to send, and a reaction GIF stopped on its first frame
 * is a broken image, not a calmer one.
 *
 * [constrainAspect] lets the bubble bound its height by the file's own ratio; the fullscreen
 * viewer turns it off and lets FIT_CENTER letterbox inside the whole screen.
 */
@Composable
internal fun AnimatedImage(
    bytes: ByteArray,
    contentDescription: String,
    textColor: Color,
    modifier: Modifier = Modifier,
    constrainAspect: Boolean = true,
) {
    var drawable by remember(bytes) { mutableStateOf<Drawable?>(null) }
    var frame by remember(bytes) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(bytes) {
        withContext(Dispatchers.IO) {
            // Decoding a whole animation is not a main-thread errand even at this sample size.
            val d = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) AnimatedImageSupport.decode(bytes) else null
            // The header promised motion and the decoder disagreed. Show the picture standing
            // still rather than an empty bubble — the caller has already ruled out its own path.
            if (d != null) drawable = d else frame = decodeSampled(bytes, targetPx = 1_024)
        }
    }

    val moving = drawable
    val still = frame
    when {
        moving != null -> {
            DisposableEffect(moving) {
                (moving as? AnimatedImageDrawable)?.start()
                onDispose { (moving as? AnimatedImageDrawable)?.stop() }
            }
            val ratio = remember(moving) {
                val w = moving.intrinsicWidth.toFloat()
                val h = moving.intrinsicHeight.toFloat()
                if (w > 0f && h > 0f) w / h else 1f
            }
            AndroidView(
                factory = { ctx -> ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER } },
                update = { it.setImageDrawable(moving) },
                modifier = if (constrainAspect) modifier.aspectRatio(ratio) else modifier,
            )
        }
        still != null -> Image(
            bitmap = still,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = modifier,
        )
        // In the viewer the bubble's own picture is still on its way up, so nothing is drawn
        // over it while the frames decode; a bubble shows its loading card.
        else -> if (constrainAspect) MediaLoadingCard("\uD83C\uDFAC  " + stringResource(R.string.chat_loading_lower), textColor)
    }
}

/**
 * The card a picture or a video holds its place with while it loads (3.2): it breathes, so the
 * wait reads as something happening, and what arrives settles into its place from here.
 */
@Composable
private fun MediaLoadingCard(label: String, textColor: Color, modifier: Modifier = Modifier) {
    val breath = breathingAlphaState(active = true, low = 0.55f)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(width = 200.dp, height = 140.dp)
            .graphicsLayer { alpha = breath.value }
            .clip(RoundedCornerShape(KeryxRadius.field))
            .background(textColor.copy(alpha = 0.08f)),
    ) {
        Text(label, color = textColor.copy(alpha = 0.6f), fontSize = KeryxType.caption)
    }
}

/**
 * Renders a media message: images inline, everything else as a labeled chip.
 * [loadKey] uniquely identifies the media (event id) so the bytes are fetched once;
 * [loader] resolves the bytes (handles plaintext and E2EE-encrypted media in the repository).
 */
@Composable
fun MessageMedia(
    loadKey: String,
    kind: MediaKind,
    fileName: String,
    textColor: Color,
    loader: suspend () -> ByteArray?,
    /** The room the message lives in — with [loadKey] it names the bytes to the artifact
     *  viewer (2.13). Null keeps the old chooser behaviour for callers that have no room. */
    roomId: String? = null,
    /** The file's address on the gateway host when the message carries one (a `MEDIA:` path
     *  on the direct door); an `mxc://` or a URL is not one and is left null by the caller. */
    mediaPath: String? = null,
) {
    if (kind == MediaKind.FILE && chat.keryx.core.model.Artifacts.isArtifactPath(fileName)) {
        // A page the agent wrote opens in the viewer, not in a chooser (2.13). The bytes reach
        // the viewer by (room, event) — the same cached download this card would have made —
        // so the space never pays for a second trip when the first already landed. Without a
        // host listening (a preview) the card is the old file chip with a better face.
        val opener = chat.keryx.app.presentation.artifact.LocalArtifactOpener.current
        val context = androidx.compose.ui.platform.LocalContext.current
        val snack = LocalKeryxSnack.current
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        var opening by remember { mutableStateOf(false) }
        val name = fileName.ifBlank { "page.html" }
        chat.keryx.app.presentation.artifact.ArtifactCard(name = name, textColor = textColor, busy = opening) {
            if (opener != null && (roomId != null || mediaPath != null)) {
                opener.open(
                    chat.keryx.app.presentation.artifact.ArtifactRef(
                        path = mediaPath, name = name, roomId = roomId, eventId = roomId?.let { loadKey },
                    )
                )
            } else if (!opening) {
                opening = true
                scope.launch {
                    val bytes = loader()
                    if (bytes == null) snack.show(context.getString(R.string.chat_load_attachment_failed))
                    else if (!openExternally(context, bytes, name, kind)) snack.show(context.getString(R.string.chat_no_app_for_file))
                    opening = false
                }
            }
        }
    } else if (kind == MediaKind.IMAGE) {
        // Seed from cache so a re-entered bubble shows the image immediately (no placeholder flash).
        val cached = remember(loadKey) { KeryxBitmapCache.get(loadKey) }
        // Set only for a picture that can move. A GIF cannot live in KeryxBitmapCache — that
        // cache holds one decoded frame, and one frame is precisely what a GIF is not — so the
        // source bytes are held instead. Animated files ONLY: keeping every photo's source bytes
        // alive in composition would undo the whole sampled-decode budget below.
        var moving by remember(loadKey) { mutableStateOf<ByteArray?>(null) }
        val bitmap by produceState<ImageBitmap?>(initialValue = cached, loadKey) {
            if (cached != null) return@produceState
            val bytes = loader() ?: return@produceState
            if (AnimatedImageSupport.canPlay(bytes)) { moving = bytes; return@produceState }
            // Bubble-sized decode: the render box is ≤260×320dp, so ~1024px on the long edge
            // covers the densest screens; full-resolution pixels only exist for fullscreen.
            value = decodeSampledAsync(bytes, targetPx = 1_024)?.also { KeryxBitmapCache.put(loadKey, it) }
        }
        val bmp = bitmap
        val animated = moving
        // 3.2: stills and moving pictures both open in the app's viewer, growing out of this
        // spot and dragged back into it. Every real screen hosts one; a preview has none.
        val viewer = LocalPhotoViewer.current
        val origin = remember { OriginTracker() }
        val shape = RoundedCornerShape(KeryxRadius.field)
        // From the loading card to the picture: the slot's size settles and the picture fades
        // up, instead of the bubble jumping. A picture seeded from the cache is simply there.
        val arrives = remember(loadKey) { cached == null }
        val reduced by rememberReducedMotion()
        val arrival by rememberArrival(loadKey, alreadyThere = !arrives, arrived = bmp != null || animated != null)
        Box(if (arrives && !reduced) Modifier.animateContentSize(KeryxMotion.settleSize) else Modifier) {
            if (animated != null) {
                AnimatedImage(
                    bytes = animated,
                    contentDescription = fileName.ifBlank { stringResource(R.string.chat_animated_image) },
                    textColor = textColor,
                    modifier = Modifier
                        .widthIn(max = 260.dp)
                        .heightIn(max = 320.dp)
                        .then(origin.modifier())
                        .graphicsLayer { alpha = arrival }
                        .mediaPressable(shape) {
                            // No sharper second decode: unlike a still, the full-screen copy is the
                            // same file at the same sample budget — every frame pays for resolution.
                            viewer?.show(listOf(ViewerPhoto(loadKey, fileName, loader, animated = animated)), 0, origin.rect)
                        },
                )
            } else if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = fileName.ifBlank { stringResource(R.string.chat_image) },
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .widthIn(max = 260.dp)
                        .heightIn(max = 320.dp)
                        .then(origin.modifier())
                        .graphicsLayer { alpha = arrival }
                        .mediaPressable(shape) {
                            viewer?.show(listOf(ViewerPhoto(loadKey, fileName, loader)), 0, origin.rect)
                        },
                )
            } else {
                MediaLoadingCard("🖼  " + stringResource(R.string.chat_loading_lower), textColor)
            }
        }
    } else if (kind == MediaKind.VIDEO) {
        InlineVideo(loadKey, fileName, textColor, loader)
    } else if (kind == MediaKind.AUDIO) {
        InlineAudio(loadKey, fileName, textColor, loader)
    } else {
        // Audio / files: tap to download (once) and hand off to the system viewer/player;
        // long-press saves a copy into Music/Download so it outlives the cache.
        val context = androidx.compose.ui.platform.LocalContext.current
        val snack = LocalKeryxSnack.current
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        var opening by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
        FileChip(
            kind, fileName.ifBlank { stringResource(R.string.chat_reply_attachment) }, textColor, opening,
            onLongClick = {
                if (opening) return@FileChip
                opening = true
                scope.launch {
                    val bytes = loader()
                    val where = bytes?.let { saveMediaToDevice(context, it, fileName.ifBlank { "file" }, kind) }
                    snack.show(if (where != null) context.getString(R.string.chat_saved_to, where) else context.getString(R.string.chat_save_failed))
                    opening = false
                }
            },
        ) {
            if (opening) return@FileChip
            opening = true
            scope.launch {
                val bytes = loader()
                if (bytes == null) snack.show(context.getString(R.string.chat_load_attachment_failed))
                else if (!openExternally(context, bytes, fileName.ifBlank { "file" }, kind)) snack.show(context.getString(R.string.chat_no_app_for_file))
                opening = false
            }
        }
    }
}

/** A downloaded, file-backed video ready to render: poster frame + duration for the card. */
private data class ReadyAudio(val file: java.io.File, val durationMs: Long)

/**
 * Built-in audio player (3.1): a card in the bubble with play/pause, a scrubber and the time, so a
 * track the agent made plays right here instead of in some other app. Playback runs through
 * [chat.keryx.app.audio.KeryxAudio] — one player for the app, so it keeps going when this bubble
 * scrolls away or the phone locks, with the system's media controls. Long-press saves a copy, as
 * the old chip did. The bytes are fetched once and cached as a file (the player needs a seekable
 * source).
 */
@Composable
private fun InlineAudio(
    loadKey: String,
    fileName: String,
    textColor: Color,
    loader: suspend () -> ByteArray?,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val snack = LocalKeryxSnack.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val accent = androidx.compose.material3.MaterialTheme.colorScheme.primary
    val title = fileName.ifBlank { stringResource(R.string.chat_reply_attachment) }

    // Fetched when asked for (the first play), not when the bubble scrolls past: a chat full of
    // tracks must not download all of them to draw itself. A file already cached is used at once.
    var ready by remember(loadKey) { mutableStateOf<ReadyAudio?>(null) }
    var fetching by remember(loadKey) { mutableStateOf(false) }
    val cacheFile = remember(loadKey, fileName) {
        val dir = java.io.File(context.cacheDir, "media")
        val safeKey = loadKey.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val ext = fileName.substringAfterLast('.', "mp3").take(5).ifBlank { "mp3" }
        java.io.File(dir, "audio_$safeKey.$ext")
    }
    LaunchedEffect(cacheFile) {
        if (ready == null) ready = withContext(Dispatchers.IO) {
            cacheFile.takeIf { it.length() > 0L }?.let { ReadyAudio(it, audioDuration(it)) }
        }
    }
    suspend fun prepare(): ReadyAudio? = ready ?: withContext(Dispatchers.IO) {
        runCatching {
            cacheFile.parentFile?.mkdirs()
            val bytes = loader() ?: return@runCatching null
            writeWhole(cacheFile, bytes)
            ReadyAudio(cacheFile, audioDuration(cacheFile))
        }.getOrNull()
    }.also { ready = it }

    val player by chat.keryx.app.audio.KeryxAudio.state.collectAsState()
    val current = player.key == loadKey
    val playing = current && player.playing
    val durationMs = (if (current) player.durationMs else 0L).takeIf { it > 0 } ?: ready?.durationMs ?: 0L

    // The playhead, read while this card is the one playing and on screen. Not a ticker of its
    // own: four reads a second of a number the player already keeps, stopped the moment it pauses.
    var positionMs by remember(loadKey) { mutableStateOf(0L) }
    LaunchedEffect(current, playing) {
        if (!current) { positionMs = 0L; return@LaunchedEffect }
        positionMs = chat.keryx.app.audio.KeryxAudio.position(loadKey)
        while (playing) {
            kotlinx.coroutines.delay(250)
            positionMs = chat.keryx.app.audio.KeryxAudio.position(loadKey)
        }
    }
    var dragging by remember { mutableStateOf<Float?>(null) }
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }

    fun play() {
        if (fetching) return
        scope.launch {
            fetching = true
            val audio = prepare()
            fetching = false
            if (audio == null) snack.show(context.getString(R.string.chat_load_attachment_failed))
            else chat.keryx.app.audio.KeryxAudio.toggle(context, loadKey, audio.file, title)
        }
    }

    androidx.compose.foundation.layout.Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .widthIn(min = 220.dp, max = 280.dp)
            .keryxPressScale(press)
            .clip(RoundedCornerShape(KeryxRadius.card))
            .background(textColor.copy(alpha = 0.08f))
            .combinedClickable(
                interactionSource = press,
                indication = androidx.compose.material3.ripple(),
                onClick = { play() },
                onLongClick = {
                    scope.launch {
                        val bytes = loader()
                        val where = bytes?.let { saveMediaToDevice(context, it, fileName.ifBlank { "audio" }, MediaKind.AUDIO) }
                        snack.show(if (where != null) context.getString(R.string.chat_saved_to, where) else context.getString(R.string.chat_save_failed))
                    }
                },
            )
            .padding(start = KeryxSpacing.s, end = KeryxSpacing.m, top = KeryxSpacing.s, bottom = KeryxSpacing.s),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(44.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(accent)
                .clickable { play() },
        ) {
            val busy = fetching || (current && player.loading)
            if (busy) {
                androidx.compose.material3.CircularProgressIndicator(
                    color = androidx.compose.material3.MaterialTheme.colorScheme.onPrimary,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                androidx.compose.material3.Icon(
                    if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = stringResource(if (playing) R.string.chat_audio_pause else R.string.chat_audio_play),
                    tint = androidx.compose.material3.MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
        androidx.compose.foundation.layout.Column(Modifier.padding(start = KeryxSpacing.m).weight(1f)) {
            Text(
                title,
                color = textColor,
                fontSize = KeryxType.caption,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            val fraction = dragging ?: if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
            androidx.compose.material3.Slider(
                value = fraction,
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { f -> chat.keryx.app.audio.KeryxAudio.seek(loadKey, (f * durationMs).toLong()); positionMs = (f * durationMs).toLong() }
                    dragging = null
                },
                enabled = current && durationMs > 0,
                colors = androidx.compose.material3.SliderDefaults.colors(
                    thumbColor = accent,
                    activeTrackColor = accent,
                    inactiveTrackColor = textColor.copy(alpha = 0.18f),
                    disabledThumbColor = textColor.copy(alpha = 0.35f),
                    disabledInactiveTrackColor = textColor.copy(alpha = 0.18f),
                ),
                modifier = Modifier.height(24.dp),
            )
            val shownPos = dragging?.let { (it * durationMs).toLong() } ?: positionMs
            Text(
                if (durationMs > 0) "${formatDuration(shownPos)} / ${formatDuration(durationMs)}" else "🎵",
                color = textColor.copy(alpha = 0.6f),
                fontSize = KeryxType.micro,
            )
        }
    }
}

private fun audioDuration(file: java.io.File): Long = runCatching {
    val mmr = android.media.MediaMetadataRetriever()
    try {
        mmr.setDataSource(file.path)
        mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    } finally { mmr.release() }
}.getOrDefault(0L)

private data class ReadyVideo(val file: java.io.File, val poster: ImageBitmap?, val durationMs: Long)

/**
 * [bytes] into [file] whole or not at all: written beside it and renamed into place, so a fetch
 * cut short (the app killed, the disk full) never leaves a part-file that a later "it's already
 * here" check takes for the real thing.
 */
private fun writeWhole(file: java.io.File, bytes: ByteArray) {
    val part = java.io.File(file.path + ".part")
    try {
        part.writeBytes(bytes)
        if (!part.renameTo(file)) {
            file.delete()
            if (!part.renameTo(file)) throw java.io.IOException("could not move ${part.name} into place")
        }
    } finally {
        part.delete()
    }
}

/** The longest edge a video's poster frame is kept at: a card or the viewer's stand-in, never
 *  the full frame (a 4K frame is ~33 MB of pixels in a 48 MB cache). */
internal const val VIDEO_POSTER_PX = 1_024

/**
 * A video file's first frame, scaled to fit [maxPx], or null when it has none to give. Also used
 * by the viewer for a video that arrives without a poster, so its grow and shrink show a picture.
 */
internal fun videoPosterFrame(file: java.io.File, maxPx: Int = VIDEO_POSTER_PX): ImageBitmap? = runCatching {
    val mmr = android.media.MediaMetadataRetriever()
    try {
        mmr.setDataSource(file.path)
        posterOf(mmr, maxPx)
    } finally { mmr.release() }
}.getOrNull()

private fun posterOf(mmr: android.media.MediaMetadataRetriever, maxPx: Int): ImageBitmap? {
    val frame = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
        // Scaled by the decoder itself, aspect kept: the full frame is never made.
        mmr.getScaledFrameAtTime(-1L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, maxPx, maxPx)
    } else {
        mmr.frameAtTime?.let { full ->
            val scale = maxPx.toFloat() / maxOf(full.width, full.height)
            if (scale >= 1f) full else android.graphics.Bitmap.createScaledBitmap(
                full, (full.width * scale).toInt().coerceAtLeast(1), (full.height * scale).toInt().coerceAtLeast(1), true,
            ).also { if (it !== full) full.recycle() }
        }
    }
    return frame?.also { it.prepareToDraw() }?.asImageBitmap()
}

/**
 * Built-in video renderer: the bubble shows a poster card (first frame + ▶ + duration) and tapping
 * it plays the video in a fullscreen in-app ExoPlayer with transport controls — no more punting to
 * an external app. Bytes are fetched once and cached as a file (ExoPlayer needs a seekable source);
 * re-entering the chat reuses the file and the poster comes from [KeryxBitmapCache].
 */
@Composable
private fun InlineVideo(
    loadKey: String,
    fileName: String,
    textColor: Color,
    loader: suspend () -> ByteArray?,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val ready by produceState<ReadyVideo?>(initialValue = null, loadKey) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val dir = java.io.File(context.cacheDir, "media").apply { mkdirs() }
                val safeKey = loadKey.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val ext = fileName.substringAfterLast('.', "mp4").take(5).ifBlank { "mp4" }
                val file = java.io.File(dir, "video_$safeKey.$ext")
                if (!file.exists() || file.length() == 0L) {
                    val bytes = loader() ?: return@runCatching null
                    writeWhole(file, bytes)
                }
                var durationMs = 0L
                var poster = KeryxBitmapCache.get("$loadKey#vposter")
                // The duration is asked every time (a poster from the cache used to leave the
                // card without one); the frame only when the cache doesn't have it.
                runCatching {
                    val mmr = android.media.MediaMetadataRetriever()
                    try {
                        mmr.setDataSource(file.path)
                        durationMs = mmr.extractMetadata(
                            android.media.MediaMetadataRetriever.METADATA_KEY_DURATION
                        )?.toLongOrNull() ?: 0L
                        if (poster == null) {
                            poster = posterOf(mmr, VIDEO_POSTER_PX)?.also { KeryxBitmapCache.put("$loadKey#vposter", it) }
                        }
                    } finally { mmr.release() }
                }
                ReadyVideo(file, poster, durationMs)
            }.getOrNull()
        }
    }

    val video = ready
    val viewer = LocalPhotoViewer.current
    val origin = remember { OriginTracker() }
    val shape = RoundedCornerShape(KeryxRadius.field)
    // The poster fades up over the dark card once the file is in hand (instantly when it was).
    val posterIn by rememberArrival(loadKey, alreadyThere = false, arrived = video?.poster != null)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .widthIn(max = 260.dp)
            .heightIn(min = 120.dp, max = 180.dp)
            .then(origin.modifier())
            .mediaPressable(shape, enabled = video != null) {
                // 3.2: the video grows out of this card into the app's viewer, plays there with
                // its controls, and goes back by a drag down, a back swipe or ✕.
                val v = video ?: return@mediaPressable
                viewer?.show(
                    listOf(
                        ViewerPhoto(
                            key = loadKey,
                            fileName = fileName,
                            loader = {
                                withContext(Dispatchers.IO) { runCatching { v.file.readBytes() }.getOrNull() }
                            },
                            video = v.file,
                            poster = v.poster,
                        ),
                    ),
                    0,
                    origin.rect,
                )
            }
            .background(Color.Black.copy(alpha = 0.35f)),
    ) {
        val poster = video?.poster
        if (poster != null) {
            Image(
                bitmap = poster,
                contentDescription = fileName.ifBlank { stringResource(R.string.chat_video) },
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = posterIn },
            )
        }
        if (video == null) {
            Text("🎬  " + stringResource(R.string.chat_loading_lower), color = textColor.copy(alpha = 0.6f), fontSize = KeryxType.caption,
                modifier = Modifier.padding(horizontal = 40.dp, vertical = 48.dp))
        } else {
            // Play affordance + duration badge over the poster.
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(46.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f)),
            ) {
                Text("▶", color = Color.White, fontSize = KeryxType.headline)
            }
            if (video.durationMs > 0) {
                Text(
                    formatDuration(video.durationMs),
                    color = Color.White,
                    fontSize = KeryxType.micro,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(KeryxSpacing.s)
                        .clip(RoundedCornerShape(KeryxRadius.chip))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = KeryxSpacing.s, vertical = 2.dp),
                )
            }
        }
    }
}

private fun formatDuration(ms: Long): String {
    val totalSec = ms / 1000
    val m = totalSec / 60
    val s = totalSec % 60
    return "%d:%02d".format(m, s)
}

/**
 * The viewer chrome shared by images and videos: ⬇ save, share, ✕ — on a scrim pill so the
 * icons survive light content behind them.
 */
@Composable
internal fun MediaActionBar(
    fileName: String,
    kind: MediaKind,
    bytesProvider: suspend () -> ByteArray?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val snack = LocalKeryxSnack.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .padding(KeryxSpacing.m)
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.45f)),
    ) {
        IconButton(onClick = {
            if (busy) return@IconButton
            busy = true
            scope.launch {
                val bytes = bytesProvider()
                val where = bytes?.let { saveMediaToDevice(context, it, fileName, kind) }
                snack.show(if (where != null) context.getString(R.string.chat_saved_to, where) else context.getString(R.string.chat_save_failed))
                busy = false
            }
        }) {
            Icon(
                androidx.compose.material.icons.Icons.Default.Download,
                contentDescription = stringResource(R.string.chat_save_to_device),
                tint = if (busy) Color.White.copy(alpha = 0.4f) else Color.White,
            )
        }
        IconButton(onClick = {
            if (busy) return@IconButton
            busy = true
            scope.launch {
                val bytes = bytesProvider()
                val ok = bytes != null && shareMedia(context, bytes, fileName, kind)
                if (!ok) snack.show(context.getString(R.string.chat_share_failed))
                busy = false
            }
        }) {
            Icon(
                androidx.compose.material.icons.Icons.Default.Share,
                contentDescription = stringResource(R.string.chat_share),
                tint = if (busy) Color.White.copy(alpha = 0.4f) else Color.White,
            )
        }
        IconButton(onClick = onDismiss) {
            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.chat_close), tint = Color.White)
        }
    }
}

/** What a failed [openExternally] says, wherever it was asked from. English: callers with a
 *  Context use R.string.chat_no_app_for_file. */
internal const val NO_APP_FOR_FILE = "No app can open this file"

/** Stage the bytes and offer the system's "Open with" chooser. Shared with the artifact viewer.
 *  False when nothing could take it — the caller says so on its own notice line ([NO_APP_FOR_FILE]). */
internal suspend fun openExternally(
    context: android.content.Context,
    bytes: ByteArray,
    fileName: String,
    kind: MediaKind,
): Boolean {
    return runCatching {
        val file = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val dir = java.io.File(context.cacheDir, "media").apply { mkdirs() }
            val safe = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "file" }
            java.io.File(dir, safe).apply { writeBytes(bytes) }
        }
        val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val mime = mediaMimeFor(fileName, kind)
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(android.content.Intent.createChooser(intent, context.getString(R.string.chat_open_with)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun FileChip(
    kind: MediaKind,
    label: String,
    textColor: Color,
    busy: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val icon = when (kind) {
        MediaKind.AUDIO -> "🎵"
        MediaKind.VIDEO -> "🎬"
        MediaKind.IMAGE -> "🖼"
        MediaKind.FILE -> "📎"
    }
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .keryxPressScale(press)
            .clip(RoundedCornerShape(KeryxRadius.field))
            .background(textColor.copy(alpha = 0.08f))
            .then(
                if (onClick != null) Modifier.combinedClickable(
                    interactionSource = press,
                    indication = androidx.compose.material3.ripple(),
                    onClick = { onClick() },
                    onLongClick = onLongClick,
                ) else Modifier
            )
            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.m),
    ) {
        Text(if (busy) "⏳" else icon, fontSize = KeryxType.headline)
        Spacer(modifier = Modifier.width(KeryxSpacing.s))
        Text(
            text = label,
            color = textColor,
            fontSize = KeryxType.bodyLarge,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 220.dp),
        )
    }
}
