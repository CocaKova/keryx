package chat.keryx.app.presentation.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlin.math.abs

/**
 * A media thumbnail you can press (3.2, docs/FEEL.md rule 3): it sinks under the finger, the
 * ripple stays inside its rounded corners, and the tap opens it. The scale sits outside the
 * clip, so the corners shrink with the picture instead of showing square ones mid-press.
 */
@Composable
internal fun Modifier.mediaPressable(shape: Shape, enabled: Boolean = true, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    return this
        .keryxPressScale(source)
        .clip(shape)
        .clickable(
            interactionSource = source,
            indication = androidx.compose.material3.ripple(),
            enabled = enabled,
            onClick = onClick,
        )
}

/**
 * How present a picture is, 0 to 1, for a fade read in a graphicsLayer: 1 at once when it was
 * already there ([alreadyThere], e.g. seeded from the bitmap cache, so scrolling back never
 * fades again), otherwise rising on [KeryxMotion.glide] once [arrived]. Reduced motion: at once.
 */
@Composable
internal fun rememberArrival(key: Any?, alreadyThere: Boolean, arrived: Boolean): State<Float> {
    val reduced by rememberReducedMotion()
    val presence = remember(key) { Animatable(if (alreadyThere) 1f else 0f) }
    LaunchedEffect(key, arrived) {
        if (!arrived) return@LaunchedEffect
        if (reduced) presence.snapTo(1f) else presence.animateTo(1f, KeryxMotion.glide)
    }
    return presence.asState()
}

/**
 * A drag down that works even over a platform view that takes every touch (a video player's
 * surface). It watches on the Initial pass, so the view still gets taps and sideways scrubs;
 * only once a finger has clearly gone vertical does it take the gesture, from then on feeding
 * [onDelta] in pixels and, on lift, [onRelease] with the vertical speed.
 *
 * Put it on a node that does NOT move with the drag: a pointer under a translated layer reads
 * its own movement back as zero.
 */
internal fun Modifier.dragDownOverViews(
    key: Any?,
    enabled: Boolean,
    onDelta: (Float) -> Unit,
    onRelease: (velocity: Float) -> Unit,
): Modifier = if (!enabled) this else pointerInput(key) {
    val slop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val tracker = VelocityTracker()
        tracker.addPosition(down.uptimeMillis, down.position)
        var travelled = Offset.Zero
        var dragging = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) break
            // A second finger is a pinch or a mistake, not a dismissal.
            if (!dragging && event.changes.count { it.pressed } > 1) break
            tracker.addPosition(change.uptimeMillis, change.position)
            val delta = change.positionChange()
            if (!dragging) {
                travelled += delta
                if (abs(travelled.y) > slop && abs(travelled.y) > abs(travelled.x) * 1.5f) {
                    dragging = true
                    onDelta(travelled.y)
                    change.consume()
                }
            } else {
                onDelta(delta.y)
                change.consume()
            }
        }
        if (dragging) onRelease(tracker.calculateVelocity().y)
    }
}
