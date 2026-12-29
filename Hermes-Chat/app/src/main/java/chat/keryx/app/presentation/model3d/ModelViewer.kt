package chat.keryx.app.presentation.model3d

import android.graphics.Bitmap
import android.opengl.GLSurfaceView
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.exponentialDecay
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.viewinterop.AndroidView
import chat.keryx.app.presentation.ui.components.KeryxMotion
import chat.keryx.app.presentation.ui.components.KeryxSpacing
import chat.keryx.app.presentation.ui.components.KeryxType
import chat.keryx.app.presentation.ui.components.LocalKeryxHaptics
import chat.keryx.app.presentation.ui.components.MediaActionBar
import chat.keryx.app.presentation.ui.components.rememberReducedMotion
import chat.keryx.core.mesh.Mesh3D
import chat.keryx.core.model.MediaKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.io.File
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.min

/** A model to look at: the file on the phone, what to call it, what the card said, its picture. */
class ModelOpening(
    val file: File,
    val name: String,
    val facts: String,
    val thumb: Bitmap?,
    /** Where the card sits in the window; the viewer grows out of it and goes back into it. */
    val origin: Rect?,
)

/**
 * The app's one 3D viewer (3.2), hosted at the root like the photo viewer: a model grows out
 * of its card, turns under a finger, pinches closer, and goes back by a drag down on its
 * title, a back swipe, or ✕. A double tap puts the camera back.
 */
@Stable
class ModelViewerState {
    internal var opening by mutableStateOf<ModelOpening?>(null)
        private set

    fun show(opening: ModelOpening) { this.opening = opening }
    internal fun closed() { opening = null }
}

val LocalModelViewer = compositionLocalOf<ModelViewerState?> { null }

