package chat.keryx.app.presentation.ui

import chat.keryx.app.presentation.ui.components.keryxRaised
import chat.keryx.app.presentation.ui.components.keryxSunken
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import chat.keryx.app.R
import chat.keryx.app.presentation.tour.tourTarget
import chat.keryx.app.presentation.tour.KeryxTour
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import chat.keryx.app.presentation.ui.components.KeryxMotion
import chat.keryx.app.presentation.ui.components.keryxPop
import chat.keryx.app.presentation.ui.components.keryxVanish
import chat.keryx.app.presentation.ui.components.keryxPressScale
import chat.keryx.app.presentation.ui.components.keryxPressable
import chat.keryx.app.presentation.ui.components.keryxItem
import chat.keryx.app.presentation.ui.components.keryxSelectPop
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import chat.keryx.app.presentation.ui.components.KeryxGlyphs
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ViewKanban
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.Construction
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Handyman
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.widthIn
import chat.keryx.core.model.RoomInvite
import chat.keryx.core.model.RoomProfile
import chat.keryx.core.model.RoomSigil
import chat.keryx.core.model.RoomSigils
import chat.keryx.core.model.RoomType
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.app.presentation.ui.components.KeryxRadius
import chat.keryx.app.presentation.ui.components.contrastColorFor
import chat.keryx.app.presentation.ui.components.RoomSigilAvatar
import chat.keryx.app.theme.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredWidthIn
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.liveRegion
import chat.keryx.app.presentation.ui.components.keryxLightSweep
import androidx.compose.runtime.setValue
import chat.keryx.app.presentation.ui.components.KeryxType
import chat.keryx.app.presentation.ui.components.KeryxSpacing
import chat.keryx.app.presentation.ui.components.keryxReveal
import chat.keryx.app.presentation.ui.components.keryxConceal
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager

/** The deck rows that are cron tiles, not roster sessions — see [chat.keryx.core.model.CronTiles]. */
private const val CRON_TILE_SOURCE = "cron-tile"

/**
 * Roster rows the session list leaves to the door that owns them: a bot's forever-chat (the
 * Bots door lists it under its bot) and a scheduled run (the Runs door is where you read
 * reports). Both are real rows everywhere else in the app — this is a list, not a ledger.
 */
private val HIDDEN_ROSTER_SOURCES = setOf(
    chat.keryx.app.presentation.BotsDelegate.BOT_SOURCE,
    chat.keryx.app.transport.direct.DirectTransport.CRON_SOURCE,
)

/** The drawer's lenses (2.10) — saved by name across recreation, never across a process. */
private const val LENS_NEEDS_YOU = "needs"
private const val LENS_RUNNING = "running"
private const val LENS_UNREAD = "unread"
private const val LENS_ARCHIVED = "archived"

/** A palette hit that is not a room: a place or a command. Same row height as a room row's
 *  first line, so a mixed result list reads as one list. */
@Composable
private fun PaletteRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String?,
    mono: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(KeryxRadius.field))
            .keryxPressable(onClick = onClick)
            .padding(start = 8.dp, end = KeryxSpacing.m, top = KeryxSpacing.s, bottom = KeryxSpacing.s),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = KeryxType.title,
                fontWeight = FontWeight.Medium,
                fontFamily = if (mono) androidx.compose.ui.text.font.FontFamily.Monospace else null,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) Text(
                subtitle,
                color = chat.keryx.app.theme.quietInk(alpha = 0.75f),
                fontSize = KeryxType.caption,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            KeryxGlyphs.ChevronRight, contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
            modifier = Modifier.size(16.dp),
        )
    }
}

/**
 * Open what a cron tile points at. Direct door: the run as a real session (the full renderer),
 * marked read. Matrix door: runs read in the Runs door, so the tile goes there. A job tile with
 * nothing to open yet goes to the Runs door too — never a dead tap.
 */
private fun openCronTile(
    tile: chat.keryx.core.model.CronTile,
    viewModel: ChatViewModel,
    onRoomSelected: (RoomProfile) -> Unit,
    onOpenSpace: (chat.keryx.app.presentation.ui.nav.KeryxDest) -> Unit,
) {
    val runId = tile.runId
    if (runId == null || !viewModel.transportIsDirect) {
        onOpenSpace(chat.keryx.app.presentation.ui.nav.KeryxDest.Runs)
        return
    }
    viewModel.hub.cronMarkSeen(runId)
    viewModel.openSessionById(runId, tile.runTitle ?: tile.name)
    // The run is now a roster row (adopted); hand it to the host so the drawer closes the
    // same way it does for any selected session.
    viewModel.rooms.value.firstOrNull { it.id == runId }?.let(onRoomSelected)
}

/**
 * A bot tile: its forever-chat when one exists (adopted as a roster row already, so the
 * host closes the drawer the usual way), else the Bots door — never a dead tap.
 */
private fun openBotTile(
    room: RoomProfile,
    viewModel: ChatViewModel,
    onRoomSelected: (RoomProfile) -> Unit,
    onOpenSpace: (chat.keryx.app.presentation.ui.nav.KeryxDest) -> Unit,
) {
    val bot = viewModel.bots.botForSession(room.id)
    if (bot == null || bot.canonical == null) {
        onOpenSpace(chat.keryx.app.presentation.ui.nav.KeryxDest.Bots)
        return
    }
    viewModel.bots.open(bot)
    viewModel.rooms.value.firstOrNull { it.id == room.id }?.let(onRoomSelected)
}

