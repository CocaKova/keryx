package chat.keryx.app.presentation.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import chat.keryx.app.R
import chat.keryx.app.presentation.model3d.LocalModelViewer
import chat.keryx.app.presentation.model3d.MeshScene
import chat.keryx.app.presentation.model3d.ModelFacts
import chat.keryx.app.presentation.model3d.ModelOpening
import chat.keryx.app.presentation.model3d.ModelPreview
import chat.keryx.app.presentation.model3d.ModelThumbs
import chat.keryx.core.model.MediaKind
import chat.keryx.core.model.OutputKind
import chat.keryx.core.model.TurnOutput
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.io.File

/**
 * How the outputs row reaches the files a turn wrote (3.2): their size on the host, and a copy
 * on the phone. Provided by the chat screen; null in previews, where the row draws nothing.
 */
interface OutputAccess {
    suspend fun size(output: TurnOutput): Long?
    suspend fun file(output: TurnOutput, maxBytes: Long): File?

    /** What [size] said before, without asking again: the size, -1 for "not there", null when never asked. */
    fun peek(output: TurnOutput): Long? = null
}

/**
 * True once any of [outputs] is confirmed on the host. A row whose files were never written (or
 * are gone) never shows; one already confirmed shows on the first frame, scrolled back to or not.
 */
@Composable
fun rememberAnyOutputPresent(outputs: List<TurnOutput>): Boolean {
    val access = LocalOutputAccess.current ?: return false
    val known = outputs.any { (access.peek(it) ?: -1L) >= 0L }
    if (known) return true
    val key = outputs.joinToString("|") { it.toolId + it.path }
    val present by produceState(initialValue = false, key) {
        // A "no" can be a host not reached yet (the chat opened before the connection was up):
        // ask again a little later, twice, before taking it as the answer while this row shows.
        for (wait in PRESENCE_RETRY_MS) {
            if (wait > 0) kotlinx.coroutines.delay(wait)
            value = coroutineScope { outputs.map { o -> async { access.size(o) != null } }.awaitAll().any { it } }
            if (value) break
        }
    }
    return present
}

/** When a row whose files weren't found asks again (past the host's short-lived "no"). */
private val PRESENCE_RETRY_MS = longArrayOf(0L, 25_000L, 60_000L)

val LocalOutputAccess = staticCompositionLocalOf<OutputAccess?> { null }

/** What the chat fetches by itself to draw; past these a card offers the file on a tap. */
private const val INLINE_IMAGE_MAX = 24L shl 20
private const val INLINE_MEDIA_MAX = 24L shl 20
private const val MODEL_MAX = 160L shl 20
private const val FILE_MAX = 64L shl 20
private const val TAP_MEDIA_MAX = 1L shl 30
private const val SHOWN_MAX = 8

/**
 * The files a turn made, at the end of the turn (3.2): what the agent rendered, printed, sang
 * or built, without anyone asking it to send them. Under the final reply rather than inside the
 * tool steps, because that is where the turn hands things over — the same place a `MEDIA:` file
 * lands — and the steps are folded away by the time anyone looks.
 *
 * Nothing is drawn for a file until the host confirms it is there: a path a script printed but
 * never wrote costs nothing, and a file deleted since is simply gone from the row. Print files
 * come first (they are the deliverable), then pictures (several form one stack), sound and
 * video, pages and documents.
 */
