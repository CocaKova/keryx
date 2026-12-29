package chat.keryx.app.presentation.ui.components

import chat.keryx.app.R
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.app.presentation.LinkHealth

/**
 * The Gateway: one place for the machine Keryx is pointed at.
 *
 * Until 2.5 this was a single "Agent Hub" carrying six tabs, and the tab's *index* was the thing
 * the code reasoned about. 2.5 made a panel a value ([HubPanel]) and split the six into two
 * doors — Gateway (status, controls, jobs) and Workshop (sessions, skills, tools) — because six
 * tabs in one scrollable row made you read all of them to answer either question.
 *
 * 2.10 puts them back under one door without bringing the row back. The landing is what the
 * machine is doing — status, brain, the last turn — and the rest are **spokes**: a row each,
 * with one line of what is behind it, opened one at a time with a way back. It is the shape
 * Settings already has, and the shape the Hermes Desktop gives its own management overlays
 * (a master list, one detail at a time). Nothing is read that was not asked for; nothing is a
 * tab you have to know exists.
 *
 * A panel is still a value: [HubPanel] carries its label, its glyph, its ONE definition of
 * "get current" (first visit, the poll and the header button all call exactly that) and its
 * body. The registry below is the only place the app says which spokes exist.
 */
class HubPanelScope(
    val viewModel: ChatViewModel,
    val health: LinkHealth,
    /** Leave the space entirely — a panel that hands you back to a room uses this. */
    val closeSpace: () -> Unit,
)

/**
 * One spoke of the Gateway.
 *
 * @param id stable across releases: it names the panel in saved state and is what a deep link
 *   would address. Never rename casually — the label is what you change to re-word the UI.
 * @param live whether the panel's data moves on its own (job runs, session activity) and should
 *   re-poll while visible. Panels that only change on operator action stay fetch-once.
 * @param refresh the panel's ONE definition of "get current".
 * @param subtitle the spoke row's second line, read off the delegate's current state — a count,
 *   a model name — so the landing says what is behind each door before you open it.
 */
data class HubPanel(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val live: Boolean = false,
    val refresh: (ChatViewModel) -> Unit,
    val subtitle: @Composable (ChatViewModel) -> String,
    val content: @Composable (HubPanelScope) -> Unit,
    /** Whether the landing lists this spoke at all (2.16): false when the route behind it is
     *  one this gateway (or this door) doesn't have — an older Hermes hides the door, it
     *  doesn't show one that only ever errors. */
    val shown: @Composable (ChatViewModel) -> Boolean = { true },
    /** The labelled card the landing files it under (makeover) — [AGENT_GROUPS] orders them. */
    val group: String = "Runs",
    /** A short count or value at the row's end ("12", "9 of 12"); null for none. */
    val trailing: @Composable (ChatViewModel) -> String? = { null },
    /** The label as the screen shows it, from strings (makeover spokes, ready for translation);
     *  null shows [label]. [label] stays the registry's stable English name either way. */
    @androidx.annotation.StringRes val labelRes: Int? = null,
)

/** What the landing row and the spoke's title read. */
@Composable
internal fun HubPanel.shownLabel(): String = labelRes?.let { androidx.compose.ui.res.stringResource(it) } ?: label

/**
 * The landing's cards, in order (3.2 places): what the agent knows, what it can use, and how it
 * runs. Five cards (Mind, Reach, Work, Self, Machine) named the parts of an agent; three name the
 * questions people bring to its page, so each answer is one card away.
 */
val AGENT_GROUPS = listOf("Knows", "Uses", "Runs")

/** A card's heading as the screen shows it; [AGENT_GROUPS] keeps the stable English ids. */
@Composable
private fun agentGroupLabel(group: String): String = when (group) {
    "Knows" -> stringResource(R.string.place32_group_knows)
    "Uses" -> stringResource(R.string.place32_group_uses)
    "Runs" -> stringResource(R.string.place32_group_runs)
    else -> group
}

/** The agent's own settings (3.2: moved here from Settings, which is only the app now). */
internal const val AGENT_SETTINGS_SPOKE = "agent-settings"

private const val HUB_POLL_MS = 10_000L
private const val LANDING = "status"

