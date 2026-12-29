package chat.keryx.app.presentation.pair

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import chat.keryx.app.presentation.ui.components.KeryxMotion
import chat.keryx.app.presentation.ui.components.KeryxPress
import chat.keryx.app.presentation.ui.components.KeryxRadius
import chat.keryx.app.presentation.ui.components.KeryxSpacing
import chat.keryx.app.presentation.ui.components.KeryxType
import chat.keryx.app.presentation.ui.components.RevealedNote
import chat.keryx.app.presentation.ui.components.containerReveal
import chat.keryx.app.presentation.ui.components.drawCornerTicks
import chat.keryx.app.presentation.ui.components.rememberReducedMotion
import chat.keryx.core.pair.PairingLink
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import chat.keryx.app.R

/**
 * Pairing by QR (3.0): the scanner for the code `hermes keryx pair` prints, and the pieces the
 * sign-in forms show around it.
 *
 * The camera is asked for only when Scan is tapped. Frames are decoded on the phone by ZXing
 * (no Google Play services) and dropped as soon as they're read; nothing is stored or sent. The
 * first valid pairing code ends the scan; anything else (another QR, a damaged or forged code)
 * says why and keeps scanning.
 */
@Composable
fun PairScanDialog(onDismiss: () -> Unit, onScanned: (PairingLink) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var granted by remember { mutableStateOf(hasCamera(context)) }
    var asked by remember { mutableStateOf(false) }
    // What the last screenshot said when it wasn't a usable code.
    var pickedNote by remember { mutableStateOf<String?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        asked = true
    }
    // A screenshot of the code (3.0): for `hermes keryx pair` run over SSH on this very phone,
    // or a phone without a camera. The system photo picker: no storage permission.
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            when (val parsed = PairingLink.parse(decodeImage(context, uri))) {
                is PairingLink.Parsed.Ok -> onScanned(parsed.pairing)
                is PairingLink.Parsed.Rejected -> pickedNote =
                    if (parsed.why == PairingLink.NOT_PAIRING) context.getString(R.string.settings_pair_no_code_in_image) else parsed.why
            }
        }
    }
    val pickScreenshot = {
        pick.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }

    // It opens out of the Scan button that was pressed and folds back into it; a drag down puts
    // it away too, following the finger and carrying the fling. Reduced motion: it is simply
    // there and simply goes. This window is the whole screen, so window coordinates are its own.
    val reduced by rememberReducedMotion()
    val from = remember { KeryxPress.pressedBounds() }
    val open = remember { Animatable(if (reduced) 1f else 0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val tall = remember { floatArrayOf(1f) }
    var leaving by remember { mutableStateOf(false) }
    val cornerPx = with(LocalDensity.current) { KeryxRadius.sheet.toPx() }
    val putAwayPx = with(LocalDensity.current) { 120.dp.toPx() }
    LaunchedEffect(Unit) { if (open.value < 1f) open.animateTo(1f, KeryxMotion.settle) }
    val close: () -> Unit = close@{
        if (leaving) return@close
        leaving = true
        scope.launch {
            if (!reduced) open.animateTo(0f, KeryxMotion.leave)
            onDismiss()
        }
    }
    val dragState = rememberDraggableState { dy -> if (!leaving) dragY = (dragY + dy).coerceAtLeast(0f) }
    // The spring home, held so a new drag can stop it: left running, it fought the finger.
    val springBack = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }

    // feel: the camera needs a window over the system bars; it opens from Scan and leaves by a drag
    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false), // feel: see above
    ) {
        val origin = from
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { tall[0] = it.height.toFloat().coerceAtLeast(1f) }
                .graphicsLayer { translationY = dragY }
                .then(
                    if (origin != null && !reduced) {
                        Modifier.containerReveal({ open.value }, origin, { Offset.Zero }, Color.Black, cornerPx)
                    } else {
                        Modifier.graphicsLayer { alpha = open.value.coerceIn(0f, 1f) }
                    },
                )
                .background(Color.Black)
                .draggable(
                    state = dragState,
                    orientation = Orientation.Vertical,
                    enabled = !leaving,
                    onDragStarted = { springBack[0]?.cancel(); springBack[0] = null },
                    onDragStopped = { velocity ->
                        if (dragY > putAwayPx || velocity > putAwayPx * 8f) {
                            leaving = true
                            animate(dragY, tall[0], velocity, KeryxMotion.leave) { v, _ -> dragY = v }
                            onDismiss()
                        } else {
                            springBack[0] = scope.launch {
                                animate(dragY, 0f, velocity, KeryxMotion.settle) { v, _ -> dragY = v }
                            }
                        }
                    },
                ),
        ) {
            when {
                granted -> ScannerBody(onScanned, pickScreenshot, pickedNote, reduced)
                asked -> NoCamera(
                    onRetry = { ask.launch(Manifest.permission.CAMERA) },
                    onPick = pickScreenshot,
                    note = pickedNote,
                    onDismiss = close,
                )
            }
            IconButton(
                onClick = close,
                modifier = Modifier.safeDrawingPadding().padding(8.dp).align(Alignment.TopStart),
            ) {
                Icon(Icons.Filled.Close, contentDescription = "Close the scanner", tint = Color.White)
            }
        }
    }
}

