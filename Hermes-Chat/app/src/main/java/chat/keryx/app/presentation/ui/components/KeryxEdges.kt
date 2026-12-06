package chat.keryx.app.presentation.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import chat.keryx.app.R

/*
 * Edges (3.2, docs/FEEL.md "Ordered"). Chrome that belongs to the app rather than floating on
 * it: a bar that runs the full width of an edge, a ⋯ that holds everything but the one primary
 * action, and content that fades as it slides under an edge instead of being cut off by it.
 */

/**
 * A bar along the bottom edge of a place, sheet or drawer: edge to edge, a hairline on top,
 * the system's navigation inset beneath. It carries the place's primary action (and at most a
 * control or two beside it), always in the same seat: the thumb's.
 *
 * [insets] = false when the host already pads for the navigation bar.
 */
@Composable
fun KeryxEdgeBar(
    modifier: Modifier = Modifier,
    insets: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val hair = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    Box(
        modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.94f))
            .drawWithContent {
                drawContent()
                drawRect(hair, size = androidx.compose.ui.geometry.Size(size.width, 1.dp.toPx()))
            }
            .then(if (insets) Modifier.windowInsetsPadding(WindowInsets.navigationBars) else Modifier),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = KeryxSpacing.rowMin + KeryxSpacing.s)
                .padding(horizontal = KeryxSpacing.gutter, vertical = KeryxSpacing.s),
            content = content,
        )
    }
}

/** One entry in a [KeryxMoreMenu]. [destructive] paints it in the error colour. */
data class KeryxMenuItem(
    val icon: ImageVector,
    val label: String,
    val destructive: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * The ⋯ button: everything a screen can do that is not its one primary action. Empty [items]
 * draws nothing, so a screen never shows a menu with nothing in it.
 */
@Composable
fun KeryxMoreMenu(
    items: List<KeryxMenuItem>,
    modifier: Modifier = Modifier,
    contentDescription: String = stringResource(R.string.chat_more_actions),
) {
    if (items.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    val haptics = LocalKeryxHaptics.current
    Box(modifier) {
        IconButton(onClick = { haptics.press(); open = true }) {
            Icon(KeryxGlyphs.Kebab, contentDescription = contentDescription, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        KeryxMenu(expanded = open, onDismiss = { open = false }) {
            items.forEach { item ->
                KeryxMenuRow(item.icon, item.label, item.destructive) { open = false; item.onClick() }
            }
        }
    }
}

/**
 * A menu in Keryx's voice: the same glass, corners and row height as the ⋯, for menus that open
 * from something else (a row's long-press, a filter). Anchor it by putting it in a Box with the
 * thing it opens from.
 */
@Composable
fun KeryxMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(min = 200.dp),
        shape = RoundedCornerShape(KeryxRadius.card),
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        shadowElevation = 16.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
        content = content,
    )
}

/** One row of a [KeryxMenu]. A null [icon] keeps the label on the same line as its siblings'. */
@Composable
fun KeryxMenuRow(
    icon: ImageVector?,
    label: String,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    DropdownMenuItem(
        text = { Text(label, fontSize = KeryxType.bodyLarge, color = tint, maxLines = 1) },
        leadingIcon = {
            if (icon != null) Icon(icon, contentDescription = null, tint = tint.copy(alpha = 0.8f), modifier = Modifier.size(20.dp))
            else Spacer(Modifier.size(20.dp))
        },
        onClick = onClick,
        modifier = Modifier.heightIn(min = KeryxSpacing.rowMin),
    )
}

/**
 * Content fades out over [top] / [bottom] as it reaches the edge, so a list slides under a bar
 * instead of being sliced by it. Works on any background (the dusk sky included): it fades the
 * content's own pixels, it does not paint a scrim.
 */
fun Modifier.keryxEdgeFade(top: Dp = 0.dp, bottom: Dp = 0.dp): Modifier =
    if (top == 0.dp && bottom == 0.dp) this else this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val h = size.height
            if (h <= 0f) return@drawWithContent
            val t = (top.toPx() / h).coerceIn(0f, 0.5f)
            val b = (bottom.toPx() / h).coerceIn(0f, 0.5f)
            drawRect(
                Brush.verticalGradient(
                    0f to (if (t > 0f) Color.Transparent else Color.Black),
                    t to Color.Black,
                    1f - b to Color.Black,
                    1f to (if (b > 0f) Color.Transparent else Color.Black),
                ),
                blendMode = BlendMode.DstIn,
            )
        }

/** A small gap that is on the grid, for rows of edge controls. */
@Composable
fun RowScope.KeryxEdgeGap(width: Dp = KeryxSpacing.s) = Spacer(Modifier.width(width))
