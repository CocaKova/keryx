package chat.keryx.app.presentation.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.app.presentation.LinkHealth
import chat.keryx.app.R
import chat.keryx.app.presentation.AgentDelegate
import chat.keryx.app.transport.direct.McpCatalogEntry
import chat.keryx.app.transport.direct.McpServer
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.launch

// The agent page (makeover): who the agent is up top, what it is doing in three numbers, then
// every room of it in labelled cards with a count each — the Hermes Mobile bot page, in Keryx's
// own voice. The landing is a place you read at a glance; the details are one tap down.

/**
 * The agent's name: the profile's display name (`hermes profile rename`), else the Hermes profile
 * it runs as ("research-buddy" → "Research-buddy"), else the
 * name this gateway has in Keryx, else "Your agent". Not the SOUL: a stock SOUL has no heading,
 * and a written one is often a title ("Juno — True North"), not a name.
 */
@Composable
internal fun agentDisplayName(viewModel: ChatViewModel): String {
    val profile by viewModel.agent.profile.collectAsState()
    val shown by viewModel.agent.profileName.collectAsState()
    val fleet by viewModel.doors.fleet.collectAsState()
    return shown
        ?: profile?.takeIf { it.isNotBlank() && it != "default" }?.replaceFirstChar { it.uppercase() }
        ?: fleet.active?.name?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.agent_your_agent)
}

/** The SOUL's first line of prose — the Soul row's subtitle. */
internal fun soulGist(content: String?): String? =
    content?.lineSequence()?.map { it.trim() }
        ?.firstOrNull { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("---") }
        ?.take(90)

/**
 * The agent's header (3.2 places): its live face, its name, and one line of what it is doing,
 * what it thinks with, and how hard. The face is the agent itself, not a picture of it: it
 * ripples while a turn runs and blinks while it waits, and a tap makes it hop. That hop is the
 * page's one signature moment; Reduce motion keeps the tick and stills the hop.
 */