@Composable
private fun ScannerBody(onScanned: (PairingLink) -> Unit, onPick: () -> Unit, pickedNote: String?, reduced: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptics = chat.keryx.app.presentation.ui.components.LocalKeryxHaptics.current
    val accent = MaterialTheme.colorScheme.primary
    val scanned by rememberUpdatedState(onScanned)
    var note by remember { mutableStateOf<String?>(null) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var torch by remember { mutableStateOf(false) }
    // COMPATIBLE (a TextureView): the preview must clip, fade and move with the window as it
    // opens out of Scan and is dragged away; a SurfaceView would sit still behind the motion.
    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    // The frame's corner ticks: they settle onto the window as it opens, then close in on a
    // found code with one stamp beat before the scan hands over.
    val arrive = remember { Animatable(if (reduced) 1f else 0f) }
    val lock = remember { Animatable(0f) }
    val press = remember { Animatable(1f) }
    LaunchedEffect(Unit) { if (arrive.value < 1f) arrive.animateTo(1f, KeryxMotion.settle) }
    val found: (PairingLink) -> Unit = { pairing ->
        haptics.commit()
        if (reduced) scanned(pairing)
        else scope.launch {
            launch { lock.animateTo(1f, KeryxMotion.settle) }
            press.animateTo(0.94f, KeryxMotion.leave)
            launch { press.animateTo(1f, KeryxMotion.settle) }
            delay(STAMP_BEAT_MS)
            scanned(pairing)
        }
    }
    val foundNow by rememberUpdatedState(found)

    DisposableEffect(lifecycleOwner) {
        val executor = Executors.newSingleThreadExecutor()
        val done = AtomicBoolean(false)
        var lastText: String? = null
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
            .also { a ->
                a.setAnalyzer(executor, QrAnalyzer { text ->
                    if (done.get() || text == lastText) return@QrAnalyzer
                    lastText = text
                    when (val parsed = PairingLink.parse(text)) {
                        is PairingLink.Parsed.Ok -> if (done.compareAndSet(false, true)) {
                            ContextCompat.getMainExecutor(context).execute { foundNow(parsed.pairing) }
                        }
                        is PairingLink.Parsed.Rejected ->
                            ContextCompat.getMainExecutor(context).execute { note = parsed.why }
                    }
                })
            }
        val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
        val future = ProcessCameraProvider.getInstance(context)
        // Both the listener and onDispose run on the main thread, so plain flags are enough. A
        // scanner closed before the provider was ready must not bind the camera after the fact,
        // and onDispose must never block the main thread waiting on the provider.
        var disposed = false
        var bound: ProcessCameraProvider? = null
        future.addListener({
            if (disposed) return@addListener
            runCatching {
                val provider = future.get() // done: the listener only runs once it is
                provider.unbind(preview, analysis)
                camera = provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                bound = provider
            }.onFailure { note = context.getString(R.string.settings_pair_camera_failed) }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            disposed = true
            done.set(true)
            bound?.let { p -> runCatching { p.unbind(preview, analysis) } }
            analysis.clearAnalyzer()
            executor.shutdown()
        }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        // The window: everything outside a centred square is dimmed, the square is clear.
        Canvas(
            Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
        ) {
            val side = size.minDimension * 0.68f
            val topLeft = Offset((size.width - side) / 2f, (size.height - side) / 2f - size.height * 0.06f)
            val corner = CornerRadius(KeryxRadius.sheet.toPx())
            drawRect(Color.Black.copy(alpha = 0.62f))
            drawRoundRect(Color.Transparent, topLeft, Size(side, side), corner, blendMode = BlendMode.Clear)
            // A hairline round the window, and crop-mark ticks at its corners: spread wide as it
            // opens, settled on the window, drawn in tight round a code that was read.
            val a = arrive.value
            val l = lock.value
            val window = Rect(topLeft, Size(side, side))
            drawRoundRect(
                Color.White.copy(alpha = 0.28f * a.coerceIn(0f, 1f)), topLeft, Size(side, side), corner,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()),
            )
            val gap = 6.dp.toPx()
            val inset = -gap - side * 0.08f * (1f - a) + (gap + side * 0.06f) * l
            scale(press.value, pivot = window.center) {
                drawCornerTicks(
                    window.deflate(inset),
                    arm = side * 0.12f,
                    color = accent.copy(alpha = a.coerceIn(0f, 1f)),
                    stroke = 2.5.dp.toPx(),
                )
            }
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().safeDrawingPadding().padding(horizontal = 28.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(KeryxSpacing.m),
        ) {
            Text(
                stringResource(R.string.settings_pair_scan),
                color = Color.White,
                fontSize = KeryxType.headline,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                buildCommandHint(),
                color = Color.White.copy(alpha = 0.8f),
                fontSize = KeryxType.body,
                textAlign = TextAlign.Center,
            )
            // Why a code was turned away: revealed in place, never a shake.
            RevealedNote(pickedNote ?: note, reduced) {
                Surface(color = Color.Black.copy(alpha = 0.7f), shape = RoundedCornerShape(KeryxRadius.field)) {
                    Text(
                        it,
                        color = Color(0xFFFFC56B),
                        fontSize = KeryxType.body,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (camera?.cameraInfo?.hasFlashUnit() == true) {
                    TextButton(onClick = {
                        torch = !torch
                        camera?.cameraControl?.enableTorch(torch)
                    }) {
                        Icon(
                            if (torch) Icons.Filled.FlashlightOff else Icons.Filled.FlashlightOn,
                            contentDescription = null,
                            tint = Color.White,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(if (torch) stringResource(R.string.settings_pair_light_off) else stringResource(R.string.settings_pair_light_on), color = Color.White, fontSize = KeryxType.bodyLarge)
                    }
                }
                TextButton(onClick = onPick) {
                    Icon(Icons.Outlined.Image, contentDescription = null, tint = Color.White)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_pair_use_screenshot), color = Color.White, fontSize = KeryxType.bodyLarge)
                }
            }
        }
    }
}

@Composable
private fun buildCommandHint() = stringResource(R.string.settings_pair_camera_hint, PAIR_COMMAND)

/** The gateway-side command; never translated. */
private const val PAIR_COMMAND = "hermes keryx pair"

/** From a code being read to the scan handing over: the corner ticks close in and stamp once. */
private const val STAMP_BEAT_MS = 300L

@Composable
private fun NoCamera(onRetry: () -> Unit, onPick: () -> Unit, note: String?, onDismiss: () -> Unit) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Outlined.QrCodeScanner, contentDescription = null, tint = Color.White, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.settings_pair_camera_why),
            color = Color.White,
            fontSize = KeryxType.bodyLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onRetry) { Text(stringResource(R.string.settings_pair_allow_camera), fontSize = KeryxType.titleLarge) }
        TextButton(onClick = onPick) {
            Text(stringResource(R.string.settings_pair_use_screenshot_code), color = Color.White, fontSize = KeryxType.bodyLarge)
        }
        note?.let {
            Text(it, color = Color(0xFFFFC56B), fontSize = KeryxType.body, textAlign = TextAlign.Center)
        }
        TextButton(onClick = onDismiss) {
            Text(stringResource(R.string.settings_pair_type_instead), color = Color.White, fontSize = KeryxType.bodyLarge)
        }
    }
}