/** The spokes, in the order the landing lists them, card by card (3.2): knows, uses, runs. */
val GATEWAY_SPOKES: List<HubPanel> = listOf(
    HubPanel(
        id = "memory",
        label = "Memory",
        labelRes = R.string.agent_spoke_memory,
        icon = KeryxGlyphs.Bookmark,
        refresh = { vm -> vm.memory.refresh() },
        subtitle = { vm -> memorySubtitle(vm) },
        content = { MemoryTab(it.viewModel) },
        group = "Knows",
        shown = { vm ->
            val available by vm.memory.available.collectAsState()
            vm.transportIsDirect && available != false
        },
    ),
    HubPanel(
        id = "skills",
        label = "Skills",
        labelRes = R.string.agent_spoke_skills,
        icon = KeryxGlyphs.Star,
        refresh = { vm -> vm.hub.refreshSkills() },
        subtitle = { stringResource(R.string.agent_skills_sub) },
        content = { SkillsTab(it.viewModel) },
        group = "Knows",
        trailing = { vm ->
            val skills by vm.hub.skills.collectAsState()
            skills.data?.let { l ->
                if (l.any { it.enabled != null }) stringResource(R.string.agent_n_of_m, l.count { it.enabled != false }, l.size) else l.size.toString()
            }
        },
    ),
    HubPanel(
        id = "soul",
        label = "Soul",
        labelRes = R.string.agent_spoke_soul,
        icon = KeryxGlyphs.Star,
        refresh = { vm -> vm.agent.refreshSoul() },
        subtitle = { vm ->
            val soul by vm.agent.soul.collectAsState()
            soul.data?.let { s -> if (s.exists) soulGist(s.content) else stringResource(R.string.agent_soul_sub_none) }
                ?: stringResource(R.string.agent_soul_sub)
        },
        content = { SoulTab(it.viewModel) },
        shown = { vm ->
            // Only once the gateway has answered: no door (Matrix, the demo) means no row at all.
            val available by vm.agent.soulAvailable.collectAsState()
            vm.transportIsDirect && available == true
        },
        group = "Knows",
    ),
    HubPanel(
        id = "tools",
        label = "Tools",
        labelRes = R.string.agent_spoke_tools,
        icon = KeryxGlyphs.Plug,
        refresh = { vm -> vm.hub.refreshToolsets() },
        subtitle = { stringResource(R.string.agent_tools_sub) },
        content = { ToolsTab(it.viewModel) },
        group = "Uses",
        trailing = { vm ->
            val toolsets by vm.hub.toolsets.collectAsState()
            toolsets.data?.toolsets?.size?.toString()
        },
    ),
    // The makeover's two new rooms: stock dashboard routes, the ones Hermes Mobile reads.
    HubPanel(
        id = "mcp",
        label = "MCP servers",
        labelRes = R.string.agent_spoke_mcp,
        icon = KeryxGlyphs.Routes,
        refresh = { vm -> vm.agent.refreshMcp() },
        subtitle = { vm ->
            val mcp by vm.agent.mcp.collectAsState()
            mcp.data?.filter { it.enabled }?.take(3)?.joinToString(", ") { it.name }?.ifBlank { null }
                ?: stringResource(R.string.agent_mcp_sub)
        },
        content = { McpTab(it.viewModel) },
        shown = { vm ->
            // Only once the gateway has answered: no door (Matrix, the demo) means no row at all.
            val available by vm.agent.mcpAvailable.collectAsState()
            vm.transportIsDirect && available == true
        },
        group = "Uses",
        trailing = { vm ->
            val mcp by vm.agent.mcp.collectAsState()
            mcp.data?.let { l -> stringResource(R.string.agent_n_of_m, l.count { it.enabled }, l.size) }
        },
    ),
    // 3.0: the agent's plugins, the dashboard's plugin hub. Stock routes; hidden without them.
    HubPanel(
        id = "plugins",
        label = "Plugins",
        labelRes = R.string.agent_spoke_plugins,
        icon = KeryxGlyphs.Wrench,
        refresh = { vm -> vm.agent.refreshPlugins() },
        subtitle = { vm ->
            val plugins by vm.agent.plugins.collectAsState()
            plugins.data?.filter { !it.bundled && it.enabled }?.take(3)?.joinToString(", ") { it.name }?.ifBlank { null }
                ?: stringResource(R.string.agent_plugins_sub)
        },
        content = { PluginsTab(it.viewModel) },
        shown = { vm ->
            // Unknown until the spoke has been opened once (the landing doesn't ask): show it on
            // the direct door, and hide it only once a gateway has said it has no plugin hub.
            val available by vm.agent.pluginsAvailable.collectAsState()
            vm.transportIsDirect && !vm.isDemo && available != false
        },
        group = "Uses",
        trailing = { vm ->
            val plugins by vm.agent.plugins.collectAsState()
            plugins.data?.filterNot { it.bundled }?.let { l -> stringResource(R.string.agent_n_of_m, l.count { it.enabled }, l.size) }
        },
    ),
    HubPanel(
        id = "sessions",
        label = "Sessions",
        labelRes = R.string.agent_spoke_sessions,
        icon = KeryxGlyphs.Stack,
        live = true,
        refresh = { vm -> vm.hub.refreshSessions() },
        subtitle = { stringResource(R.string.agent_sessions_sub) },
        content = { SessionsTab(it.viewModel, it.closeSpace) },
        group = "Runs",
        trailing = { vm ->
            val sessions by vm.hub.sessions.collectAsState()
            sessions.data?.size?.toString()
        },
    ),
    HubPanel(
        id = "jobs",
        label = "Jobs",
        labelRes = R.string.agent_spoke_jobs,
        icon = KeryxGlyphs.Calendar,
        live = true,
        refresh = { vm -> vm.hub.refreshJobs() },
        subtitle = { stringResource(R.string.agent_jobs_sub) },
        content = { JobsTab(it.viewModel) },
        group = "Runs",
        trailing = { vm ->
            val jobs by vm.hub.jobs.collectAsState()
            jobs.data?.size?.toString()
        },
    ),
    // Makeover: what the work cost — the dashboard's Analytics, on the agent's page.
    HubPanel(
        id = "usage",
        label = "Usage",
        labelRes = chat.keryx.app.R.string.mk_usage,
        icon = KeryxGlyphs.Bars,
        refresh = { vm -> vm.agent.refreshUsage() },
        subtitle = { vm -> usageSubtitle(vm) },
        content = { UsageTab(it.viewModel) },
        shown = { vm ->
            // Only once the gateway has answered: no door (Matrix, the demo) means no row at all.
            val available by vm.agent.usageAvailable.collectAsState()
            vm.transportIsDirect && available == true
        },
        group = "Runs",
        trailing = { vm -> usageTrailing(vm) },
    ),
    HubPanel(
        id = "health",
        label = "Status",
        labelRes = R.string.agent_spoke_status,
        icon = KeryxGlyphs.Pulse,
        live = true,
        refresh = { vm -> vm.hub.refreshHealth(); vm.hub.refreshModels() },
        subtitle = { stringResource(R.string.agent_status_sub) },
        content = { StatusTab(it.viewModel, it.health, it.closeSpace) },
        // The old stat strip's context reading (3.2): how full the open chat's context is.
        trailing = { vm ->
            val context = stringResource(R.string.agent_stat_context)
            agentContextPct(vm)?.let { "$it% $context" }
        },
        group = "Runs",
    ),
    HubPanel(
        id = "update",
        label = "Update",
        labelRes = R.string.agent_spoke_update,
        icon = KeryxGlyphs.Download,
        refresh = { vm -> vm.hermesUpdate.refresh() },
        subtitle = { vm -> updateSubtitle(vm) },
        content = { UpdateTab(it.viewModel) },
        group = "Runs",
        shown = { vm ->
            val available by vm.hermesUpdate.available.collectAsState()
            available != false
        },
    ),
    HubPanel(
        id = "controls",
        label = "Controls",
        labelRes = R.string.agent_spoke_controls,
        icon = KeryxGlyphs.Sliders,
        refresh = { vm -> vm.hub.refreshConfig(); vm.hub.refreshBrains(); vm.hub.refreshReasoningCaps() },
        subtitle = { vm ->
            val caps by vm.hub.reasoningCaps.collectAsState()
            caps?.model?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.agent_controls_sub_model, it) }
                ?: stringResource(R.string.agent_controls_sub)
        },
        content = { ControlsTab(it.viewModel) },
        group = "Runs",
    ),
    // 3.2 places: Settings → Agent moved here. Settings is only the app now; what the agent
    // shows and how a chat with it starts belongs on the agent's own page.
    HubPanel(
        id = AGENT_SETTINGS_SPOKE,
        label = "Agent settings",
        labelRes = R.string.place32_agent_settings,
        icon = KeryxGlyphs.Person,
        refresh = { vm -> vm.hub.refreshReasoningCaps(); vm.hub.refreshHealth() },
        subtitle = { stringResource(R.string.place32_agent_settings_sub) },
        content = { AgentSettingsTab(it.viewModel) },
        group = "Runs",
    ),
)