@Composable
fun ModelViewerLayer(state: ModelViewerState) {
    val opening = state.opening ?: return
    val reduced by rememberReducedMotion()
    val scope = rememberCoroutineScope()
    val haptics = LocalKeryxHaptics.current
    val presence = remember(opening) { Animatable(0f) }
    val dragY = remember(opening) { Animatable(0f) }
    var backProgress by remember(opening) { mutableFloatStateOf(0f) }
    var hostAt by remember { mutableStateOf(Offset.Zero) }
    var mesh by remember(opening) { mutableStateOf<Mesh3D?>(null) }
    var failed by remember(opening) { mutableStateOf(false) }
    var leaving by remember(opening) { mutableStateOf(false) }

    // The camera. Compose owns it; the GL view only draws what it is told, when it is told.
    val yaw = remember(opening) { Animatable(Orbit.DEFAULT_YAW) }
    val pitch = remember(opening) { Animatable(Orbit.DEFAULT_PITCH) }
    val zoom = remember(opening) { Animatable(1f) }
    val renderer = remember(opening) { ViewerRenderer() }
    var glView by remember(opening) { mutableStateOf<GLSurfaceView?>(null) }
    fun redraw() {
        renderer.orbit = Orbit(yaw.value, pitch.value.coerceIn(Orbit.MIN_PITCH, Orbit.MAX_PITCH), zoom.value)
        glView?.requestRender()
    }

    LaunchedEffect(opening) {
        if (reduced) presence.snapTo(1f) else presence.animateTo(1f, KeryxMotion.settle)
    }
    LaunchedEffect(opening) {
        mesh = runCatching { ModelThumbs.mesh(opening.file) }.getOrNull()
        failed = mesh == null
    }
    // Once the model is on screen: a short turn to say "this moves", then still. Once per
    // opening; reduced motion skips it.
    var spun by remember(opening) { mutableStateOf(false) }
    LaunchedEffect(glView, mesh) {
        val m = mesh ?: return@LaunchedEffect
        if (glView == null) return@LaunchedEffect
        renderer.mesh = m
        redraw()
        if (!reduced && !spun) {
            spun = true
            yaw.animateTo(yaw.value + 40f, KeryxMotion.settle) { redraw() }
        }
    }

    fun dismiss() {
        if (leaving) return
        leaving = true
        scope.launch {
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

    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { hostAt = it.positionInWindow() }) {
        val heightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val dismissPx = with(LocalDensity.current) { 110.dp.toPx() }
        val away = { min(1f, abs(dragY.value) / (heightPx * 0.55f)) + backProgress * 0.6f }
        // The live surface comes in once the card has finished growing, and goes before it shrinks
        // back: a SurfaceView can't be scaled with the rest, so the card's picture does that part.
        val live = mesh != null && presence.value > 0.98f && !leaving && dragY.value == 0f && backProgress == 0f

        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = (presence.value * (1f - away())).coerceIn(0f, 1f) }
                .background(Color(0xFF16181C)),
        )

        val grow = Modifier.graphicsLayer {
            val p = presence.value
            val o = opening.origin
            val shrink = 1f - 0.22f * away()
            translationY = dragY.value
            if (o != null) {
                val s = lerp((o.width / widthPx).coerceIn(0.05f, 1f), 1f, p) * shrink
                scaleX = s; scaleY = s
                translationX = lerp(o.center.x - hostAt.x - widthPx / 2f, 0f, p)
                translationY += lerp(o.center.y - hostAt.y - heightPx / 2f, 0f, p)
            } else {
                val s = lerp(0.9f, 1f, p) * shrink
                scaleX = s; scaleY = s
                alpha = p
            }
            transformOrigin = TransformOrigin.Center
        }
        opening.thumb?.let { b ->
            val image = remember(b) { b.asImageBitmap() }
            Image(image, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().then(grow))
        }

        if (live) {
            AndroidView(
                factory = { ctx ->
                    // The mesh goes in before the first frame, so the surface never shows an empty set.
                    renderer.mesh = mesh
                    GLSurfaceView(ctx).apply {
                        setEGLContextClientVersion(2)
                        setEGLConfigChooser(MultisampleChooser())
                        setRenderer(renderer)
                        renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
                        glView = this
                    }
                },
                onRelease = { v -> v.queueEvent { renderer.release() }; glView = null },
                modifier = Modifier.fillMaxSize(),
            )
            // Over the surface: one finger turns, two pinch, a double tap goes back to the start.
            var flinging by remember { mutableStateOf<Job?>(null) }
            val density = LocalDensity.current.density
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(opening) {
                        detectTapGestures(onDoubleTap = {
                            haptics.press()
                            flinging?.cancel()
                            scope.launch {
                                coroutineScope {
                                    launch { yaw.animateTo(Orbit.DEFAULT_YAW, KeryxMotion.glide) { redraw() } }
                                    launch { pitch.animateTo(Orbit.DEFAULT_PITCH, KeryxMotion.glide) { redraw() } }
                                    launch { zoom.animateTo(1f, KeryxMotion.glide) { redraw() } }
                                }
                            }
                        })
                    }
                    .pointerInput(opening) {
                        // Degrees per pixel: a full swipe across the phone is about a half turn.
                        val perPx = 0.36f / density
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            flinging?.cancel()
                            val tracker = VelocityTracker()
                            tracker.addPosition(down.uptimeMillis, down.position)
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break
                                if (pressed.size >= 2) {
                                    val z = event.calculateZoom()
                                    if (z != 1f) scope.launch {
                                        zoom.snapTo((zoom.value * z).coerceIn(Orbit.MIN_ZOOM, Orbit.MAX_ZOOM)); redraw()
                                    }
                                    event.changes.forEach { it.consume() }
                                } else {
                                    val pan = event.calculatePan()
                                    val c = pressed.first()
                                    tracker.addPosition(c.uptimeMillis, c.position)
                                    if (pan != Offset.Zero && c.positionChange() != Offset.Zero) {
                                        scope.launch {
                                            yaw.snapTo(yaw.value - pan.x * perPx)
                                            pitch.snapTo((pitch.value + pan.y * perPx).coerceIn(Orbit.MIN_PITCH, Orbit.MAX_PITCH))
                                            redraw()
                                        }
                                        c.consume()
                                    }
                                }
                            }
                            // Let go mid-turn and the model keeps turning, slowing to a stop.
                            val vx = tracker.calculateVelocity().x
                            if (abs(vx) > 200f) {
                                flinging = scope.launch {
                                    yaw.animateDecay(-vx * perPx, exponentialDecay(frictionMultiplier = 1.6f)) { redraw() }
                                }
                            }
                        }
                    },
            )
        }

        // The title strip: what this is, and the one handle the whole viewer leaves by.
        val drag = rememberDraggableState { dy -> scope.launch { dragY.snapTo((dragY.value + dy).coerceAtLeast(0f)) } }
        Column(
            Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .graphicsLayer { alpha = ((presence.value - 0.6f) / 0.4f).coerceIn(0f, 1f) * (1f - away()); translationY = dragY.value }
                .statusBarsPadding()
                .draggable(
                    state = drag,
                    orientation = Orientation.Vertical,
                    onDragStopped = { velocity ->
                        if (dragY.value > dismissPx || velocity > 2_200f) dismiss()
                        else scope.launch { dragY.animateTo(0f, KeryxMotion.settle, initialVelocity = velocity) }
                    },
                ),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(start = KeryxSpacing.gutter, top = KeryxSpacing.m)) {
                    Text(
                        opening.name, color = Color.White, fontSize = KeryxType.title, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (opening.facts.isNotBlank()) {
                        Text(opening.facts, color = Color.White.copy(alpha = 0.6f), fontSize = KeryxType.caption, maxLines = 2)
                    }
                }
                MediaActionBar(
                    fileName = opening.name,
                    kind = MediaKind.FILE,
                    bytesProvider = {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { opening.file.readBytes() }.getOrNull() }
                    },
                    onDismiss = ::dismiss,
                )
            }
        }
        if (failed) {
            Text(
                androidx.compose.ui.res.stringResource(chat.keryx.app.R.string.outputs32_model_unreadable),
                color = Color.White.copy(alpha = 0.7f),
                fontSize = KeryxType.body,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(KeryxSpacing.xl),
            )
        }
    }
}