/** One QR read per frame, on the analysis thread. Only the luminance plane is used. */
private class QrAnalyzer(private val onText: (String) -> Unit) : ImageAnalysis.Analyzer {
    override fun analyze(image: ImageProxy) {
        image.use {
            val plane = it.planes[0]
            val buffer = plane.buffer
            val bytes = ByteArray(buffer.remaining()).also { b -> buffer.get(b) }
            QrDecode.luminance(bytes, plane.rowStride, it.width, it.height)?.let(onText)
        }
    }
}

/** A picked screenshot, decoded off the main thread; the bitmap is dropped after the read. */
private suspend fun decodeImage(context: Context, uri: android.net.Uri): String? =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
            // A QR in a screenshot survives halving; a 50 MP photo doesn't need to be held whole.
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2400) sample *= 2
            val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmap = context.contentResolver.openInputStream(uri)?.use {
                android.graphics.BitmapFactory.decodeStream(it, null, opts)
            } ?: return@runCatching null
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val w = bitmap.width
            val h = bitmap.height
            bitmap.recycle()
            QrDecode.argb(pixels, w, h)
        }.getOrNull()
    }

private fun hasCamera(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/** What the gateway lists this phone as: the name the owner gave it, else the model. */
fun phoneName(context: Context): String =
    runCatching { Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) }
        .getOrNull()?.takeIf { it.isNotBlank() } ?: Build.MODEL