@Composable
fun TurnOutputsRow(outputs: List<TurnOutput>, textColor: Color, roomId: String?) {
    val access = LocalOutputAccess.current ?: return
    val key = outputs.joinToString("|") { it.toolId + it.path }
    // Known sizes draw on the first frame; only a row with unknowns waits for the host.
    val peeked = remember(key) {
        outputs.map { o -> access.peek(o) }.takeIf { all -> all.none { it == null } }
            ?.let { sizes -> outputs.zip(sizes).filter { (_, n) -> n!! >= 0 }.map { (o, n) -> o to n!! } }
    }
    val present by produceState(initialValue = peeked, key) {
        if (peeked != null) return@produceState
        value = coroutineScope {
            outputs.map { o -> async { access.size(o)?.let { o to it } } }.awaitAll().filterNotNull()
        }
    }
    // A row the host only just confirmed is revealed in place; one known on the first frame
    // (scrolled back to) is simply there, so the transcript never re-animates on a scroll.
    val visibility = remember(key) { MutableTransitionState(!peeked.isNullOrEmpty()) }
    visibility.targetState = !present.isNullOrEmpty()
    val reduced by rememberReducedMotion()
    AnimatedVisibility(
        visibleState = visibility,
        enter = if (reduced) EnterTransition.None else keryxReveal(),
        exit = if (reduced) ExitTransition.None else keryxConceal(),
    ) {
        val found = present
        if (!found.isNullOrEmpty()) OutputsColumn(found, textColor, roomId, access)
    }
}

@Composable
private fun OutputsColumn(found: List<Pair<TurnOutput, Long>>, textColor: Color, roomId: String?, access: OutputAccess) {
    val ordered = found.sortedBy { (o, _) -> ORDER.indexOf(o.kind) }
    val shown = ordered.take(SHOWN_MAX)
    val pictures = shown.filter { (o, size) -> o.kind == OutputKind.IMAGE && size <= INLINE_IMAGE_MAX }
    Column(verticalArrangement = Arrangement.spacedBy(KeryxSpacing.s)) {
        var picturesDrawn = false
        for ((o, size) in shown) {
            if (o in pictures.map { it.first }) {
                if (picturesDrawn) continue
                picturesDrawn = true
                Pictures(pictures.map { it.first }, textColor, access)
                continue
            }
            OutputItem(o, size, textColor, roomId, access)
        }
        if (ordered.size > shown.size) {
            Text(
                stringResource(R.string.outputs32_more, ordered.size - shown.size),
                color = textColor.copy(alpha = 0.6f),
                fontSize = KeryxType.caption,
            )
        }
    }
}

private val ORDER = listOf(
    OutputKind.MODEL, OutputKind.IMAGE, OutputKind.VECTOR, OutputKind.VIDEO, OutputKind.AUDIO, OutputKind.PAGE, OutputKind.PDF,
)

private fun loadKey(o: TurnOutput) = "out:" + o.toolId + ":" + o.path

private suspend fun bytesOf(access: OutputAccess, o: TurnOutput, max: Long): ByteArray? =
    access.file(o, max)?.let { f ->
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { f.readBytes() }.getOrNull() }
    }

/** One picture as a bubble picture; several as the chat's photo stack. */
@Composable
private fun Pictures(pictures: List<TurnOutput>, textColor: Color, access: OutputAccess) {
    if (pictures.size == 1) {
        val o = pictures.single()
        MessageMedia(loadKey(o), MediaKind.IMAGE, o.name, textColor, loader = { bytesOf(access, o, INLINE_IMAGE_MAX) })
        return
    }
    val byId = remember(pictures) { pictures.associateBy(::loadKey) }
    val album = remember(pictures) {
        ChatRenderItem.Album(
            pictures.map { o ->
                chat.keryx.core.model.Message(
                    id = loadKey(o), roomId = "", sender = chat.keryx.core.model.SenderType.HERMES, content = "",
                    timestamp = 0L, mediaKind = MediaKind.IMAGE, fileName = o.name,
                )
            },
        )
    }
    PhotoStack(album = album, load = { m -> byId[m.id]?.let { bytesOf(access, it, INLINE_IMAGE_MAX) } })
}

