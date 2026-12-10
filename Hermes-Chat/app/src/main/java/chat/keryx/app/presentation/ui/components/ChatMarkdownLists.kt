package chat.keryx.app.presentation.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import com.mikepenz.markdown.compose.components.MarkdownComponentModel
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.MarkdownListItems
import com.mikepenz.markdown.compose.elements.listDepth
import com.mikepenz.markdown.model.MarkdownPadding
import com.mikepenz.markdown.model.markdownDimens
import com.mikepenz.markdown.model.markdownPadding

/*
 * Lists, spacing and quotes for every chat-styled markdown surface (3.1 legibility pass).
 *
 * The library draws a list marker as a text glyph in the body font: "•" at body size is a speck
 * that sits on the baseline, and ordered numbers wobble in width (9. vs 10.). Here the marker is
 * a shape drawn in its own column, centred on the item's FIRST line (not the whole item), sized
 * by depth, so a list reads as a list at a glance and wrapped lines hang cleanly under the text.
 */

/** Marker column width: wide enough for "10." at body size so items line up past nine. */
private val MARKER_COLUMN = 22.dp
private val NUMBER_COLUMN = 26.dp

/** Bullet ink: the bubble's own text leaning toward the accent, like links, a little quieter. */
@Composable
private fun markerColor(textColor: Color): Color = chatLinkColor(textColor).copy(alpha = 0.85f)

/** Height of one body line, so the marker centres on the first line of a wrapped item. */
@Composable
private fun firstLineHeight(): Dp {
    val style = MaterialTheme.typography.bodyLarge
    val density = LocalDensity.current
    val sp = if (style.lineHeight.isSpecified) style.lineHeight else style.fontSize * 1.5f
    return with(density) { sp.toDp() }
}

/**
 * Depth 0 = a filled dot, 1 = a ring, 2+ = a small rounded square. Bigger than the text bullet
 * it replaces (7 dp vs ~4), and the shape change tells nesting apart without counting indents.
 */
@Composable
internal fun ChatBulletMarker(depth: Int, textColor: Color) {
    val color = markerColor(textColor)
    Box(
        modifier = Modifier.width(MARKER_COLUMN).height(firstLineHeight()),
        contentAlignment = Alignment.CenterStart,
    ) {
        Canvas(
            Modifier
                .padding(start = KeryxSpacing.xs)
                .size(if (depth == 0) 7.dp else 6.dp),
        ) {
            when (depth) {
                0 -> drawCircle(color)
                1 -> drawCircle(color, radius = size.minDimension / 2 - 0.6.dp.toPx(), style = Stroke(1.4.dp.toPx()))
                else -> drawRoundRect(
                    color = color.copy(alpha = color.alpha * 0.8f),
                    topLeft = Offset.Zero,
                    size = Size(size.width, size.height),
                    cornerRadius = CornerRadius(1.5.dp.toPx()),
                )
            }
        }
    }
}

/** "1." in the accent ink, semibold, tabular, right-aligned in a fixed column. */
@Composable
internal fun ChatNumberMarker(number: Int, delimiter: Char, textColor: Color) {
    val body = MaterialTheme.typography.bodyLarge
    // No fixed height: the number shares the first line's BASELINE with the item (see
    // ChatOrderedList), so it can't sit a few pixels low the way a centred box did.
    Box(
        modifier = Modifier.width(NUMBER_COLUMN).padding(end = KeryxSpacing.xs),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Text(
            text = "$number$delimiter",
            style = body.copy(
                color = markerColor(textColor),
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
                textAlign = TextAlign.End,
            ),
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
internal fun ChatBulletList(model: MarkdownComponentModel, textColor: Color) {
    val depth = model.listDepth
    MarkdownListItems(model.content, model.node, depth = depth) { _, _, _ ->
        ChatBulletMarker(depth, textColor)
    }
}

@Composable
internal fun ChatOrderedList(model: MarkdownComponentModel, textColor: Color) {
    MarkdownListItems(
        model.content,
        model.node,
        depth = model.listDepth,
        markerModifier = { Modifier.alignByBaseline() },
        listModifier = { Modifier.alignByBaseline() },
    ) { index, start, child ->
        // The library hands over the list's START number (a list written "3. 4. 5." starts at 3)
        // and the item's position; numbering counts on from the start, as CommonMark does, so a
        // brain that writes "1. 1. 1." still reads 1, 2, 3. The source's delimiter is kept.
        val raw = child?.let { model.content.substring(it.startOffset, it.endOffset).trim() }.orEmpty()
        val delimiter = raw.lastOrNull()?.takeIf { it == ')' } ?: '.'
        ChatNumberMarker(start + index, delimiter, textColor)
    }
}

/** List components alone, for the smaller markdown surfaces (missions, group chat). */
@Composable
internal fun chatListComponents(textColor: Color) = markdownComponents(
    unorderedList = { ChatBulletList(it, textColor) },
    orderedList = { ChatOrderedList(it, textColor) },
)

/**
 * Breathing room: paragraphs get a real gap (the library's default runs them together inside a
 * bubble), list items a small one so a list still reads as one block, and nested lists indent
 * less because the marker column already carries the indent.
 */
@Composable
internal fun chatMarkdownPadding(): MarkdownPadding = markdownPadding(
    block = 4.dp,
    list = 2.dp,
    listItemTop = 3.dp,
    listItemBottom = 3.dp,
    listIndent = 4.dp,
    blockQuote = PaddingValues(start = 12.dp, top = 2.dp, bottom = 2.dp),
)

@Composable
internal fun chatMarkdownDimens() = markdownDimens(
    blockQuoteThickness = 3.dp,
    dividerThickness = 1.dp,
)