@Composable
internal fun AgentHero(viewModel: ChatViewModel, health: LinkHealth) {
    val caps by viewModel.hub.reasoningCaps.collectAsState()
    val panel by viewModel.hub.health.collectAsState()
    val roster by viewModel.bots.roster.collectAsState()
    val profile by viewModel.agent.profile.collectAsState()
    val busyNames by viewModel.bots.busyNames.collectAsState()
    val name = agentDisplayName(viewModel)
    val accent = MaterialTheme.colorScheme.primary
    val reduced by rememberReducedMotion()
    val haptics = LocalKeryxHaptics.current
    val scope = rememberCoroutineScope()

    // The face this install gave the agent (the Bots roster's), else one drawn from its name.
    val bot = remember(roster, profile) {
        roster.data?.bots?.let { chat.keryx.core.model.BotRoster.agentFor(it, profile) }
    }
    val turns = panel.data?.activeAgents ?: 0
    val working = panel.data?.busy == true || turns > 0 || (bot != null && bot.name in busyNames)

    // Arrival: the face lands with a little give, so the page reads as someone arriving.
    val land = remember { Animatable(if (reduced) 1f else 0.82f) }
    LaunchedEffect(Unit) { land.animateTo(1f, KeryxMotion.settle) }
    val hop = remember { Animatable(0f) }
    val faceSize = 64.dp

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(top = KeryxSpacing.s, bottom = KeryxSpacing.l),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(faceSize)
                .graphicsLayer {
                    val s = land.value
                    scaleX = s * (1f + hop.value * 0.06f)
                    scaleY = s * (1f - hop.value * 0.06f)
                    alpha = ((s - 0.6f) / 0.4f).coerceIn(0f, 1f)
                    translationY = -hop.value * faceSize.toPx() * 0.22f
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClickLabel = name,
                ) {
                    haptics.commit()
                    if (!reduced) scope.launch {
                        hop.animateTo(1f, KeryxMotion.leave)
                        hop.animateTo(0f, KeryxMotion.settle)
                    }
                },
        ) {
            if (bot != null) {
                BotFace(bot = bot, viewModel = viewModel, size = faceSize, working = working)
            } else {
                // No roster (Matrix, the demo, an older gateway): the same live face, drawn
                // from the name, wearing the gilded ring the roster's faces wear.
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(faceSize).border(1.dp, accent.copy(alpha = 0.40f), CircleShape),
                ) {
                    DotMascot(
                        face = remember(name) { chat.keryx.core.model.DotFaces.forName(name) },
                        accent = accent,
                        size = faceSize,
                        mood = if (working) MascotMood.WORKING else MascotMood.IDLE,
                        label = name,
                    )
                }
            }
            // The link's presence light rides the face's corner.
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.background),
            ) {
                KeryxBreathingDot(
                    color = linkHealthColor(health),
                    alive = health == LinkHealth.LIVE || health == LinkHealth.OK,
                    size = 10.dp,
                )
            }
        }
        Spacer(Modifier.width(KeryxSpacing.l))
        Column(Modifier.weight(1f)) {
            Text(
                name,
                fontFamily = chat.keryx.app.theme.CinzelFamily,
                fontSize = KeryxType.display,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.5.sp,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            // One line: idle or working · the model · the effort.
            val state = when {
                turns > 1 -> "$turns " + pluralStringResource(R.plurals.agent_stat_turns_running, turns)
                working -> stringResource(R.string.place32_working)
                health == LinkHealth.LIVE || health == LinkHealth.OK -> stringResource(R.string.place32_idle)
                else -> linkHealthLabel(health)
            }
            val effort = caps?.let { chat.keryx.core.model.ReasoningEffort.label(it.current, it.labels) }?.takeIf { it.isNotBlank() }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = KeryxSpacing.xs)) {
                KeryxBreathingDot(
                    color = if (working) accent else linkHealthColor(health),
                    alive = working,
                    size = 8.dp,
                )
                Spacer(Modifier.width(KeryxSpacing.s))
                Text(
                    listOfNotNull(state, caps?.model?.takeIf { it.isNotBlank() }, effort).joinToString(" · "),
                    fontSize = KeryxType.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * The three things people come to the agent's page to do (3.2 places): start a chat with it,
 * call it, change what it thinks with. Raised tiles that sink under the finger, in one row.
 */
@Composable
internal fun AgentQuickTiles(viewModel: ChatViewModel, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val haptics = LocalKeryxHaptics.current
    val currentRoom by viewModel.currentRoom.collectAsState()
    var newChat by remember { mutableStateOf(false) }
    var modelSheet by remember { mutableStateOf(false) }
    Row(
        horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
        modifier = Modifier.fillMaxWidth(),
    ) {
        AgentQuickTile(KeryxGlyphs.NewChat, stringResource(R.string.place32_new_chat), Modifier.weight(1f)) {
            newChat = true
        }
        AgentQuickTile(KeryxGlyphs.Phone, stringResource(R.string.chat_call), Modifier.weight(1f)) {
            when {
                currentRoom == null -> viewModel.toast(viewModel.lexicon.openOneFirst)
                !viewModel.voice.callReady() -> viewModel.toast(context.getString(R.string.chat_call_needs_voice))
                else -> {
                    haptics.commit()
                    // The call is drawn over the app; leave the page so hanging up lands in the chat.
                    viewModel.callShown.value = true
                    onDismiss()
                }
            }
        }
        AgentQuickTile(KeryxGlyphs.Routes, stringResource(R.string.settings_brain_model), Modifier.weight(1f)) {
            viewModel.models.refreshReasoningCaps()
            viewModel.hub.refreshBrains()
            viewModel.models.refresh()
            modelSheet = true
        }
    }
    if (newChat) NewChatSheet(
        viewModel = viewModel,
        onDismiss = { newChat = false },
        onCreated = onDismiss,
    )
    if (modelSheet) {
        val catalog by viewModel.models.catalog.collectAsState()
        val loading by viewModel.models.loading.collectAsState()
        val recents by viewModel.models.recents.collectAsState()
        val brains by viewModel.hub.brains.collectAsState()
        ModelPickerSheet(
            catalog = catalog,
            loading = loading,
            recents = recents,
            brains = brains.data,
            onDismiss = { modelSheet = false },
            onPick = { choice, global -> viewModel.models.select(choice, global) },
            onBrainPick = { viewModel.hub.brainSelect(it) },
            onRefresh = {
                viewModel.models.refreshReasoningCaps()
                viewModel.hub.refreshBrains()
                viewModel.models.refresh(force = true)
            },
        )
    }
}

@Composable
private fun AgentQuickTile(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(KeryxRadius.card)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .keryxPressScale(source)
            .keryxRaised(shape)
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), role = Role.Button, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = KeryxSpacing.s, vertical = KeryxSpacing.m),
    ) {
        androidx.compose.material3.Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(KeryxSpacing.xs))
        Text(
            label, fontSize = KeryxType.caption, fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** How full the context is, as the stat strip read it: the last reply's footer, else the ring. */
@Composable
internal fun agentContextPct(viewModel: ChatViewModel): Int? {
    val footer by viewModel.runtimeFooter.collectAsState()
    val ring by viewModel.contextUsage.collectAsState()
    return footer?.contextPct ?: ring?.let { u ->
        val to = u.compactAt.takeIf { it in 1..u.max } ?: u.max
        if (to > 0L) (u.used * 100 / to).toInt().coerceIn(0, 100) else null
    }
}

/**
 * The agent's own settings (3.2 places: they left Settings, which is only the app now). The cards
 * themselves live beside the screen they came from ([AgentSettingsCards] in SettingsDialog.kt),
 * so Settings' search still anchors them; this is their page on the agent's place, and where a
 * search hit for one of them lands, scrolled to and lit.
 */
@Composable
internal fun AgentSettingsTab(viewModel: ChatViewModel) {
    val scroll = rememberScrollState()
    var contentTop by remember { mutableStateOf(0f) }
    val pending by AgentPageJump.target.collectAsState()
    val focus = remember(pending, scroll) {
        SettingsFocus(target = pending, scroll = scroll, contentTop = { contentTop }) { AgentPageJump.target.value = null }
    }
    CompositionLocalProvider(LocalSettingsFocus provides focus) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .keryxEdgeFade(top = KeryxSpacing.m, bottom = KeryxSpacing.xl)
                .verticalScroll(scroll)
                .onGloballyPositioned { contentTop = it.positionInRoot().y - scroll.value }
                .padding(horizontal = KeryxSpacing.gutter),
        ) {
            AgentSettingsCards(viewModel)
            Spacer(Modifier.height(KeryxSpacing.xxl + KeryxSpacing.s))
        }
    }
}

