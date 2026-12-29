package chat.keryx.app.presentation.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.Tune
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import chat.keryx.app.presentation.ChatViewModel
import kotlin.math.atan2

// The settings primitives: one group, one switch row, one anchor for search to land on.
// Split out of SettingsDialog.kt in 2.10 (Phase E): a move, zero behaviour change.

/**
 * A settings group (3.2, docs/FEEL.md "Ordered"): a small label, then the rows on one raised
 * ground, the same anatomy as the hub's [KeryxHubGroup]. Until 3.2 a detail page was flat
 * headings with a hairline after each, while the hub one tap up was inset groups: two grouping
 * styles on one surface, so the page you opened did not look like it belonged to the list you
 * opened it from. Separate rows inside with [SettingsDivider].
 *
 * [anchor] names the group for search: a hit scrolls here and lights it.
 * [title] null draws the ground with no label, for a group that continues the one above it.
 */
@Composable
internal fun SettingsCard(title: String?, anchor: SettingsRow? = null, content: @Composable ColumnScope.() -> Unit) {
    // A labelled group stands a full group-gap from the last; an unlabelled one continues the
    // group above it, so it sits closer.
    // 3.2: on a page that has just opened, the groups arrive one after another, once.
    Column(Modifier.fillMaxWidth().padding(top = if (title != null) KeryxSpacing.group else KeryxSpacing.m).keryxArrive()) {
        // The label starts where the rows' text starts, so label and rows read as one column.
        if (title != null) KeryxSectionHeader(title, modifier = Modifier.padding(start = KeryxSpacing.l, bottom = KeryxSpacing.s))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .keryxRaised(RoundedCornerShape(KeryxRadius.sheet))
                .padding(horizontal = KeryxSpacing.l, vertical = KeryxSpacing.m),
        ) {
            // The search glow sits inside the ground: behind it, the raised fill would hide it.
            if (anchor != null) SettingsAnchor(anchor, content) else content()
        }
    }
}

/**
 * Content that is its own surface (3.2): the bubble and loading-animation pickers are grids of
 * preview cards, and the transition preview is a little window. Inside a group's ground they
 * would be cards in a card, so they stand on the page between groups instead, edge-aligned with
 * the groups' grounds. A [SettingsChoiceLabel] inside one lines up with the group labels.
 */
@Composable
internal fun SettingsShowcase(
    anchor: SettingsRow? = null,
    top: androidx.compose.ui.unit.Dp = KeryxSpacing.group,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = top).keryxArrive()) {
        CompositionLocalProvider(LocalSettingsShowcase provides true) {
            if (anchor != null) SettingsAnchor(anchor, content) else Column(content = content)
        }
    }
}

/** True inside a [SettingsShowcase]: a choice label there indents to the group-label line. */
private val LocalSettingsShowcase = staticCompositionLocalOf { false }

/**
 * The hairline between two rows of a [SettingsCard]. It spans the rows' text, not the ground,
 * so the ground still reads as one surface with rows on it.
 */
@Composable
internal fun SettingsDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
        modifier = modifier,
    )
}

/** A choice's name, above its segmented row or picker. */
@Composable
internal fun SettingsChoiceLabel(text: String) {
    val showcase = LocalSettingsShowcase.current
    Text(text, fontWeight = FontWeight.SemiBold, fontSize = KeryxType.bodyLarge, color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(start = if (showcase) KeryxSpacing.l else 0.dp, bottom = KeryxSpacing.s))
}

/**
 * Where a search hit lands (2.10). The page scrolls until the row is a hand's width from the
 * top, the row's ground glows accent for a breath, and the target is consumed — so a second
 * open of the same section is a plain open. Nothing here knows what search is; it knows only
 * that something asked for this row by name.
 */
class SettingsFocus(
    val target: String?,
    val scroll: androidx.compose.foundation.ScrollState,
    val contentTop: () -> Float,
    val consume: () -> Unit,
)

val LocalSettingsFocus = staticCompositionLocalOf<SettingsFocus?> { null }

@Composable
fun SettingsAnchor(row: SettingsRow, content: @Composable ColumnScope.() -> Unit) {
    val focus = LocalSettingsFocus.current
    val wanted = focus?.target == row.id
    val glow = remember { androidx.compose.animation.core.Animatable(0f) }
    var rootY by remember { mutableStateOf<Float?>(null) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    LaunchedEffect(wanted, rootY) {
        val y = rootY
        if (!wanted || focus == null || y == null) return@LaunchedEffect
        val offset = with(density) { 96.dp.toPx() }
        val to = (y - focus.contentTop() - offset).toInt().coerceAtLeast(0)
        focus.scroll.animateScrollTo(to)
        glow.snapTo(1f)
        // feel: an alpha-only fade of the search light, which a spring can't carry
        glow.animateTo(0f, androidx.compose.animation.core.tween(1800))
        focus.consume()
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { rootY = it.positionInRoot().y + focus?.scroll?.value.orZero() }
            // Drawn in the shape, never clipped to it: a clip here cut the corners off whatever
            // field sat last in the group.
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f * glow.value), RoundedCornerShape(KeryxRadius.chip)),
        content = content,
    )
}

internal fun Int?.orZero(): Float = (this ?: 0).toFloat()

/** The one switch row: title, caption, switch. [anchor] names it for search. */
@Composable
fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    anchor: SettingsRow? = null,
) {
    val haptics = LocalKeryxHaptics.current
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val row: @Composable ColumnScope.() -> Unit = {
        // 3.2 "Ordered": the whole row is the switch (a tap anywhere on it flips it, and a
        // screen reader hears one switch with its name), never shorter than a row. 3.2 feel:
        // the row sinks under the finger, the thumb snaps across on a spring, and the flip
        // lands with a commit tick.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .keryxPressScale(source, scale = GROUPED_PRESS_SCALE)
                .clip(RoundedCornerShape(KeryxRadius.chip))
                .toggleable(
                    value = checked,
                    interactionSource = source,
                    indication = androidx.compose.material3.ripple(),
                    role = androidx.compose.ui.semantics.Role.Switch,
                    onValueChange = { haptics.commit(); onCheckedChange(it) },
                )
                .heightIn(min = KeryxSpacing.rowMin)
                .padding(vertical = KeryxSpacing.s),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, fontWeight = FontWeight.SemiBold, fontSize = KeryxType.title, color = MaterialTheme.colorScheme.onSurface)
                Text(text = subtitle, fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(KeryxSpacing.l))
            KeryxSwitch(checked = checked, onCheckedChange = null, interactionSource = source)
        }
    }
    if (anchor != null) SettingsAnchor(anchor, row) else Column(content = row)
}