@Composable
fun NavigationDrawerContent(
    viewModel: ChatViewModel,
    onRoomSelected: (RoomProfile) -> Unit,
    // Full-screen places (Missions, Archive) open on the nav stack owned by the host — the
    // drawer only asks; it never composes a space itself (2.0 Phase 1).
    onOpenSpace: (chat.keryx.app.presentation.ui.nav.KeryxDest) -> Unit,
    // ModalNavigationDrawer composes its drawer content even while closed (just translated
    // offscreen), so anything permanently animated in here would burn frames invisibly. The host
    // passes the drawer's real visibility so ornament only runs while it can be seen.
    drawerVisible: Boolean = true,
    // The drawer made a new conversation and the ViewModel is moving onto it: the host
    // closes the drawer so the new room is on screen, not behind the sheet you left.
    onConversationCreated: () -> Unit = {},
    // The palette put something in the composer (2.10): the drawer steps aside so you can
    // see it there.
    onDismissDrawer: () -> Unit = onConversationCreated,
    // The chat's ⋯ "Files in this chat" (3.2 navigation): a room id opens the drawer's search
    // on Media, narrowed to that chat; the drawer calls back once it has taken it.
    filesRequest: String? = null,
    onFilesRequestHandled: () -> Unit = {},
) {
    // The roster publishes rows for the floor's sake — select, restore, notify — and two
    // kinds of them are read somewhere else in the app: bot chats and scheduled runs
    // ([HIDDEN_ROSTER_SOURCES]). Opening a report adopts its session, so without this the
    // session list kept every brief you read, and a busy gateway writes more briefs than
    // you write messages. Filtered here and nowhere deeper: [viewModel.rooms] still carries
    // the row, so selecting, restoring and notifying on an open run all still work.
    val allRooms by viewModel.rooms.collectAsState()
    val rooms = remember(allRooms) { allRooms.filterNot { it.source in HIDDEN_ROSTER_SOURCES } }
    val pinnedRoomIds by viewModel.sessions.pinnedRoomIds.collectAsState()
    val tempSessionIds by viewModel.sessions.temporarySessionIds.collectAsState()
    // "Move to project…" — explicit projects with a folder (membership is cwd).
    val moveTargets by viewModel.projects.projectMoveTargets.collectAsState()
    val moveCtx = LocalContext.current
    val currentUserId by viewModel.currentUserId.collectAsState()
    val currentRoom by viewModel.currentRoom.collectAsState()
    // The door's own words for its rows — "room" on Matrix, "session" on the gateway.
    val lexicon = viewModel.lexicon
    // The doors' gates, read once: the footer draws by them and the palette (2.10) offers
    // by them, so a door you cannot see is never a door you can type your way into.
    val caps by viewModel.hub.reasoningCaps.collectAsState()
    val hasProjects by viewModel.projects.hasProjects.collectAsState()
    val cronBoard by viewModel.hub.cron.collectAsState()
    // Runs reads stock routes only (/api/jobs + /api/sessions?source=cron), so its door opens
    // on a stock API server too: keryx-stream's capabilities probe OR a board that loaded.
    // Gating on the probe alone hid Runs from every Hermes without the plugin (11-03), and
    // waiting for the board hid it from every Hermes without a Link (12-27). Signed in, the
    // gateway serves its own jobs, so the door is simply there.
    val hasRuns = viewModel.transportIsDirect || caps != null || cronBoard.data != null
    val botsUnread by viewModel.bots.unreadCount.collectAsState()
    val direct = viewModel.transportIsDirect
    // The agent picker's faces and names (3.1): the roster when it has landed, the profile name
    // until then.
    val botRoster by viewModel.bots.roster.collectAsState()
    val launchProfile by viewModel.agent.profile.collectAsState()

    // Image picker for setting a Quick Room's avatar (server-side m.room.avatar).
    val context = LocalContext.current
    var pendingAvatarRoomId by remember { mutableStateOf<String?>(null) }
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val roomId = pendingAvatarRoomId
        if (uri != null && roomId != null) {
            val bytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
            val type = context.contentResolver.getType(uri) ?: "image/jpeg"
            if (bytes != null) viewModel.setRoomAvatar(roomId, bytes, type)
        }
        pendingAvatarRoomId = null
    }
    // Export (2.16): the session whose file is being made — one dialog for the whole drawer.
    var exportRoom by remember { mutableStateOf<RoomProfile?>(null) }
    val exportSupported by viewModel.exports.supported.collectAsState()
    exportRoom?.let { r ->
        chat.keryx.app.presentation.ui.components.SessionExportDialog(viewModel, r.id, r.name) { exportRoom = null }
    }
    
    // Settings is a nav destination now (2.0 Phase 4) — see SettingsPlace.

    // The drawer's search (3.2 navigation): what it looks through, and the chat the ⋯'s "Files
    // in this chat" narrowed it to. The field reaches sessions, places and commands as before,
    // and now the Archive's own index too: messages, files, Saved and Media.
    var query by remember { mutableStateOf("") }
    var searchFilter by rememberSaveable { mutableStateOf(DrawerSearchFilter.EVERYTHING) }
    var roomScope by remember { mutableStateOf<String?>(null) }
    var fieldFocused by remember { mutableStateOf(false) }
    val searchFocus = LocalFocusManager.current
    LaunchedEffect(filesRequest) {
        val room = filesRequest ?: return@LaunchedEffect
        query = ""
        searchFilter = DrawerSearchFilter.MEDIA
        roomScope = room
        onFilesRequestHandled()
    }
    // One chat's files is a look, not a setting: the next drawer opens on the whole list again.
    LaunchedEffect(drawerVisible) {
        if (!drawerVisible && roomScope != null) {
            roomScope = null
            searchFilter = DrawerSearchFilter.EVERYTHING
        }
    }
    val resultsMode = query.isNotBlank() || searchFilter != DrawerSearchFilter.EVERYTHING || roomScope != null
    val searchActive = resultsMode || fieldFocused
    val endSearch: () -> Unit = {
        query = ""
        searchFilter = DrawerSearchFilter.EVERYTHING
        roomScope = null
        searchFocus.clearFocus()
    }
    androidx.activity.compose.BackHandler(enabled = resultsMode && drawerVisible) { endSearch() }
    // The Archive kicked its index sweep on every open; the search is its door now, so the
    // first look into it does the same (once per drawer open, the sweep stops when caught up).
    LaunchedEffect(searchActive, drawerVisible) {
        if (searchActive && drawerVisible) viewModel.archive.startSweep()
    }
    val finds by rememberDrawerFinds(viewModel, query, searchFilter, roomScope, active = resultsMode && drawerVisible)
    val chatNames = remember(allRooms) { allRooms.associate { it.id to it.name } }
    // A message or file hit opens the moment it lives in, as the Archive does: a live window
    // around it, the hit lit. Closing it comes back to the results.
    var archiveAnchor by remember { mutableStateOf<Pair<String, String?>?>(null) }
    archiveAnchor?.let { (anchor, room) ->
        chat.keryx.app.presentation.ui.components.ArchiveContextViewer(
            viewModel,
            anchorId = anchor,
            roomId = room,
            onDismiss = { archiveAnchor = null },
        )
    }

    val rosterIds = remember(allRooms) { allRooms.mapTo(HashSet()) { it.id } }
    val agentContext = LocalContext.current
    val openAgent: () -> Unit = {
        // The demo has no agent page to show; the offer is the real one.
        if (viewModel.isDemo) {
            viewModel.toast(agentContext.getString(R.string.chat_demo_gateway_page), agentContext.getString(R.string.chat_connect)) {
                viewModel.doors.leaveDemo()
                chat.keryx.app.presentation.ui.components.relaunchApp(agentContext)
            }
        } else {
            viewModel.hub.refreshReasoningCaps()
            onOpenSpace(chat.keryx.app.presentation.ui.nav.KeryxDest.Gateway)
        }
    }

    ModalDrawerSheet(
        drawerContainerColor = MaterialTheme.colorScheme.surface,
        drawerContentColor = MaterialTheme.colorScheme.onSurface,
        drawerShape = DrawerShape,
        // The sheet itself runs edge to edge — under the status bar and the gesture bar — so its
        // surface reaches the top of the screen instead of stopping short of the notification bar
        // (which left a strip of dimmed chat showing above it). The CONTENT steps down by the
        // system-bar insets below, so nothing sits under the clock.
        windowInsets = WindowInsets(0, 0, 0, 0),
        modifier = Modifier.width(300.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            lerp(MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.primary, 0.06f),
                            MaterialTheme.colorScheme.surface,
                        )
                    )
                )
                // 3.2 edges: only the top steps down here. The sides are the content's own
                // gutter, and the bottom belongs to the dock, which runs to the screen's edge.
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(top = KeryxSpacing.s)
        ) {
            // The drawer opening is the moment to know: the doors' probes and the roster.
            val petInfo by viewModel.pet.petInfo.collectAsState()
            val buttonBoard = chat.keryx.app.presentation.ui.components.rememberButtonBoard()
            LaunchedEffect(drawerVisible) {
                if (drawerVisible) {
                    // Action buttons (3.2): renamed or removed on another phone or the Desktop.
                    if (direct) {
                        buttonBoard?.refresh()
                        // Toggles say what a tap will do: a state gone stale is checked again.
                        buttonBoard?.freshen()
                    }
                    // The agent page's pet (its hero wears it); fetched lazily, as before.
                    if (petInfo == null) viewModel.pet.refreshPet()
                    // The project chips' probe (no-op on Matrix).
                    viewModel.projects.refreshProjects()
                    // The roster itself (no-op on Matrix, where sync keeps it live):
                    // pins and read marks set from Desktop, a cron continuation, a
                    // compaction's new id — the drawer opening is the moment to know.
                    viewModel.refreshRoster()
                    // The Schedule door's badge AND its stock-gateway probe: the board is
                    // otherwise only fetched while the Runs place polls, so a drawer opened
                    // cold would show no count (and, without keryx-stream, no door at all).
                    if (direct || viewModel.gatewayUrl.value.isNotBlank()) viewModel.hub.refreshCron()
                    // The palette's commands (2.10) — rate-limited inside, so this is
                    // one fetch a minute at most.
                    viewModel.refreshCommands()
                }
            }

            // The head (3.2 navigation): the agent's face, "Chats", the link, New chat.
            DrawerHeader(
                viewModel = viewModel,
                visible = drawerVisible,
                onOpenAgent = openAgent,
                onConversationCreated = onConversationCreated,
            )

            // A filled well rather than an outlined box (3.0): the outline drew the heaviest line
            // in the drawer around its least important control. Focus still rings it.
            // 3.0 depth: the well is sunk (keryxSunken below), so its fill is the drawer's own
            // ground darkened, no longer a lighter patch laid on it.
            val well = Color.Transparent
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = KeryxSpacing.gutter, end = KeryxSpacing.gutter, bottom = KeryxSpacing.m),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = {
                        Text(stringResource(R.string.nav32_search_hint), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    leadingIcon = { Icon(KeryxGlyphs.Search, contentDescription = null, modifier = Modifier.size(20.dp)) },
                    singleLine = true,
                    shape = RoundedCornerShape(KeryxRadius.card),
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        unfocusedBorderColor = Color.Transparent,
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedContainerColor = well,
                        focusedContainerColor = well,
                    ),
                    // Sunk into the drawer (3.0 depth): a well you type into. The Archive's
                    // door was the dock's; its tour stop is this field now (3.2 navigation).
                    modifier = Modifier
                        .weight(1f)
                        .tourTarget(KeryxTour.ARCHIVE)
                        .onFocusChanged { fieldFocused = it.isFocused }
                        .keryxSunken(RoundedCornerShape(KeryxRadius.card)),
                )
                AnimatedVisibility(
                    visible = searchActive,
                    enter = fadeIn(KeryxMotion.settle) + expandHorizontally(KeryxMotion.settleSize),
                    exit = fadeOut(KeryxMotion.leave) + shrinkHorizontally(KeryxMotion.leaveSize),
                ) {
                    TextButton(onClick = endSearch) { Text(stringResource(R.string.chat_cancel)) }
                }
            }
            // What the search looks through: Everything, Saved, Media (the Archive's three tabs,
            // now three chips), and the one chat a "Files in this chat" narrowed it to.
            AnimatedVisibility(visible = searchActive, enter = keryxReveal(), exit = keryxConceal()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(start = KeryxSpacing.gutter, end = KeryxSpacing.gutter, bottom = KeryxSpacing.s),
                ) {
                    listOf(
                        DrawerSearchFilter.EVERYTHING to stringResource(R.string.nav32_filter_everything),
                        DrawerSearchFilter.SAVED to stringResource(R.string.nav32_filter_saved),
                        DrawerSearchFilter.MEDIA to stringResource(R.string.nav32_filter_media),
                    ).forEach { (f, label) ->
                        LensChip(
                            label = label,
                            count = 0,
                            selected = searchFilter == f,
                            mark = LensMark.NONE,
                            live = false,
                            onClick = {
                                searchFilter = f
                                if (f == DrawerSearchFilter.EVERYTHING) roomScope = null
                            },
                        )
                    }
                    if (roomScope != null) LensChip(
                        label = stringResource(R.string.nav32_this_chat),
                        count = 0,
                        selected = true,
                        mark = LensMark.NONE,
                        live = false,
                        onClick = { roomScope = null },
                    )
                }
            }

            // Deep search rides the same field on the direct door: after a typing pause the
            // gateway's server-side FTS answers over message CONTENT, which the local title
            // filter can never see. Debounced so scrolling through a query doesn't spray
            // requests; cleared with the query so stale hits never linger.
            var deepHits by remember { mutableStateOf<List<chat.keryx.core.transport.SessionSearchHit>>(emptyList()) }
            LaunchedEffect(query) {
                if (viewModel.transportIsDirect && query.trim().length >= 2) {
                    kotlinx.coroutines.delay(350)
                    deepHits = viewModel.sessions.searchGatewaySessions(query.trim())
                } else {
                    deepHits = emptyList()
                }
            }

            // The filters (2.10, direct door): what needs you, what is running, what is unread,
            // what you archived. One at a time — a chip is a lens, not a query language — and
            // they narrow the deck and the shelves alike, so a pinned row the lens excludes is
            // excluded, not shown twice. The Desktop sidebar's filter menu, as chips.
            var lens by rememberSaveable { mutableStateOf<String?>(null) }
            val needsYou by viewModel.sessions.needsYouIds.collectAsState()
            val busy by viewModel.sessions.busySessionIds.collectAsState()
            // Helpers out per chat (3.2): a count on the rows that have some, and a way to Crew.
            val crewRoster by viewModel.crew.roster.collectAsState()
            LaunchedEffect(drawerVisible) { if (drawerVisible && direct) viewModel.crew.refreshRoster() }
            val helpersOut = crewRoster.values.sumOf { it.helpers }
            val archivedRooms by viewModel.sessions.archivedRooms.collectAsState()
            LaunchedEffect(lens, drawerVisible) {
                if (lens == LENS_ARCHIVED && drawerVisible) viewModel.sessions.loadArchivedSessions()
            }
            // The agent picker (3.1, direct door): every agent's sessions, or one agent's. It
            // scopes the list, the lenses and their counts, and the pinned deck; search still
            // reaches everything, the same rule the projects follow. Offered only when sessions
            // belong to more than one agent — see [chat.keryx.core.model.AgentLens].
            val savedAgent by viewModel.drawerAgent.collectAsState()
            val agentChoices = remember(rooms) {
                if (direct) chat.keryx.core.model.AgentLens.choices(rooms) else emptyList()
            }
            val agentPick = chat.keryx.core.model.AgentLens.effective(savedAgent, agentChoices)
            val agentRooms = if (query.isBlank()) chat.keryx.core.model.AgentLens.filter(rooms, agentPick) else rooms
            val lensRows = if (lens == LENS_ARCHIVED && query.isBlank()) {
                chat.keryx.core.model.AgentLens.filter(archivedRooms, agentPick)
            } else agentRooms
            // Select mode (3.1): long-press → Select, then tap rows to gather them and archive,
            // restore or delete the lot at once. Leaves on Back, on a lens change, and when the
            // drawer shuts, so a half-made pick never waits behind a closed drawer.
            var picking by remember { mutableStateOf(false) }
            var picked by remember { mutableStateOf(emptySet<String>()) }
            var confirmBulkDelete by remember { mutableStateOf(false) }
            val endPicking = { picking = false; picked = emptySet(); confirmBulkDelete = false }
            LaunchedEffect(lens, agentPick, drawerVisible) { if (!drawerVisible || picking) endPicking() }
            androidx.activity.compose.BackHandler(enabled = picking && drawerVisible) { endPicking() }
            val filtered = when {
                query.isNotBlank() -> rooms.filter {
                    it.name.contains(query, ignoreCase = true) || it.id.contains(query, ignoreCase = true)
                }
                lens == LENS_NEEDS_YOU -> lensRows.filter { it.id in needsYou }
                lens == LENS_RUNNING -> lensRows.filter { it.id in busy }
                lens == LENS_UNREAD -> lensRows.filter { it.hasUnread }
                else -> lensRows
            }
            val lensed = lens != null && query.isBlank()
            // 3.2 navigation: "All" is every session again. A session a project claimed used to
            // live only under the Projects door (the Desktop's recents rule); the flat list keeps
            // everything now, and the Projects door opens the place rather than hiding rows.
            val pinned = if (lensed) emptyList() else filtered.filter { it.id in pinnedRoomIds }
            // Scheduled work at the top of the list, Quick-Room style: a pinned JOB is a tile
            // that follows its newest run; a run kept on the gateway is a tile that IS that
            // run. Both sit in the deck beside the pinned conversations (feedback: "pinning the
            // output of a certain cron job to the top of the session list like on the Matrix
            // side"). They are rows the roster never carries, so they arrive from the hub.
            // ⚠️ Gateway rows only: a cron tile opens a gateway session and a bot tile a
            // gateway bot chat. The hub keeps them across doors (its state is the gateway's),
            // so without this gate a pinned job sat at the top of the MATRIX roster too — a
            // tile whose tap goes nowhere on that door (found on device, 2026-09-24).
            // A picked project shows its own sessions only: the tiles are nobody's project.
            val cronTiles by viewModel.hub.cronTiles.collectAsState()
            val tilesShown = direct && query.isBlank() && !lensed
            val tileRooms = if (tilesShown) cronTiles.map { t ->
                RoomProfile(
                    id = t.id,
                    name = t.label,
                    type = chat.keryx.core.model.RoomType.DIRECT_MESSAGE,
                    timestamp = t.timestamp,
                    source = CRON_TILE_SOURCE,
                    preview = t.runTitle.orEmpty(),
                    unread = t.unread,
                )
            } else emptyList()
            val tileById = cronTiles.associateBy { it.id }
            // Pinned bots sit in the same deck: a tile that opens the bot's forever-chat (or
            // the Bots door for one never opened) — "at the top of the list", same grammar.
            val botTiles by viewModel.bots.tiles.collectAsState()
            // distinctBy: a run tile's id IS its session id, so a run that is both kept on
            // the gateway and answered by you (now a roster row) reaches the deck from both
            // sides. One row per id, the roster's copy first — the tap still routes through
            // the tile (tileById is keyed the same way), so nothing about opening it changes.
            val deck = (pinned + tileRooms + (if (tilesShown) botTiles else emptyList()))
                .distinctBy { it.id }
            // Pinned rooms live in the Quick Rooms deck — don't list them twice.
            // (While searching or under a lens, show everything that matches.)
            val listRooms = if (query.isBlank() && !lensed) filtered.filter { it.id !in pinnedRoomIds } else filtered

            val invites by viewModel.invites.collectAsState()

            // The shelves (2.10): Today · Yesterday · This week · Older, each a header you can
            // fold. Searching flattens them — a result is a result, whenever it happened.
            // Midnight is measured when the drawer opens, so a shelf boundary the phone
            // crosses while you sleep is right the next time you look.
            val midnights = remember(drawerVisible) {
                val now = System.currentTimeMillis()
                Triple(localMidnightMs(now), localMidnightMs(now, dayOffset = -1), localMidnightMs(now, dayOffset = -6))
            }
            val startOfToday = midnights.first
            val folded by viewModel.collapsedRosterGroups.collectAsState()
            val commands by viewModel.hub.gatewayCommands.collectAsState()
            val hasMore by viewModel.sessions.hasMoreSessions.collectAsState()
            val loadingMore by viewModel.sessions.loadingMoreSessions.collectAsState()
            val sections = remember(listRooms, midnights, query) {
                // Forks sit under the conversation they came from (2.19), and shelve with it.
                if (query.isBlank() && !lensed) {
                    chat.keryx.core.model.RosterGroups.split(
                        chat.keryx.core.model.SessionTree.nest(listRooms), startOfToday,
                        startOfYesterdayMs = midnights.second, startOfWeekMs = midnights.third,
                    )
                }
                else listOf(chat.keryx.core.model.RosterSection(chat.keryx.core.model.RosterGroup.TODAY, listRooms))
            }

            // The palette's place names, resolved here: the list below is built outside composition.
            val placeMissions = stringResource(R.string.chat_place_missions)
            val placeRuns = stringResource(R.string.chat_place_runs)
            val placeBots = stringResource(R.string.chat_place_bots)
            val placeProjects = stringResource(R.string.chat_place_projects)
            val placeShipyard = stringResource(R.string.chat_place_shipyard)
            val placeArchive = stringResource(R.string.chat_place_archive)
            val placeGateway = stringResource(R.string.chat_place_gateway)
            val placeSettings = stringResource(R.string.chat_place_settings)
            val placeCrew = stringResource(R.string.h37_crew)
            // The palette (2.10): the one field reaches everything. Places and commands answer
            // first because there are few of them and they are exact; the rooms follow. Every
            // place is here by name, the three whose doors left the dock (3.2) included.
            val q = query.trim()
            val places = buildList {
                add(Triple(placeMissions, KeryxGlyphs.Board, chat.keryx.app.presentation.ui.nav.KeryxDest.Missions))
                if (hasRuns) add(Triple(placeRuns, KeryxGlyphs.Watch, chat.keryx.app.presentation.ui.nav.KeryxDest.Runs))
                if (direct) add(Triple(placeBots, KeryxGlyphs.Robot, chat.keryx.app.presentation.ui.nav.KeryxDest.Bots))
                if (direct) add(Triple(placeCrew, KeryxGlyphs.GitBranch, chat.keryx.app.presentation.ui.nav.KeryxDest.Crew))
                if (hasProjects) add(Triple(placeProjects, KeryxGlyphs.Folder, chat.keryx.app.presentation.ui.nav.KeryxDest.Projects))
                if (caps?.git == true) add(Triple(placeShipyard, KeryxGlyphs.GitBranch, chat.keryx.app.presentation.ui.nav.KeryxDest.Shipyard))
                add(Triple(placeArchive, KeryxGlyphs.Archive, chat.keryx.app.presentation.ui.nav.KeryxDest.Archive))
                add(Triple(placeGateway, KeryxGlyphs.Pulse, chat.keryx.app.presentation.ui.nav.KeryxDest.Gateway))
                add(Triple(placeSettings, KeryxGlyphs.Sliders, chat.keryx.app.presentation.ui.nav.KeryxDest.Settings))
            }.filter { q.isNotEmpty() && it.first.contains(q, ignoreCase = true) }
            val cq = q.removePrefix("/")
            val commandHits = if (cq.length < 2) emptyList() else commands.filter { c ->
                c.cmd.removePrefix("/").contains(cq, ignoreCase = true) ||
                    c.aliases.any { it.removePrefix("/").contains(cq, ignoreCase = true) } ||
                    c.description.contains(cq, ignoreCase = true)
            }.take(6)
            // Settings rows by name (2.10): the hit opens Settings on that row, lit.
            val settingHits = if (q.isEmpty()) emptyList()
                else chat.keryx.app.presentation.ui.components.SettingsCatalog.search(q, direct) { chat.keryx.app.KeryxText.get(it.label) }.take(5)
            // Everything the field found, so "No matches" only says so when it is true.
            val nothingFound = filtered.isEmpty() && places.isEmpty() && commandHits.isEmpty() && settingHits.isEmpty() &&
                deepHits.isEmpty() && finds.messages.isEmpty() && finds.files.isEmpty() &&
                (finds.loaded || q.length < 2)
            // The session list is the drawer's body unless the search looks at Saved or Media.
            val sessionsShown = searchFilter == DrawerSearchFilter.EVERYTHING && roomScope == null
            // The fleet (2.11): with several gateways the drawer leads with the Desktop's one named
            // gateway selector. A switch moves the whole workspace, so it relaunches onto the
            // chosen gateway — the door toggle's own path.
            val fleet by viewModel.doors.fleet.collectAsState()
            val fleetContext = LocalContext.current
            // The drawer opens at its top, where the lights and the places are.
            val drawerList = androidx.compose.foundation.lazy.rememberLazyListState()
            LaunchedEffect(drawerVisible) { if (drawerVisible) drawerList.scrollToItem(0) }
            // Rows that can be picked are the ones the list is showing (not the deck's tiles);
            // a pick whose row has left the list (archived elsewhere, deleted) drops out.
            val pickable = remember(sections) { sections.flatMap { sec -> sec.rows.map { it.id } }.toSet() }
            val livePick = picked intersect pickable
            if (picking) Box(Modifier.padding(horizontal = KeryxSpacing.gutter)) { SessionPickBar(
                count = livePick.size,
                allPicked = pickable.isNotEmpty() && livePick.size == pickable.size,
                archivedLens = lens == LENS_ARCHIVED,
                onSelectAll = { picked = if (livePick.size == pickable.size) emptySet() else pickable },
                onArchive = {
                    if (lens == LENS_ARCHIVED) viewModel.sessions.unarchiveSessions(livePick)
                    else viewModel.sessions.archiveSessions(livePick)
                    endPicking()
                },
                onDelete = { confirmBulkDelete = true },
                onClose = endPicking,
            ) }
            if (confirmBulkDelete && livePick.isNotEmpty()) AlertDialog(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(KeryxRadius.sheet),
                onDismissRequest = { confirmBulkDelete = false },
                title = { Text(stringResource(R.string.chat_delete_many_title, livePick.size), fontSize = KeryxType.titleLarge) },
                text = { Text(stringResource(R.string.chat_delete_many_body), fontSize = KeryxType.body) },
                confirmButton = {
                    TextButton(onClick = { viewModel.sessions.deleteSessions(livePick); endPicking() }) {
                        Text(stringResource(R.string.chat_delete), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmBulkDelete = false }) { Text(stringResource(R.string.chat_cancel)) }
                },
            )
            val myId = currentUserId
            // Rows glide, fade in and fade out on KeryxMotion's springs (3.2 feel); reduced motion
            // keeps the fades and drops the glide.
            val listReduced by chat.keryx.app.presentation.ui.components.rememberReducedMotion()
            // The pinned deck's tiles land once; kept here so scrolling the deck away and back
            // does not deal them again.
            val deckDeal = chat.keryx.app.presentation.ui.components.rememberKeryxDeal()
            LazyColumn(
                state = drawerList,
                modifier = Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = KeryxSpacing.gutter),
            ) {
                // 3.0: the drawer's head scrolls with the list. The lenses, the bot lights
                // and the agent picker open the drawer at the top; scroll into your sessions and the
                // whole height is theirs. A search puts them away: the results are the page.
                if (!resultsMode) item(key = "drawer-head") {
                    Column {
                        // What needs you, what is running, what is unread, what you archived
                        // (3.2: first under the search, where the project chips were).
                        if (direct) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .tourTarget(KeryxTour.LENSES)
                                    .horizontalScroll(rememberScrollState())
                                    .padding(bottom = KeryxSpacing.s),
                            ) {
                                listOf(
                                    LENS_NEEDS_YOU to stringResource(R.string.chat_lens_needs_you),
                                    LENS_RUNNING to stringResource(R.string.chat_lens_running),
                                    LENS_UNREAD to stringResource(R.string.chat_lens_unread),
                                    LENS_ARCHIVED to stringResource(R.string.chat_lens_archived),
                                ).forEach { (id, label) ->
                                    val count = when (id) {
                                        LENS_NEEDS_YOU -> agentRooms.count { it.id in needsYou }
                                        LENS_RUNNING -> agentRooms.count { it.id in busy }
                                        LENS_UNREAD -> agentRooms.count { it.hasUnread }
                                        else -> 0
                                    }
                                    LensChip(
                                        label = label,
                                        count = count,
                                        selected = lens == id,
                                        mark = when (id) {
                                            LENS_NEEDS_YOU -> LensMark.NEEDS_YOU
                                            LENS_RUNNING -> if (count > 0) LensMark.LIVE else LensMark.NONE
                                            else -> LensMark.NONE
                                        },
                                        live = drawerVisible,
                                        onClick = { lens = if (lens == id) null else id },
                                    )
                                }
                            }
                        }
                        // New from your jobs (3.2): unread scheduled reports at the top of your
                        // chats, one line each, so a report reaches you without a trip to Schedule.
                        // Gone once they're read; a lens in force means you asked for something else.
                        val cronData = cronBoard.data
                        if (direct && lens == null && cronData != null && cronData.unread.any) {
                            val reportRuns = remember(cronData) {
                                val jobOf = HashMap<String, String>()
                                cronData.cards.forEach { c -> c.runs.forEach { jobOf[it.id] = c.name } }
                                cronData.unread.runs.take(3).map { (jobOf[it.id] ?: it.title) to it }
                            }
                            chat.keryx.app.presentation.ui.components.DrawerReports(
                                viewModel = viewModel,
                                runs = reportRuns,
                                total = cronData.unread.total,
                                onOpenRun = { run ->
                                    viewModel.hub.cronMarkSeen(run.id)
                                    viewModel.openSessionById(run.id, run.title)
                                    onConversationCreated()
                                },
                                onSeeAll = { onOpenSpace(chat.keryx.app.presentation.ui.nav.KeryxDest.Runs) },
                            )
                        }
                        // Which gateway (2.11, several on the fleet): everything under it is
                        // that gateway's. Scrolls away with the rest (3.0).
                        if (viewModel.transportIsDirect) chat.keryx.app.presentation.ui.components.FleetSelector(
                            fleet = fleet,
                            onSwitch = { id ->
                                if (viewModel.doors.switchGateway(id)) chat.keryx.app.presentation.ui.components.relaunchApp(fleetContext)
                            },
                            onManage = {
                                viewModel.jumpToSetting(chat.keryx.app.presentation.ui.components.SettingsRow.CONNECTION_GATEWAY.id)
                                onOpenSpace(chat.keryx.app.presentation.ui.nav.KeryxDest.Settings)
                            },
                        )
                        // The bot lights (3.0): every bot one tap from wherever you are. A bot's chat is
                        // a chat chosen on purpose, so it closes the drawer the way a new conversation does.
                        if (direct) chat.keryx.app.presentation.ui.components.BotLights(
                            viewModel = viewModel,
                            visible = drawerVisible,
                            onOpenBot = { bot -> viewModel.bots.open(bot); onConversationCreated() },
                            onManageBot = { bot ->
                                viewModel.bots.requestManage(bot.name)
                                onOpenSpace(chat.keryx.app.presentation.ui.nav.KeryxDest.Bots)
                            },
                            onOpenGroup = { room ->
                                onOpenSpace(chat.keryx.app.presentation.ui.nav.KeryxDest.Group(room.roomId, room.name))
                            },
                            modifier = Modifier.padding(bottom = KeryxSpacing.s).tourTarget(KeryxTour.BOT_LIGHTS),
                        )
                        // Whose sessions (3.1): appears once a second agent has sessions, and
                        // folds away again when only one does.
                        AnimatedVisibility(
                            visible = direct && chat.keryx.core.model.AgentLens.shows(agentChoices),
                        ) {
                            AgentPicker(
                                viewModel = viewModel,
                                choices = agentChoices,
                                pick = agentPick,
                                onPick = viewModel::setDrawerAgent,
                            )
                        }
                    }
                }

                // Saved and Media (3.2 navigation; were the Archive's tabs): the index's lists,
                // narrowed by the query and by the chat a "Files in this chat" named.
                if (!sessionsShown) {
                    val saved = searchFilter == DrawerSearchFilter.SAVED
                    val list = if (saved) finds.messages else finds.files
                    when {
                        !finds.loaded -> item(key = "finds-wait") {
                            DrawerQuietLine(stringResource(R.string.chat_archive_looking))
                        }
                        list.isEmpty() -> item(key = "finds-empty") {
                            DrawerQuietLine(
                                if (q.isNotEmpty()) stringResource(R.string.chat_drawer_no_matches)
                                else if (saved) stringResource(R.string.chat_archive_saved_empty_title)
                                else stringResource(R.string.chat_archive_media_empty_title)
                            )
                        }
                        else -> item(key = "finds-list") {
                            chat.keryx.app.presentation.ui.components.KeryxHubGroup(
                                label = if (saved) stringResource(R.string.nav32_filter_saved)
                                    else if (roomScope != null) stringResource(R.string.nav32_files_in_chat)
                                    else stringResource(R.string.nav32_section_files),
                            ) {
                                list.forEachIndexed { i, hit ->
                                    if (i > 0) chat.keryx.app.presentation.ui.components.KeryxHubDivider()
                                    if (saved) DrawerMessageHit(
                                        hit = hit,
                                        chatName = chatNames[hit.entry.roomId],
                                        myId = myId,
                                        query = q,
                                        onClick = { archiveAnchor = hit.entry.eventId to hit.entry.roomId },
                                    ) else DrawerFileHit(
                                        hit = hit,
                                        chatName = chatNames[hit.entry.roomId],
                                        myId = myId,
                                        query = q,
                                        onClick = { archiveAnchor = hit.entry.eventId to hit.entry.roomId },
                                    )
                                }
                            }
                        }
                    }
                }

                // Pending invitations first — they need a decision, not a scroll hunt.
                if (sessionsShown && invites.isNotEmpty() && query.isBlank()) {
                    item { DrawerSectionHeader(stringResource(R.string.chat_drawer_invites)) }
                    items(invites, key = { "invite-${it.id}" }) { invite ->
                        InviteRow(
                            modifier = keryxItem(listReduced),
                            invite = invite,
                            onAccept = { viewModel.matrixRooms.acceptInvite(invite.id) },
                            onDecline = { viewModel.matrixRooms.declineInvite(invite.id) },
                        )
                    }
                    item { Spacer(modifier = Modifier.height(KeryxSpacing.l)) }
                }

                if (sessionsShown && helpersOut > 0 && query.isBlank()) item(key = "crew-out") {
                    CrewOutRow(helpersOut, modifier = keryxItem(listReduced)) {
                        onOpenSpace(chat.keryx.app.presentation.ui.nav.KeryxDest.Crew)
                    }
                }
                if (sessionsShown && deck.isNotEmpty() && query.isBlank()) {
                    item(key = "deck-head") { Box(keryxItem(listReduced)) { DrawerSectionHeader(lexicon.pinnedHeader) } }
                    item(key = "deck") {
                        chat.keryx.app.presentation.ui.components.QuickRoomsDeck(
                            modifier = keryxItem(listReduced),
                            deal = deckDeal,
                            rooms = deck,
                            // A job tile is "here" while its newest run is the open session.
                            selectedRoomId = currentRoom?.id?.let { open ->
                                cronTiles.firstOrNull { it.job && it.runId == open }?.id ?: open
                            },
                            onRoomClick = { room ->
                                val tile = tileById[room.id]
                                when {
                                    room.source == chat.keryx.app.presentation.BotsDelegate.BOT_TILE_SOURCE ->
                                        openBotTile(room, viewModel, onRoomSelected, onOpenSpace)
                                    tile == null -> onRoomSelected(room)
                                    else -> openCronTile(tile, viewModel, onRoomSelected, onOpenSpace)
                                }
                            },
                            avatarLoader = { viewModel.media.loadAvatar(it) },
                            // Long-press a Quick Room to pin/unpin it — consistent with the
                            // room list below. Setting a room photo lives on the avatar
                            // long-press in the main list, so the two no longer collide.
                            onRoomLongPress = { room ->
                                val tile = tileById[room.id]
                                when {
                                    room.source == chat.keryx.app.presentation.BotsDelegate.BOT_TILE_SOURCE ->
                                        viewModel.bots.botForSession(room.id)?.let { viewModel.bots.setPinned(it.name, false) }
                                            ?: viewModel.bots.setPinned(room.id.removePrefix(chat.keryx.app.presentation.BotsDelegate.BOT_TILE_PREFIX), false)
                                    tile == null -> viewModel.sessions.togglePin(room.id)
                                    tile.job -> viewModel.hub.cronSetJobPinned(tile.name, false)
                                    else -> viewModel.hub.cronSetPinned(tile.id, false)
                                }
                            },
                        )
                    }
                    item(key = "deck-foot") { Spacer(modifier = keryxItem(listReduced).height(KeryxSpacing.l)) }
                }

                // The palette (2.10): places, commands and Settings rows by name, first because
                // they are few and exact.
                if (sessionsShown && query.isNotBlank()) {
                    if (places.isNotEmpty()) {
                        item(key = "palette-places") { Box(keryxItem(listReduced)) { DrawerSectionHeader(stringResource(R.string.chat_drawer_places)) } }
                        items(places, key = { "place-" + it.first }) { (label, glyph, dest) ->
                            PaletteRow(icon = glyph, title = label, subtitle = null, modifier = keryxItem(listReduced)) { onOpenSpace(dest) }
                        }
                    }
                    if (commandHits.isNotEmpty()) {
                        item(key = "palette-commands") { Box(keryxItem(listReduced)) { DrawerSectionHeader(stringResource(R.string.chat_drawer_commands)) } }
                        items(commandHits, key = { "cmd-" + it.cmd }) { c ->
                            PaletteRow(
                                modifier = keryxItem(listReduced),
                                icon = KeryxGlyphs.Routes,
                                title = c.cmd + (if (c.argsHint.isNotBlank()) " …" else ""),
                                subtitle = c.description.takeIf { it.isNotBlank() },
                                mono = true,
                            ) {
                                // Into the composer, never straight to the wire: the send is
                                // the consent, the same law as every other tap in the app.
                                viewModel.prefillComposer(c.cmd + (if (c.argsHint.isNotBlank()) " " else ""))
                                onDismissDrawer()
                            }
                        }
                    }
                    if (settingHits.isNotEmpty()) {
                        item(key = "palette-settings") { Box(keryxItem(listReduced)) { DrawerSectionHeader(stringResource(R.string.chat_place_settings)) } }
                        items(settingHits, key = { "setting-" + it.id }) { e ->
                            val sectionKey = e.section(direct)
                            PaletteRow(
                                modifier = keryxItem(listReduced),
                                icon = KeryxGlyphs.Sliders,
                                title = stringResource(e.label),
                                subtitle = chat.keryx.app.presentation.ui.components.settingsSectionLabel(sectionKey)?.let { stringResource(it) } ?: sectionKey,
                            ) {
                                viewModel.jumpToSetting(e.id)
                                onOpenSpace(chat.keryx.app.presentation.ui.nav.KeryxDest.Settings)
                            }
                        }
                    }
                    if (filtered.isNotEmpty()) item(key = "results-header") {
                        Box(keryxItem(listReduced)) { DrawerSectionHeader(stringResource(R.string.nav32_chats)) }
                    }
                }
                if (sessionsShown && (if (query.isNotBlank()) nothingFound else filtered.isEmpty())) {
                    item {
                        Text(
                            text = when {
                                query.isNotBlank() -> stringResource(R.string.chat_drawer_no_matches)
                                lens == LENS_ARCHIVED -> stringResource(R.string.chat_drawer_nothing_archived)
                                lens == LENS_NEEDS_YOU -> stringResource(R.string.chat_drawer_nothing_waiting)
                                lens == LENS_RUNNING -> stringResource(R.string.chat_drawer_nothing_running)
                                lens == LENS_UNREAD -> stringResource(R.string.chat_drawer_all_read)
                                rooms.isEmpty() -> lexicon.emptyList
                                else -> stringResource(R.string.chat_drawer_no_matches)
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = KeryxType.bodyLarge,
                            modifier = Modifier.padding(KeryxSpacing.s),
                        )
                    }
                }
                if (sessionsShown) sections.forEach { section ->
                    val grouped = query.isBlank() && !lensed
                    val open = !grouped || section.group.name !in folded
                    if (grouped) item(key = "shelf-${section.group.name}") {
                        DrawerShelfHeader(
                            title = section.group.label,
                            count = section.rows.size,
                            unread = section.unread,
                            expanded = open,
                            onToggle = { viewModel.toggleRosterGroup(section.group.name) },
                            modifier = keryxItem(listReduced),
                        )
                    }
                    if (open) items(section.rows, key = { it.id }) { room ->
                    // Another agent's session wears that agent's face on its avatar, whenever the
                    // list spans agents (the all-agents view, and search, which ignores the pick);
                    // the gateway's own agent's rows stay unmarked.
                    val badgeBot = (if (direct) chat.keryx.core.model.AgentLens.badgeFor(room, agentPick.takeIf { query.isBlank() }) else null)
                        ?.let { drawerAgentBot(it, botRoster.data, launchProfile) }
                    RoomRow(
                        room = room,
                        // On the direct door the badge says whose a row is; the generic staff
                        // sigil it used to wear said only "not yours" (2.17.3).
                        plainPlate = direct,
                        agentBadge = if (badgeBot == null) null else {
                            { AgentRowBadge(badgeBot, viewModel) }
                        },
                        running = room.id in busy,
                        helpers = crewRoster[room.id]?.helpers ?: 0,
                        breathe = drawerVisible,
                        isSelected = currentRoom?.id == room.id,
                        isPinned = room.id in pinnedRoomIds,
                        isTemporary = room.id in tempSessionIds,
                        onClick = {
                            when {
                                picking -> { picked = if (room.id in picked) picked - room.id else picked + room.id }
                                // A project's session the roster never adopted (a cron run,
                                // desktop work): opened by id, as the Projects place does.
                                room.id !in rosterIds -> {
                                    viewModel.openSessionById(room.id, room.name)
                                    onConversationCreated()
                                }
                                else -> onRoomSelected(room)
                            }
                        },
                        picking = picking,
                        picked = room.id in picked,
                        onPick = if (direct) {
                            { picking = true; picked = picked + room.id }
                        } else null,
                        onTogglePin = { viewModel.sessions.togglePin(room.id) },
                        lexicon = lexicon,
                        // Direct door only: the gateway's read watermark can be pushed back by
                        // hand (Desktop's "Mark as unread"). The open session is exempt — you
                        // are looking at it, and the next newest message would stamp it read
                        // again before you saw the mark.
                        onMarkUnread = if (direct && !room.hasUnread && currentRoom?.id != room.id) {
                            { viewModel.sessions.markSessionUnread(room.id) }
                        } else null,
                        // Each transport brings its own verbs to the long-press menu: Matrix
                        // rooms have membership and a server-side avatar; gateway sessions
                        // rename and delete (there is nothing to "leave").
                        onSetAvatar = if (direct) null else {
                            {
                                pendingAvatarRoomId = room.id
                                avatarPicker.launch("image/*")
                            }
                        },
                        onLeave = if (direct) null else {
                            { viewModel.matrixRooms.leaveRoom(room.id) }
                        },
                        onInvite = if (direct) null else {
                            { userId -> viewModel.matrixRooms.inviteUser(room.id, userId) }
                        },
                        onRename = if (direct) {
                            { title -> viewModel.sessions.renameSession(room.id, title) }
                        } else null,
                        onDelete = if (direct) {
                            { viewModel.sessions.deleteSession(room.id) }
                        } else null,
                        // Archive (2.10): out of the list, still on the gateway; the Archived
                        // lens brings it back. A row already under that lens offers the reverse.
                        onArchive = if (direct && lens != LENS_ARCHIVED) {
                            { viewModel.sessions.archiveSession(room.id) }
                        } else null,
                        onUnarchive = if (direct && lens == LENS_ARCHIVED) {
                            { viewModel.sessions.unarchiveSession(room.id) }
                        } else null,
                        onExport = if (direct && exportSupported) {
                            { exportRoom = room }
                        } else null,
                        onCopyId = if (direct) {
                            {
                                val cm = moveCtx.getSystemService(android.content.ClipboardManager::class.java)
                                cm?.setPrimaryClip(android.content.ClipData.newPlainText("session id", room.id))
                                viewModel.toast(moveCtx.getString(R.string.chat_session_id_copied))
                            }
                        } else null,
                        moveTargets = if (direct) moveTargets else emptyList(),
                        onMoveToProject = if (direct) {
                            { target ->
                                viewModel.projects.moveSessionToProject(room.id, target) { err ->
                                    viewModel.toast(err ?: moveCtx.getString(R.string.chat_moved_to_project, target.name))
                                }
                            }
                        } else null,
                        avatarLoader = { viewModel.media.loadAvatar(it) },
                        previewLoader = { viewModel.media.roomPreview(room.id, room.timestamp) },
                        // Rows glide to their new place when activity reorders the list, a pin
                        // lifts them out, a read or an archive lets them go (KeryxMotion.glide).
                        modifier = keryxItem(listReduced),
                    )
                    }
                }

                // The next page (2.10): the roster is fifty deep by default and a gateway you
                // have talked to for weeks holds hundreds. One row, at the end, that asks.
                if (sessionsShown && direct && query.isBlank() && !lensed && hasMore) item(key = "show-older") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = keryxItem(listReduced)
                            .fillMaxWidth()
                            .padding(vertical = KeryxSpacing.xs)
                            .clip(RoundedCornerShape(KeryxRadius.field))
                            .keryxPressable(enabled = !loadingMore) { viewModel.sessions.loadMoreSessions() }
                            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.m),
                    ) {
                        Icon(
                            KeryxGlyphs.ChevronDown, contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(KeryxSpacing.m))
                        Text(
                            if (loadingMore) stringResource(R.string.chat_drawer_reaching_back) else stringResource(R.string.chat_drawer_show_older, lexicon.plural),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.9f),
                            fontSize = KeryxType.body,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                // Messages and Files (3.2 navigation; were the Archive's Search tab): what the
                // local index remembers, the match lit. A hit opens its moment, as it did there.
                if (sessionsShown && query.isNotBlank()) {
                    if (finds.messages.isNotEmpty()) item(key = "finds-messages") {
                        chat.keryx.app.presentation.ui.components.KeryxHubGroup(label = stringResource(R.string.nav32_section_messages), modifier = keryxItem(listReduced)) {
                            finds.messages.forEachIndexed { i, hit ->
                                if (i > 0) chat.keryx.app.presentation.ui.components.KeryxHubDivider()
                                DrawerMessageHit(
                                    hit = hit,
                                    chatName = chatNames[hit.entry.roomId],
                                    myId = myId,
                                    query = q,
                                    onClick = { archiveAnchor = hit.entry.eventId to hit.entry.roomId },
                                )
                            }
                        }
                    }
                    if (finds.files.isNotEmpty()) item(key = "finds-files") {
                        chat.keryx.app.presentation.ui.components.KeryxHubGroup(label = stringResource(R.string.nav32_section_files), modifier = keryxItem(listReduced)) {
                            finds.files.forEachIndexed { i, hit ->
                                if (i > 0) chat.keryx.app.presentation.ui.components.KeryxHubDivider()
                                DrawerFileHit(
                                    hit = hit,
                                    chatName = chatNames[hit.entry.roomId],
                                    myId = myId,
                                    query = q,
                                    onClick = { archiveAnchor = hit.entry.eventId to hit.entry.roomId },
                                )
                            }
                        }
                    }
                }

                // Deep search (direct door): the gateway's FTS over transcript CONTENT — the
                // thing the title filter above can never answer. Only sessions the local list
                // didn't already match, so the two sections never show the same row twice.
                if (sessionsShown && deepHits.isNotEmpty()) {
                    val shown = filtered.mapTo(HashSet()) { it.id }
                    val extras = deepHits.filterNot { it.sessionId in shown }.distinctBy { it.sessionId }
                    if (extras.isNotEmpty()) {
                        item { DrawerSectionHeader(stringResource(R.string.chat_drawer_in_transcripts)) }
                        items(extras, key = { "hit-${it.sessionId}" }) { hit ->
                            SearchHitRow(hit = hit, modifier = keryxItem(listReduced), onClick = {
                                val room = rooms.firstOrNull { it.id == hit.sessionId }
                                    ?: RoomProfile(
                                        id = hit.sessionId,
                                        name = hit.title,
                                        type = RoomType.DIRECT_MESSAGE,
                                        timestamp = hit.lastActive,
                                    )
                                onRoomSelected(room)
                            })
                        }
                    }
                }

                // The rest of the Archive (3.2 navigation): its media grid and its calendar are
                // a place of their own still, one row from any search.
                if (resultsMode) item(key = "finds-archive") {
                    Column(Modifier.padding(top = KeryxSpacing.m, bottom = KeryxSpacing.l)) {
                        PaletteRow(
                            icon = KeryxGlyphs.Archive,
                            title = stringResource(R.string.nav32_archive_row),
                            subtitle = stringResource(R.string.nav32_archive_row_sub),
                        ) { onOpenSpace(chat.keryx.app.presentation.ui.nav.KeryxDest.Archive) }
                    }
                }
            }

            // 3.2 edges: the dock. Four doors along the bottom edge, always in reach of the
            // thumb: Bots, Tasks, Schedule, Projects, Settings (3.2 navigation). The Archive and
            // Shipyard doors became the search; Projects came back as a door; the status
            // strip that sat on top became the head's status line. It steps aside while the
            // keyboard is up (you are searching, not travelling).
            val imeUp = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.94f))
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
            ) {
                DrawerGildedHairline()
                if (!imeUp) Row(
                    modifier = Modifier.fillMaxWidth().padding(all = KeryxSpacing.s),
                    verticalAlignment = Alignment.Top,
                ) {
                    // The needs-you orb (2.14.1): cards waiting on you, board-wide — warm and
                    // breathing, so it never reads as one more unread count. Fresh on every drawer
                    // open (one quiet GET), and kept current meanwhile by the on-screen pulse.
                    val missionsNeedYou by viewModel.missions.needsYouCount.collectAsState()
                    LaunchedEffect(drawerVisible) {
                        if (drawerVisible) viewModel.missions.refreshKanbanQuietly()
                    }
                    // Bot Mode (2.8): the roster of profiles, badged with the bots that have news
                    // since you last looked. Direct door only — on Matrix a room already is a
                    // profile, so the door would open onto the drawer you are standing in.
                    if (direct) DrawerDoor(
                        KeryxGlyphs.Robot, stringResource(R.string.nav32_door_bots), Modifier.weight(1f).tourTarget(KeryxTour.BOTS),
                        docked = true,
                        badge = botsUnread,
                    ) {
                        onOpenSpace(chat.keryx.app.presentation.ui.nav.KeryxDest.Bots)
                    }
                    // Tasks (was Missions): the board.
                    DrawerDoor(
                        KeryxGlyphs.Board, stringResource(R.string.nav32_door_tasks), Modifier.weight(1f).tourTarget(KeryxTour.MISSIONS),
                        docked = true,
                        badge = missionsNeedYou,
                        urgent = true,
                        // The drawer composes while closed: the glow only breathes while it's seen.
                        alive = drawerVisible,
                    ) {
                        onOpenSpace(chat.keryx.app.presentation.ui.nav.KeryxDest.Missions)
                    }
                    // Schedule (was Runs): scheduled work. Gated on [hasRuns]: keryx-stream's probe
                    // or the stock board having loaded over the same Link. Badged with what has
                    // landed since you last looked — the same ledger the Runs place's arrivals
                    // rail reads, so door and rail never disagree.
                    if (hasRuns) DrawerDoor(
                        KeryxGlyphs.Watch, stringResource(R.string.nav32_door_schedule), Modifier.weight(1f).tourTarget(KeryxTour.RUNS),
                        docked = true,
                        badge = cronBoard.data?.unread?.total ?: 0,
                    ) {
                        onOpenSpace(chat.keryx.app.presentation.ui.nav.KeryxDest.Runs)
                    }
                    // Projects: the place, never the auto-found folders (beta.7 took those
                    // chips away). Gated on [hasProjects], the same gate the search offers it by.
                    if (hasProjects) DrawerDoor(
                        KeryxGlyphs.Folder, stringResource(R.string.chat_place_projects), Modifier.weight(1f),
                        docked = true,
                    ) {
                        onOpenSpace(chat.keryx.app.presentation.ui.nav.KeryxDest.Projects)
                    }
                    // Settings: was the status strip's glyph, now a door of its own.
                    DrawerDoor(
                        KeryxGlyphs.Sliders, stringResource(R.string.nav32_door_settings), Modifier.weight(1f),
                        docked = true,
                    ) {
                        onOpenSpace(chat.keryx.app.presentation.ui.nav.KeryxDest.Settings)
                    }
                }
            }
        }
    }
}