/** The slash commands people reach for, as chips — one tap sends them into the open chat. */
@Composable
internal fun AgentQuickActions(viewModel: ChatViewModel, onDismiss: () -> Unit) {
    val currentRoom by viewModel.currentRoom.collectAsState()
    val haveRoom = currentRoom != null
    val actions = listOf(
        "/new" to stringResource(R.string.agent_qa_new_title),
        "/compress" to stringResource(R.string.agent_qa_compress_title),
        "/handoff" to stringResource(R.string.agent_qa_handoff_title),
        "/status" to stringResource(R.string.agent_spoke_status),
    )
    Column(Modifier.fillMaxWidth().padding(top = KeryxSpacing.group)) {
        KeryxSectionHeader(stringResource(R.string.agent_in_this_chat), modifier = Modifier.padding(start = KeryxSpacing.l, bottom = KeryxSpacing.s))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s)) {
            items(actions, key = { it.first }) { (cmd, title) ->
                val source = remember { MutableInteractionSource() }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .keryxPressScale(source)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = if (haveRoom) 0.14f else 0.06f))
                        .clickable(enabled = haveRoom, interactionSource = source, indication = androidx.compose.material3.ripple()) {
                            viewModel.composer.recordCommandUse(cmd)
                            viewModel.sendMessage(cmd)
                            onDismiss()
                        }
                        .padding(horizontal = KeryxSpacing.l, vertical = KeryxSpacing.s),
                ) {
                    Text(
                        title,
                        fontSize = KeryxType.body,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = if (haveRoom) 1f else 0.45f),
                    )
                }
            }
        }
        if (!haveRoom) Text(
            viewModel.lexicon.openOneFirst,
            fontSize = KeryxType.micro,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = KeryxSpacing.l, top = KeryxSpacing.s),
        )
    }
}

