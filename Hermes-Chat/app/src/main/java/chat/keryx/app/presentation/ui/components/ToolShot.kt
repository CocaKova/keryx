package chat.keryx.app.presentation.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import chat.keryx.core.model.MediaKind
import chat.keryx.core.model.ToolCall

/** Fetches a tool call's screenshot; null where nothing can (previews, tests). */
val LocalToolShotLoader = staticCompositionLocalOf<(suspend (ToolCall) -> ByteArray?)?> { null }

/**
 * The screenshot a tool call took, drawn under the call (3.1): the agent took a look at a
 * screen, and now you see what it saw. Nothing is asked of the agent; the capture tools
 * name their file and the transport keeps it ([chat.keryx.core.protocol.ToolShots]).
 *
 * Draws nothing until the bytes are in hand, and nothing at all when there are none (an old
 * browser capture whose file has since been written over): an empty frame would promise a
 * picture that isn't coming. Tap opens the shared fullscreen viewer, pinch-zoom included.
 *
 * [more] counts the run's other screenshots when this one stands for all of them.
 */
@Composable
fun ToolShot(call: ToolCall, textColor: Color, modifier: Modifier = Modifier, more: Int = 0) {
    val loader = LocalToolShotLoader.current ?: return
    if (!call.hasShot) return
    val key = "toolshot:" + call.toolId.ifBlank { call.imagePath }
    val ready by produceState(initialValue = false, key) { value = loader(call) != null }
    if (!ready) return
    Box(modifier = modifier.padding(top = 6.dp)) {
        MessageMedia(
            loadKey = key,
            kind = MediaKind.IMAGE,
            fileName = "",
            textColor = textColor,
            loader = { loader(call) },
        )
        if (more > 0) {
            Text(
                "+$more",
                color = Color.White,
                fontSize = KeryxType.caption,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                    .clearAndSetSemantics { },
            )
        }
    }
}
