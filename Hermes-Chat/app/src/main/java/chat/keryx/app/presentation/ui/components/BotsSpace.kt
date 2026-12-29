package chat.keryx.app.presentation.ui.components

import chat.keryx.app.R
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.core.model.BotProfile
import chat.keryx.core.model.DotFaces
import chat.keryx.core.model.BotRoster
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * BOTS — Bot Mode (2.8), the way the desktop's Bots pane does it: one row per profile,
 * each a tap from its forever-chat. A Bot IS a profile; this place is a UI over that
 * primitive, so everything here is visible from the CLI too (`hermes -p <bot> chat` opens
 * the same conversation, a Bot's routines are `hermes cron list` jobs named `[bot:<name>]`).
 *
 * Above the roster an "Active now" strip names every bot working this minute; under it the
 * rows, activity-ordered, in inset groups (group chats, then bots). Each row is calm (3.2): the
 * bot's face in its light, its name, one quiet line (working, or when it last spoke and what
 * it said), and one trailing mark (working, news, or a chevron). Long-press a row for its verbs:
 * sessions, pin to the top of the session list, rename, look, routines, hide. A new bot is the
 * place's one primary action, in the bar along the bottom edge; the rest of the header is a ⋯.
 * A quiet card at the foot says whether the gateway is
 * armed for bot-to-bot messaging and arms it in one tap — the `hermes-bots` block on each
 * profile is exactly the flag the gateway reads before it hands a Bot Chat `message_agent`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BotsSpace(
    viewModel: ChatViewModel,
    /** The floor has the bot's chat open — the place can step aside. */
    onOpened: () -> Unit,
    onOpenRuns: () -> Unit,
    /** Open a group chat (2.18) — a place of its own on the stack, above this one. */
    onOpenGroup: (chat.keryx.core.model.GroupRoom) -> Unit = {},
    onClose: () -> Unit,
) {
    val bots = viewModel.bots
    val groupsPanel by viewModel.groups.rooms.collectAsState()
    LaunchedEffect(Unit) { viewModel.groups.refresh() }
    var creatingGroup by remember { mutableStateOf(false) }
    val panel by bots.roster.collectAsState()
    val seen by bots.seenAt.collectAsState()
    val busy by bots.busyNames.collectAsState()
    val pinned by bots.pinned.collectAsState()
    val showHidden by bots.showHidden.collectAsState()
    val routineCounts by bots.routineCounts.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    // Toasts land in callbacks, where stringResource can't be called.
    val botsCtx = androidx.compose.ui.platform.LocalContext.current
    var editing by remember { mutableStateOf<BotProfile?>(null) }
    var looking by remember { mutableStateOf<BotProfile?>(null) }
    // A light long-pressed in the drawer (3.0): this place opens on that bot's sheet.
    val manageRequest by bots.manageRequest.collectAsState()
    var creating by remember { mutableStateOf(false) }
    var routinesFor by remember { mutableStateOf<BotProfile?>(null) }
    var sessionsFor by remember { mutableStateOf<BotProfile?>(null) }
    var freshFor by remember { mutableStateOf<BotProfile?>(null) }
    var enabling by remember { mutableStateOf(false) }

    // The place's own cadence: rosters move on the gateway's clock (a bot's last word, a
    // desktop edit), and profiles.list is the one call that knows.
    // On screen only: the place is what wants the fast pulse, and a Bots place left open
    // behind the launcher has no one to show it to (the roster's own slow pulse keeps
    // notifications honest meanwhile).
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) { viewModel.hub.refreshJobs() }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // poll() lives in the ViewModel's scope, not this block's: cancel it by hand.
            val job = bots.poll(15_000)
            try { job.join() } finally { job.cancel() }
        }
    }
    // "Active now" is a 90 s window: keep a clock so chips retire without a refetch.
    val now by produceState(System.currentTimeMillis()) {
        while (isActive) { delay(5_000); value = System.currentTimeMillis() }
    }

    val snap = panel.data
    val all = snap?.bots ?: emptyList()
    val ordered = remember(all, now / 5_000, busy, showHidden, query) {
        BotRoster.order(all, now, busy, showHidden).filter { BotRoster.matches(it, query) }
    }
    val active = remember(all, now / 5_000, busy) { BotRoster.active(all, now, busy) }
    val anyHidden = all.any { it.hidden }

    fun open(bot: BotProfile) {
        bots.open(bot)
        onOpened()
    }
    LaunchedEffect(manageRequest, all) {
        val wanted = manageRequest ?: return@LaunchedEffect
        all.firstOrNull { it.name == wanted }?.let { editing = it; bots.consumeManage() }
    }

    // Group chats (2.18): rooms of 2–6 bots the gateway runs. Starting one is offered once
    // there are enough bots to fill a room, or once a room exists.
    val groupRows = groupsPanel.data.orEmpty()
    val canGroup = groupRows.isNotEmpty() || all.size >= chat.keryx.core.model.GroupChats.MIN_MEMBERS
    val newGroupLabel = stringResource(R.string.agent_new_group_chat)
    val hiddenLabel = if (showHidden) stringResource(R.string.agent_bots_hide_hidden) else stringResource(R.string.agent_bots_show_hidden)

    KeryxSpace(
        title = stringResource(R.string.agent_bots_title),
        hint = chat.keryx.app.presentation.tour.KeryxHints.BOTS,
        onClose = onClose,
        standalone = false,
        liveSlot = {
            if (active.isNotEmpty()) ActiveNowStrip(active = active, viewModel = viewModel, onOpen = ::open)
        },
        actions = {
            // 3.2 "Ordered": one primary action per place. A new bot is that action and sits in
            // the bar along the bottom edge; everything else the header used to carry (show
            // hidden bots, a new group chat) waits behind the one ⋯ here.
            KeryxMoreMenu(
                contentDescription = stringResource(R.string.bots32_more),
                items = buildList {
                    if (canGroup) add(KeryxMenuItem(KeryxGlyphs.Robot, newGroupLabel) { creatingGroup = true })
                    if (anyHidden) add(KeryxMenuItem(KeryxGlyphs.Scope, hiddenLabel) { bots.setShowHidden(!showHidden) })
                },
            )
        },
        // The place's one primary action, full width along the bottom edge: the thumb's seat,
        // the same on every place that has one. The empty state carries its own "make the first
        // one" button, so no bar there: two buttons for one thing would be two primary actions.
        bottomBar = if (snap != null && all.isNotEmpty()) {
            {
                KeryxEdgeBar {
                    val fill = keryxAccentInk()
                    Button(
                        onClick = { creating = true },
                        shape = RoundedCornerShape(KeryxRadius.field),
                        colors = ButtonDefaults.buttonColors(containerColor = fill, contentColor = contrastColorFor(fill)),
                        modifier = Modifier.weight(1f).heightIn(min = KeryxSpacing.rowMin),
                    ) {
                        Icon(KeryxGlyphs.Plus, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(KeryxSpacing.s))
                        Text(stringResource(R.string.agent_new_agent), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        } else null,
    ) {
        PanelErrorLine(panel.error)
        when {
            snap == null -> if (panel.error == null) PanelLoading()
            // The empty state carries its own "make the first one" button, so no edge bar here:
            // two buttons for the same thing would be two primary actions.
            all.isEmpty() -> KeryxEmptyState(
                title = stringResource(R.string.agent_bots_empty_title),
                body = stringResource(R.string.agent_bots_empty_body),
                illustration = { BotsIllustration() },
                actionLabel = stringResource(R.string.agent_bots_make_first),
                onAction = { creating = true },
            )
            else -> {
                LazyColumn(
                    // The list fades as it reaches the edge bar, so rows slide under the edge
                    // instead of being sliced by it; the bottom padding lets the last row clear it.
                    modifier = Modifier.weight(1f).keryxEdgeFade(bottom = KeryxSpacing.l),
                    contentPadding = PaddingValues(
                        start = KeryxSpacing.gutter, end = KeryxSpacing.gutter,
                        top = KeryxSpacing.s, bottom = KeryxSpacing.xl,
                    ),
                ) {
                    if (all.size > 5) {
                        item(key = "search") {
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                singleLine = true,
                                placeholder = { Text(stringResource(R.string.agent_bots_search), fontSize = KeryxType.body) },
                                leadingIcon = { Icon(KeryxGlyphs.Search, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                shape = RoundedCornerShape(KeryxRadius.field),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    // Rooms and bots are two kinds of thing, so two inset groups under two labels
                    // (3.2): rooms above, as before, because a room holds several of the bots below.
                    if (groupRows.isNotEmpty()) {
                        item(key = "groups") {
                            KeryxHubGroup(label = stringResource(R.string.agent_group_chats)) {
                                groupRows.forEachIndexed { i, row ->
                                    // Keyed, so a row's remembered state stays with its room through a re-sort.
                                    key(row.room.roomId) {
                                        if (i > 0) BotDivider()
                                        GroupRoomRow(row = row, onOpen = { onOpenGroup(row.room) })
                                    }
                                }
                            }
                        }
                    }
                    if (ordered.isNotEmpty()) {
                        item(key = "bots") {
                            // The label only earns its place when there is another group to tell apart.
                            KeryxHubGroup(label = if (groupRows.isNotEmpty()) stringResource(R.string.agent_bots_title) else null) {
                                ordered.forEachIndexed { i, bot ->
                                    // Keyed: an open long-press menu must stay with its bot when the
                                    // list re-sorts under it, or it acts on whichever bot slid into place.
                                    key(bot.name) {
                                        if (i > 0) BotDivider()
                                        BotRow(
                                            bot = bot,
                                            viewModel = viewModel,
                                            active = bot.name in busy || BotRoster.isActive(bot, now, busy),
                                            unread = BotRoster.unread(bot, seen),
                                            pinned = bot.name in pinned,
                                            routines = routineCounts[bot.name.lowercase()] ?: 0,
                                            onOpen = { open(bot) },
                                            onNewSession = {
                                                viewModel.sessions.createSession("", profile = bot) { err ->
                                                    err?.let { viewModel.toast(botsCtx.getString(R.string.agent_bots_session_failed, bot.label, chat.keryx.core.model.FriendlyError.of(it.toString()))) }
                                                }
                                                onOpened()
                                            },
                                            onPin = { bots.setPinned(bot.name, !(bot.name in pinned)) },
                                            onEdit = { editing = bot },
                                            onLook = { looking = bot },
                                            onHide = { bots.configure(bot, hidden = !bot.hidden) { err -> err?.let(viewModel::toast) } },
                                            onRoutines = { routinesFor = bot },
                                            onSessions = { sessionsFor = bot },
                                            onFresh = { freshFor = bot },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    item(key = "messaging") {
                        Spacer(Modifier.height(KeryxSpacing.group))
                        MessagingCard(
                            armed = snap.messagingArmed,
                            protocolOn = snap.protocolEnabled,
                            managed = all.count { it.managed },
                            total = all.size,
                            busy = enabling,
                            onEnable = {
                                enabling = true
                                bots.enableMessaging { err ->
                                    enabling = false
                                    viewModel.toast(err?.let { botsCtx.getString(R.string.agent_bots_arm_failed, it) } ?: botsCtx.getString(R.string.agent_bots_armed))
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    editing?.let { bot ->
        BotEditSheet(
            bot = bot,
            existing = all,
            viewModel = viewModel,
            onDismiss = { editing = null },
            onLook = { editing = null; looking = bot },
        )
    }
    looking?.let { bot ->
        // The roster's own row, so a save that lands mid-sheet reads the fresh ui_meta.
        val live = all.firstOrNull { it.name == bot.name } ?: bot
        BotLookSheet(bot = live, viewModel = viewModel, onDismiss = { looking = null })
    }
    if (creating) {
        BotEditSheet(
            bot = null,
            existing = all,
            viewModel = viewModel,
            onDismiss = { creating = false },
            onCreated = onOpened,
        )
    }
    if (creatingGroup) {
        NewGroupSheet(
            bots = all.filter { !it.hidden },
            viewModel = viewModel,
            onCreated = { room -> creatingGroup = false; onOpenGroup(room) },
            onDismiss = { creatingGroup = false },
        )
    }
    routinesFor?.let { bot ->
        BotRoutinesSheet(bot = bot, viewModel = viewModel, onOpenRuns = { routinesFor = null; onOpenRuns() }, onDismiss = { routinesFor = null })
    }
    sessionsFor?.let { bot ->
        BotSessionsSheet(
            bot = bot,
            viewModel = viewModel,
            onOpen = { room -> sessionsFor = null; bots.openSessionOf(bot, room); onOpened() },
            onDismiss = { sessionsFor = null },
        )
    }
    freshFor?.let { bot ->
        androidx.compose.material3.AlertDialog(
            shape = RoundedCornerShape(KeryxRadius.sheet),
            onDismissRequest = { freshFor = null },
            title = { Text(stringResource(R.string.agent_bots_fresh_title), fontSize = KeryxType.titleLarge) },
            text = {
                Text(
                    stringResource(R.string.agent_bots_fresh_body, bot.label),
                    fontSize = KeryxType.body,
                )
            },
            confirmButton = {
                TextButton(onClick = { freshFor = null; bots.startFresh(bot); onOpened() }) { Text(stringResource(R.string.agent_bots_start_fresh)) }
            },
            dismissButton = { TextButton(onClick = { freshFor = null }) { Text(stringResource(R.string.mk_cancel)) } },
        )
    }
}

/**
 * One group chat, lying flat in its group (3.2): its members' sigils, its name, the newest thing
 * said, and when. The whole row opens the room.
 */
@Composable
private fun GroupRoomRow(row: chat.keryx.app.presentation.GroupsDelegate.RoomRow, onOpen: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .keryxPressScale(source, scale = GROUPED_PRESS_SCALE)
            .clip(RoundedCornerShape(KeryxRadius.field))
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), onClick = onOpen)
            .heightIn(min = KeryxSpacing.rowMin)
            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
    ) {
        row.room.members.take(chat.keryx.core.model.GroupChats.MAX_MEMBERS).forEach { m ->
            HeraldSigil(botLightFor(m.profile, m.label, m.profile == "default"), fontSize = KeryxType.caption)
        }
        Spacer(Modifier.width(KeryxSpacing.m))
        Column(Modifier.weight(1f)) {
            Text(
                row.room.name,
                fontSize = KeryxType.title,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                row.preview ?: row.room.members.joinToString(", ") { it.label },
                fontSize = KeryxType.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (row.room.updatedAt > 0) {
            Spacer(Modifier.width(KeryxSpacing.s))
            Text(relativeWhen(row.room.updatedAt), fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The hairline between two rows of a group, starting under the names rather than the faces. */
@Composable
private fun BotDivider() {
    androidx.compose.material3.HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
        // Row inset + face + gap, so the line runs from the text column to the row's end.
        modifier = Modifier.padding(start = KeryxSpacing.m + BOT_FACE + KeryxSpacing.m, end = KeryxSpacing.m),
    )
}

/** A face in the roster. 40 dp sits inside a 48 dp row with the row's own 4 dp breathing room. */
private val BOT_FACE = 40.dp

/** Start a group chat: a name and 2–6 bots. The gateway hosts it from then on. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewGroupSheet(
    bots: List<BotProfile>,
    viewModel: ChatViewModel,
    onCreated: (chat.keryx.core.model.GroupRoom) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var picked by remember { mutableStateOf(setOf<String>()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val count = picked.size
    KeryxSheet(onDismiss = onDismiss, title = stringResource(R.string.agent_new_group_chat)) {
        Column(Modifier.padding(horizontal = KeryxSpacing.gutter).padding(bottom = 28.dp)) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.agent_room_name)) },
                shape = RoundedCornerShape(KeryxRadius.field),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(KeryxSpacing.m))
            Text(
                stringResource(R.string.agent_group_pick, chat.keryx.core.model.GroupChats.MIN_MEMBERS, chat.keryx.core.model.GroupChats.MAX_MEMBERS, count),
                fontSize = KeryxType.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            bots.forEach { bot ->
                val on = bot.name in picked
                // A profile name with `_` can't be a room member on the gateway (2.19): shown,
                // greyed, with the reason, rather than offered and refused with a 400.
                val joinable = chat.keryx.core.model.GroupChats.canJoin(bot)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(if (joinable) 1f else 0.45f)
                        .clip(RoundedCornerShape(KeryxRadius.chip))
                        .clickable(enabled = joinable) {
                            picked = if (on) picked - bot.name
                            else if (count < chat.keryx.core.model.GroupChats.MAX_MEMBERS) picked + bot.name else picked
                        }
                        .padding(vertical = 8.dp),
                ) {
                    androidx.compose.material3.Checkbox(checked = on, onCheckedChange = null)
                    Spacer(Modifier.width(KeryxSpacing.s))
                    HeraldSigil(botLightFor(bot.name, bot.label, bot.isDefault), fontSize = KeryxType.caption)
                    Spacer(Modifier.width(4.dp))
                    Text(bot.label, fontSize = KeryxType.body)
                    if (!joinable || bot.description.isNotBlank()) {
                        Spacer(Modifier.width(KeryxSpacing.s))
                        Text(
                            if (joinable) bot.description else stringResource(R.string.agent_group_cant_join),
                            fontSize = KeryxType.micro,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            error?.let { Text("⚠ $it", fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.error) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(
                    enabled = !busy && name.isNotBlank() && chat.keryx.core.model.GroupChats.canCreate(count),
                    onClick = {
                        busy = true; error = null
                        viewModel.groups.create(name, bots.filter { it.name in picked }) { room, err ->
                            busy = false
                            if (room != null) onCreated(room) else error = err
                        }
                    },
                ) { Text(if (busy) stringResource(R.string.agent_creating) else stringResource(R.string.agent_create)) }
            }
        }
    }
}

/**
 * A bot's conversations beyond its Bot Chat (2.17.3): its side sessions and routine runs,
 * newest first (the desktop's "Open recent session", as a list), and the Bot Chats it has
 * retired. Each opens on the floor in the bot's own store.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BotSessionsSheet(
    bot: BotProfile,
    viewModel: ChatViewModel,
    onOpen: (chat.keryx.core.model.RoomProfile) -> Unit,
    onDismiss: () -> Unit,
) {
    val result by produceState<Result<chat.keryx.core.model.BotSessions>?>(initialValue = null, bot.name) {
        value = viewModel.bots.sessions(bot)
    }
    KeryxSheet(onDismiss = onDismiss, title = stringResource(R.string.agent_bot_sessions_title, bot.label)) {
        Column(Modifier.padding(horizontal = KeryxSpacing.gutter).padding(bottom = 28.dp)) {
            Spacer(Modifier.height(KeryxSpacing.s))
            val r = result
            when {
                r == null -> Text(stringResource(R.string.agent_loading), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                r.isFailure -> Text(
                    stringResource(R.string.agent_bot_sessions_failed, r.exceptionOrNull()?.message?.take(100) ?: stringResource(R.string.agent_try_again)),
                    fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.error,
                )
                else -> {
                    val data = r.getOrThrow()
                    SessionSection(stringResource(R.string.agent_recent), data.recent, stringResource(R.string.agent_bot_recent_empty), onOpen)
                    Spacer(Modifier.height(12.dp))
                    SessionSection(stringResource(R.string.agent_past_bot_chats), data.past, stringResource(R.string.agent_none_retired), onOpen)
                }
            }
        }
    }
}

@Composable
private fun SessionSection(
    title: String,
    rows: List<chat.keryx.core.model.RoomProfile>,
    empty: String,
    onOpen: (chat.keryx.core.model.RoomProfile) -> Unit,
) {
    Text(title, fontSize = KeryxType.caption, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(4.dp))
    if (rows.isEmpty()) {
        Text(empty, fontSize = KeryxType.caption, color = chat.keryx.app.theme.quietInk(alpha = 0.8f))
        return
    }
    rows.forEach { room ->
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(KeryxRadius.chip))
                .clickable { onOpen(room) }
                .padding(vertical = 8.dp, horizontal = 4.dp),
        ) {
            Text(room.name, fontSize = KeryxType.body, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val meta = buildString {
                if (room.timestamp > 0) append(relativeWhen(room.timestamp))
                if (room.source.isNotBlank()) { if (isNotEmpty()) append(" · "); append(room.source) }
                if (room.messageCount > 0) { if (isNotEmpty()) append(" · "); append(pluralStringResource(R.plurals.agent_session_msgs, room.messageCount.toInt(), room.messageCount.toInt())) }
            }
            if (meta.isNotEmpty()) Text(meta, fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Every bot working this minute, as chips that open its chat. Gone when the fleet is idle. */
@Composable
private fun ActiveNowStrip(active: List<BotProfile>, viewModel: ChatViewModel, onOpen: (BotProfile) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    ) {
        KeryxBreathingDot(color = KeryxStatus.good, alive = true)
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(R.string.agent_active_now),
            fontSize = KeryxType.micro, letterSpacing = 1.5.sp, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(KeryxSpacing.s))
        active.forEach { bot ->
            val light = botLightFor(bot.name, bot.label, bot.isDefault)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .padding(end = 8.dp)
                    .clip(RoundedCornerShape(KeryxRadius.chip))
                    .background(light.accent.copy(alpha = 0.14f))
                    .clickable { onOpen(bot) }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                BotFace(bot = bot, viewModel = viewModel, size = 18.dp, working = true)
                Spacer(Modifier.width(KeryxSpacing.xs))
                Text(bot.label, fontSize = KeryxType.caption, color = light.accent, fontWeight = FontWeight.Medium, maxLines = 1)
            }
        }
    }
}

/**
 * The bot's face (3.1): the dot mascot it was given, else its uploaded picture (a pet, a photo,
 * the desktop's own face), else the dot mascot its name draws. [working] ripples the dots and
 * breathes the ring — the same rhythm everything alive in Keryx keeps. [animate] = false
 * holds a still frame (the drawer composes while it is closed).
 */
@Composable
fun BotFace(
    bot: BotProfile,
    viewModel: ChatViewModel,
    size: androidx.compose.ui.unit.Dp,
    working: Boolean = false,
    animate: Boolean = true,
    waiting: Boolean = false,
) {
    val light = botLightFor(bot.name, bot.label, bot.isDefault)
    val local by viewModel.bots.localFaces.collectAsState()
    val epoch by viewModel.bots.avatarEpoch.collectAsState()
    val chosen = remember(bot.meta, local, bot.name) { viewModel.bots.chosenFace(bot, local) }
    val avatar by produceState<ByteArray?>(null, bot.name, bot.hasAvatar, epoch, chosen) {
        value = if (chosen == null && bot.hasAvatar) viewModel.bots.avatar(bot) else null
    }
    val bitmap = remember(avatar) {
        avatar?.let { runCatching { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
    }
    // The desktop's still copy of its own generated face is not a picture anyone chose: draw
    // this phone's live mascot over it, as the desktop draws its live face (3.1).
    val faceCopy = remember(avatar, bot.meta) { avatar != null && DotFaces.isDesktopFaceCopy(avatar!!, bot.meta) }
    val alpha = if (working) breathingAlpha(active = true, low = 0.45f) else 1f
    val mood = when {
        waiting -> MascotMood.WAITING
        working -> MascotMood.WORKING
        else -> MascotMood.IDLE
    }
    if (chosen != null || !bot.hasAvatar || faceCopy) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(size)
                .border(1.dp, light.accent.copy(alpha = 0.40f * alpha), CircleShape),
        ) {
            DotMascot(
                face = chosen ?: remember(bot.name) { DotFaces.forName(bot.name) },
                accent = light.accent,
                size = size,
                mood = mood,
                animate = animate,
                label = bot.label,
            )
        }
        return
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(light.accent.copy(alpha = 0.26f))
            .border(1.dp, light.accent.copy(alpha = 0.55f * alpha), CircleShape),
    ) {
        if (bitmap != null) {
            androidx.compose.foundation.Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = bot.label,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            HeraldSigil(light, fontSize = (size.value * 0.5f).sp)
        }
    }
}

/**
 * One bot in the roster (3.2, calm): its face, its name, one quiet line, one trailing thing.
 * The face carries the bot's light and its mascot (3.1), and ripples while the bot works, so the
 * row needs no chips for that. The quiet line says what it is doing: "Working…", or when it last
 * spoke and what it said (else its role, else an invitation to start).
 *
 * Tap opens its Bot Chat, as it always has. Everything else a bot can do (its sessions, a side
 * session, a fresh Bot Chat, pin, edit, look, routines, hide) is in its long-press menu, which
 * also names what the row no longer spells out: main, model, and whether the gateway manages it.
 * A bot that is not managed (no `hermes-bots` block yet) still opens and chats; it just cannot be
 * messaged by other bots until the card at the foot arms it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BotRow(
    bot: BotProfile,
    viewModel: ChatViewModel,
    active: Boolean,
    unread: Boolean,
    pinned: Boolean,
    routines: Int,
    onOpen: () -> Unit,
    /** A separate session on this bot's profile — the Bot Chat itself stays as it is. */
    onNewSession: () -> Unit,
    onPin: () -> Unit,
    onEdit: () -> Unit,
    /** Change how the bot looks (3.1). */
    onLook: () -> Unit,
    onHide: () -> Unit,
    onRoutines: () -> Unit,
    /** The bot's side sessions and retired Bot Chats. */
    onSessions: () -> Unit,
    /** Retire the Bot Chat and start a new one (asks first). */
    onFresh: () -> Unit,
) {
    val haptics = LocalKeryxHaptics.current
    var menu by remember { mutableStateOf(false) }
    val light = botLightFor(bot.name, bot.label, bot.isDefault)
    val source = remember { MutableInteractionSource() }
    // A hidden bot (shown only while "show hidden" is on) reads as set aside, not as broken.
    val ink = MaterialTheme.colorScheme.onSurface.copy(alpha = if (bot.hidden) 0.55f else 1f)
    val said = bot.canonical?.preview?.takeIf { it.isNotBlank() && !chat.keryx.core.model.SilenceTokens.isSilent(it) }
        ?: bot.description.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.agent_bot_tap_to_start, bot.label)
    val whenSaid = bot.canonical?.lastActive?.takeIf { it > 0 }?.let { relativeWhen(it) }
    val line = when {
        active -> stringResource(R.string.chat_working)
        whenSaid != null -> "$whenSaid · $said"
        else -> said
    }
    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .keryxPressScale(source, scale = GROUPED_PRESS_SCALE)
                .clip(RoundedCornerShape(KeryxRadius.field))
                .combinedClickable(
                    interactionSource = source,
                    indication = androidx.compose.material3.ripple(),
                    onLongClickLabel = stringResource(R.string.bots32_actions_for, bot.label),
                    onLongClick = { haptics.press(); menu = true },
                    onClick = onOpen,
                )
                .heightIn(min = KeryxSpacing.rowMin)
                .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
        ) {
            // Mascots react when tapped (FEEL "Bots"): the face hops as the row sinks.
            Box(Modifier.keryxHopOnPress(source)) {
                BotFace(bot = bot, viewModel = viewModel, size = BOT_FACE, working = active)
            }
            Spacer(Modifier.width(KeryxSpacing.m))
            Column(Modifier.weight(1f)) {
                Text(
                    bot.label,
                    fontSize = KeryxType.title,
                    fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Medium,
                    color = ink,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    line,
                    fontSize = KeryxType.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(KeryxSpacing.s))
            // One trailing thing, the most urgent first: working (the same green the Active now
            // strip breathes), then news in the bot's own light, else the way in.
            when {
                active -> KeryxBreathingDot(color = KeryxStatus.good, alive = true, size = 8.dp)
                unread -> Box(Modifier.size(8.dp).clip(CircleShape).background(light.accent))
                else -> Icon(
                    KeryxGlyphs.ChevronRight, contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        BotMenu(
            open = menu,
            onDismiss = { menu = false },
            bot = bot,
            routines = routines,
            items = listOfNotNull(
                KeryxMenuItem(KeryxGlyphs.NewChat, stringResource(R.string.agent_open_chat), onClick = onOpen),
                KeryxMenuItem(KeryxGlyphs.Stack, stringResource(R.string.agent_spoke_sessions), onClick = onSessions),
                KeryxMenuItem(KeryxGlyphs.Plus, stringResource(R.string.agent_new_side_session), onClick = onNewSession),
                if (bot.canonical != null) KeryxMenuItem(KeryxGlyphs.Refresh, stringResource(R.string.agent_start_fresh_bot_chat), onClick = onFresh) else null,
                KeryxMenuItem(
                    if (pinned) KeryxGlyphs.PinFilled else KeryxGlyphs.Pin,
                    if (pinned) stringResource(R.string.agent_unpin_sessions) else stringResource(R.string.agent_pin_sessions),
                    onClick = onPin,
                ),
                KeryxMenuItem(KeryxGlyphs.Person, stringResource(R.string.agent_edit_name_role), onClick = onEdit),
                KeryxMenuItem(KeryxGlyphs.Swatch, stringResource(R.string.look_change), onClick = onLook),
                KeryxMenuItem(
                    KeryxGlyphs.Calendar,
                    if (routines > 0) stringResource(R.string.agent_routines_n, routines) else stringResource(R.string.agent_routines),
                    onClick = onRoutines,
                ),
                KeryxMenuItem(
                    KeryxGlyphs.Scope,
                    if (bot.hidden) stringResource(R.string.agent_unhide) else stringResource(R.string.agent_hide_from_roster),
                    onClick = onHide,
                ),
            ),
        )
    }
}

/**
 * A bot's long-press menu, dressed like [KeryxMoreMenu] so every "what else can this do" in the
 * app looks the same, but opened by the row's long-press rather than a ⋯ button. Its head names
 * the bot and the facts the calm row leaves out (main, model, not armed), so they are one
 * long-press away instead of gone.
 */
@Composable
private fun BotMenu(open: Boolean, onDismiss: () -> Unit, bot: BotProfile, routines: Int, items: List<KeryxMenuItem>) {
    val facts = listOfNotNull(
        if (bot.isDefault) stringResource(R.string.agent_bot_main) else null,
        bot.model.takeIf { it.isNotBlank() },
        if (!bot.managed) stringResource(R.string.agent_bot_not_armed) else null,
        if (routines > 0) pluralStringResource(R.plurals.agent_routines_count, routines, routines) else null,
    ).joinToString(" · ")
    DropdownMenu(
        expanded = open,
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(min = 200.dp),
        shape = RoundedCornerShape(KeryxRadius.card),
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        shadowElevation = 16.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
    ) {
        Column(Modifier.padding(horizontal = KeryxSpacing.gutter, vertical = KeryxSpacing.s)) {
            Text(bot.label, fontSize = KeryxType.body, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (facts.isNotEmpty()) {
                Text(facts, fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        androidx.compose.material3.HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
        )
        items.forEach { item ->
            val tint = if (item.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
            DropdownMenuItem(
                text = { Text(item.label, fontSize = KeryxType.bodyLarge, color = tint) },
                leadingIcon = { Icon(item.icon, contentDescription = null, tint = tint.copy(alpha = 0.8f), modifier = Modifier.size(20.dp)) },
                onClick = { onDismiss(); item.onClick() },
                modifier = Modifier.heightIn(min = KeryxSpacing.rowMin),
            )
        }
    }
}

/**
 * Whether bots can message each other here. The gateway injects `message_agent` into a
 * canonical Bot Chat only while some profile on the install carries the `hermes-bots`
 * block and `agent.bot_mode_protocol` is on — this card reads that gate and flips it.
 */
@Composable
private fun MessagingCard(armed: Boolean, protocolOn: Boolean, managed: Int, total: Int, busy: Boolean, onEnable: () -> Unit) {
    KeryxCard(tint = if (armed) KeryxStatus.good else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KeryxBreathingDot(color = if (armed) KeryxStatus.good else KeryxStatus.idle, alive = false)
            Spacer(Modifier.width(8.dp))
            Text(
                if (armed) stringResource(R.string.agent_msg_on) else stringResource(R.string.agent_msg_off),
                fontSize = KeryxType.body, fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            when {
                !protocolOn -> stringResource(R.string.agent_msg_protocol_off)
                armed -> stringResource(R.string.agent_msg_armed, managed, total)
                else -> stringResource(R.string.agent_msg_explain)
            },
            fontSize = KeryxType.micro, lineHeight = 15.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (protocolOn && managed < total) {
            TextButton(onClick = onEnable, enabled = !busy) {
                Text(
                    if (busy) stringResource(R.string.agent_arming)
                    else if (armed) stringResource(R.string.agent_arm_remaining, total - managed)
                    else stringResource(R.string.agent_turn_on_messaging),
                    fontSize = KeryxType.caption,
                )
            }
        }
    }
}

/**
 * New Agent / Edit Profile: the desktop's quick path (name, title, role) — a bot exists in
 * seconds and introduces itself as the first message of its new chat. Editing renames the
 * title and role of a live profile; the profile name itself is the one thing that never
 * changes (it is the key everything else hangs from).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BotEditSheet(
    bot: BotProfile?,
    existing: List<BotProfile>,
    viewModel: ChatViewModel,
    onDismiss: () -> Unit,
    onCreated: () -> Unit = {},
    /** Open the look picker for this bot (editing only). */
    onLook: () -> Unit = {},
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var name by rememberSaveable { mutableStateOf(bot?.name ?: "") }
    var title by rememberSaveable { mutableStateOf(bot?.title ?: "") }
    var role by rememberSaveable { mutableStateOf(bot?.description ?: "") }
    var cloneFrom by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val slug = BotRoster.slug(name)
    val taken = bot == null && existing.any { it.name == slug }
    KeryxSheet(onDismiss = onDismiss, title = if (bot == null) stringResource(R.string.agent_new_agent) else stringResource(R.string.agent_edit_named, bot.label), sheetState = sheetState) {
        Column(Modifier.padding(horizontal = KeryxSpacing.gutter).padding(bottom = 28.dp)) {
            Spacer(Modifier.height(KeryxSpacing.s))
            if (bot != null) {
                // The face is the door to its own picker: tap it to change how the bot looks.
                // It hops under the finger on the way there.
                val lookPress = remember { MutableInteractionSource() }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(KeryxRadius.card))
                        .clickable(
                            interactionSource = lookPress,
                            indication = androidx.compose.material3.ripple(),
                            role = androidx.compose.ui.semantics.Role.Button,
                            onClick = onLook,
                        )
                        .padding(vertical = KeryxSpacing.s),
                ) {
                    Box(Modifier.keryxHopOnPress(lookPress)) {
                        BotFace(bot = bot, viewModel = viewModel, size = 56.dp)
                    }
                    Spacer(Modifier.width(KeryxSpacing.l))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.look_change), fontSize = KeryxType.body, fontWeight = FontWeight.Medium)
                        Text(stringResource(R.string.look_change_hint), fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            if (bot == null) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it; error = null },
                    label = { Text(stringResource(R.string.agent_name_label)) },
                    supportingText = {
                        Text(
                            when {
                                taken -> stringResource(R.string.agent_profile_taken, slug)
                                slug.isNotBlank() && slug != name.trim() -> stringResource(R.string.agent_profile_slug, slug)
                                else -> stringResource(R.string.agent_profile_name_hint)
                            },
                            fontSize = KeryxType.micro,
                        )
                    },
                    isError = taken,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
            }
            OutlinedTextField(
                value = title, onValueChange = { title = it },
                label = { Text(stringResource(R.string.agent_title_label)) },
                supportingText = { Text(stringResource(R.string.agent_bot_title_hint), fontSize = KeryxType.micro) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = role, onValueChange = { role = it },
                label = { Text(stringResource(R.string.agent_role_label)) },
                supportingText = { Text(stringResource(R.string.agent_role_hint), fontSize = KeryxType.micro) },
                minLines = 2, maxLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )
            if (bot == null && existing.isNotEmpty()) {
                Spacer(Modifier.height(KeryxSpacing.m))
                KeryxSectionHeader(stringResource(R.string.agent_start_from))
                Spacer(Modifier.height(KeryxSpacing.s))
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    ClonePill(stringResource(R.string.agent_fresh_profile), cloneFrom == null) { cloneFrom = null }
                    existing.filter { !it.hidden }.forEach { src ->
                        ClonePill(src.label, cloneFrom == src.name) { cloneFrom = src.name }
                    }
                }
                Text(
                    if (cloneFrom == null) stringResource(R.string.agent_fresh_profile_desc)
                    else stringResource(R.string.agent_clone_desc, existing.firstOrNull { it.name == cloneFrom }?.label.orEmpty()),
                    fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            error?.let {
                Spacer(Modifier.height(KeryxSpacing.s))
                Text(it, color = KeryxStatus.bad, fontSize = KeryxType.caption)
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.mk_cancel)) }
                TextButton(
                    enabled = !busy && (bot != null || (slug.isNotBlank() && !taken)),
                    onClick = {
                        busy = true; error = null
                        if (bot == null) {
                            viewModel.bots.create(slug, title, role, cloneFrom) { err ->
                                busy = false
                                if (err != null) error = err else { onDismiss(); onCreated() }
                            }
                        } else {
                            viewModel.bots.configure(
                                bot,
                                title = title,
                                description = role.takeIf { it != bot.description },
                            ) { err ->
                                busy = false
                                if (err != null) error = err else onDismiss()
                            }
                        }
                    },
                ) {
                    Text(
                        stringResource(
                            if (busy) (if (bot == null) R.string.agent_creating else R.string.agent_saving)
                            else if (bot == null) R.string.agent_create else R.string.agent_save,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun ClonePill(label: String, selected: Boolean, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    // Selected read 2.89:1 on paper (accent on a 16% wash of itself), and 5dp of padding
    // round a 12sp line is a 24dp target on the picker you use to seed a new agent.
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .padding(end = KeryxSpacing.s)
            .defaultMinSize(minHeight = 44.dp)
            .clip(RoundedCornerShape(KeryxRadius.chip))
            .background(if (selected) accent.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
            .keryxPressable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = KeryxSpacing.xs),
    ) {
        Text(
            label,
            fontSize = KeryxType.caption,
            color = if (selected) keryxAccentInk(accent) else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A bot's routines: its `[bot:<name>]` cron jobs, read here, managed in Runs / Jobs. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BotRoutinesSheet(bot: BotProfile, viewModel: ChatViewModel, onOpenRuns: () -> Unit, onDismiss: () -> Unit) {
    val jobsPanel by viewModel.hub.jobs.collectAsState()
    LaunchedEffect(Unit) { viewModel.hub.refreshJobs() }
    val jobs = remember(jobsPanel.data) { viewModel.bots.routines(bot) }
    KeryxSheet(onDismiss = onDismiss, title = stringResource(R.string.agent_bot_routines_title, bot.label)) {
        Column(Modifier.padding(horizontal = KeryxSpacing.gutter).padding(bottom = 28.dp)) {
            Spacer(Modifier.height(KeryxSpacing.s))
            if (jobs.isEmpty()) {
                Text(
                    stringResource(R.string.agent_routines_empty, bot.label, BotRoster.routineTag(bot.name)),
                    fontSize = KeryxType.caption, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                jobs.forEach { job ->
                    KeryxCard(tint = if (job.enabled) null else KeryxStatus.idle) {
                        Text(BotRoster.routineLabel(job.name), fontSize = KeryxType.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            buildString {
                                append(job.scheduleDisplay)
                                if (!job.enabled) append(" · ").append(stringResource(R.string.agent_paused))
                                job.nextRunAt?.takeIf { it.isNotBlank() }?.let { append(" · ").append(stringResource(R.string.agent_next_at, it)) }
                            },
                            fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(KeryxSpacing.s))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onOpenRuns) { Text(stringResource(R.string.agent_open_runs)) }
            }
        }
    }
}

@Composable
private fun relativeWhen(ts: Long): String {
    val d = System.currentTimeMillis() - ts
    return when {
        d < 60_000 -> stringResource(R.string.agent_just_now)
        d < 3_600_000 -> stringResource(R.string.agent_ago_m, (d / 60_000).toInt())
        d < 86_400_000 -> stringResource(R.string.agent_ago_h, (d / 3_600_000).toInt())
        else -> stringResource(R.string.agent_ago_d, (d / 86_400_000).toInt())
    }
}