// --- MCP ---------------------------------------------------------------------------------------

@Composable
internal fun McpTab(viewModel: ChatViewModel) {
    val panel by viewModel.agent.mcp.collectAsState()
    val catalog by viewModel.agent.catalog.collectAsState()
    val catalogAvailable by viewModel.agent.catalogAvailable.collectAsState()
    val probes by viewModel.agent.probes.collectAsState()
    // The catalog is read when the spoke opens, not with the landing: it is a browse, not a count.
    LaunchedEffect(Unit) { viewModel.agent.refreshMcpCatalog() }
    var installing by remember { mutableStateOf<McpCatalogEntry?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var removing by remember { mutableStateOf<McpServer?>(null) }
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.fillMaxSize()) {
        PanelErrorLine(panel.error)
        val servers = panel.data
        if (servers == null) {
            if (panel.error == null) PanelLoading()
            return@Column
        }
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            if (servers.isEmpty()) item(key = "mcp-empty") {
                Text(
                    stringResource(R.string.agent_mcp_empty),
                    fontSize = KeryxType.body,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 20.dp),
                )
            } else {
                item(key = "mcp-group") {
                    val on = servers.count { it.enabled }
                    KeryxHubGroup(stringResource(R.string.agent_mcp_servers_on, on, servers.size), modifier = Modifier.animateContentSize(KeryxMotion.settleSize)) {
                        servers.forEachIndexed { i, s ->
                            if (i > 0) KeryxHubDivider()
                            McpRow(
                                s,
                                probe = probes[s.name],
                                onTest = { viewModel.agent.testMcp(s.name) },
                                // 3.0: sign an OAuth server in again, and take out one you added.
                                onSignIn = if (s.auth == "oauth" && s.plugin == null) ({
                                    viewModel.agent.signInMcp(s.name) { outcome ->
                                        when (outcome) {
                                            is AgentDelegate.McpAddOutcome.SignIn -> {
                                                viewModel.toast(context.getString(R.string.agent_mcp_signin_opening, s.name))
                                                runCatching { uri.openUri(outcome.url) }
                                            }
                                            is AgentDelegate.McpAddOutcome.Refused ->
                                                viewModel.toast(context.getString(R.string.agent_mcp_signin_failed, s.name, outcome.message.take(80)))
                                            else -> Unit
                                        }
                                    }
                                }) else null,
                                onRemove = if (s.plugin == null) ({ removing = s }) else null,
                            ) { viewModel.agent.setMcpEnabled(s.name, it) }
                        }
                    }
                }
                item(key = "mcp-note") {
                    Text(
                        stringResource(R.string.agent_mcp_note),
                        fontSize = KeryxType.micro,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 10.dp),
                    )
                }
            }
            item(key = "mcp-add") {
                TextButton(onClick = { adding = true }, modifier = Modifier.padding(top = 8.dp)) {
                    Text(stringResource(R.string.agent_mcp_add_url), fontSize = KeryxType.body)
                }
            }
            // Makeover: the dashboard's catalog — the approved servers, each showing what it
            // would run before it is installed. Hidden on a dashboard without the route.
            if (catalogAvailable == true) item(key = "mcp-catalog") {
                val entries = catalog.data
                when {
                    entries == null -> if (catalog.error == null) {
                        KeryxSkeleton(rows = 3, modifier = Modifier.padding(horizontal = 8.dp, vertical = 16.dp))
                    } else PanelErrorLine(catalog.error)
                    entries.isNotEmpty() -> KeryxHubGroup(
                        stringResource(R.string.mk_mcp_catalog, entries.count { !it.installed }),
                        modifier = Modifier.animateContentSize(KeryxMotion.settleSize),
                    ) {
                        entries.forEachIndexed { i, e ->
                            if (i > 0) KeryxHubDivider()
                            McpCatalogRow(e) { installing = e }
                        }
                    }
                }
            }
        }
    }
    installing?.let { entry -> McpInstallDialog(entry, viewModel) { installing = null } }
    if (adding) McpAddDialog(viewModel) { adding = false }
    removing?.let { s ->
        var busy by remember { mutableStateOf(false) }
        androidx.compose.material3.AlertDialog(
            shape = RoundedCornerShape(KeryxRadius.sheet),
            onDismissRequest = { if (!busy) removing = null },
            title = { Text(stringResource(R.string.agent_mcp_remove_title, s.name), fontSize = KeryxType.titleLarge) },
            text = { Text(stringResource(R.string.agent_mcp_remove_body), fontSize = KeryxType.body) },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    viewModel.agent.removeMcp(s.name) { busy = false; removing = null }
                }) { Text(stringResource(R.string.agent_plugin_remove), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { removing = null }) { Text(stringResource(R.string.mk_cancel)) } },
        )
    }
}