/**
 * The phone's local midnight, in epoch ms — the one number the shelves need from a clock.
 * [dayOffset] moves by calendar days, so a 23- or 25-hour day (daylight saving) still lands on
 * a real midnight rather than an hour off.
 */
internal fun localMidnightMs(now: Long = System.currentTimeMillis(), dayOffset: Int = 0): Long =
    java.util.Calendar.getInstance().apply {
        timeInMillis = now
        set(java.util.Calendar.HOUR_OF_DAY, 0)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
        if (dayOffset != 0) add(java.util.Calendar.DAY_OF_MONTH, dayOffset)
    }.timeInMillis

/**
 * A shelf's header: the section voice, then what the shelf holds — its count, and how many of
 * those are unread — and a chevron that says whether it is open. Folded, the rows are put away,
 * not hidden: the numbers stay, so nothing waits behind a header you cannot read.
 */
@Composable
internal fun DrawerShelfHeader(
    title: String,
    count: Int,
    unread: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val chevron by animateFloatAsState(if (expanded) 0f else -90f, KeryxMotion.settle, label = "shelfChevron")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            // A tap target, so 48dp at least: the padding alone came to 46 (3.0 accessibility pass).
            .heightIn(min = KeryxSpacing.rowMin)
            .clip(RoundedCornerShape(KeryxRadius.chip))
            .clickable(onClick = onToggle)
            .padding(top = 8.dp, bottom = 8.dp, start = 8.dp, end = 4.dp),
    ) {
        Text(
            text = title.uppercase(),
            color = chat.keryx.app.presentation.ui.components.keryxAccentInk(),
            fontFamily = chat.keryx.app.theme.CinzelFamily,
            fontSize = KeryxType.caption,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.6.sp,
        )
        Spacer(modifier = Modifier.width(KeryxSpacing.m))
        Box(
            Modifier
                .weight(1f)
                .height(1.dp)
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.16f))
        )
        Spacer(modifier = Modifier.width(KeryxSpacing.m))
        Text(
            text = count.toString(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = KeryxType.micro,
        )
        Spacer(modifier = Modifier.width(KeryxSpacing.s))
        // Folded with unread inside: the same pill the doors wear, so "something new here"
        // reads the same on a shelf as on a door.
        AnimatedVisibility(visible = !expanded && unread > 0, enter = keryxPop(), exit = keryxVanish()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .padding(end = KeryxSpacing.s)
                    .requiredHeight(16.dp)
                    .requiredWidthIn(min = 16.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .padding(horizontal = 4.dp),
            ) {
                Text(
                    text = DoorBadge.label(unread),
                    color = contrastColorFor(MaterialTheme.colorScheme.primary),
                    fontSize = KeryxType.micro,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
        Icon(
            KeryxGlyphs.ChevronDown,
            contentDescription = if (expanded) stringResource(R.string.chat_shelf_fold, title) else stringResource(R.string.chat_shelf_open, title),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = chevron },
        )
    }
}

@Composable
fun DrawerSectionHeader(title: String) {
    // 3.2: the app's one section voice, as every other list heading is.
    chat.keryx.app.presentation.ui.components.KeryxSectionHeader(
        title,
        modifier = Modifier.padding(top = 8.dp, bottom = 8.dp, start = 8.dp),
    )
}

/** What a lens chip wears before its label. */
private enum class LensMark { NONE, NEEDS_YOU, LIVE }

/**
 * One of the drawer's lenses (3.0): a filled chip with its count in a pill, ink-filled when it is
 * the lens in force. Was Material's outlined FilterChip with "Label · 3" text.
 */
@Composable
private fun LensChip(
    label: String,
    count: Int,
    selected: Boolean,
    mark: LensMark,
    live: Boolean,
    onClick: () -> Unit,
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val accentInk = chat.keryx.app.presentation.ui.components.keryxAccentInk()
    val fill by animateColorAsState(
        if (selected) ink else MaterialTheme.colorScheme.surfaceVariant, label = "lensFill",
    )
    val text = if (selected) MaterialTheme.colorScheme.surface else ink
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
        modifier = Modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(KeryxRadius.field))
            .background(fill)
            .selectable(selected = selected, role = androidx.compose.ui.semantics.Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp),
    ) {
        when (mark) {
            LensMark.NEEDS_YOU -> Icon(
                KeryxGlyphs.Warning,
                contentDescription = null,
                tint = if (selected) text else accentInk,
                modifier = Modifier.size(15.dp),
            )
            LensMark.LIVE -> chat.keryx.app.presentation.ui.components.KeryxBreathingDot(
                MaterialTheme.colorScheme.primary, alive = live, size = 7.dp,
            )
            LensMark.NONE -> {}
        }
        Text(label, color = text, fontSize = KeryxType.caption, fontWeight = FontWeight.SemiBold, maxLines = 1)
        if (count > 0) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(KeryxRadius.chip))
                    .background(
                        if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                    )
                    .padding(horizontal = KeryxSpacing.xs, vertical = 1.dp),
            ) {
                Text(
                    text = DoorBadge.label(count),
                    // Its pill is an accent wash on the chip's own fill, a ground deeper than the
                    // one accentInk is tuned for: 4.15:1 before (3.0 accessibility pass).
                    color = if (selected) contrastColorFor(MaterialTheme.colorScheme.primary)
                    else chat.keryx.app.theme.KeryxInk.readable(
                        accentInk, MaterialTheme.colorScheme.primary.copy(alpha = 0.14f).compositeOver(fill),
                    ),
                    fontSize = KeryxType.micro,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

/**
 * The bot behind a drawer agent key ([chat.keryx.core.model.AgentLens]): the roster's own entry
 * when it has landed — its face, title and light — else a bare profile, which still draws the
 * mascot its name gives it. [chat.keryx.core.model.AgentLens.HOME] is the launch profile.
 */
internal fun drawerAgentBot(
    key: String,
    roster: chat.keryx.core.model.BotRosterSnapshot?,
    launchProfile: String?,
): chat.keryx.core.model.BotProfile {
    if (key != chat.keryx.core.model.AgentLens.HOME) return roster?.byName(key) ?: chat.keryx.core.model.BotProfile(name = key)
    val name = launchProfile?.takeIf { it.isNotBlank() } ?: "default"
    return roster?.byName(name)
        ?: roster?.bots?.firstOrNull { it.isDefault }?.takeIf { launchProfile.isNullOrBlank() }
        ?: chat.keryx.core.model.BotProfile(name = name, isDefault = name == "default")
}

/**
 * The agent picker (3.1): "All", then one chip per agent that has sessions, each wearing the
 * face it wears everywhere else. The lens chips' grammar, one row above them: the agent is the
 * wider question (whose), the lens the narrower one (which of them). Tap the picked chip again
 * to go back to all.
 */
@Composable
private fun AgentPicker(
    viewModel: ChatViewModel,
    choices: List<String>,
    pick: String?,
    onPick: (String?) -> Unit,
) {
    val roster by viewModel.bots.roster.collectAsState()
    val launch by viewModel.agent.profile.collectAsState()
    val homeName = chat.keryx.app.presentation.ui.components.agentDisplayName(viewModel)
    Row(
        horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(bottom = 8.dp),
    ) {
        AgentChip(
            label = stringResource(R.string.chat_agents_all),
            selected = pick == null,
            accent = null,
            onClick = { onPick(null) },
        )
        choices.forEach { key ->
            val bot = drawerAgentBot(key, roster.data, launch)
            val light = chat.keryx.app.presentation.ui.components.botLightFor(bot.name, bot.label, bot.isDefault)
            AgentChip(
                label = if (key == chat.keryx.core.model.AgentLens.HOME) homeName else bot.label,
                selected = pick == key,
                accent = light.accent,
                onClick = { onPick(if (pick == key) null else key) },
            ) {
                chat.keryx.app.presentation.ui.components.BotFace(bot = bot, viewModel = viewModel, size = 20.dp, animate = false)
            }
        }
    }
}

/**
 * One agent chip: a [LensChip]'s shape and height, the agent's face before its name. Picked, it
 * takes the agent's own light as a wash and an edge rather than a solid fill — a solid accent
 * would swallow the mascot, whose dots are drawn in that same accent. "All" ([accent] null)
 * picks the way a lens does, in ink.
 */
@Composable
private fun AgentChip(
    label: String,
    selected: Boolean,
    accent: Color?,
    onClick: () -> Unit,
    face: (@Composable () -> Unit)? = null,
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val ground = MaterialTheme.colorScheme.surfaceVariant
    val fill by animateColorAsState(
        when {
            !selected -> ground
            accent == null -> ink
            else -> accent.copy(alpha = 0.20f).compositeOver(MaterialTheme.colorScheme.surface)
        },
        label = "agentFill",
    )
    val edge by animateColorAsState(
        if (selected && accent != null) accent.copy(alpha = 0.85f) else Color.Transparent, label = "agentEdge",
    )
    val text = when {
        !selected -> ink
        accent == null -> MaterialTheme.colorScheme.surface
        else -> chat.keryx.app.theme.KeryxInk.readable(accent, fill)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
        modifier = Modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(KeryxRadius.field))
            .background(fill)
            .border(1.5.dp, edge, RoundedCornerShape(KeryxRadius.field))
            .selectable(selected = selected, role = androidx.compose.ui.semantics.Role.Tab, onClick = onClick)
            .padding(start = if (face != null) KeryxSpacing.s else 12.dp, end = 12.dp),
    ) {
        if (face != null) Box(Modifier.clearAndSetSemantics { }) { face() }
        Text(
            label,
            color = text,
            fontSize = KeryxType.caption,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 120.dp),
        )
    }
}

