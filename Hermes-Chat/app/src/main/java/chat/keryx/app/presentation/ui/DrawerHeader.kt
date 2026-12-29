package chat.keryx.app.presentation.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import chat.keryx.app.R
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.app.presentation.tour.KeryxTour
import chat.keryx.app.presentation.tour.tourTarget
import chat.keryx.app.presentation.ui.components.BotFace
import chat.keryx.app.presentation.ui.components.KeryxGlyphs
import chat.keryx.app.presentation.ui.components.KeryxMotion
import chat.keryx.app.presentation.ui.components.KeryxRadius
import chat.keryx.app.presentation.ui.components.KeryxSpacing
import chat.keryx.app.presentation.ui.components.KeryxType
import chat.keryx.app.presentation.ui.components.LinkHealthDot
import chat.keryx.app.presentation.ui.components.LocalKeryxHaptics
import chat.keryx.app.presentation.ui.components.agentDisplayName
import chat.keryx.app.presentation.ui.components.contrastColorFor
import chat.keryx.app.presentation.ui.components.keryxHopOnPress
import chat.keryx.app.presentation.ui.components.keryxPressScale
import chat.keryx.app.presentation.ui.components.linkHealthLabel
import chat.keryx.app.presentation.ui.components.rememberReducedMotion

/**
 * The drawer's head (3.2 navigation): the agent's own face, "Chats", the link in one line, and
 * the round New-chat button. The face and the line are one control that opens the agent's page
 * (it was the AgentDoorCard in the scrolling head and the status strip over the dock: two
 * doors to the same place, at opposite ends of the drawer).
 *
 * Signature moment (docs/FEEL.md "Restraint", one per surface): the face is the live mascot,
 * and it rises to meet you on a settle spring each time the drawer opens; it works while a
 * reply is on its way. Reduce motion keeps it still and keeps the state.
 */
@Composable
internal fun DrawerHeader(
    viewModel: ChatViewModel,
    visible: Boolean,
    onOpenAgent: () -> Unit,
    onConversationCreated: () -> Unit,
) {
    val health by viewModel.linkHealth.collectAsState()
    val caps by viewModel.hub.reasoningCaps.collectAsState()
    val roster by viewModel.bots.roster.collectAsState()
    val launch by viewModel.agent.profile.collectAsState()
    val awaiting by viewModel.awaitingReply.collectAsState()
    // The home agent: the gateway's own (the launch profile), with the face the Bots place gave it.
    val bot = remember(roster, launch) {
        drawerAgentBot(chat.keryx.core.model.AgentLens.HOME, roster.data, launch)
    }
    // The name comes with the SOUL read; one read the first time the drawer shows (the old
    // agent card's rule, kept).
    LaunchedEffect(visible) {
        if (visible && viewModel.transportIsDirect && !viewModel.isDemo && launch == null) viewModel.agent.refreshSoul()
    }
    val name = agentDisplayName(viewModel)
    val reduced by rememberReducedMotion()
    val rise = remember { Animatable(1f) }
    LaunchedEffect(visible, reduced) {
        if (visible && !reduced) {
            rise.snapTo(0.8f)
            rise.animateTo(1f, KeryxMotion.settle)
        } else {
            rise.snapTo(1f)
        }
    }
    val model = if (viewModel.isDemo) stringResource(R.string.chat_demo_gateway) else caps?.model.orEmpty()
    val status = listOfNotNull(linkHealthLabel(health), model.takeIf { it.isNotBlank() }).joinToString(" · ")
    val openLabel = stringResource(R.string.nav32_open_agent)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = KeryxSpacing.gutter, end = KeryxSpacing.gutter, top = KeryxSpacing.s, bottom = KeryxSpacing.m),
    ) {
        val source = remember { MutableInteractionSource() }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .keryxPressScale(source)
                .clip(RoundedCornerShape(KeryxRadius.field))
                .clickable(
                    interactionSource = source,
                    indication = androidx.compose.material3.ripple(),
                    onClickLabel = openLabel,
                    onClick = onOpenAgent,
                )
                .padding(vertical = KeryxSpacing.xs),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .graphicsLayer { scaleX = rise.value; scaleY = rise.value }
                    // Touch the head and the face hops before its page opens (3.2 feel).
                    .keryxHopOnPress(source),
            ) {
                BotFace(bot = bot, viewModel = viewModel, size = 40.dp, working = awaiting, animate = visible)
            }
            Spacer(Modifier.width(KeryxSpacing.m))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.nav32_chats),
                    fontSize = KeryxType.display,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.tourTarget(KeryxTour.MACHINE),
                ) {
                    LinkHealthDot(health = health, compact = true)
                    Spacer(Modifier.width(KeryxSpacing.s))
                    Text(
                        status.ifBlank { name },
                        fontSize = KeryxType.caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.width(KeryxSpacing.s))
        DrawerNewChatButton(viewModel, onConversationCreated)
    }
}