/** Draws [MeshScene] when asked (RENDERMODE_WHEN_DIRTY): nothing runs while nothing moves. */
private class ViewerRenderer : GLSurfaceView.Renderer {
    private val scene = MeshScene()
    @Volatile var orbit = Orbit()
    /** Set from any thread; uploaded on the GL thread at the next frame (and again after a lost context). */
    @Volatile var mesh: Mesh3D? = null
    private var uploaded: Mesh3D? = null
    private var width = 1
    private var height = 1

    fun release() {
        scene.release()
        uploaded = null
    }

    override fun onSurfaceCreated(gl: GL10?, config: javax.microedition.khronos.egl.EGLConfig?) {
        scene.init()
        uploaded = null
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        this.width = width; this.height = height
    }

    override fun onDrawFrame(gl: GL10?) {
        val m = mesh
        if (m != null && m !== uploaded) {
            scene.upload(m)
            uploaded = m
        }
        scene.draw(width, height, orbit)
    }
}

/** 4× MSAA where the GPU offers it, plain RGB888 + depth where it doesn't. */
private class MultisampleChooser : GLSurfaceView.EGLConfigChooser {
    override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
        fun pick(samples: Int): EGLConfig? {
            val spec = mutableListOf(
                EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8,
                EGL10.EGL_DEPTH_SIZE, 16, EGL10.EGL_RENDERABLE_TYPE, 4, // EGL_OPENGL_ES2_BIT
            )
            if (samples > 0) spec += listOf(EGL10.EGL_SAMPLE_BUFFERS, 1, EGL10.EGL_SAMPLES, samples)
            spec += EGL10.EGL_NONE
            val out = arrayOfNulls<EGLConfig>(1)
            val n = IntArray(1)
            return if (egl.eglChooseConfig(display, spec.toIntArray(), out, 1, n) && n[0] > 0) out[0] else null
        }
        return pick(4) ?: pick(0) ?: error("no EGL config for the 3D viewer")
    }
}