/** A row's agent mark (3.1): the agent's face, still, and its name for TalkBack. */
@Composable
private fun AgentRowBadge(bot: chat.keryx.core.model.BotProfile, viewModel: ChatViewModel) {
    val description = stringResource(R.string.chat_row_agent, bot.label)
    Box(Modifier.clearAndSetSemantics { contentDescription = description }) {
        chat.keryx.app.presentation.ui.components.BotFace(bot = bot, viewModel = viewModel, size = 15.dp, animate = false)
    }
}

@Composable
fun RoomRow(
    room: RoomProfile,
    isSelected: Boolean,
    isPinned: Boolean,
    /** A session living on borrowed time — the next cold start deletes it (direct door). */
    isTemporary: Boolean = false,
    onClick: () -> Unit,
    onTogglePin: () -> Unit,
    lexicon: chat.keryx.core.model.DoorLexicon = chat.keryx.core.model.DoorLexicon.MATRIX,
    // Gateway-only: push the read watermark back (null = not offered for this row).
    onMarkUnread: (() -> Unit)? = null,
    // Matrix-only affordances (m.room.avatar / membership) — null on the direct door.
    onSetAvatar: (() -> Unit)? = null,
    onLeave: (() -> Unit)? = null,
    onInvite: ((String) -> Unit)? = null,
    // Gateway-only affordances (the row IS a session) — null on Matrix.
    onRename: ((String) -> Unit)? = null,
    /** Starts the drawer's Select mode with this row picked (3.1). */
    onPick: (() -> Unit)? = null,
    /** Select mode is on: a tap or a long-press toggles this row ([onClick] does it). */
    picking: Boolean = false,
    picked: Boolean = false,
    onDelete: (() -> Unit)? = null,
    onArchive: (() -> Unit)? = null,
    onUnarchive: (() -> Unit)? = null,
    onCopyId: (() -> Unit)? = null,
    /** Export and share out (2.16) — the gateway's export as Markdown or JSON. */
    onExport: (() -> Unit)? = null,
    /** Projects that can claim this session (they have a folder); empty = no menu entry. */
    moveTargets: List<chat.keryx.core.model.ProjectInfo> = emptyList(),
    onMoveToProject: ((chat.keryx.core.model.ProjectInfo) -> Unit)? = null,
    avatarLoader: suspend (String) -> ByteArray?,
    previewLoader: (suspend () -> String?)? = null,
    /** A turn is running in this session right now (2.16): the row breathes in its own light. */
    running: Boolean = false,
    /** The drawer is on screen: the breath only animates then. The drawer stays composed while
     *  shut, and a breathing row behind it repainted every frame of every turn (3.0 perf). */
    breathe: Boolean = true,
    /** Whose session this is (3.1): a small face set into the avatar's corner; null = none. */
    agentBadge: (@Composable () -> Unit)? = null,
    /** The lettered plate even when the row carries heralds (the direct door: see [agentBadge]). */
    plainPlate: Boolean = false,
    /** Helpers out for this chat right now (3.2): a tiny thread glyph and the count; 0 = none. */
    helpers: Int = 0,
    modifier: Modifier = Modifier,
) {
    val haptics = chat.keryx.app.presentation.ui.components.LocalKeryxHaptics.current
    // 2.16: the row's own light, for the running breath and the unread sweep. The drawer is
    // composed while shut too, so the breath is gated on [breathe] and read while drawing.
    val light = chat.keryx.app.presentation.ui.components.roomLight(room.name)
    val breath = chat.keryx.app.presentation.ui.components.breathingAlphaState(active = running && breathe, low = 0.0f, periodMillis = 2200)
    val unreadSweep = remember { androidx.compose.animation.core.Animatable(0f) }
    var wasUnread by remember { mutableStateOf(room.hasUnread) }
    LaunchedEffect(room.hasUnread) {
        // One pass of light the moment a row turns unread — not on first show, not again.
        if (room.hasUnread && !wasUnread) {
            unreadSweep.snapTo(0f)
            unreadSweep.animateTo(1f, KeryxMotion.glide)
        }
        wasUnread = room.hasUnread
    }
    // Long-press menu (pin/unpin + the transport's own verbs). Replaced the instant pin toggle
    // once leaving rooms became possible — two destructive-adjacent actions can't share one
    // blind gesture.
    var menuOpen by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var inviteOpen by remember { mutableStateOf(false) }
    var renameOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var moveOpen by remember { mutableStateOf(false) }
    val hasMenu = onLeave != null || onInvite != null || onRename != null || onDelete != null || onMarkUnread != null ||
        onArchive != null || onUnarchive != null || onPick != null
    // Last-message snippet, resolved lazily per row (cached in the VM keyed on room.timestamp so
    // it only refetches after new activity). Keyed on the timestamp so a new message refreshes it.
    val preview by produceState<String?>(initialValue = null, room.id, room.timestamp) {
        value = previewLoader?.invoke()
    }
    // The selection wash fades between rows instead of jumping, and the row sinks under the
    // finger (2.8.1) — the ripple and the scale read the same press.
    val rowFill by animateColorAsState(
        if (isSelected || picked) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent,
        label = "roomFill",
    )
    // On the void the raw accent read 4.41:1 on that wash over the drawer: held to it there too.
    val selectedInk = chat.keryx.app.theme.KeryxInk.readable(
        chat.keryx.app.presentation.ui.components.keryxAccentInk(),
        listOf(MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.surfaceVariant)
            .map { MaterialTheme.colorScheme.primary.copy(alpha = 0.12f).compositeOver(it) },
    )
    val rowPress = remember { MutableInteractionSource() }
    val pickedLabel = stringResource(R.string.chat_row_picked)
    val unpickedLabel = stringResource(R.string.chat_row_not_picked)
    // A fork nested under its parent (2.19): stepped in, with a quiet rail that turns into it,
    // so the family reads as one without the rows merging.
    val forkIndent = (room.forkDepth * 16).dp
    val railColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
    Box(
        modifier.then(
            if (room.forkDepth <= 0) Modifier
            else Modifier
                .drawBehind {
                    val x = forkIndent.toPx() - 8.dp.toPx()
                    val mid = size.height / 2f
                    val w = 1.25.dp.toPx()
                    drawLine(railColor, Offset(x, 0f), Offset(x, mid), strokeWidth = w, cap = StrokeCap.Round)
                    drawLine(railColor, Offset(x, mid), Offset(forkIndent.toPx() - 2.dp.toPx(), mid), strokeWidth = w, cap = StrokeCap.Round)
                }
                .padding(start = forkIndent)
        )
    ) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            // The open chat stands up out of the list (3.0 depth); the rest lie in the drawer.
            .then(
                if (isSelected) Modifier.keryxRaised(
                    RoundedCornerShape(KeryxRadius.field), height = chat.keryx.app.presentation.ui.components.KeryxDepth.Height.Lifted,
                    tint = MaterialTheme.colorScheme.primary,
                ) else Modifier,
            )
            .clip(RoundedCornerShape(KeryxRadius.field))
            .background(rowFill)
            .then(
                if (running) Modifier.drawBehind { drawRect(light.copy(alpha = 0.04f + 0.08f * breath.value)) } else Modifier
            )
            .keryxLightSweep(
                light, MaterialTheme.colorScheme.tertiary,
                core = chat.keryx.app.presentation.ui.components.keryxSweepCore(),
            ) { unreadSweep.value }
            .keryxPressScale(rowPress)
            .combinedClickable(
                interactionSource = rowPress,
                indication = androidx.compose.material3.ripple(),
                onClick = onClick,
                onLongClick = {
                    haptics.press()
                    when {
                        picking -> onClick()
                        hasMenu -> menuOpen = true
                        else -> onTogglePin()
                    }
                },
            )
            .then(
                if (picking) Modifier.semantics {
                    stateDescription = if (picked) pickedLabel else unpickedLabel
                } else Modifier,
            )
            .padding(start = 8.dp, end = KeryxSpacing.m, top = KeryxSpacing.s, bottom = KeryxSpacing.s)
    ) {
        if (picking) {
            PickMark(picked)
            Spacer(modifier = Modifier.width(KeryxSpacing.m))
        }
        // Long-press the avatar (specifically) to set a room photo — Matrix only.
        Box(
            modifier = if (onSetAvatar != null) Modifier.combinedClickable(
                onClick = onClick,
                onLongClick = onSetAvatar,
            ) else Modifier
        ) {
            RoomAvatar(room = room, selected = isSelected, avatarLoader = avatarLoader, running = running, live = breathe, plainPlate = plainPlate)
            // Set into the plate's corner like a status dot, ringed in the row's own ground so it
            // reads as cut into the avatar rather than stuck on it. Outside the running ring's
            // draw, so the turning arc never strikes through it.
            if (agentBadge != null) Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(19.dp)
                    .clip(CircleShape)
                    .background(rowFill.compositeOver(MaterialTheme.colorScheme.surface)),
            ) { agentBadge() }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = shownRoomName(room.name),
                    // The open room's name in the accent's ink: the raw accent on its own 12% wash
                    // read 2.74:1 on parchment (3.0 accessibility pass).
                    color = if (isSelected) selectedInk else MaterialTheme.colorScheme.onSurface,
                    fontSize = KeryxType.titleLarge,
                    fontWeight = when {
                        isSelected -> FontWeight.Bold
                        room.hasUnread -> FontWeight.SemiBold
                        else -> FontWeight.Medium
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (room.forkOf != null) {
                    Spacer(modifier = Modifier.width(KeryxSpacing.s))
                    Icon(
                        imageVector = KeryxGlyphs.Fork,
                        contentDescription = stringResource(R.string.chat_room_forked),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.size(12.dp),
                    )
                }
                if (isTemporary) {
                    Spacer(modifier = Modifier.width(KeryxSpacing.s))
                    Icon(
                        imageVector = KeryxGlyphs.Hourglass,
                        contentDescription = stringResource(R.string.chat_room_temporary),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.size(12.dp),
                    )
                }
                if (isPinned) {
                    Spacer(modifier = Modifier.width(KeryxSpacing.s))
                    Icon(
                        imageVector = KeryxGlyphs.Star,
                        contentDescription = stringResource(R.string.chat_room_pinned),
                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                        modifier = Modifier.size(12.dp),
                    )
                }
                if (helpers > 0) {
                    Spacer(modifier = Modifier.width(KeryxSpacing.s))
                    val ink = MaterialTheme.colorScheme.primary
                    val helpersSaid = pluralStringResource(R.plurals.h37_helpers_working, helpers, helpers)
                    androidx.compose.foundation.Canvas(Modifier.size(10.dp)) {
                        val y = size.height * 0.7f
                        drawLine(ink, androidx.compose.ui.geometry.Offset(1f, 0f), androidx.compose.ui.geometry.Offset(1f, y), strokeWidth = 1.5.dp.toPx())
                        drawLine(ink, androidx.compose.ui.geometry.Offset(1f, y), androidx.compose.ui.geometry.Offset(size.width * 0.75f, y), strokeWidth = 1.5.dp.toPx())
                        drawCircle(ink, 1.6.dp.toPx(), androidx.compose.ui.geometry.Offset(size.width * 0.75f, y))
                    }
                    Text(
                        "$helpers",
                        color = ink,
                        fontSize = KeryxType.micro,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        modifier = Modifier
                            .padding(start = 2.dp)
                            .semantics { contentDescription = helpersSaid },
                    )
                }
            }
            // The most recent message, like a real chat client's room list. Unread rooms read a
            // touch brighter so "something new here" is visible before the count even registers.
            preview?.let {
                Text(
                    text = it,
                    // Quieter than an unread one, never below 4.5:1 on the row's own ground: a
                    // read preview at 65% measured 2.7:1 on parchment (3.0 accessibility pass).
                    color = chat.keryx.app.theme.quietInk(alpha = if (room.hasUnread) 0.95f else 0.65f, on = rowFill),
                    fontSize = KeryxType.caption,
                    fontWeight = if (room.hasUnread) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            if (room.timestamp > 0L) {
                Text(
                    text = relativeTimeLabel(room.timestamp),
                    color = chat.keryx.app.theme.quietInk(on = rowFill),
                    fontSize = KeryxType.micro,
                )
            }
            // Unread arrives as itself — a pop, not a pixel switch — and leaves the same way.
            AnimatedVisibility(visible = room.unreadCount > 0L, enter = keryxPop(), exit = keryxVanish()) {
                Column {
                Spacer(modifier = Modifier.height(KeryxSpacing.xs))
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .padding(horizontal = KeryxSpacing.xs, vertical = 1.dp)
                ) {
                    Text(
                        text = if (room.unreadCount > 99) "99+" else room.unreadCount.toString(),
                        // NOT onPrimary. The scheme's onPrimary follows the THEME (white on the
                        // void), but this pill's ground is the ACCENT, which does not change with
                        // the theme — so in dark mode the count was white on amber at 3.62:1,
                        // under the 4.5 a 10sp figure needs. Ask the ground.
                        color = contrastColorFor(MaterialTheme.colorScheme.primary),
                        fontSize = KeryxType.micro,
                        fontWeight = FontWeight.Bold,
                    )
                }
                }
            }
            // The gateway knows THAT something happened since you looked, not how much:
            // a watermark, not a count. A dot says exactly that; a "1" would be a lie.
            AnimatedVisibility(visible = room.unreadCount <= 0L && room.unread, enter = keryxPop(), exit = keryxVanish()) {
                Column {
                Spacer(modifier = Modifier.height(KeryxSpacing.xs))
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                )
                }
            }
        }
    }
    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
        // The whole name first (3.2): the row cuts a long title to one line, and the menu is
        // where a long-press lands anyway. Selectable, so it can be copied out as well.
        androidx.compose.foundation.text.selection.SelectionContainer {
            Text(
                text = shownRoomName(room.name),
                fontSize = KeryxType.body,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = 280.dp)
                    .padding(horizontal = KeryxSpacing.l, vertical = KeryxSpacing.m),
            )
        }
        androidx.compose.material3.HorizontalDivider(
            modifier = Modifier.padding(bottom = KeryxSpacing.xs),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        )
        if (onPick != null) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_select)) },
                leadingIcon = { Icon(KeryxGlyphs.Check, contentDescription = null, modifier = Modifier.size(16.dp)) },
                onClick = { menuOpen = false; onPick() },
            )
        }
        DropdownMenuItem(
            text = {
                Column {
                    Text(if (isPinned) lexicon.unpinVerb else lexicon.pinVerb)
                    // The gateway's pin is a "keep": say so once, under the verb, so the
                    // star means the same thing here as in the Desktop sidebar.
                    if (lexicon.pinHint.isNotBlank() && !isPinned) {
                        Text(
                            lexicon.pinHint,
                            fontSize = KeryxType.micro,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            leadingIcon = {
                Icon(
                    KeryxGlyphs.Star,
                    contentDescription = null,
                    tint = if (isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            },
            onClick = { menuOpen = false; haptics.commit(); onTogglePin() },
        )
        if (onMarkUnread != null) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_mark_unread)) },
                onClick = { menuOpen = false; onMarkUnread() },
            )
        }
        if (onArchive != null) {
            DropdownMenuItem(
                text = {
                    Column {
                        Text(stringResource(R.string.chat_archive))
                        Text(stringResource(R.string.chat_archive_hint), fontSize = KeryxType.micro,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                leadingIcon = { Icon(KeryxGlyphs.Archive, contentDescription = null, modifier = Modifier.size(16.dp)) },
                onClick = { menuOpen = false; haptics.commit(); onArchive() },
            )
        }
        if (onUnarchive != null) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_restore_to_list)) },
                leadingIcon = { Icon(KeryxGlyphs.Archive, contentDescription = null, modifier = Modifier.size(16.dp)) },
                onClick = { menuOpen = false; haptics.commit(); onUnarchive() },
            )
        }
        if (onExport != null) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_export_ellipsis)) },
                leadingIcon = { Icon(KeryxGlyphs.Share, contentDescription = null, modifier = Modifier.size(16.dp)) },
                onClick = { menuOpen = false; onExport() },
            )
        }
        if (onCopyId != null) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_copy_session_id)) },
                leadingIcon = { Icon(KeryxGlyphs.Copy, contentDescription = null, modifier = Modifier.size(16.dp)) },
                onClick = { menuOpen = false; onCopyId() },
            )
        }
        if (onInvite != null) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_invite_user)) },
                onClick = { menuOpen = false; inviteOpen = true },
            )
        }
        if (onRename != null) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_rename_ellipsis)) },
                onClick = { menuOpen = false; renameOpen = true },
            )
        }
        if (onMoveToProject != null && moveTargets.isNotEmpty()) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_move_to_project)) },
                onClick = { menuOpen = false; moveOpen = true },
            )
        }
        if (onLeave != null) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_leave_room), color = MaterialTheme.colorScheme.error) },
                onClick = { menuOpen = false; confirmLeave = true },
            )
        }
        if (onDelete != null) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_delete_session_ellipsis), color = MaterialTheme.colorScheme.error) },
                onClick = { menuOpen = false; confirmDelete = true },
            )
        }
    }
    // The project roster, as a second menu on the same anchor (a submenu would be a
    // nested popup; this reads as "which one?" and dismisses like the first).
    DropdownMenu(expanded = moveOpen, onDismissRequest = { moveOpen = false }) {
        moveTargets.forEach { target ->
            DropdownMenuItem(
                text = {
                    Column {
                        Text(target.name)
                        target.anchorPath?.let {
                            Text(it, fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                    }
                },
                onClick = { moveOpen = false; onMoveToProject?.invoke(target) },
            )
        }
    }
    } // end anchor Box
    if (inviteOpen && onInvite != null) {
        var inviteId by remember { mutableStateOf("") }
        AlertDialog(
            shape = androidx.compose.foundation.shape.RoundedCornerShape(KeryxRadius.sheet),
            onDismissRequest = { inviteOpen = false },
            title = { Text(stringResource(R.string.chat_invite_to, room.name), fontSize = KeryxType.titleLarge) },
            text = {
                OutlinedTextField(
                    value = inviteId,
                    onValueChange = { inviteId = it },
                    placeholder = { Text("@user:server") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = inviteId.isNotBlank(),
                    onClick = { inviteOpen = false; onInvite(inviteId.trim()) },
                ) { Text(stringResource(R.string.chat_invite)) }
            },
            dismissButton = {
                TextButton(onClick = { inviteOpen = false }) { Text(stringResource(R.string.chat_cancel)) }
            },
        )
    }
    if (confirmLeave) {
        AlertDialog(
            shape = androidx.compose.foundation.shape.RoundedCornerShape(KeryxRadius.sheet),
            onDismissRequest = { confirmLeave = false },
            title = { Text(stringResource(R.string.chat_leave_title, shownRoomName(room.name)), fontSize = KeryxType.titleLarge) },
            text = { Text(stringResource(R.string.chat_leave_body), fontSize = KeryxType.body) },
            confirmButton = {
                TextButton(onClick = { confirmLeave = false; onLeave?.invoke() }) {
                    Text(stringResource(R.string.chat_leave), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmLeave = false }) { Text(stringResource(R.string.chat_cancel)) }
            },
        )
    }
    if (renameOpen && onRename != null) {
        var newTitle by remember { mutableStateOf(room.name) }
        AlertDialog(
            shape = androidx.compose.foundation.shape.RoundedCornerShape(KeryxRadius.sheet),
            onDismissRequest = { renameOpen = false },
            title = { Text(stringResource(R.string.chat_rename_session), fontSize = KeryxType.titleLarge) },
            text = {
                OutlinedTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = newTitle.isNotBlank() && newTitle.trim() != room.name,
                    onClick = { renameOpen = false; onRename(newTitle.trim()) },
                ) { Text(stringResource(R.string.chat_rename)) }
            },
            dismissButton = {
                TextButton(onClick = { renameOpen = false }) { Text(stringResource(R.string.chat_cancel)) }
            },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            shape = androidx.compose.foundation.shape.RoundedCornerShape(KeryxRadius.sheet),
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.chat_delete_title, shownRoomName(room.name)), fontSize = KeryxType.titleLarge) },
            text = { Text(stringResource(R.string.chat_delete_session_body), fontSize = KeryxType.body) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDelete?.invoke() }) {
                    Text(stringResource(R.string.chat_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.chat_cancel)) }
            },
        )
    }
}