@Composable
private fun McpRow(
    s: McpServer,
    probe: AgentDelegate.ProbeState?,
    onTest: () -> Unit,
    onSignIn: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    onToggle: (Boolean) -> Unit,
) {
    val dim by androidx.compose.animation.core.animateFloatAsState(
        if (s.enabled) 1f else 0.55f, KeryxMotion.glide, label = "mcpDim",
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f).graphicsLayer { alpha = dim }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        s.name, fontSize = KeryxType.title, fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(8.dp))
                    TransportBadge(s.transport)
                }
                if (s.target.isNotBlank()) Text(
                    middleEllipsis(s.target, 44),
                    fontSize = KeryxType.caption,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp),
                )
                val extras = listOfNotNull(
                    s.envCount.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.agent_mcp_env_vars, it, it) },
                    s.auth?.let { stringResource(R.string.agent_mcp_auth, it) },
                    s.plugin?.let { stringResource(R.string.agent_mcp_from_plugin, it) },
                )
                if (extras.isNotEmpty()) Text(
                    extras.joinToString(" · "),
                    fontSize = KeryxType.micro,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            McpTestPill(testing = probe == AgentDelegate.ProbeState.Testing, onClick = onTest)
            Spacer(Modifier.width(8.dp))
            Switch(checked = s.enabled, onCheckedChange = onToggle, enabled = s.plugin == null)
        }
        AnimatedVisibility(probe != null && probe != AgentDelegate.ProbeState.Testing, enter = keryxReveal(), exit = keryxConceal()) {
            if (probe != null) McpProbeResult(probe)
        }
        if (onSignIn != null || onRemove != null) Row {
            onSignIn?.let {
                TextButton(onClick = it, contentPadding = PaddingValues(horizontal = 0.dp)) {
                    Text(stringResource(R.string.agent_mcp_signin), fontSize = KeryxType.caption)
                }
                Spacer(Modifier.width(16.dp))
            }
            onRemove?.let {
                TextButton(onClick = it, contentPadding = PaddingValues(horizontal = 0.dp)) {
                    Text(stringResource(R.string.agent_plugin_remove), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

/** The dashboard's Test, as a small pill: connect, list the tools, let go. */
@Composable
private fun McpTestPill(testing: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val accent = MaterialTheme.colorScheme.primary
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .keryxPressScale(source)
            .clip(CircleShape)
            .border(1.dp, accent.copy(alpha = 0.45f), CircleShape)
            .clickable(enabled = !testing, interactionSource = source, indication = androidx.compose.material3.ripple(), onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        if (testing) {
            KeryxBreathingDot(color = accent, alive = true, size = 6.dp)
            Spacer(Modifier.width(5.dp))
        }
        Text(
            stringResource(if (testing) R.string.mk_mcp_testing else R.string.mk_mcp_test),
            fontSize = KeryxType.micro,
            fontWeight = FontWeight.SemiBold,
            color = keryxAccentInk(accent),
        )
    }
}

/** A test's answer under its row: what the server offers, or why it couldn't be reached. */
@Composable
private fun McpProbeResult(state: AgentDelegate.ProbeState) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        when (state) {
            AgentDelegate.ProbeState.Testing -> Unit
            is AgentDelegate.ProbeState.Done -> {
                val p = state.probe
                if (p.ok) {
                    val extras = listOfNotNull(
                        p.prompts.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.mk_mcp_prompts, it, it) },
                        p.resources.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.mk_mcp_resources, it, it) },
                    )
                    Text(
                        (listOf("✓ " + pluralStringResource(R.plurals.mk_mcp_test_ok, p.tools.size, p.tools.size)) + extras)
                            .joinToString(" · "),
                        fontSize = KeryxType.caption,
                        fontWeight = FontWeight.SemiBold,
                        color = KeryxStatus.good,
                    )
                    if (p.tools.isNotEmpty()) Text(
                        p.tools.joinToString(", ") { it.first },
                        fontSize = KeryxType.micro,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                } else McpProbeError(p.error.orEmpty())
            }
            is AgentDelegate.ProbeState.Failed -> McpProbeError(state.message)
        }
    }
}