/**
 * The drawer's one primary action, in the accent. Direct door: one tap makes a session and
 * lands you in it (the top bar's rule: "another one of these", so it runs as the open chat's
 * agent), and a long-press opens the sheet for a title or a temporary one. Matrix: the sheet
 * (DM, create, join), as the drawer's plus always did there.
 */
@Composable
private fun DrawerNewChatButton(viewModel: ChatViewModel, onConversationCreated: () -> Unit) {
    val haptics = LocalKeryxHaptics.current
    val ctx = LocalContext.current
    val accent = MaterialTheme.colorScheme.primary
    val direct = viewModel.transportIsDirect
    var showSheet by remember { mutableStateOf(false) }
    val creating by viewModel.sessions.creating.collectAsState()
    val source = remember { MutableInteractionSource() }
    val label = stringResource(R.string.nav32_new_chat)
    val holdLabel = stringResource(R.string.chat_new_session_hold)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(KeryxSpacing.rowMin)
            .keryxPressScale(source)
            .clip(CircleShape)
            .background(accent.copy(alpha = if (creating) 0.5f else 1f))
            .combinedClickable(
                interactionSource = source,
                indication = androidx.compose.material3.ripple(),
                enabled = !creating,
                onClickLabel = label,
                onLongClick = if (direct) ({ haptics.press(); showSheet = true }) else null,
                onClick = {
                    haptics.commit()
                    if (!direct) {
                        showSheet = true
                    } else if (viewModel.sessions.newChatTap()) {
                        val current = viewModel.currentRoom.value?.id
                        // The drawer leaves at the tap, while the gateway makes the chat: waiting for
                        // the answer first put the round trip and the slide one after the other.
                        onConversationCreated()
                        viewModel.sessions.createSession("", profile = viewModel.bots.agentOf(current)) { err ->
                            if (err != null) {
                                viewModel.toast(
                                    ctx.getString(R.string.chat_new_session_failed, chat.keryx.core.model.FriendlyError.of(err.toString())),
                                )
                            }
                        }
                    }
                },
            ),
    ) {
        Icon(
            KeryxGlyphs.Plus,
            contentDescription = if (direct) holdLabel else label,
            tint = contrastColorFor(accent),
            modifier = Modifier.size(22.dp),
        )
    }
    if (showSheet) {
        chat.keryx.app.presentation.ui.components.NewChatSheet(
            viewModel = viewModel,
            onDismiss = { showSheet = false },
            onCreated = onConversationCreated,
        )
    }
}

/**
 * The dock's top edge (3.2 navigation): a gilded hairline, the accent at its middle fading to
 * nothing at either end, where the plain divider was a grey rule.
 */
@Composable
internal fun DrawerGildedHairline(modifier: Modifier = Modifier) {
    val gold = MaterialTheme.colorScheme.primary
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .drawBehind {
                drawRect(
                    Brush.horizontalGradient(
                        0f to Color.Transparent,
                        0.5f to gold.copy(alpha = 0.35f),
                        1f to Color.Transparent,
                    ),
                )
            },
    )
}