/** One pending invitation: room name + the accept/decline decision, right in the drawer. */
@Composable
private fun InviteRow(
    invite: RoomInvite,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(KeryxRadius.field))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f), RoundedCornerShape(KeryxRadius.field))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = invite.name,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = KeryxType.title,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            stringResource(R.string.chat_invited_to_room),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = KeryxType.micro,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onDecline) {
                Text(stringResource(R.string.chat_decline), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = KeryxType.body)
            }
            TextButton(onClick = onAccept) {
                Text(stringResource(R.string.chat_accept), color = MaterialTheme.colorScheme.primary, fontSize = KeryxType.body, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/**
 * One gateway deep-search hit: the session title over the transcript line that matched, with
 * the server's `>>>…<<<` match markers rendered as emphasis instead of shown raw.
 */
@Composable
private fun SearchHitRow(
    hit: chat.keryx.core.transport.SessionSearchHit,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val snippet = remember(hit.snippet, accent) {
        androidx.compose.ui.text.buildAnnotatedString {
            var rest = hit.snippet.replace('\n', ' ')
            while (true) {
                val s = rest.indexOf(">>>")
                val e = if (s >= 0) rest.indexOf("<<<", s + 3) else -1
                if (s < 0 || e < 0) { append(rest); break }
                append(rest.substring(0, s))
                withStyle(
                    androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.SemiBold, color = accent)
                ) { append(rest.substring(s + 3, e)) }
                rest = rest.substring(e + 3)
            }
        }
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(KeryxRadius.field))
            .keryxPressable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = hit.title,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = KeryxType.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (hit.lastActive > 0L) {
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = relativeTimeLabel(hit.lastActive),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = KeryxType.micro,
                )
            }
        }
        Text(
            text = snippet,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = KeryxType.caption,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 1.dp),
        )
    }
}