@Composable
private fun McpProbeError(message: String) {
    Text(
        if (message.isBlank()) stringResource(R.string.mk_mcp_test_unsupported)
        else "✕ " + stringResource(R.string.mk_mcp_test_failed, chat.keryx.core.model.FriendlyError.of(message)),
        fontSize = KeryxType.caption,
        color = KeryxStatus.bad,
        maxLines = 4, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun McpCatalogRow(e: McpCatalogEntry, onInstall: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    e.name, fontSize = KeryxType.title, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(8.dp))
                TransportBadge(e.transport)
            }
            if (e.description.isNotBlank()) Text(
                e.description,
                fontSize = KeryxType.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
            val notes = listOfNotNull(
                e.requiredEnv.size.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.mk_mcp_catalog_keys, it, it) },
                if (e.needsInstall) stringResource(R.string.mk_mcp_catalog_builds) else null,
                if (e.authType == "oauth") stringResource(R.string.mk_mcp_catalog_oauth) else null,
            )
            if (notes.isNotEmpty()) Text(
                notes.joinToString(" · "),
                fontSize = KeryxType.micro,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        if (e.installed) Text(
            stringResource(R.string.mk_mcp_installed),
            fontSize = KeryxType.micro,
            fontWeight = FontWeight.SemiBold,
            color = KeryxStatus.good,
        ) else OutlinedButton(onClick = onInstall) {
            Text(stringResource(R.string.mk_mcp_install), fontSize = KeryxType.body)
        }
    }
}

/**
 * Before an install: what it is, what it will run (the catalog's trust model is that you read
 * this first), the build step and sign-in it needs, and a field for each credential it declares.
 */