/** The way in, on both sign-in forms. */
@Composable
fun ScanPairingButton(enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            Icon(Icons.Outlined.QrCodeScanner, contentDescription = null)
            Spacer(Modifier.width(KeryxSpacing.s))
            Text(stringResource(R.string.settings_pair_scan), fontSize = KeryxType.titleLarge)
        }
        Text(
            stringResource(R.string.settings_pair_from_command, PAIR_COMMAND).let { hint ->
                // The command keeps its monospace wherever the translation puts it.
                val at = hint.indexOf(PAIR_COMMAND)
                androidx.compose.ui.text.buildAnnotatedString {
                    if (at < 0) append(hint) else {
                        append(hint.substring(0, at))
                        withStyle(androidx.compose.ui.text.SpanStyle(fontFamily = FontFamily.Monospace)) { append(PAIR_COMMAND) }
                        append(hint.substring(at + PAIR_COMMAND.length))
                    }
                }
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = KeryxType.caption,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = KeryxSpacing.s),
        )
    }
}

/**
 * What was scanned, before anything connects: the host it will talk to, and a warning when the
 * traffic wouldn't be encrypted. Connecting is still the form's own button.
 */
@Composable
fun PairingBanner(pairing: PairingLink, onCancel: () -> Unit, enabled: Boolean, modifier: Modifier = Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    // The scanned code lands like a stamp: down from a touch above, settling flat. Reduced
    // motion: it is simply there.
    val reduced by rememberReducedMotion()
    val stamp = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) { if (stamp.value < 1f) stamp.animateTo(1f, KeryxMotion.settle) }
    Surface(
        color = accent.copy(alpha = 0.08f),
        shape = RoundedCornerShape(KeryxRadius.card),
        modifier = modifier
            .graphicsLayer {
                val e = stamp.value
                alpha = e.coerceIn(0f, 1f)
                val k = 1.04f - 0.04f * e
                scaleX = k
                scaleY = k
            }
            .fillMaxWidth()
            .border(BorderStroke(1.dp, accent.copy(alpha = 0.35f)), RoundedCornerShape(KeryxRadius.card)),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.QrCodeScanner, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(KeryxSpacing.s))
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.settings_pair_pairing_with, pairing.name),
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = KeryxType.title,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        pairing.host,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = KeryxType.caption,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                TextButton(onClick = onCancel, enabled = enabled) { Text(stringResource(R.string.mk_cancel), fontSize = KeryxType.body) }
            }
            if (pairing.unencrypted) {
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.Top) {
                    Icon(
                        Icons.Outlined.WarningAmber, contentDescription = null,
                        tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.settings_pair_unencrypted),
                        color = MaterialTheme.colorScheme.error,
                        fontSize = KeryxType.caption,
                    )
                }
            }
            Text(
                stringResource(R.string.settings_pair_sign_in_next),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = KeryxType.caption,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}