@Composable
private fun OutputItem(o: TurnOutput, size: Long, textColor: Color, roomId: String?, access: OutputAccess) {
    when (o.kind) {
        OutputKind.MODEL -> if (size <= MODEL_MAX) ModelCard(o, size, textColor, access) else BigFileCard(o, size, textColor, null)
        OutputKind.VIDEO, OutputKind.AUDIO -> {
            val kind = if (o.kind == OutputKind.VIDEO) MediaKind.VIDEO else MediaKind.AUDIO
            if (size <= INLINE_MEDIA_MAX) {
                MessageMedia(loadKey(o), kind, o.name, textColor, loader = { bytesOf(access, o, INLINE_MEDIA_MAX) })
            } else {
                BigFileCard(o, size, textColor, access)
            }
        }
        // A page, or a drawing as text: the page viewer reads it off the host by its path.
        OutputKind.PAGE, OutputKind.VECTOR -> {
            val opener = chat.keryx.app.presentation.artifact.LocalArtifactOpener.current
            chat.keryx.app.presentation.artifact.ArtifactCard(name = o.name, textColor = textColor) {
                opener?.open(chat.keryx.app.presentation.artifact.ArtifactRef(path = o.path, name = o.name, roomId = roomId))
            }
        }
        OutputKind.IMAGE -> BigFileCard(o, size, textColor, null)
        OutputKind.PDF -> if (size <= FILE_MAX) {
            MessageMedia(loadKey(o), MediaKind.FILE, o.name, textColor, loader = { bytesOf(access, o, FILE_MAX) })
        } else {
            BigFileCard(o, size, textColor, null)
        }
    }
}

/**
 * A print file: its picture, drawn once off-screen and kept, and the three facts a printer
 * person wants first — how big, how fine, how heavy a file. Tap to turn it in 3D.
 */
@Composable
private fun ModelCard(o: TurnOutput, size: Long, textColor: Color, access: OutputAccess) {
    val context = LocalContext.current
    val viewer = LocalModelViewer.current
    val origin = remember { OriginTracker() }
    // null while working; a preview with no picture when the file couldn't be drawn.
    val loaded by produceState<Pair<File, ModelPreview?>?>(initialValue = null, o.toolId, o.path) {
        val file = access.file(o, MODEL_MAX)
        value = file?.let { it to ModelThumbs.preview(it) }
    }
    val file = loaded?.first
    val preview = loaded?.second
    val facts = preview?.facts?.let { factsLine(context, it) } ?: android.text.format.Formatter.formatShortFileSize(context, size)
    val cardShape = RoundedCornerShape(KeryxRadius.card)
    val label = stringResource(R.string.outputs32_model_cd, o.name)
    Column(
        Modifier
            .widthIn(max = 280.dp)
            .then(origin.modifier())
            .mediaPressable(cardShape, enabled = file != null && preview != null && viewer != null) {
                if (file != null && preview != null && viewer != null) {
                    viewer.show(ModelOpening(file, o.name, facts, preview.thumb, origin.rect))
                }
            }
            .border(1.dp, textColor.copy(alpha = 0.12f), cardShape)
            .semantics { contentDescription = label },
    ) {
        val studio = remember {
            Brush.verticalGradient(
                listOf(
                    Color(MeshScene.BG_TOP[0], MeshScene.BG_TOP[1], MeshScene.BG_TOP[2]),
                    Color(MeshScene.BG_BOTTOM[0], MeshScene.BG_BOTTOM[1], MeshScene.BG_BOTTOM[2]),
                ),
            )
        }
        Box(
            Modifier.fillMaxWidth().aspectRatio(ModelThumbs.THUMB_W / ModelThumbs.THUMB_H.toFloat()).background(studio),
            contentAlignment = Alignment.Center,
        ) {
            val thumb = preview?.thumb
            // The drawing fades up over the set as it lands, instead of switching on.
            val thumbIn by rememberArrival(o.toolId + o.path, alreadyThere = false, arrived = thumb != null)
            if (thumb != null) {
                val image = remember(thumb) { thumb.asImageBitmap() }
                Image(
                    image,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().graphicsLayer { alpha = thumbIn },
                )
            } else if (loaded == null) {
                // Being read and drawn: the set breathes until the model is on it.
                val breath = breathingAlphaState(active = true, low = 0.25f)
                Box(
                    Modifier
                        .size(KeryxSpacing.xxl)
                        .graphicsLayer { alpha = breath.value }
                        .clip(RoundedCornerShape(KeryxRadius.chip))
                        .background(Color.White.copy(alpha = 0.22f)),
                )
            } else if (preview == null) {
                Text(stringResource(R.string.outputs32_model_unreadable), color = Color.White.copy(alpha = 0.7f), fontSize = KeryxType.caption)
            }
        }
        Column(Modifier.padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s)) {
            Text(o.name, color = textColor, fontSize = KeryxType.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(facts, color = textColor.copy(alpha = 0.6f), fontSize = KeryxType.micro, maxLines = 2)
        }
    }
}