@Composable
fun GatewaySpace(viewModel: ChatViewModel, health: LinkHealth, onDismiss: () -> Unit) {
    val gatewayUrl by viewModel.gatewayUrl.collectAsState()
    // The open spoke, by id — survives recreation so a rotation mid-Jobs stays on Jobs.
    var spokeId by rememberSaveable { mutableStateOf<String?>(null) }
    val spoke = GATEWAY_SPOKES.firstOrNull { it.id == spokeId }
    BackHandler(enabled = spoke != null) { spokeId = null }
    // A Settings search hit for one of the agent's own settings (3.2) lands on their spoke;
    // the spoke scrolls to the row, lights it, and clears the request.
    val agentJump by AgentPageJump.target.collectAsState()
    LaunchedEffect(agentJump) { if (agentJump != null) spokeId = AGENT_SETTINGS_SPOKE }

    // The landing's own refresh: health, models, caps — and one pull of each spoke's data, so
    // the rows can say what is behind them. Once per opening; the spokes re-pull on visit.
    val refreshLanding: (ChatViewModel) -> Unit = remember {
        { vm ->
            vm.hub.refreshHealth(); vm.hub.refreshModels(); vm.hub.refreshReasoningCaps()
            // Not Plugins: the gateway builds that list slowly (22–109 s on a busy one, 11-04), and
            // the landing only wanted a count. It is read when its spoke opens.
            GATEWAY_SPOKES.filter { it.id != "plugins" }.forEach { it.refresh(vm) }
        }
    }
    val visibleId = spoke?.id ?: LANDING
    val fetched = remember { mutableSetOf<String>() }
    LaunchedEffect(visibleId) {
        if (!fetched.add(visibleId)) return@LaunchedEffect
        if (spoke == null) refreshLanding(viewModel) else spoke.refresh(viewModel)
    }
    // Live refresh (1.20): what is on screen re-polls while the space is open; the landing's
    // health is live, and so is any spoke that says so. Suspended while the app backgrounds.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(visibleId, lifecycleOwner) {
        if (spoke != null && !spoke.live) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                kotlinx.coroutines.delay(HUB_POLL_MS)
                if (spoke == null) viewModel.hub.refreshHealth() else spoke.refresh(viewModel)
            }
        }
    }

    KeryxSpace(
        title = spoke?.shownLabel() ?: stringResource(R.string.agent_gateway_title),
        hint = if (spoke == null) chat.keryx.app.presentation.tour.KeryxHints.GATEWAY else null,
        onClose = onDismiss,
        onBack = if (spoke != null) ({ spokeId = null }) else null,
        standalone = false,
        liveSlot = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 3.2: the gateway's health as a heartbeat beside its words: even while good,
                // uneven while it is being checked, still when it can't be reached.
                LinkHeartDot(health = health, color = linkHealthColor(health), size = 7.dp)
                Spacer(Modifier.width(KeryxSpacing.s))
                Text(
                    text = linkHealthLabel(health) +
                        // Signed in, the gateway is the address signed in to; the Link beside it may not exist.
                        ((if (viewModel.transportIsDirect) viewModel.directGatewayUrl else gatewayUrl).takeIf { it.isNotBlank() }?.let { url ->
                            " · " + url.removePrefix("https://").removePrefix("http://").trimEnd('/')
                        } ?: ""),
                    fontSize = KeryxType.micro,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        },
        actions = {
            IconButton(onClick = { if (spoke == null) refreshLanding(viewModel) else spoke.refresh(viewModel) }) {
                Icon(KeryxGlyphs.Refresh, contentDescription = stringResource(R.string.agent_refresh),
                    tint = MaterialTheme.colorScheme.primary)
            }
        },
    ) {
        Spacer(Modifier.height(KeryxSpacing.xs))
        val scope = remember(viewModel, health, onDismiss) { HubPanelScope(viewModel, health, onDismiss) }
        // Stepping into a spoke and back is a page turn, not a pager — the same settle/leave
        // pair every other place uses.
        val reduced by rememberReducedMotion()
        val pages = rememberGrowPages()
        AnimatedContent(
            targetState = spoke,
            // 3.1: a spoke grows out of the row you pressed and folds back into it on the way home.
            transitionSpec = { pages.transition(deeper = targetState != null) },
            label = "gatewaySpoke",
            modifier = pages.track(Modifier.fillMaxSize()),
        ) { page ->
            val reveal = pageReveal(pages, isDeeper = page != null, reduced = reduced, surface = MaterialTheme.colorScheme.background)
            Box(modifier = reveal.fillMaxSize()) {
                if (page == null) {
                    AgentLanding(viewModel, health, onDismiss) { spokeId = it }
                } else page.content(scope)
            }
        }
    }
}

