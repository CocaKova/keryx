package chat.keryx.app.presentation.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import chat.keryx.app.R
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.core.model.BotProfile
import chat.keryx.core.model.DotFace
import chat.keryx.core.model.DotFaces
import chat.keryx.core.model.PetEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAB_MASCOT = "mascot"
private const val TAB_PET = "pet"
private const val TAB_PHOTO = "photo"

/**
 * Change how a bot looks (3.1): a dot mascot built here, a pet from the gateway's gallery, or a
 * photo. Whatever is picked becomes the profile's avatar too, so the desktop and every other
 * client show the same face; a mascot also keeps its spec, so Keryx can draw it alive.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun BotLookSheet(bot: BotProfile, viewModel: ChatViewModel, onDismiss: () -> Unit) {
    val light = botLightFor(bot.name, bot.label, bot.isDefault)
    val start = remember(bot.name) { viewModel.bots.chosenFace(bot) ?: DotFaces.forName(bot.name) }
    var tab by rememberSaveable { mutableStateOf(TAB_MASCOT) }
    var seed by rememberSaveable { mutableIntStateOf(start.seed) }
    var body by rememberSaveable { mutableStateOf(start.body) }
    var eyes by rememberSaveable { mutableStateOf(start.eyes) }
    var color by rememberSaveable { mutableStateOf(start.color) }
    var rolls by rememberSaveable { mutableIntStateOf(0) }
    var pet by remember { mutableStateOf<PetEntry?>(null) }
    var photo by remember { mutableStateOf<ByteArray?>(null) }
    var tryWorking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val face = DotFace(seed, body, eyes, color)
    val reducedLook by rememberReducedMotion()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) { squarePhoto(context, uri) }
            if (bytes == null) error = context.getString(R.string.look_photo_failed) else { photo = bytes; error = null }
        }
    }

    KeryxSheet(onDismiss = onDismiss, title = stringResource(R.string.look_title, bot.label)) {
        Column(Modifier.padding(horizontal = KeryxSpacing.gutter).padding(bottom = KeryxSpacing.xl)) {
            // The preview: what the drawer and the chats will show.
            Box(Modifier.fillMaxWidth().padding(vertical = KeryxSpacing.s), contentAlignment = Alignment.Center) {
                when (tab) {
                    // A changed look rebuilds the face rather than cutting to it (FEEL "Bots"): the
                    // old face lets go on the leave spring as the new one settles in from a little
                    // smaller. Reduce motion swaps it in place.
                    TAB_MASCOT -> androidx.compose.animation.AnimatedContent(
                        targetState = face,
                        transitionSpec = {
                            if (reducedLook) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                            else (keryxPop() togetherWith keryxVanish()).using(androidx.compose.animation.SizeTransform(clip = false))
                        },
                        contentAlignment = Alignment.Center,
                        label = "lookFace",
                    ) { shown ->
                        DotMascot(
                            face = shown, accent = light.accent, size = 112.dp,
                            mood = if (tryWorking) MascotMood.WORKING else MascotMood.IDLE,
                            label = stringResource(R.string.look_preview),
                        )
                    }
                    TAB_PET -> PictureDisc(pet?.let { p -> rememberPetThumb(viewModel, p) }, 112.dp, light.accent)
                    else -> PictureDisc(photo, 112.dp, light.accent)
                }
            }
            if (tab == TAB_MASCOT) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    LookChip(stringResource(R.string.look_try_working), tryWorking) { tryWorking = !tryWorking }
                }
            }
            Spacer(Modifier.height(KeryxSpacing.s))
            KeryxSegmented(
                options = listOf(
                    TAB_MASCOT to stringResource(R.string.look_tab_mascot),
                    TAB_PET to stringResource(R.string.look_tab_pet),
                    TAB_PHOTO to stringResource(R.string.look_tab_photo),
                ),
                selected = tab,
                onSelect = { tab = it; error = null },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            when (tab) {
                TAB_MASCOT -> {
                    KeryxSectionHeader(stringResource(R.string.look_body))
                    Spacer(Modifier.height(KeryxSpacing.s))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DotFace.Body.entries.forEach { b ->
                            OptionFace(DotFace(seed, b, eyes, color), light.accent, b == body, bodyLabel(b)) { body = b }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    KeryxSectionHeader(stringResource(R.string.look_eyes))
                    Spacer(Modifier.height(KeryxSpacing.s))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DotFace.Eyes.entries.forEach { e ->
                            OptionFace(DotFace(seed, body, e, color), light.accent, e == eyes, eyesLabel(e)) { eyes = e }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    KeryxSectionHeader(stringResource(R.string.look_color))
                    Spacer(Modifier.height(KeryxSpacing.s))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Swatch(light.accent, color == null, stringResource(R.string.look_color_light)) { color = null }
                        DotFaces.SWATCHES.forEach { hex ->
                            Swatch(dotFaceColor(hex) ?: light.accent, color == hex, hex) { color = hex }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { rolls++; seed = DotFaces.reroll(face, rolls).seed }) { Text(stringResource(R.string.look_shuffle)) }
                        OutlinedButton(onClick = {
                            rolls++
                            val r = kotlin.random.Random(seed xor rolls * 104729)
                            seed = r.nextInt(Int.MAX_VALUE)
                            body = DotFace.Body.entries.random(r)
                            eyes = DotFace.Eyes.entries.random(r)
                            color = (listOf<String?>(null) + DotFaces.SWATCHES).random(r)
                        }) { Text(stringResource(R.string.look_surprise)) }
                    }
                }
                TAB_PET -> PetPicker(viewModel, pet) { pet = it; error = null }
                else -> {
                    Text(
                        stringResource(R.string.look_photo_hint),
                        fontSize = KeryxType.caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                        Text(stringResource(if (photo == null) R.string.look_photo_choose else R.string.look_photo_change))
                    }
                }
            }
            Text(
                stringResource(R.string.look_shared_note),
                fontSize = KeryxType.micro,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp),
            )
            error?.let {
                Spacer(Modifier.height(KeryxSpacing.s))
                Text(it, color = KeryxStatus.bad, fontSize = KeryxType.caption)
            }
            Spacer(Modifier.height(KeryxSpacing.s))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = !busy, onClick = {
                    busy = true; error = null
                    viewModel.bots.resetLook(bot) { err -> busy = false; if (err != null) error = err else onDismiss() }
                }) { Text(stringResource(R.string.look_reset)) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.mk_cancel)) }
                val ready = when (tab) { TAB_PET -> pet != null; TAB_PHOTO -> photo != null; else -> true }
                TextButton(enabled = !busy && ready, onClick = {
                    busy = true; error = null
                    val done: (String?) -> Unit = { err -> busy = false; if (err != null) error = err else onDismiss() }
                    scope.launch {
                        when (tab) {
                            TAB_MASCOT -> {
                                val png = withContext(Dispatchers.Default) { renderDotFacePng(face, light.accent) }
                                viewModel.bots.saveFace(bot, face, png, done)
                            }
                            TAB_PET -> {
                                val bytes = pet?.let { viewModel.bots.petThumb(it) }
                                if (bytes == null) done(context.getString(R.string.look_pet_failed)) else viewModel.bots.savePicture(bot, bytes, done)
                            }
                            else -> photo?.let { viewModel.bots.savePicture(bot, it, done) }
                        }
                    }
                }) { Text(stringResource(if (busy) R.string.agent_saving else R.string.agent_save)) }
            }
        }
    }
}

@Composable
private fun bodyLabel(b: DotFace.Body): String = stringResource(
    when (b) {
        DotFace.Body.PEBBLE -> R.string.look_body_pebble
        DotFace.Body.TALL -> R.string.look_body_tall
        DotFace.Body.WIDE -> R.string.look_body_wide
        DotFace.Body.EARS -> R.string.look_body_ears
        DotFace.Body.SPROUT -> R.string.look_body_sprout
        DotFace.Body.GHOST -> R.string.look_body_ghost
        DotFace.Body.CLOUD -> R.string.look_body_cloud
        DotFace.Body.CROWN -> R.string.look_body_crown
    },
)

@Composable
private fun eyesLabel(e: DotFace.Eyes): String = stringResource(
    when (e) {
        DotFace.Eyes.DOTS -> R.string.look_eyes_dots
        DotFace.Eyes.RINGS -> R.string.look_eyes_rings
        DotFace.Eyes.WIDE -> R.string.look_eyes_wide
        DotFace.Eyes.SLEEPY -> R.string.look_eyes_sleepy
        DotFace.Eyes.ONE -> R.string.look_eyes_one
        DotFace.Eyes.SPARKLE -> R.string.look_eyes_sparkle
    },
)

/** One choice in a row of faces: a still face (a row of live ones would be a dozen animations). */
@Composable
private fun OptionFace(face: DotFace, accent: Color, selected: Boolean, label: String, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(60.dp)
            .clip(RoundedCornerShape(KeryxRadius.chip))
            .clickable(role = Role.RadioButton, onClickLabel = label, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(vertical = KeryxSpacing.xs),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(50.dp)
                .keryxSelectPop(selected)
                .border(if (selected) 2.dp else 1.dp, if (selected) accent else accent.copy(alpha = 0.25f), CircleShape),
        ) { DotMascot(face, accent, 44.dp, animate = false) }
        Text(
            label, fontSize = KeryxType.micro, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun Swatch(c: Color, selected: Boolean, label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(36.dp)
            .keryxSelectPop(selected)
            .clip(CircleShape)
            .background(c)
            .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.onSurface else c.copy(alpha = 0.5f), CircleShape)
            .clickable(role = Role.RadioButton, onClickLabel = label, onClick = onClick)
            .semantics { this.selected = selected; contentDescription = label },
    )
}