@Composable
private fun McpInstallDialog(entry: McpCatalogEntry, viewModel: ChatViewModel, onDismiss: () -> Unit) {
    val values = remember(entry.name) { mutableStateMapOf<String, String>() }
    var busy by remember { mutableStateOf(false) }
    val ready = entry.requiredEnv.all { !it.required || values[it.name].orEmpty().isNotBlank() }
    // Hoisted: the outcome lands in a callback, where stringResource can't be called.
    val context = androidx.compose.ui.platform.LocalContext.current
    val installedText = stringResource(R.string.mk_mcp_installed_toast, entry.name)
    val buildingText = stringResource(R.string.mk_mcp_building_toast, entry.name)
    val unsupportedText = stringResource(R.string.mk_mcp_install_unsupported)
    androidx.compose.material3.AlertDialog(
        shape = RoundedCornerShape(KeryxRadius.sheet),
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.mk_mcp_install_title, entry.name), fontSize = KeryxType.titleLarge) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                if (entry.description.isNotBlank()) Text(entry.description, fontSize = KeryxType.body)
                if (entry.target.isNotBlank()) {
                    Text(stringResource(R.string.mk_mcp_install_runs), fontSize = KeryxType.caption, fontWeight = FontWeight.SemiBold)
                    Text(
                        entry.target,
                        fontSize = KeryxType.caption,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(KeryxRadius.field))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                            .padding(10.dp),
                    )
                }
                if (entry.needsInstall) Text(
                    stringResource(R.string.mk_mcp_install_builds, entry.installUrl ?: entry.name),
                    fontSize = KeryxType.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (entry.authType == "oauth") Text(
                    stringResource(R.string.mk_mcp_install_oauth),
                    fontSize = KeryxType.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                entry.requiredEnv.forEach { spec ->
                    val secretish = Regex("KEY|TOKEN|SECRET|PASSWORD", RegexOption.IGNORE_CASE).containsMatchIn(spec.name)
                    OutlinedTextField(
                        value = values[spec.name].orEmpty(),
                        onValueChange = { values[spec.name] = it },
                        label = { Text(spec.prompt, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingText = { Text(spec.name, fontFamily = FontFamily.Monospace) },
                        singleLine = true,
                        enabled = !busy,
                        visualTransformation = if (secretish) androidx.compose.ui.text.input.PasswordVisualTransformation()
                        else androidx.compose.ui.text.input.VisualTransformation.None,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (entry.requiredEnv.isNotEmpty()) Text(
                    stringResource(R.string.mk_mcp_install_env_note),
                    fontSize = KeryxType.micro,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = ready && !busy,
                onClick = {
                    busy = true
                    viewModel.agent.installMcp(entry, values.toMap()) { outcome ->
                        busy = false
                        when (outcome) {
                            AgentDelegate.InstallOutcome.Installed -> { viewModel.toast(installedText); onDismiss() }
                            AgentDelegate.InstallOutcome.Building -> { viewModel.toast(buildingText); onDismiss() }
                            AgentDelegate.InstallOutcome.Unsupported -> { viewModel.toast(unsupportedText); onDismiss() }
                            is AgentDelegate.InstallOutcome.Refused -> viewModel.toast(
                                context.getString(R.string.mk_mcp_install_refused, entry.name, outcome.message.take(120)),
                            )
                        }
                    }
                },
            ) { Text(stringResource(if (busy) R.string.mk_mcp_installing else R.string.mk_mcp_install)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.mk_cancel)) }
        },
    )
}

@Composable
private fun TransportBadge(transport: String) {
    val color = when (transport) {
        "http" -> MaterialTheme.colorScheme.primary
        "stdio" -> KeryxStatus.warn
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        transport.uppercase(),
        fontSize = KeryxType.micro,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.sp,
        color = color,
        modifier = Modifier
            .border(0.75.dp, color.copy(alpha = 0.6f), RoundedCornerShape(5.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

/** Keep the start and the end of a long path — the end is where the name is. */
internal fun middleEllipsis(s: String, max: Int): String {
    if (s.length <= max) return s
    val head = max / 3
    val tail = max - head - 1
    return s.take(head) + "…" + s.takeLast(tail)
}

// --- Soul --------------------------------------------------------------------------------------

@Composable
internal fun SoulTab(viewModel: ChatViewModel) {
    val panel by viewModel.agent.soul.collectAsState()
    var editing by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val soul = panel.data

    Column(Modifier.fillMaxSize()) {
        PanelErrorLine(panel.error)
        when {
            soul == null -> if (panel.error == null) PanelLoading()
            editing -> Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = KeryxType.body, fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    shape = RoundedCornerShape(KeryxRadius.sheet),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                ) {
                    Text(
                        pluralStringResource(R.plurals.agent_soul_chars_note, draft.length, draft.length),
                        fontSize = KeryxType.micro,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { editing = false }, enabled = !saving) { Text(stringResource(R.string.mk_cancel)) }
                    Spacer(Modifier.width(6.dp))
                    Button(
                        onClick = {
                            saving = true
                            viewModel.agent.saveSoul(draft) { ok -> saving = false; if (ok) editing = false }
                        },
                        enabled = !saving && draft != soul.content,
                    ) { Text(if (saving) stringResource(R.string.agent_saving) else stringResource(R.string.agent_save)) }
                }
            }
            else -> Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                    Text(
                        if (soul.exists) stringResource(R.string.agent_soul_info, soul.profile, soul.content.length)
                        else stringResource(R.string.agent_soul_missing, soul.profile),
                        fontSize = KeryxType.micro,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f).padding(start = 6.dp),
                    )
                    OutlinedButton(onClick = { draft = soul.content; editing = true }) {
                        Text(if (soul.exists) stringResource(R.string.agent_edit) else stringResource(R.string.agent_write_one), fontSize = KeryxType.body)
                    }
                }
                if (soul.exists) {
                    val shape = RoundedCornerShape(KeryxRadius.sheet)
                    Text(
                        soul.content,
                        fontSize = KeryxType.body,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 19.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp)
                            .clip(shape)
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                            .border(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.18f), shape)
                            .padding(16.dp),
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

// --- The drawer's door -------------------------------------------------------------------------

/**
 * The way in (makeover): the drawer's first card is the agent itself — its tile, its name, what
 * it is running and whether the line is up — and a tap opens its page. Until now the page sat
 * behind the model strip at the drawer's foot, a door nobody knew was one.
 */
@Composable
internal fun AgentDoorCard(viewModel: ChatViewModel, onOpen: () -> Unit) {
    val health by viewModel.linkHealth.collectAsState()
    val caps by viewModel.hub.reasoningCaps.collectAsState()
    val profile by viewModel.agent.profile.collectAsState()
    // The profile comes with the SOUL read; one read the first time the drawer shows this card.
    LaunchedEffect(Unit) { if (profile == null) viewModel.agent.refreshSoul() }
    val name = agentDisplayName(viewModel)
    val accent = MaterialTheme.colorScheme.primary
    val accent2 = MaterialTheme.colorScheme.tertiary
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(KeryxRadius.sheet)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .keryxPressScale(source)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .border(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.18f), shape)
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), onClick = onOpen)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Box {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(Brush.linearGradient(listOf(accent.copy(alpha = 0.9f), accent2.copy(alpha = 0.75f)))),
            ) {
                Text(
                    name.take(1).uppercase(),
                    fontFamily = chat.keryx.app.theme.CinzelFamily,
                    fontSize = KeryxType.display,
                    color = contrastColorFor(accent),
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(13.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface),
            ) {
                KeryxBreathingDot(
                    color = linkHealthColor(health),
                    alive = health == LinkHealth.LIVE || health == LinkHealth.OK,
                    size = 8.dp,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                name, fontSize = KeryxType.title, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(caps?.model?.takeIf { it.isNotBlank() }, linkHealthLabel(health)).joinToString(" · "),
                fontSize = KeryxType.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        androidx.compose.material3.Icon(
            KeryxGlyphs.ChevronRight, contentDescription = stringResource(R.string.agent_open_agent_page),

            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.size(20.dp),
        )
    }
}
