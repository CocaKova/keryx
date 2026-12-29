package chat.keryx.app.presentation.ui.components

import androidx.compose.ui.res.stringResource
import chat.keryx.app.R
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.core.protocol.MessageParser

/**
 * Context citations: a row of inked numbered chips (the ⁽ⁿ⁾ superscripts in the answer
 * point here). Tap a chip to reveal where Hermes pulled that fact from (memory, file, web …). Only
 * shown when the bundled `keryx` plugin emits citation markers — absent ⇒ this never renders.
 */
@Composable
fun CitationsBar(items: List<MessageParser.Citation>, baseColor: Color) {
    val accent = MaterialTheme.colorScheme.primary
    var selected by remember { mutableStateOf<Int?>(null) }
    Column(modifier = Modifier.padding(top = KeryxSpacing.s)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
            // The accent is a light, not an ink: on parchment it caps at 3.50:1 before any
            // alpha, so every `accent.copy(alpha = …)` label in this file was between 2.16:1
            // and 2.87:1 there. keryxAccentInk presses the same hue into the paper and hands
            // the raw accent straight back on the void, so dark mode is untouched.
            Text(stringResource(R.string.chat_sources), color = keryxAccentInk(accent), fontSize = KeryxType.micro, fontWeight = FontWeight.Medium)
            items.forEach { c ->
                val sel = selected == c.n
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .clip(CircleShape)
                        // Solid ink, a hairline round it: the page's look, not a glow.
                        .background(accent.copy(alpha = if (sel) 0.30f else 0.12f))
                        .border(1.dp, accent.copy(alpha = if (sel) 0.6f else 0.3f), CircleShape)
                        .keryxPressable { selected = if (sel) null else c.n }
                        .padding(horizontal = KeryxSpacing.s, vertical = KeryxSpacing.xs),
                ) {
                    Text("${c.n}", color = baseColor, fontSize = KeryxType.caption, fontWeight = FontWeight.Bold)
                }
            }
        }
        val current = items.firstOrNull { it.n == selected }
        AnimatedVisibility(
            visible = current != null,
            enter = keryxReveal(),
            exit = keryxConceal(),
        ) {
            current?.let { c ->
                Column(
                    modifier = Modifier
                        .padding(top = KeryxSpacing.s)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(KeryxRadius.field))
                        .background(accent.copy(alpha = 0.07f))
                        .border(1.dp, accent.copy(alpha = 0.2f), RoundedCornerShape(KeryxRadius.field))
                        .padding(KeryxSpacing.m),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(kindEmoji(c.kind), fontSize = KeryxType.body)
                        Spacer(modifier = Modifier.width(KeryxSpacing.s))
                        Text(
                            c.kind.ifBlank { stringResource(R.string.chat_source) },
                            color = keryxAccentInk(accent),
                            fontSize = KeryxType.micro,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (c.label.isNotBlank()) {
                        Spacer(modifier = Modifier.padding(top = KeryxSpacing.xs))
                        Text(c.label, color = baseColor, fontSize = KeryxType.body)
                    }
                    if (c.detail.isNotBlank()) {
                        Spacer(modifier = Modifier.padding(top = 2.dp))
                        Text(c.detail, color = baseColor.copy(alpha = 0.6f), fontSize = KeryxType.micro, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}

private fun kindEmoji(kind: String) = when (kind.lowercase()) {
    "memory", "graphiti", "recall" -> "🧠"
    "file", "doc", "document" -> "📄"
    "web", "url", "search" -> "🌐"
    "session", "chat", "conversation" -> "💬"
    else -> "🔗"
}

/** Sends a quick-action option's text as a normal message in the open room. Provided at app level
 *  (HermesApp) because the render chain doesn't carry the ViewModel — same pattern as
 *  [LocalSkillForgeOpener]. */
val LocalQuickActionSender = staticCompositionLocalOf<(String) -> Unit> { {} }

/**
 * On-theme decision TILES for a ⟦keryx:ask|…⟧ marker: the agent is blocking on a choice, and each
 * tile sends its literal text back as a reply. Full-width and stacked (so any option length reads
 * cleanly, unlike a scrolling pill row), in the accent's own ink: a solid wash under an amber
 * hairline (3.2: the page is hairlines and solid colour, never a gradient), honoring the user's
 * custom accents. A leading badge + trailing chevron signal "tap to reply".
 * Tiles persist after a tap, like an inline keyboard; the optimistic send echoing into the chat is
 * the feedback. They arrive as a set once (layer only, so the reply never changes height), the
 * one tapped is stamped while the others step back for a beat, then all stand ready again.
 */
@Composable
fun QuickActionTiles(options: List<String>, baseColor: Color) {
    val accent = MaterialTheme.colorScheme.primary
    val send = LocalQuickActionSender.current
    val haptics = LocalKeryxHaptics.current
    val shape = RoundedCornerShape(KeryxRadius.card)
    var chosen by remember(options) { mutableStateOf<String?>(null) }
    LaunchedEffect(chosen) {
        if (chosen != null) {
            kotlinx.coroutines.delay(TILE_STAMP_HOLD_MS)
            chosen = null
        }
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .padding(top = KeryxSpacing.s)
            .fillMaxWidth()
            .inkArrive(key = "ask:" + options.joinToString("\u0001")),
    ) {
        options.forEach { option ->
            val receded = chosen != null && chosen != option
            val presence = androidx.compose.animation.core.animateFloatAsState(
                targetValue = if (receded) 0.4f else 1f,
                animationSpec = if (receded) KeryxMotion.leave else KeryxMotion.settle,
                label = "askTile",
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { alpha = presence.value.coerceIn(0f, 1f) }
                    .clip(shape)
                    .stampPress(chosen == option, accent, shape)
                    .background(accent.copy(alpha = 0.10f))
                    .border(1.dp, accent.copy(alpha = 0.5f), shape)
                    .keryxPressable {
                        chosen = option
                        haptics.commit()
                        send(option)
                    }
                    .padding(horizontal = KeryxSpacing.l, vertical = KeryxSpacing.m),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(accent),
                ) {
                    Text("↩", color = Color.White, fontSize = KeryxType.caption, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.width(KeryxSpacing.m))
                Text(
                    option,
                    color = baseColor,
                    fontSize = KeryxType.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(forwardChevron(), color = keryxAccentInk(accent), fontSize = KeryxType.headline, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** How long a tapped decision tile stays stamped before the set stands ready again. */
private const val TILE_STAMP_HOLD_MS = 1_600L

/**
 * The hands (2.8.1): tiles for ⟦keryx:do|…⟧ — the agent asked the phone to do something and
 * each tile does it ON THE TAP. Same family as the decision tiles (the solid wash and hairline,
 * the leading badge, the trailing chevron) so "the agent is handing you something" reads as one
 * grammar — but the badge carries the action's glyph, not the reply arrow, and the trailing
 * word says where it lands. A tile that could not be carried out says why in a toast and
 * stays put; a person can always try again or do it by hand.
 */
@Composable
fun HandsTiles(actions: List<chat.keryx.core.model.PhoneAction>, baseColor: Color) {
    val accent = MaterialTheme.colorScheme.primary
    val context = androidx.compose.ui.platform.LocalContext.current
    val snack = LocalKeryxSnack.current
    val haptics = LocalKeryxHaptics.current
    val shape = RoundedCornerShape(KeryxRadius.card)
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .padding(top = KeryxSpacing.s)
            .fillMaxWidth()
            .inkArrive(key = "hands:" + actions.hashCode()),
    ) {
        actions.forEach { action ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(accent.copy(alpha = 0.10f))
                    .border(1.dp, accent.copy(alpha = 0.5f), shape)
                    .keryxPressable {
                        haptics.commit()
                        chat.keryx.app.hands.PhoneHands.perform(context, action)?.let { why ->
                            snack.show(why)
                        }
                    }
                    .padding(horizontal = KeryxSpacing.l, vertical = KeryxSpacing.m),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(accent),
                ) {
                    androidx.compose.material3.Icon(
                        handGlyph(action.kind), contentDescription = null, tint = Color.White,
                        modifier = Modifier.size(13.dp),
                    )
                }
                Spacer(modifier = Modifier.width(KeryxSpacing.m))
                Text(
                    action.label,
                    color = baseColor,
                    fontSize = KeryxType.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                // Where the tap lands — the one word that separates "opens a map" from
                // "dials a number" on a tile whose whole consent model IS the tap. It was
                // 2.16:1 on parchment, the least readable string in the family.
                Text(
                    stringResource(handWhere(action.kind)), color = keryxAccentInk(accent), fontSize = KeryxType.micro,
                    letterSpacing = 1.sp,
                )
            }
        }
    }
}

private fun handGlyph(kind: chat.keryx.core.model.PhoneAction.Kind) = when (kind) {
    chat.keryx.core.model.PhoneAction.Kind.URL -> KeryxGlyphs.Exit
    chat.keryx.core.model.PhoneAction.Kind.DIAL -> KeryxGlyphs.Phone
    chat.keryx.core.model.PhoneAction.Kind.SMS -> KeryxGlyphs.Reply
    chat.keryx.core.model.PhoneAction.Kind.EMAIL -> KeryxGlyphs.NewChat
    chat.keryx.core.model.PhoneAction.Kind.CALENDAR -> KeryxGlyphs.Calendar
    chat.keryx.core.model.PhoneAction.Kind.ALARM -> KeryxGlyphs.Watch
    chat.keryx.core.model.PhoneAction.Kind.TIMER -> KeryxGlyphs.Hourglass
    chat.keryx.core.model.PhoneAction.Kind.NAVIGATE -> KeryxGlyphs.Scope
    chat.keryx.core.model.PhoneAction.Kind.SEARCH -> KeryxGlyphs.Search
    chat.keryx.core.model.PhoneAction.Kind.PLAY -> KeryxGlyphs.Play
    chat.keryx.core.model.PhoneAction.Kind.OPEN -> KeryxGlyphs.Stack
    chat.keryx.core.model.PhoneAction.Kind.COPY -> KeryxGlyphs.Copy
    chat.keryx.core.model.PhoneAction.Kind.TORCH -> KeryxGlyphs.Sun
    chat.keryx.core.model.PhoneAction.Kind.SHARE -> KeryxGlyphs.Share
}

/** The trailing word: where the tap lands. */
private fun handWhere(kind: chat.keryx.core.model.PhoneAction.Kind): Int = when (kind) {
    chat.keryx.core.model.PhoneAction.Kind.COPY -> R.string.chat_hand_clipboard
    chat.keryx.core.model.PhoneAction.Kind.TORCH -> R.string.chat_hand_phone
    chat.keryx.core.model.PhoneAction.Kind.SHARE -> R.string.chat_hand_share
    chat.keryx.core.model.PhoneAction.Kind.OPEN -> R.string.chat_hand_app
    else -> R.string.chat_hand_opens
}

/**
 * "Skill Distilled" pill shown when the agent closes its learning loop and saves a new procedural skill.
 * Tap to peek at what it learned; "Open in Skill Forge" (1.8) jumps to the full viewer/editor via
 * [LocalSkillForgeOpener] — the render chain doesn't carry the ViewModel, the CompositionLocal does.
 */
@Composable
fun SkillDistilledPill(skill: MessageParser.Segment.SkillDistilled, baseColor: Color) {
    val accent = MaterialTheme.colorScheme.primary
    var open by remember { mutableStateOf(false) }
    Column(modifier = Modifier.padding(top = KeryxSpacing.s)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(percent = 50))
                .background(accent.copy(alpha = 0.14f))
                .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(percent = 50))
                .keryxPressable { open = !open }
                .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
        ) {
            Text("✦", fontSize = KeryxType.caption)
            Spacer(modifier = Modifier.width(KeryxSpacing.s))
            Text(stringResource(R.string.chat_skill_distilled), color = accent.copy(alpha = 0.92f), fontSize = KeryxType.caption, fontWeight = FontWeight.SemiBold)
            if (skill.name.isNotBlank()) {
                Spacer(modifier = Modifier.width(KeryxSpacing.s))
                Text("· ${skill.name}", color = baseColor, fontSize = KeryxType.caption)
            }
        }
        AnimatedVisibility(
            visible = open,
            enter = keryxReveal(),
            exit = keryxConceal(),
        ) {
            Column(
                modifier = Modifier
                    .padding(top = KeryxSpacing.s)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(KeryxRadius.field))
                    .background(accent.copy(alpha = 0.07f))
                    .border(1.dp, accent.copy(alpha = 0.2f), RoundedCornerShape(KeryxRadius.field))
                    .padding(KeryxSpacing.m),
            ) {
                if (skill.summary.isNotBlank()) {
                    Text(skill.summary, color = baseColor.copy(alpha = 0.85f), fontSize = KeryxType.body)
                }
                Spacer(modifier = Modifier.padding(top = 4.dp))
                val openForge = LocalSkillForgeOpener.current
                // 2dp of padding round an 11sp line is a ~17dp target on the panel's only link.
                Text(
                    stringResource(R.string.chat_open_skill_forge),
                    color = keryxAccentInk(accent),
                    fontSize = KeryxType.micro,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .clip(RoundedCornerShape(KeryxRadius.chip))
                        .keryxPressable { openForge(skill.id.ifBlank { skill.name }) }
                        .padding(horizontal = KeryxSpacing.s, vertical = KeryxSpacing.m),
                )
            }
        }
    }
}