@Composable
private fun LookChip(text: String, on: Boolean, onClick: () -> Unit) {
    Text(
        text,
        fontSize = KeryxType.caption,
        color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(KeryxRadius.chip))
            .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .clickable(role = Role.Switch, onClick = onClick)
            .semantics { this.selected = on }
            .padding(horizontal = 12.dp, vertical = KeryxSpacing.s),
    )
}

@Composable
private fun PictureDisc(bytes: ByteArray?, size: Dp, accent: Color) {
    val bmp = remember(bytes) { bytes?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() } }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(size).clip(CircleShape).background(accent.copy(alpha = 0.14f)).border(1.dp, accent.copy(alpha = 0.4f), CircleShape),
    ) {
        if (bmp != null) Image(bmp.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Text("?", color = accent, fontSize = KeryxType.title)
    }
}

@Composable
private fun rememberPetThumb(viewModel: ChatViewModel, pet: PetEntry): ByteArray? {
    val bytes by produceState<ByteArray?>(null, pet.slug) { value = viewModel.bots.petThumb(pet) }
    return bytes
}

/** The gateway's pet gallery: pets installed here first, then the hand-picked ones, searchable. */
@Composable
private fun PetPicker(viewModel: ChatViewModel, chosen: PetEntry?, onPick: (PetEntry) -> Unit) {
    val gallery by produceState<Result<List<PetEntry>>?>(null) { value = viewModel.bots.petGallery() }
    var query by rememberSaveable { mutableStateOf("") }
    when {
        gallery == null -> Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        gallery!!.isFailure || gallery!!.getOrNull().isNullOrEmpty() -> Text(
            stringResource(R.string.look_pets_none),
            fontSize = KeryxType.caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        else -> {
            val all = gallery!!.getOrNull().orEmpty()
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.look_pets_search, all.size)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            val shown = remember(all, query) {
                val q = query.trim().lowercase()
                (if (q.isEmpty()) all else all.filter { q in it.displayName.lowercase() || q in it.slug }).take(120)
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(76.dp),
                horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
                verticalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
                modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp),
            ) {
                items(shown, key = { it.slug }) { p ->
                    val sel = chosen?.slug == p.slug
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(KeryxRadius.chip))
                            .border(if (sel) 2.dp else 0.dp, if (sel) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(KeryxRadius.chip))
                            .clickable(role = Role.RadioButton, onClickLabel = p.displayName) { onPick(p) }
                            .semantics { selected = sel }
                            .padding(4.dp),
                    ) {
                        val thumb = rememberPetThumb(viewModel, p)
                        val bmp = remember(thumb) { thumb?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() } }
                        Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
                            if (bmp != null) Image(bmp.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                            else CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 1.5.dp)
                        }
                        Text(p.displayName, fontSize = KeryxType.micro, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

/**
 * A picked photo, centre-cropped square and scaled to 512 px as JPEG — far under the gateway's
 * 2 MB cap and big enough for any client's avatar. Honours the photo's EXIF rotation.
 */
private fun squarePhoto(context: android.content.Context, uri: android.net.Uri): ByteArray? = runCatching {
    val src = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return null
    val rotation = context.contentResolver.openInputStream(uri)?.use {
        when (android.media.ExifInterface(it).getAttributeInt(
            android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL,
        )) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
    } ?: 0f
    val side = minOf(src.width, src.height)
    val m = android.graphics.Matrix().apply { postRotate(rotation); val k = 512f / side; postScale(k, k) }
    val sq = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side, m, true)
    java.io.ByteArrayOutputStream().also { sq.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
}.getOrNull()