/**
 * The landing (3.2 places): the agent itself up top (its live face, its name, one line of what it
 * is doing), the three things people come here to do as raised tiles, then every spoke filed into
 * one of three labelled cards with a count at the end. The old stat strip's numbers moved onto
 * the rows they described: context on Status, the schedule's size on Schedule, live turns in the
 * header. The brain rows, platforms and models live one tap down in Status.
 */
@Composable
private fun AgentLanding(
    viewModel: ChatViewModel,
    health: LinkHealth,
    onDismiss: () -> Unit,
    open: (String) -> Unit,
) {
    val panel by viewModel.hub.health.collectAsState()
    val console by viewModel.console.ui.collectAsState()
    androidx.compose.foundation.lazy.LazyColumn(
        modifier = Modifier.keryxEdgeFade(top = KeryxSpacing.m, bottom = KeryxSpacing.xl),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = KeryxSpacing.gutter, end = KeryxSpacing.gutter, bottom = KeryxSpacing.xxl,
        ),
    ) {
        item(key = "hero") { AgentHero(viewModel, health) }
        item(key = "quick") { AgentQuickTiles(viewModel, onDismiss) }
        item(key = "error") { PanelErrorLine(panel.error) }
        if (console.live) item(key = "live") {
            KeryxHubGroup {
                KeryxHubRow(KeryxGlyphs.Play, stringResource(R.string.agent_turn_live_row), console.prompt.take(80)) { open("sessions") }
            }
        }
        AGENT_GROUPS.forEach { group ->
            item(key = "group-$group") {
                val rows = GATEWAY_SPOKES.filter { it.group == group && it.shown(viewModel) }
                if (rows.isNotEmpty()) KeryxHubGroup(agentGroupLabel(group)) {
                    rows.forEachIndexed { i, p ->
                        if (i > 0) KeryxHubDivider()
                        KeryxHubRow(
                            icon = p.icon, title = p.shownLabel(), subtitle = p.subtitle(viewModel),
                            trailing = p.trailing(viewModel), onClick = { open(p.id) },
                        )
                    }
                }
            }
        }
        item(key = "actions") { AgentQuickActions(viewModel, onDismiss) }
    }
}

/** Link-health → status color, in the shared semantic palette. */
@Composable
internal fun linkHealthColor(health: LinkHealth): Color = when (health) {
    LinkHealth.LIVE, LinkHealth.OK -> KeryxStatus.good
    LinkHealth.UNKNOWN -> KeryxStatus.warn
    LinkHealth.OFF -> KeryxStatus.idle
    else -> KeryxStatus.bad
}

/** One-line description of a link-health state, shared by the header and the Status panel. */
@Composable
internal fun linkHealthLabel(health: LinkHealth): String = when (health) {
    LinkHealth.LIVE -> stringResource(R.string.agent_link_live)
    LinkHealth.OK -> stringResource(R.string.agent_link_ok)
    LinkHealth.UNKNOWN -> stringResource(R.string.agent_link_checking)
    LinkHealth.OFF -> stringResource(R.string.agent_link_sidechannel_off)
    else -> stringResource(R.string.agent_link_unreachable)
}