/**
 * A circular room/DM avatar: the real room photo when one is set, otherwise a tasteful colored
 * monogram derived from the name (so every row reads like a real chat client).
 */
@Composable
private fun RoomAvatar(
    room: RoomProfile,
    selected: Boolean,
    avatarLoader: suspend (String) -> ByteArray?,
    /** A turn is running here: a ring turns around the plate (3.0; was a dot by the title). */
    running: Boolean = false,
    /** The drawer is on screen: only then does the ring turn (see RoomRow's breathe). */
    live: Boolean = true,
    plainPlate: Boolean = false,
) {
    val ringInk = chat.keryx.app.presentation.ui.components.roomTint(room.name).ink
    // Reduced motion (and Battery Saver) hold the ring still: it still says "running".
    val reducedRing by chat.keryx.app.presentation.ui.components.rememberReducedMotion()
    val spin = if (running && live && !reducedRing) {
        androidx.compose.animation.core.rememberInfiniteTransition(label = "roomRing").animateFloat(
            initialValue = 0f, targetValue = 360f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                androidx.compose.animation.core.tween(1600, easing = androidx.compose.animation.core.LinearEasing),
            ),
            label = "roomRingSpin",
        )
    } else null
    val runningLabel = stringResource(R.string.chat_running)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(42.dp)
            .then(if (running) Modifier.semantics { contentDescription = runningLabel } else Modifier)
            .drawWithContent {
                drawContent()
                if (!running) return@drawWithContent
                // Read in draw: the turning ring repaints, nothing recomposes.
                val a = spin?.value ?: 0f
                val stroke = 2.dp.toPx()
                val inset = stroke / 2f
                drawArc(
                    ringInk.copy(alpha = 0.22f), 0f, 360f, useCenter = false,
                    topLeft = Offset(inset, inset), size = Size(size.width - stroke, size.height - stroke),
                    style = Stroke(width = stroke),
                )
                drawArc(
                    ringInk, a - 90f, 110f, useCenter = false,
                    topLeft = Offset(inset, inset), size = Size(size.width - stroke, size.height - stroke),
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            },
    ) {
        RoomAvatarPlate(room, selected, avatarLoader, plainPlate)
    }
}