/** "101.4 × 48.6 × 62.0 mm · 1,264 triangles · 90 kB", in the phone's own number style. */
private fun factsLine(context: android.content.Context, f: ModelFacts): String {
    val nf = java.text.NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1; minimumFractionDigits = 1 }
    val count = java.text.NumberFormat.getIntegerInstance().format(f.triangles)
    val dims = "${nf.format(f.w)} × ${nf.format(f.d)} × ${nf.format(f.h)} mm"
    val tris = context.getString(R.string.outputs32_triangles, count)
    return "$dims · $tris · " + android.text.format.Formatter.formatShortFileSize(context, f.bytes)
}

/**
 * A file too big to fetch on sight: its name and size, and — for sound and video — a tap that
 * streams it to the phone (never into memory) and plays it here. [access] null = nothing to do
 * on a tap; the card only says the file is there.
 */
@Composable
private fun BigFileCard(o: TurnOutput, size: Long, textColor: Color, access: OutputAccess?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var fetching by remember { mutableStateOf(false) }
    val viewer = LocalPhotoViewer.current
    val origin = remember { OriginTracker() }
    val sizeText = android.text.format.Formatter.formatShortFileSize(context, size)
    val action = when {
        fetching -> stringResource(R.string.outputs32_fetching)
        access != null -> stringResource(R.string.outputs32_tap_to_play)
        else -> stringResource(R.string.outputs32_too_big)
    }
    val shape = RoundedCornerShape(KeryxRadius.card)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .widthIn(max = 280.dp)
            .then(origin.modifier())
            .mediaPressable(shape, enabled = access != null && !fetching) {
                val a = access ?: return@mediaPressable
                fetching = true
                scope.launch {
                    val f = a.file(o, TAP_MEDIA_MAX)
                    fetching = false
                    // 3.2: it plays in the app's viewer, grown out of this card and dragged back into it.
                    if (f != null) {
                        viewer?.show(
                            listOf(
                                ViewerPhoto(
                                    key = loadKey(o),
                                    fileName = o.name,
                                    loader = {
                                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                            runCatching { f.readBytes() }.getOrNull()
                                        }
                                    },
                                    video = f,
                                ),
                            ),
                            0,
                            origin.rect,
                        )
                    }
                }
            }
            .clip(shape)
            .background(textColor.copy(alpha = 0.08f))
            .border(1.dp, textColor.copy(alpha = 0.14f), shape)
            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.m),
    ) {
        Icon(
            if (o.kind == OutputKind.VIDEO || o.kind == OutputKind.AUDIO) KeryxGlyphs.Play else KeryxGlyphs.FileClip,
            contentDescription = null,
            tint = textColor.copy(alpha = if (fetching) 0.4f else 0.9f),
            modifier = Modifier.size(KeryxSpacing.xl),
        )
        Spacer(Modifier.width(KeryxSpacing.m))
        Column(Modifier.weight(1f, fill = false)) {
            Text(o.name, color = textColor, fontSize = KeryxType.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(1.dp))
            Text("$sizeText · $action", color = textColor.copy(alpha = 0.6f), fontSize = KeryxType.micro, maxLines = 1)
        }
    }
}