@Composable
private fun RoomAvatarPlate(
    room: RoomProfile,
    selected: Boolean,
    avatarLoader: suspend (String) -> ByteArray?,
    plainPlate: Boolean = false,
) {
    val url = room.avatarUrl
    val cached = remember(url) { url?.let { chat.keryx.app.presentation.ui.components.KeryxBitmapCache.get(it) } }
    val bitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(initialValue = cached, url) {
        if (cached != null || url == null) return@produceState
        value = avatarLoader(url)?.let { bytes ->
            runCatching {
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()?.also { chat.keryx.app.presentation.ui.components.KeryxBitmapCache.put(url, it) }
        }
    }
    val bmp = bitmap
    if (bmp != null) {
        androidx.compose.foundation.Image(
            bitmap = bmp,
            contentDescription = room.name,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier.size(34.dp).clip(CircleShape),
        )
    } else {
        val base = roomAvatarColor(room.name)
        val sigil = if (plainPlate) RoomSigil.None else RoomSigils.of(room.heraldIds)
        if (sigil != RoomSigil.None) {
            RoomSigilAvatar(sigil = sigil, base = base, size = 34.dp, highlighted = selected)
        } else {
            // The room's tinted plate (3.0): its hue family, a soft ground and a deep Cinzel
            // monogram on paper (light on the void), every pair past 4.5:1.
            val tint = chat.keryx.app.presentation.ui.components.roomTint(room.name)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(tint.ground),
            ) {
                Text(
                    text = room.name.trimStart('@', '#', '!').trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "•",
                    color = tint.ink,
                    fontFamily = chat.keryx.app.theme.CinzelFamily,
                    fontSize = KeryxType.title,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

// The palette lives in RoomLight.kt — it was duplicated here and in the Quick Rooms deck.
private fun roomAvatarColor(name: String): Color =
    chat.keryx.app.presentation.ui.components.roomLightRaw(name)

/** [formatRelativeTime], in the user's language. */
@Composable
internal fun relativeTimeLabel(ts: Long): String {
    if (ts <= 0L) return ""
    val diff = System.currentTimeMillis() - ts
    return when {
        diff < 60_000L -> stringResource(R.string.chat_age_now)
        diff < 3_600_000L -> stringResource(R.string.chat_age_minutes, (diff / 60_000L).toInt())
        diff < 86_400_000L -> stringResource(R.string.chat_age_hours, (diff / 3_600_000L).toInt())
        diff < 604_800_000L -> stringResource(R.string.chat_age_days, (diff / 86_400_000L).toInt())
        else -> stringResource(R.string.chat_age_weeks, (diff / 604_800_000L).toInt())
    }
}

/** Compact relative timestamp: now, 5m, 3h, 2d, 1w. English only: prefer [relativeTimeLabel] in composables. */
internal fun formatRelativeTime(ts: Long): String {
    if (ts <= 0L) return ""
    val diff = System.currentTimeMillis() - ts
    return when {
        diff < 60_000L -> "now"
        diff < 3_600_000L -> "${diff / 60_000L}m"
        diff < 86_400_000L -> "${diff / 3_600_000L}h"
        diff < 604_800_000L -> "${diff / 86_400_000L}d"
        else -> "${diff / 604_800_000L}w"
    }
}

/**
 * One door in the drawer's footer: icon over a small label, launcher-style. Was a horizontal
 * icon+text pill, three to a row — legible, but nine doors made the footer a third of the
 * drawer. The auto-sizing label survives from the pill era: a fixed size clips ("Mission"
 * lost its s at large font scales) and wrapping makes the cells different heights.
 */
@Composable
private fun DrawerDoor(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    /** Unread count pinned to the icon's corner; zero draws nothing. */
    badge: Int = 0,
    /**
     * The count is a summons, not news (2.14.1 — the Missions door's "needs you"): the badge
     * becomes a warm [chat.keryx.app.presentation.ui.components.KeryxStatus.warn] orb with a
     * slow glow breathing behind it, so "3 cards wait on you" never reads as "3 unread".
     */
    urgent: Boolean = false,
    /** Whether the urgent glow may move; the host passes the drawer's real visibility.
     *  Reduced motion stills it regardless (breathingAlpha's own rule). */
    alive: Boolean = true,
    /** In the drawer's dock (3.2 edges): the bar is the ground, so the door lies flat on it
     *  instead of standing up as its own tile. */
    docked: Boolean = false,
    onClick: () -> Unit,
) {
    val orb = if (urgent) chat.keryx.app.presentation.ui.components.KeryxStatus.warn
        else MaterialTheme.colorScheme.primary
    // Only the urgent door asks for a breath: breathingAlpha registers a power-saver listener,
    // and the other doors have no use for one. (`urgent` is fixed per call site.)
    val glow = if (urgent) chat.keryx.app.presentation.ui.components.breathingAlpha(
        active = alive && badge > 0, low = 0.15f, periodMillis = 2400,
    ) else 1f
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            // Each door stands up from the drawer as a small tile (3.0 depth): a row of bare
            // icons read as labels, not as places you can step into.
            .then(
                if (docked) Modifier.clip(RoundedCornerShape(chat.keryx.app.presentation.ui.components.KeryxRadius.field))
                else Modifier.padding(vertical = 4.dp).keryxRaised(RoundedCornerShape(chat.keryx.app.presentation.ui.components.KeryxRadius.field))
            )
            .keryxPressable(onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        // The box is the icon's exact size: the badge overflows its corner and never adds
        // height, so a badged door's label sits level with its neighbours.
        Box(modifier = Modifier.size(22.dp)) {
            Icon(
                icon,
                contentDescription = when {
                    badge <= 0 -> label
                    urgent -> pluralStringResource(R.plurals.chat_door_needs_you, badge, label, DoorBadge.label(badge))
                    else -> stringResource(R.string.chat_door_unread, label, DoorBadge.label(badge))
                },
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxSize(),
            )
            // The badge pops in and out as itself; the count inside rolls up as it changes.
            androidx.compose.animation.AnimatedVisibility(
                visible = badge > 0,
                enter = keryxPop(), exit = keryxVanish(),
                modifier = Modifier.align(Alignment.TopEnd).offset(x = 8.dp, y = (-6).dp),
            ) {
                // The room list's unread pill, shrunk to a corner: same colour, same cap, so
                // one grammar says "unread" everywhere in the drawer. `required*` sizes ignore
                // the 22dp box's constraints — "99+" may run wider than the icon.
                var shown by remember { mutableStateOf(badge) }
                if (badge > 0) shown = badge // keep the last real count through the exit
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .requiredHeight(16.dp)
                        .requiredWidthIn(min = 16.dp)
                        // The urgent orb's halo: drawn behind the pill and outside its bounds
                        // (nothing up the chain clips), so the glow breathes without moving
                        // the count or the label under it.
                        .then(
                            if (urgent) Modifier.drawBehind {
                                drawCircle(
                                    color = orb.copy(alpha = 0.45f * glow),
                                    radius = size.minDimension / 2f + 3.5.dp.toPx(),
                                )
                            } else Modifier,
                        )
                        .clip(CircleShape)
                        .background(orb)
                        .padding(horizontal = 4.dp),
                ) {
                    chat.keryx.app.presentation.ui.components.MarkText {
                    AnimatedContent(
                        targetState = DoorBadge.label(shown),
                        transitionSpec = {
                            (fadeIn(KeryxMotion.settle) + slideInVertically(KeryxMotion.settleInt) { it })
                                .togetherWith(fadeOut(KeryxMotion.leave) + slideOutVertically(KeryxMotion.leaveInt) { -it })
                        },
                        label = "doorBadge",
                    ) { label ->
                    Text(
                        text = label,
                        // Same ground as the room list's pill, so the same rule: the accent
                        // decides, not the theme (see RoomRow). The urgent orb: its own hue.
                        color = contrastColorFor(orb),
                        fontSize = KeryxType.micro,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        // Font padding trimmed, or a 9sp glyph rides a 14dp line and the pill
                        // is a lozenge rather than a circle.
                        style = androidx.compose.ui.text.TextStyle(
                            lineHeight = 10.sp,
                            platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
                            lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                                alignment = androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
                                trim = androidx.compose.ui.text.style.LineHeightStyle.Trim.Both,
                            ),
                        ),
                    )
                    }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            label, color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (docked) 0.7f else 0.85f),
            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 10.5.sp, stepSize = 0.25.sp),
            maxLines = 1, softWrap = false,
        )
    }
}

/** The door badge's text: a count, capped where a wider pill would swallow the icon. */
internal object DoorBadge {
    fun label(count: Int): String = if (count > 99) "99+" else count.toString()
}

/** The drawer's own edge: a soft sheet-radius on the side that meets the room, flat at the screen edge. */
internal val DrawerShape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp)

/** The round tick a row wears in Select mode: filled with the accent when picked. */
@Composable
private fun PickMark(picked: Boolean) {
    val accent = MaterialTheme.colorScheme.primary
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(22.dp)
            // Ticked, the mark arrives as itself: a small pop, not a pixel switch.
            .keryxSelectPop(picked)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(if (picked) accent else Color.Transparent)
            .border(
                1.5.dp,
                if (picked) accent else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                androidx.compose.foundation.shape.CircleShape,
            ),
    ) {
        if (picked) Icon(
            KeryxGlyphs.Check, contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(14.dp),
        )
    }
}

/** Narrower than a button's default: two verbs share a drawer's width, and "Restore" in some
 *  languages ("Wiederherstellen") runs long. Labels shrink to fit on one line (autoSize) rather
 *  than wrap: a two-line wrap broke German mid-word on the emulator. */
private val pickButtonPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = KeryxSpacing.m, vertical = 8.dp)

/**
 * Select mode's bar (3.1), held above the list so it stays put while you scroll: how many,
 * all/none, and the two verbs. Under the Archived lens the first verb is Restore.
 */
@Composable
private fun SessionPickBar(
    count: Int,
    allPicked: Boolean,
    archivedLens: Boolean,
    onSelectAll: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = KeryxSpacing.s)
            .clip(RoundedCornerShape(KeryxRadius.card))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
            .padding(horizontal = 4.dp, vertical = 2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) {
                Icon(KeryxGlyphs.Close, contentDescription = stringResource(R.string.chat_selection_done), modifier = Modifier.size(18.dp))
            }
            Text(
                stringResource(R.string.chat_selected_count, count),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1, softWrap = false,
                autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = KeryxType.body, stepSize = 0.5.sp),
                modifier = Modifier.weight(1f).semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
            )
            TextButton(onClick = onSelectAll, modifier = Modifier.widthIn(max = 150.dp)) {
                Text(
                    stringResource(if (allPicked) R.string.chat_select_none else R.string.chat_select_all),
                    maxLines = 1, softWrap = false,
                    autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 14.sp, stepSize = 0.5.sp),
                )
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = KeryxSpacing.s),
        ) {
            androidx.compose.material3.FilledTonalButton(
                onClick = onArchive,
                enabled = count > 0,
                modifier = Modifier.weight(1f),
                contentPadding = pickButtonPadding,
            ) {
                Icon(KeryxGlyphs.Archive, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(KeryxSpacing.s))
                Text(
                    stringResource(if (archivedLens) R.string.chat_restore else R.string.chat_archive),
                    maxLines = 1, softWrap = false,
                    autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 14.sp, stepSize = 0.5.sp),
                )
            }
            androidx.compose.material3.OutlinedButton(
                onClick = onDelete,
                enabled = count > 0,
                modifier = Modifier.weight(1f),
                contentPadding = pickButtonPadding,
                colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Icon(KeryxGlyphs.Trash, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(KeryxSpacing.s))
                Text(
                    stringResource(R.string.chat_delete),
                    maxLines = 1, softWrap = false,
                    autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 14.sp, stepSize = 0.5.sp),
                )
            }
        }
    }
}

/** "3 helpers working ›" at the top of the drawer while any are out (3.2): the way to Crew. */
@Composable
private fun CrewOutRow(count: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val ink = chat.keryx.app.presentation.ui.components.keryxAccentInk()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = KeryxSpacing.rowMin)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .padding(horizontal = KeryxSpacing.gutter),
    ) {
        val reduced by chat.keryx.app.presentation.ui.components.rememberReducedMotion()
        chat.keryx.app.presentation.ui.components.KeryxBreathingDot(color = ink, alive = !reduced)
        Spacer(Modifier.width(KeryxSpacing.m))
        Text(
            pluralStringResource(R.plurals.h37_helpers_working, count, count),
            color = ink,
            fontSize = KeryxType.body,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        Text("›", color = ink, fontSize = KeryxType.title)
    }
}
