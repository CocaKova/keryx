package chat.keryx.app.presentation.ui.components

import chat.keryx.app.R
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.repeatOnLifecycle
import chat.keryx.app.data.remote.HermesStreamClient.KanbanDetail
import chat.keryx.app.data.remote.HermesStreamClient.KanbanRun
import chat.keryx.app.data.remote.HermesStreamClient.KanbanTask
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.app.presentation.MissionStory.Primary
import chat.keryx.app.presentation.MissionStory.Quick
import chat.keryx.app.presentation.MissionStory.ReplyVerb
import chat.keryx.app.presentation.MissionStory.Tone
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Section order + display names for the board's raw statuses. Anything the gateway invents
 *  later lands in a trailing section named after itself instead of vanishing. */
private val SECTION_ORDER = listOf(
    "running" to "Running",
    "ready" to "Ready",
    "triage" to "Triage",
    "todo" to "Waiting",
    "scheduled" to "Scheduled",
    "blocked" to "Blocked",
    "review" to "Review",
    "done" to "Done",
)

/** The pinned lane: cards waiting on their owner, whatever their raw status. */
internal const val NEEDS_YOU = "needs_you"

/** One rendered lane: its key (a raw status, or [NEEDS_YOU]), its label, its cards. */
internal data class MissionSection(val key: String, val label: String, val cards: List<KanbanTask>)

/**
 * The board, in render order (2.14): a "Needs you" lane pinned on top holding every card that
 * waits on its owner — a review, or a block no worker will clear by itself — then the status
 * lanes without those cards, so nothing shows twice. Unknown statuses trail, named after
 * themselves. Empty lanes are dropped. Pure so the lane math is unit-testable.
 */
internal fun missionSections(tasks: Map<String, List<KanbanTask>>): List<MissionSection> {
    val needsYou = (SECTION_ORDER.map { it.first } + tasks.keys.sorted())
        .distinct()
        .flatMap { tasks[it].orEmpty() }
        .filter { it.needsYou }
    val pinned = needsYou.map { it.id }.toSet()
    val known = SECTION_ORDER.map { it.first }.toSet()
    val lanes = SECTION_ORDER + tasks.keys.filter { it !in known }.sorted().map { it to it }
    return buildList {
        if (needsYou.isNotEmpty()) add(MissionSection(NEEDS_YOU, "Needs you", needsYou))
        lanes.forEach { (status, label) ->
            val cards = tasks[status].orEmpty().filter { it.id !in pinned }
            if (cards.isNotEmpty()) add(MissionSection(status, label, cards))
        }
    }
}

/** Left to right, the way a card travels (3.0 board): the lanes a board always shows first. */
private val BOARD_LANES = listOf("triage", "todo", "scheduled", "ready", "running", "review", "blocked", "done")

/** Lanes a board keeps even when empty, so its shape never jumps; the rest show when used. */
private val STANDING_LANES = setOf("triage", "todo", "ready", "running", "done")

/**
 * The board's lanes (3.0): "Needs you" first when anything does, then the travel order, then
 * any status the app doesn't know. With [filtering] on, only lanes holding a match.
 */
internal fun boardLanes(sections: List<MissionSection>, filtering: Boolean): List<MissionSection> {
    if (filtering) return sections
    val byKey = sections.associateBy { it.key }
    val known = BOARD_LANES.toSet() + NEEDS_YOU
    return buildList {
        byKey[NEEDS_YOU]?.let { add(it) }
        BOARD_LANES.forEach { key ->
            val lane = byKey[key]
            when {
                lane != null -> add(lane)
                key in STANDING_LANES -> add(MissionSection(key, SECTION_ORDER.firstOrNull { it.first == key }?.second ?: key, emptyList()))
            }
        }
        sections.filter { it.key !in known }.forEach { add(it) }
    }
}

/** The plain words for a block kind, as the card and the sheet say it. */
internal fun blockKindLabel(kind: String, status: String): String = when {
    status == "review" -> "waiting on your review"
    kind == "needs_input" -> "needs your input"
    kind == "capability" -> "needs something it can't do"
    kind == "dependency" -> "waiting on a parent card"
    kind == "transient" -> "paused — clears itself"
    status == "blocked" -> "blocked"
    else -> status
}

/** A lane's name in the app's language; a status the app doesn't know keeps its own name. */
@Composable
internal fun sectionTitle(section: MissionSection): String = when (section.key) {
    NEEDS_YOU -> stringResource(R.string.work_lane_needs_you)
    "running" -> stringResource(R.string.work_lane_running)
    "ready" -> stringResource(R.string.work_lane_ready)
    "triage" -> stringResource(R.string.work_lane_triage)
    "todo" -> stringResource(R.string.work_lane_todo)
    "scheduled" -> stringResource(R.string.work_lane_scheduled)
    "blocked" -> stringResource(R.string.work_lane_blocked)
    "review" -> stringResource(R.string.work_lane_review)
    "done" -> stringResource(R.string.work_lane_done)
    else -> section.label
}

/** [blockKindLabel], from the app's resources (the English one stays for the JVM tests). */
@Composable
internal fun blockKindText(kind: String, status: String): String = when {
    status == "review" -> stringResource(R.string.work_block_review)
    kind == "needs_input" -> stringResource(R.string.work_block_needs_input)
    kind == "capability" -> stringResource(R.string.work_block_capability)
    kind == "dependency" -> stringResource(R.string.work_block_dependency)
    kind == "transient" -> stringResource(R.string.work_block_transient)
    status == "blocked" -> stringResource(R.string.work_block_blocked)
    else -> status
}

/** Event rows worth reading: newest first, heartbeats folded into a count. */
internal fun readableEvents(
    events: List<chat.keryx.app.data.remote.HermesStreamClient.KanbanEvent>,
): Pair<List<chat.keryx.app.data.remote.HermesStreamClient.KanbanEvent>, Int> {
    val (beats, rest) = events.partition { it.kind == "heartbeat" }
    return rest.sortedByDescending { it.id } to beats.size
}

/** "31m", "1h 04m", "45s" — a run's length at a glance. */
internal fun runLength(seconds: Long?): String? = when {
    seconds == null || seconds < 0 -> null
    seconds < 60 -> "${seconds}s"
    seconds < 3600 -> "${seconds / 60}m"
    else -> "${seconds / 3600}h ${"%02d".format((seconds % 3600) / 60)}m"
}

/**
 * "Select all" on a lane header, as a toggle: adds the lane's cards to [selected], or — when
 * every one of them is already in — takes them all back out. Other lanes' picks are untouched.
 */
internal fun toggleLane(selected: Set<String>, lane: List<KanbanTask>): Set<String> {
    val ids = lane.map { it.id }
    return if (ids.isNotEmpty() && selected.containsAll(ids)) selected - ids.toSet() else selected + ids
}

/** Every card the Done lane shows — what "Clear done" archives. Empty when there is no lane. */
internal fun doneLaneIds(sections: List<MissionSection>): List<String> =
    sections.firstOrNull { it.key == "done" }?.cards?.map { it.id }.orEmpty()

/** The picks that still exist: a card archived or moved off the board since it was ticked
 *  must not be counted, or archived a second time. Keeps [selected]'s own order. */
internal fun liveSelection(selected: Set<String>, sections: List<MissionSection>): Set<String> {
    val onBoard = sections.flatMap { s -> s.cards.map { it.id } }.toHashSet()
    return selected.filterTo(LinkedHashSet()) { it in onBoard }
}

/** The one-time "ring me" hint: the gateway door only (where the watcher is the phone's ear),
 *  only while alerts are off, and never again once dismissed or acted on. */
internal fun showAlertsHint(direct: Boolean, alertsOn: Boolean, dismissed: Boolean): Boolean =
    direct && !alertsOn && !dismissed

/** The transcript sheet's meta line for a run: who, how it ended (or that it is live), how long.
 *  [cardRunning] = the card itself runs (3.0): a run with no end stamp on a card that already
 *  waits on review or is done is not "running". */
internal fun runSessionMeta(run: KanbanRun, nowSeconds: Long, cardRunning: Boolean = true): String {
    val live = run.endedAt == null && cardRunning
    return listOfNotNull(
        run.profile.ifBlank { null },
        if (live) "running" else run.outcome.ifBlank { run.status }.replace('_', ' ').ifBlank { null },
        runLength(run.durationSeconds ?: if (live) nowSeconds - run.startedAt else null),
    ).joinToString(" · ")
}

private const val ALERTS_HINT_PREFS = "keryx_missions_ui"
private const val ALERTS_HINT_DISMISSED = "alerts_hint_dismissed"

/**
 * Missions — the agent's kanban board, phone-shaped: vertical status sections instead of
 * horizontal swimlanes. Reads + additive writes only (create missions, comment); the dispatcher
 * owns state transitions, so cards move columns on refresh, never by drag.
 *
 * 1.23: the board becomes a true Keryx space — KeryxSpace scaffold, lane-jump chips, status
 * rails on every card, running cards breathing. Behavior contracts unchanged: 20s RESUMED-gated
 * poll, unknown statuses keep their trailing sections, the board is never cache-seeded.
 *
 * 3.2 (docs/FEEL.md "Ordered"): the chrome moved to the edges. The header holds search and a ⋯;
 * one bar along the bottom holds the lane switcher and the new-mission button; a card's face is
 * title, meta line and one pill, and its long-press shows what it can do.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MissionsScreen(
    viewModel: ChatViewModel,
    onDismissRequest: () -> Unit,
    /** A card's session opened in the chat (3.0): the board steps aside and stays the way back. */
    onSteppedAside: () -> Unit = onDismissRequest,
) {
    val board by viewModel.missions.kanbanBoard.collectAsState()
    val refreshing by viewModel.missions.kanbanRefreshing.collectAsState()
    val error by viewModel.missions.kanbanError.collectAsState()
    val caps by viewModel.hub.reasoningCaps.collectAsState()
    val subs by viewModel.missions.kanbanSubs.collectAsState()
    var createOpen by remember { mutableStateOf(false) }
    // The open card, as a stack (3.0): a linked card opens over the one that named it, and back
    // steps down to it. Saved, so the way back from a card's session lands on the same card.
    var openCards by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(emptyList<String>()) }
    val openTaskId = openCards.lastOrNull()
    val bulk by viewModel.missions.bulkProgress.collectAsState()
    val alertsOn by viewModel.missions.alertsEnabled.collectAsState()
    val haptics = LocalKeryxHaptics.current
    val context = androidx.compose.ui.platform.LocalContext.current

    // Bulk clean-up (2.14.1): long-press a card to start picking; taps toggle while picking.
    // Back steps out of picking before it leaves the board (this handler registers after the
    // nav host's, so it wins the dispatch).
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    val exitSelection = { selecting = false; selected = emptySet() }
    androidx.activity.compose.BackHandler(enabled = selecting) { exitSelection() }
    /** Ids awaiting the archive confirm, and whether they came from "Clear done". */
    var pendingArchive by remember { mutableStateOf<Pair<List<String>, Boolean>?>(null) }

    // A mission alert's tap (2.14.1): the host walked here; open that card and consume it.
    val openRequest by viewModel.missions.openTaskRequest.collectAsState()
    LaunchedEffect(openRequest) {
        val requested = openRequest ?: return@LaunchedEffect
        exitSelection()
        openCards = listOf(requested)
        viewModel.missions.consumeOpenTask()
    }

    // The "ring me" hint's once-ness lives in the phone's own prefs, not the synced settings:
    // it is about this install having been told, nothing the agent or another device needs.
    val hintPrefs = remember(context) {
        context.getSharedPreferences(ALERTS_HINT_PREFS, android.content.Context.MODE_PRIVATE)
    }
    var hintDismissed by remember { mutableStateOf(hintPrefs.getBoolean(ALERTS_HINT_DISMISSED, false)) }
    val dismissHint = {
        hintDismissed = true
        hintPrefs.edit().putBoolean(ALERTS_HINT_DISMISSED, true).apply()
    }

    // Fresh on open, then a gentle poll while (and only while) this screen is composed AND the
    // app is actually on screen — the dispatcher moves cards without us, and 20s is plenty for a
    // board humans look at. repeatOnLifecycle suspends the loop while backgrounded and refreshes
    // immediately on return.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            // While this loop lives the board is on screen: the mission watchers (the pulse and
            // the worker) stay quiet — this screen already shows every move they would ring
            // about. The finally clears it on background and on leaving alike.
            viewModel.missions.setBoardOnScreen(true)
            // What the board shows needs no alert in the shade (3.0): they were the badge that
            // stayed on the launcher after every card had been read.
            chat.keryx.app.notify.KeryxNotifications.clearMissions(context, viewModel.missions.alertScope())
            try {
                viewModel.missions.refreshKanban()
                while (true) {
                    delay(20_000L)
                    viewModel.missions.refreshKanban()
                }
            } finally {
                viewModel.missions.setBoardOnScreen(false)
            }
        }
    }

    // Search + owner filter (2.16): the board narrows, every count and lane follows it.
    // Saved (3.0): coming back to the board finds it narrowed the way you left it.
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var ownerFilter by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var searchOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    // Bumped by the search glyph's tap only: the keyboard comes up because you asked, never
    // because the board remembered an open field when you came back to it.
    var focusAsk by remember { mutableStateOf(0) }
    val allTasks = board?.tasks.orEmpty()
    val owners = remember(allTasks) { chat.keryx.app.presentation.MissionFilter.assignees(allTasks) }
    val tasks = remember(allTasks, query, ownerFilter) {
        chat.keryx.app.presentation.MissionFilter.apply(allTasks, query, ownerFilter)
    }
    val filtering = query.isNotBlank() || ownerFilter != null
    // "Since you looked" (2.16): the cards whose face changed since the board was last closed,
    // decided once per opening; the board's state is recorded again on the way out.
    val sinceLooked = remember(board != null) {
        if (board == null) emptySet() else viewModel.missions.sinceLooked(allTasks)
    }
    val latestTasks = androidx.compose.runtime.rememberUpdatedState(allTasks)
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { viewModel.missions.markLooked(latestTasks.value) }
    }
    val sections = missionSections(tasks)
    val runningCount = tasks["running"]?.size ?: 0
    val needsCount = sections.firstOrNull { it.key == NEEDS_YOU }?.cards?.size ?: 0
    val chosen = liveSelection(selected, sections)
    val toggle = { id: String ->
        selected = if (id in selected) selected - id else selected + id
        // Unticking the last card ends the picking — an empty bar is a mode with nothing in it.
        if (liveSelection(selected, sections).isEmpty()) exitSelection()
    }

    // Boards (3.0): which one is on screen, and the sheet that changes it or makes another.
    val boards by viewModel.missionBoards.boards.collectAsState()
    val chosenBoard by viewModel.missionBoards.chosen.collectAsState()
    var boardsOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val canSwitchBoards = viewModel.transportIsDirect && !viewModel.isDemo
    LaunchedEffect(canSwitchBoards) { if (canSwitchBoards) viewModel.missionBoards.refresh() }
    val boardName = viewModel.missionBoards.shownName(boards, chosenBoard)

    KeryxSpace(
        title = stringResource(R.string.work_missions),
        hint = chat.keryx.app.presentation.tour.KeryxHints.MISSIONS,
        onClose = onDismissRequest,
        standalone = false,
        // The lane switcher's bar lives in the content (it needs the pager); the space leaves
        // the bottom edge to it.
        ownsBottomEdge = true,
        liveSlot = {
            val switchLabel = stringResource(R.string.work_board_switch)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = if (canSwitchBoards) Modifier
                    .clip(RoundedCornerShape(KeryxRadius.chip))
                    .clickable(onClickLabel = switchLabel) { boardsOpen = true }
                    .padding(end = 4.dp)
                else Modifier,
            ) {
                KeryxBreathingDot(
                    color = if (runningCount > 0) MaterialTheme.colorScheme.primary else KeryxStatus.idle,
                    alive = runningCount > 0,
                )
                Spacer(Modifier.width(KeryxSpacing.s))
                Text(
                    text = when {
                        needsCount > 0 -> pluralStringResource(R.plurals.work_missions_need_you, needsCount, needsCount) +
                            (if (runningCount > 0) " · " + stringResource(R.string.work_missions_n_running, runningCount) else "")
                        runningCount > 0 -> stringResource(R.string.work_missions_n_running, runningCount) +
                            ((boardName ?: board?.board)?.let { " · $it" } ?: "")
                        (boardName ?: board?.board) != null -> stringResource(R.string.work_missions_board_named, boardName ?: board?.board.orEmpty())
                        else -> stringResource(R.string.work_missions_board_default)
                    },
                    fontSize = KeryxType.micro,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                if (canSwitchBoards) Icon(
                    KeryxGlyphs.ChevronDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(start = 2.dp)
                        .size(14.dp),
                )
            }
        },
        actions = {
            // 3.2 (FEEL "Ordered"): the header holds a search glyph and a ⋯, nothing else. The
            // board's verbs used to sit on it as a row of chips and lane links; they live in the
            // ⋯ now, and the one primary action (a new mission) sits in the bar along the bottom.
            // While picking, the bottom bar is the toolbar; refresh would reshuffle the very
            // cards being picked, so the header goes quiet.
            if (!selecting) {
                val searchShown = searchOpen || filtering
                IconButton(onClick = {
                    // A second tap folds the field away and lets go of what it was narrowing:
                    // a hidden filter would leave lanes missing for no visible reason.
                    if (searchShown) { query = ""; ownerFilter = null; searchOpen = false }
                    else { searchOpen = true; focusAsk++ }
                }) {
                    Icon(
                        KeryxGlyphs.Search,
                        contentDescription = stringResource(if (searchShown) R.string.work_clear_search else R.string.work_missions_search),
                        tint = if (searchShown) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val doneIds = doneLaneIds(sections)
                KeryxMoreMenu(
                    items = buildList {
                        add(KeryxMenuItem(KeryxGlyphs.Refresh, stringResource(R.string.work_ship_refresh)) {
                            if (!refreshing) viewModel.missions.refreshKanban()
                        })
                        if (canSwitchBoards) add(KeryxMenuItem(KeryxGlyphs.Board, stringResource(R.string.work_board_switch)) { boardsOpen = true })
                        // Picking used to start only from a long-press; it is a mode, so it is
                        // also a verb you can find.
                        if (sections.isNotEmpty()) add(KeryxMenuItem(KeryxGlyphs.Check, stringResource(R.string.chat_select)) {
                            haptics.press()
                            selecting = true
                            selected = emptySet()
                        })
                        // The swarm's leftovers, in one move: every finished card off the board.
                        // Behind a confirm that states the count.
                        if (doneIds.isNotEmpty() && bulk == null) add(
                            KeryxMenuItem(KeryxGlyphs.Archive, stringResource(R.string.work_missions_clear_done), destructive = true) {
                                pendingArchive = doneIds to true
                            },
                        )
                    },
                )
            }
        },
    ) {
        val scope = rememberCoroutineScope()
        // The board (3.0): lanes side by side, the next one peeking in at the edge. A filter
        // shows only the lanes with something in them; otherwise the board keeps its shape.
        val lanes = boardLanes(sections, filtering)
        val pager = androidx.compose.foundation.pager.rememberPagerState { lanes.size }
        // The board's signature moment (FEEL "Tasks": cards are thrown between lanes). Opening
        // the board deals its cards into their lanes, once, a few tens of ms apart. A card found
        // in another lane than last time was thrown there: it arrives from that lane's side and
        // settles. Keys are lane + card, so the same card landing in a new lane is a new arrival.
        val deal = rememberKeryxDeal(chosenBoard)
        val reducedBoard by rememberReducedMotion()
        val laneMemory = remember(chosenBoard) { HashMap<String, String>() }
        val cameFrom = remember(lanes, chosenBoard) {
            val moved = HashMap<String, String>()
            lanes.forEach { lane ->
                lane.cards.forEach { c -> laneMemory[c.id]?.let { was -> if (was != lane.key) moved[c.id] = was } }
            }
            lanes.forEach { lane -> lane.cards.forEach { laneMemory[it.id] = lane.key } }
            moved
        }
        val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl

        // The "ring me" nudge keeps its seat under the header: a one-time row, gone once answered.
        if (!selecting && bulk == null && showAlertsHint(viewModel.transportIsDirect && !viewModel.isDemo, alertsOn, hintDismissed)) {
            AlertsHintRow(
                onTurnOn = {
                    viewModel.missions.setAlertsEnabled(true)
                    chat.keryx.app.notify.MissionAlertsWorker.setEnabled(context, true)
                    dismissHint()
                },
                onDismiss = dismissHint,
            )
        }

        // Find on the board (2.16): words anywhere on a card, and whose card it is. 3.2: the
        // field opens from the header's search glyph instead of standing over every board past
        // eight cards, and the row of owner chips folded into one Filter control at its end.
        // It stays open while anything is narrowed, so a filter is never in force unseen.
        if (!selecting && (searchOpen || filtering)) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(focusAsk) { if (focusAsk > 0) runCatching { focus.requestFocus() } }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = KeryxSpacing.gutter, vertical = KeryxSpacing.xs)
                    .focusRequester(focus),
                placeholder = { Text(stringResource(R.string.work_missions_search), fontSize = KeryxType.body) },
                singleLine = true,
                shape = RoundedCornerShape(KeryxRadius.field),
                leadingIcon = {
                    Icon(KeryxGlyphs.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                },
                trailingIcon = if (owners.size > 1) ({
                    OwnerFilter(owners = owners, chosen = ownerFilter, onPick = { ownerFilter = it })
                }) else null,
            )
        }

        val showBoard = sections.isNotEmpty() && !(error != null && board == null)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                error != null && board == null -> MissionsEmptyState(
                    line1 = stringResource(R.string.work_missions_unreachable),
                    line2 = chat.keryx.core.model.FriendlyError.of(error),
                )
                sections.isEmpty() && filtering -> MissionsEmptyState(
                    line1 = stringResource(R.string.work_missions_no_match),
                    line2 = if (ownerFilter != null) stringResource(R.string.work_missions_no_match_owner_body) else stringResource(R.string.work_missions_no_match_body),
                )
                // The empty board's "Give it a mission" moved into the bottom bar's seat (3.2),
                // so the one primary action is in the same place whether the board is full or not.
                sections.isEmpty() -> MissionsEmptyState(
                    line1 = stringResource(R.string.work_missions_empty),
                    line2 = stringResource(R.string.work_missions_empty_body),
                )
                else -> androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
                    // A lane is most of a phone's width, so the next one shows at the edge; a wide
                    // screen holds several at once, like a board on a wall. The first lane starts
                    // on the gutter, the line the header's title and the bar's track sit on.
                    val laneWidth = if (maxWidth >= 600.dp) 320.dp else maxWidth * 0.86f
                    androidx.compose.foundation.pager.HorizontalPager(
                        state = pager,
                        pageSize = androidx.compose.foundation.pager.PageSize.Fixed(laneWidth),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = KeryxSpacing.gutter),
                        pageSpacing = KeryxSpacing.s,
                        beyondViewportPageCount = 1,
                        key = { lanes[it].key },
                        verticalAlignment = Alignment.Top,
                        modifier = Modifier.fillMaxSize(),
                    ) { index ->
                        val cards = lanes[index].cards
                        // No header inside the lane any more (3.2): the bar's lit segment already
                        // names it and counts it, and its one verb ("Clear done", "Select all")
                        // moved to the ⋯ and the picking bar.
                        Column(
                            Modifier
                                .fillMaxSize()
                                .padding(top = KeryxSpacing.xs)
                                // A lane is a trough the cards stand in (3.0 depth).
                                .keryxSunken(RoundedCornerShape(KeryxRadius.card)),
                        ) {
                            if (cards.isEmpty()) {
                                Text(
                                    stringResource(R.string.work_lane_empty),
                                    fontSize = KeryxType.caption,
                                    // Read against the trough it sits in, not the page.
                                    color = chat.keryx.app.theme.quietInk(alpha = 0.6f, on = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.055f)),
                                    modifier = Modifier.padding(horizontal = KeryxSpacing.l, vertical = KeryxSpacing.xl),
                                )
                            }
                            // Its own scroll per lane, kept by the pager while the lane is away.
                            // Cards fade at the trough's ends instead of being sliced by them.
                            LazyColumn(
                                state = rememberLazyListState(),
                                modifier = Modifier.fillMaxSize().keryxEdgeFade(top = KeryxSpacing.s, bottom = KeryxSpacing.l),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                    start = KeryxSpacing.s, end = KeryxSpacing.s, top = KeryxSpacing.s, bottom = KeryxSpacing.l,
                                ),
                                verticalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
                            ) {
                                items(cards, key = { it.id }) { task ->
                                    // Long-press shows what a card can do (FEEL rule 3); while
                                    // picking, it ticks like a tap, as it always has.
                                    var menuOpen by remember { mutableStateOf(false) }
                                    // Thrown from another lane: in from that lane's side, half a
                                    // lane away. New to the board: dealt down into place.
                                    val from = cameFrom[task.id]?.let { was -> lanes.indexOfFirst { it.key == was } } ?: -1
                                    val throwX = when {
                                        from < 0 -> 0.dp
                                        (from < index) != rtl -> -laneWidth * 0.5f
                                        else -> laneWidth * 0.5f
                                    }
                                    Box(
                                        keryxItem(reducedBoard).keryxDealt(
                                            deal = deal,
                                            key = lanes[index].key + "/" + task.id,
                                            reduced = reducedBoard,
                                            fromX = throwX,
                                            fromY = if (from < 0) KeryxSpacing.m else 0.dp,
                                        ),
                                    ) {
                                        MissionCard(
                                            task = task,
                                            sinceLooked = task.id in sinceLooked,
                                            subscribed = subs[task.id]?.isNotEmpty() == true,
                                            selecting = selecting,
                                            selected = task.id in chosen,
                                            onClick = { if (selecting) toggle(task.id) else openCards = listOf(task.id) },
                                            onLongClick = {
                                                if (selecting) toggle(task.id)
                                                else {
                                                    haptics.press()
                                                    menuOpen = true
                                                }
                                            },
                                        )
                                        KeryxMenu(expanded = menuOpen, onDismiss = { menuOpen = false }) {
                                            KeryxMenuRow(KeryxGlyphs.ChevronRight, stringResource(R.string.chat_open)) {
                                                menuOpen = false
                                                openCards = listOf(task.id)
                                            }
                                            // What a long-press used to do on its own: start
                                            // picking, with this card already ticked.
                                            KeryxMenuRow(KeryxGlyphs.Check, stringResource(R.string.chat_select)) {
                                                menuOpen = false
                                                selecting = true
                                                selected = setOf(task.id)
                                            }
                                            if (bulk == null) KeryxMenuRow(KeryxGlyphs.Archive, stringResource(R.string.work_move_archive), destructive = true) {
                                                menuOpen = false
                                                pendingArchive = listOf(task.id) to false
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // The bottom edge (3.2, FEEL "Ordered"): one bar, edge to edge, in the thumb's seat. It
        // holds the lane switcher and the one primary action; while picking, it becomes the
        // picking toolbar, and a bulk archive reports its progress here either way ("Clear done"
        // archives without entering picking).
        // While the keyboard is up the space pads for it, and the bar sits on top of it.
        val imeUp = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        Box(Modifier.fillMaxWidth()) {
            KeryxEdgeBar(insets = !imeUp) {
                if (selecting || bulk != null) {
                    val progress = bulk
                    if (selecting) {
                        IconButton(onClick = exitSelection, enabled = progress == null) {
                            Icon(KeryxGlyphs.Close, contentDescription = stringResource(R.string.work_missions_cancel_selection), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            when {
                                progress != null && progress.failed > 0 ->
                                    stringResource(R.string.work_missions_archiving_failed, progress.done, progress.total, progress.failed)
                                progress != null -> stringResource(R.string.work_missions_archiving, progress.done, progress.total)
                                else -> stringResource(R.string.work_missions_selected, chosen.size)
                            },
                            fontSize = KeryxType.body,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                        if (progress != null) {
                            LinearProgressIndicator(
                                progress = { if (progress.total == 0) 0f else progress.done.toFloat() / progress.total },
                                modifier = Modifier.fillMaxWidth().padding(top = KeryxSpacing.xs),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    if (selecting && progress == null) {
                        // "Select all" was a link on every lane's header; it now acts on the lane
                        // on screen, from the toolbar the picking already lives in.
                        val laneCards = lanes.getOrNull(pager.currentPage)?.cards.orEmpty()
                        if (laneCards.isNotEmpty()) TextButton(onClick = {
                            selected = toggleLane(selected, laneCards)
                            if (liveSelection(selected, sections).isEmpty()) exitSelection()
                        }) {
                            Text(
                                if (laneCards.all { it.id in chosen }) stringResource(R.string.work_missions_unselect_lane) else stringResource(R.string.work_missions_select_all),
                                fontSize = KeryxType.caption,
                                maxLines = 1,
                            )
                        }
                        TextButton(onClick = { pendingArchive = chosen.toList() to false }, enabled = chosen.isNotEmpty()) {
                            Text(stringResource(R.string.work_move_archive), color = if (chosen.isNotEmpty()) KeryxStatus.bad else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else if (showBoard) {
                    LaneStrip(
                        lanes = lanes,
                        current = pager.currentPage,
                        onPick = { i -> haptics.press(); scope.launch { pager.animateScrollToPage(i) } },
                        modifier = Modifier.weight(1f),
                    )
                    KeryxEdgeGap(KeryxSpacing.m)
                    NewMissionButton(onClick = { createOpen = true })
                } else {
                    // No lanes to switch between: the action takes the whole bar and says itself.
                    NewMissionButton(
                        onClick = { createOpen = true },
                        label = stringResource(R.string.work_missions_give_mission),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }

    if (boardsOpen) {
        MissionBoardsSheet(
            boards = boards,
            chosen = chosenBoard,
            onChoose = { slug -> viewModel.missionBoards.choose(slug); boardsOpen = false },
            onCreate = { name, done -> viewModel.missionBoards.create(name) { ok -> done(ok); if (ok) boardsOpen = false } },
            onArchive = { slug, done -> viewModel.missionBoards.archive(slug, done) },
            onDismiss = { boardsOpen = false },
        )
    }

    if (createOpen) {
        val createCtx = androidx.compose.ui.platform.LocalContext.current
        MissionCreateDialog(
            profiles = missionAssignees(caps?.roomProfiles.orEmpty()),
            canNotify = viewModel.missions.alertRoom() != null,
            notifyUnavailableReason = viewModel.missions.alertUnavailableReason,
            onCreate = { title, assignee, body, triage, notify, priority, goalMode ->
                viewModel.missions.kanbanCreate(title, assignee, body, triage, notify, priority, goalMode)
                if (notify) viewModel.missions.armPhoneAlerts(createCtx)
                createOpen = false
            },
            onDismiss = { createOpen = false },
        )
    }

    openTaskId?.let { tid ->
        // Keyed by card: stepping down the stack is one sheet leaving and the earlier one
        // rising, never one sheet quietly swapping its contents.
        androidx.compose.runtime.key(tid) {
            MissionDetailSheet(
                taskId = tid,
                viewModel = viewModel,
                profiles = missionAssignees(caps?.roomProfiles.orEmpty()),
                // Already in the stack: back down to it rather than opening a twin above.
                onOpenTask = { next ->
                    val at = openCards.indexOf(next)
                    openCards = if (at >= 0) openCards.subList(0, at + 1) else openCards + next
                },
                // Back or a swipe steps down one card; the last one closes the stack.
                onDismiss = { openCards = openCards.dropLast(1) },
                onBack = if (openCards.size > 1) ({ openCards = openCards.dropLast(1) }) else null,
                // A worker's session carried on in the chat: the board steps aside and keeps the
                // card open, so the way back lands right here.
                onOpenSession = { sessionId, title ->
                    viewModel.openSessionById(sessionId, title)
                    onSteppedAside()
                },
            )
        }
    }

    pendingArchive?.let { (ids, clearDone) ->
        val allCards = tasks.values.flatten()
        val running = allCards.count { it.id in ids && it.status == "running" }
        val n = ids.size
        AlertDialog(
            onDismissRequest = { pendingArchive = null },
            title = {
                Text(
                    if (clearDone) pluralStringResource(R.plurals.work_missions_clear_title, n, n)
                    else pluralStringResource(R.plurals.work_missions_archive_title, n, n),
                )
            },
            text = {
                Text(
                    buildString {
                        append(if (clearDone) stringResource(R.string.work_missions_clear_body) else stringResource(R.string.work_missions_archive_body))
                        if (running > 0) append(" ").append(pluralStringResource(R.plurals.work_missions_archive_running, running, running))
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingArchive = null
                    viewModel.missions.kanbanArchiveMany(ids) { exitSelection() }
                }) { Text(stringResource(R.string.work_missions_archive_n, n), color = KeryxStatus.bad) }
            },
            dismissButton = { TextButton(onClick = { pendingArchive = null }) { Text(stringResource(R.string.mk_cancel)) } },
        )
    }
}

/**
 * The lane switcher (3.2): one segmented track in the bottom bar, a segment per lane with its
 * status dot and count, the lane on screen lit. It replaces the chip row over the board and the
 * header inside every lane, which said the same thing twice. Not [KeryxSegmented]: a board has
 * five to nine lanes and that control wraps into a grid past four, while a bar has one row; so
 * the track scrolls and keeps the lit lane in view as the lanes swing under it.
 */
@Composable
private fun LaneStrip(
    lanes: List<MissionSection>,
    current: Int,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val row = rememberLazyListState()
    LaunchedEffect(current) { row.animateScrollToItem((current - 1).coerceAtLeast(0)) }
    androidx.compose.foundation.lazy.LazyRow(
        state = row,
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(KeryxRadius.field))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
            .selectableGroup(),
        // The track's inset and the segment's corner add up to the track's corner, so the lit
        // segment nests inside it the way a segmented control's thumb does.
        contentPadding = androidx.compose.foundation.layout.PaddingValues(KeryxSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.xs),
    ) {
        itemsIndexed(lanes, key = { _, it -> "lane-" + it.key }) { index, section ->
            val here = index == current
            val fill by animateColorAsState(
                if (here) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent,
                label = "lane",
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(KeryxRadius.chip))
                    .background(fill)
                    .selectable(selected = here, role = Role.Tab, onClick = { onPick(index) })
                    .padding(horizontal = KeryxSpacing.m),
            ) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(statusColor(section.key)))
                Spacer(Modifier.width(KeryxSpacing.s))
                Text(
                    sectionTitle(section),
                    fontSize = KeryxType.caption,
                    // The lit lane is set heavier too, so the choice doesn't rest on the tint alone.
                    fontWeight = if (here) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (here) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                Spacer(Modifier.width(KeryxSpacing.xs))
                Text(
                    "${section.cards.size}",
                    fontSize = KeryxType.micro,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * The one primary action: the sunset thread (the app's two accents) on a round "+" at the bar's
 * end. With a [label] it widens to fill the bar, for the board with no lanes to switch.
 */
@Composable
private fun NewMissionButton(onClick: () -> Unit, modifier: Modifier = Modifier, label: String? = null) {
    val accent = MaterialTheme.colorScheme.primary
    val accent2 = MaterialTheme.colorScheme.tertiary
    val ink = contrastColorFor(accent)
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .height(40.dp)
            .then(if (label == null) Modifier.width(40.dp) else Modifier)
            .keryxPressScale(source)
            .clip(if (label == null) CircleShape else RoundedCornerShape(KeryxRadius.field))
            .background(Brush.linearGradient(listOf(accent, accent2)))
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), onClick = onClick)
            .then(if (label != null) Modifier.padding(horizontal = KeryxSpacing.l) else Modifier),
    ) {
        Icon(
            Icons.Default.Add,
            contentDescription = if (label == null) stringResource(R.string.work_mission_new) else null,
            tint = ink,
        )
        if (label != null) {
            Spacer(Modifier.width(KeryxSpacing.s))
            Text(label, fontSize = KeryxType.body, fontWeight = FontWeight.SemiBold, color = ink, maxLines = 1)
        }
    }
}

/**
 * Whose cards to show (2.16's owner chips, 3.2): one control at the search field's end. Idle it
 * is a sliders glyph; with an owner chosen it says the name, so the narrowing is never hidden.
 */
@Composable
private fun OwnerFilter(owners: List<Pair<String, Int>>, chosen: String?, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val nobody = stringResource(R.string.work_missions_nobody)
    val name = { owner: String ->
        if (owner == chat.keryx.app.presentation.MissionFilter.UNASSIGNED) nobody else owner.replaceFirstChar { it.uppercase() }
    }
    Box {
        if (chosen != null) {
            TextButton(onClick = { open = true }) {
                Text(name(chosen), fontSize = KeryxType.caption, maxLines = 1)
                Icon(
                    KeryxGlyphs.ChevronDown, contentDescription = null,
                    modifier = Modifier
                        .padding(start = 2.dp)
                        .size(14.dp),
                )
            }
        } else {
            IconButton(onClick = { open = true }) {
                Icon(KeryxGlyphs.Sliders, contentDescription = stringResource(R.string.work_mission_owner), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        KeryxMenu(expanded = open, onDismiss = { open = false }) {
            KeryxMenuRow(if (chosen == null) KeryxGlyphs.Check else null, stringResource(R.string.work_runs_filter_all)) {
                open = false
                onPick(null)
            }
            owners.forEach { (owner, n) ->
                KeryxMenuRow(if (chosen == owner) KeryxGlyphs.Check else null, "${name(owner)} · $n") {
                    open = false
                    onPick(if (chosen == owner) null else owner)
                }
            }
        }
    }
}

/** "Ring me when missions finish" — the gateway door's one-time nudge toward the watcher. */
@Composable
private fun AlertsHintRow(onTurnOn: () -> Unit, onDismiss: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = KeryxSpacing.gutter, vertical = KeryxSpacing.xs)
            .clip(RoundedCornerShape(KeryxRadius.card))
            .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.08f))
            .clickable(onClick = onTurnOn)
            .padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
    ) {
        Icon(
            Icons.Outlined.Notifications,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(KeryxSpacing.m))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.work_alerts_hint), fontSize = KeryxType.body, fontWeight = FontWeight.Medium)
            Text(
                stringResource(R.string.work_alerts_hint_body),
                fontSize = KeryxType.micro,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onTurnOn) { Text(stringResource(R.string.work_turn_on), fontSize = KeryxType.caption) }
        IconButton(onClick = onDismiss) {
            Icon(
                KeryxGlyphs.Close,
                contentDescription = stringResource(R.string.work_dismiss),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** Assignee choices: the routing map's named profiles plus the home profile. */
internal fun missionAssignees(roomProfiles: Map<String, String>): List<String> =
    (roomProfiles.values.toSortedSet() + "default").toList()

@Composable
private fun MissionsEmptyState(
    line1: String,
    line2: String,
    modifier: Modifier = Modifier,
    /** The board is truly empty (not unreachable, not filtered): offer the first mission. */
    onCreate: (() -> Unit)? = null,
) {
    KeryxEmptyState(
        title = line1,
        body = line2,
        modifier = modifier,
        illustration = { MissionBoardIllustration() },
        actionLabel = if (onCreate != null) stringResource(R.string.work_missions_give_mission) else null,
        onAction = onCreate,
    )
}

@Composable
private fun statusColor(status: String): Color = when (status) {
    NEEDS_YOU, "review" -> KeryxStatus.warn
    "running" -> MaterialTheme.colorScheme.primary
    "ready" -> MaterialTheme.colorScheme.tertiary
    "blocked" -> KeryxStatus.bad
    "done" -> KeryxStatus.good
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun MissionCard(
    task: KanbanTask,
    subscribed: Boolean,
    selecting: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    /** Changed since you last looked (2.16): one pass of light as the board opens. */
    sinceLooked: Boolean = false,
) {
    val color = if (task.needsYou) statusColor(NEEDS_YOU) else statusColor(task.status)
    val sweep = remember(task.id) { androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(task.id, sinceLooked) {
        if (sinceLooked && sweep.value == 0f) {
            kotlinx.coroutines.delay(180)
            sweep.animateTo(1f, KeryxMotion.glide)
        }
    }
    val running = task.status == "running"
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(KeryxRadius.card)
    KeryxCard(
        // The card's own click is off: the long press lives on the modifier, clipped to the
        // card's shape so the ripple does not square its corners.
        onClick = null,
        tint = if (selected) accent else if (running || task.needsYou || task.status == "blocked") color else null,
        // The gleam stills while picking: a travelling border would fight the selection ring.
        breathing = running && !selecting,
        height = if (selected) KeryxDepth.Height.Lifted else KeryxDepth.Height.Resting,
        castShadow = false,
        modifier = (if (task.status == "done" && !selected) Modifier.alpha(0.55f) else Modifier)
            .keryxCastShadow(shape, if (selected) KeryxDepth.Height.Lifted else KeryxDepth.Height.Resting)
            .clip(shape)
            .keryxLightSweep(color, MaterialTheme.colorScheme.tertiary, core = keryxSweepCore()) { sweep.value }
            .then(if (selected) Modifier.border(2.dp, accent, shape) else Modifier)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        // The lane rail: every card carries its status color on the left edge, so a lane reads
        // as a lane even while scrolling past section boundaries.
        // 3.2: the face is three things, title, one meta line, and at most one status pill. The
        // owner chip, priority tag, fail count and diagnostics badge folded into the meta line as
        // words; the brief's excerpt lives in the card's sheet, one tap away.
        Row(Modifier.height(IntrinsicSize.Min)) {
            Box(
                Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(KeryxRadius.chip))
                    .background(color.copy(alpha = if (running) 0.9f else 0.5f)),
            )
            Spacer(Modifier.width(KeryxSpacing.m))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (selecting) {
                        SelectMark(selected, accent)
                        Spacer(Modifier.width(KeryxSpacing.s))
                    } else if (running) {
                        KeryxBreathingDot(color = color, alive = true, size = 8.dp)
                        Spacer(Modifier.width(KeryxSpacing.s))
                    }
                    Text(
                        task.title,
                        fontSize = KeryxType.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(KeryxSpacing.xs))
                MissionMeta(task, subscribed)
                if (task.ask.isNotBlank() && (task.status == "blocked" || task.status == "review")) {
                    // The ask, not the brief: what the card is waiting on is the one line that
                    // decides whether to open it. The kind pill says whose move it is.
                    Spacer(Modifier.height(KeryxSpacing.s))
                    StatusPill(blockKindText(task.blockKind, task.status), color)
                    Spacer(Modifier.height(KeryxSpacing.xs))
                    Text(
                        task.ask,
                        fontSize = KeryxType.caption,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = if (task.needsYou) 3 else 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * A card's one meta line: owner · priority · failures · age, then the diagnostics and the alert
 * bell as small marks at its end. Words in one quiet voice instead of a row of tinted chips; only
 * what changes your next move (a failing run, a live diagnostic) keeps its colour.
 */
@Composable
private fun MissionMeta(task: KanbanTask, subscribed: Boolean) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val error = MaterialTheme.colorScheme.error
    val fails = if (task.consecutiveFailures > 0)
        pluralStringResource(R.plurals.work_mission_fails, task.consecutiveFailures, task.consecutiveFailures) else null
    val age = missionAge(task)
    val line = androidx.compose.ui.text.buildAnnotatedString {
        val parts = listOfNotNull(
            task.assignee.ifBlank { null }?.replaceFirstChar { it.uppercase() },
            if (task.priority > 0) "P${task.priority}" else null,
        )
        parts.forEach { append(it); append(" · ") }
        if (fails != null) {
            pushStyle(androidx.compose.ui.text.SpanStyle(color = error))
            append(fails)
            pop()
            append(" · ")
        }
        append(age)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            line,
            fontSize = KeryxType.micro,
            color = quiet,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        DiagBadge(task)
        if (subscribed) {
            Spacer(Modifier.width(KeryxSpacing.s))
            Icon(
                Icons.Outlined.Notifications,
                contentDescription = stringResource(R.string.work_mission_alerts_on),
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/** The pick mark on a card while selecting: a hollow ring, or the accent disc with a check. */
@Composable
private fun SelectMark(selected: Boolean, accent: Color) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(18.dp)
            .clip(CircleShape)
            .then(
                if (selected) Modifier.background(accent)
                else Modifier.border(1.5.dp, MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), CircleShape),
            ),
    ) {
        if (selected) Icon(
            Icons.Default.Check,
            contentDescription = stringResource(R.string.work_mission_selected),
            tint = contrastColorFor(accent),
            modifier = Modifier.size(13.dp),
        )
    }
}

/** A status word with its dot: the dot carries the hue, the words stay in body ink so they
 *  read at 10sp on either ground (contrast is the text's job, not the wash's). */
@Composable
private fun StatusPill(label: String, color: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(KeryxRadius.chip))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(KeryxSpacing.xs))
        Text(label, fontSize = KeryxType.micro, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}

@Composable
private fun severityColor(severity: String): Color = when (severity) {
    "critical", "error" -> KeryxStatus.bad
    "warning" -> KeryxStatus.warn
    else -> KeryxStatus.idle
}

/** The card's diagnostics at a glance: "⚠ 1", in the worst live severity's hue — or faded
 *  idle when every one of them is history a later run already outlived. 3.2: a mark at the meta
 *  line's end, no chip behind it, so the card has one pill and it is the status. */
@Composable
private fun DiagBadge(task: KanbanTask) {
    if (task.diagCount <= 0) return
    val color = if (task.diagStale) KeryxStatus.idle else severityColor(task.diagSeverity)
    Text(
        "⚠ ${task.diagCount}",
        fontSize = KeryxType.micro,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        color = color,
        maxLines = 1,
    )
}

@Composable
private fun missionAge(task: KanbanTask): String {
    val ref = task.completedAt ?: task.startedAt ?: task.createdAt
    val mins = (((System.currentTimeMillis() / 1000L) - ref) / 60).toInt()
    return when {
        mins < 1 -> stringResource(R.string.work_age_just_now)
        mins < 60 -> stringResource(R.string.work_age_m, mins)
        mins < 60 * 24 -> stringResource(R.string.work_age_h, mins / 60)
        else -> stringResource(R.string.work_age_d, mins / (60 * 24))
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun MissionDetailSheet(
    taskId: String,
    viewModel: ChatViewModel,
    profiles: List<String>,
    onOpenTask: (String) -> Unit,
    onDismiss: () -> Unit,
    /** Down to the card that linked here (3.0); null on the first card of the stack. */
    onBack: (() -> Unit)? = null,
    onOpenSession: (sessionId: String, title: String) -> Unit,
) {
    var detail by remember(taskId) { mutableStateOf<KanbanDetail?>(null) }
    // Edit after create (2.16): only where the dashboard's kanban answers (probed once).
    val canEdit by viewModel.missionEdit.canEdit.collectAsState()
    val editOwners by viewModel.missionEdit.assignees.collectAsState()
    LaunchedEffect(Unit) { viewModel.missionEdit.probe() }
    var editing by remember(taskId) { mutableStateOf(false) }
    /** The run whose worker session is open in the transcript sheet (2.14.1). */
    var watchRun by remember(taskId) { mutableStateOf<KanbanRun?>(null) }
    var loadError by remember(taskId) { mutableStateOf<String?>(null) }
    var reload by remember { mutableStateOf(0) }
    LaunchedEffect(taskId, reload) {
        viewModel.missions.kanbanTaskDetail(taskId)
            .onSuccess { detail = it; loadError = null }
            .onFailure { loadError = it.message }
    }
    // Who works the card, by the name the install gives it (3.0): never a handle, never "default".
    val roster by viewModel.bots.roster.collectAsState()
    LaunchedEffect(Unit) { if (viewModel.transportIsDirect && !viewModel.isDemo) viewModel.bots.refresh() }

    KeryxSheet(onDismiss = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = KeryxSpacing.gutter, vertical = 4.dp)) {
            if (onBack != null) {
                IconButton(onClick = onBack, modifier = Modifier.offset(x = (-12).dp)) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.settings_back),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            val d = detail
            when {
                loadError != null -> Text(
                    stringResource(R.string.work_mission_load_failed, loadError.orEmpty()),
                    color = MaterialTheme.colorScheme.error,
                    fontSize = KeryxType.caption,
                    modifier = Modifier.padding(vertical = 20.dp),
                )
                d == null -> KeryxSkeleton(rows = 3, modifier = Modifier.padding(vertical = 12.dp))
                else -> StoryCard(
                    d = d,
                    agent = chat.keryx.app.presentation.MissionStory.agentName(d.task.assignee, roster.data?.bots.orEmpty()),
                    viewModel = viewModel,
                    profiles = profiles,
                    canEdit = canEdit == true,
                    onEdit = { editing = true },
                    onWatch = { watchRun = it },
                    onOpenTask = onOpenTask,
                    onChanged = { reload++ },
                )
            }
            detail?.task?.let { t ->
                if (editing) MissionEditDialog(
                    task = t,
                    owners = editOwners.ifEmpty { profiles },
                    onSave = { title, body, priority, assignee ->
                        viewModel.missionEdit.save(t, viewModel.missionBoards.chosen.value, title, body, priority, assignee) { ok ->
                            if (ok) { editing = false; reload++ }
                        }
                    },
                    onDismiss = { editing = false },
                )
            }
        }
    }

    // The worker's own session, read-only (2.14.1). Live while its run is, re-read every few
    // seconds; "Open in chat" hands the session to the floor for anything beyond reading.
    watchRun?.let { run ->
        val sid = run.sessionId ?: return@let
        val cardTitle = detail?.task?.title?.ifBlank { null } ?: taskId
        val sessionTitle = stringResource(R.string.work_mission_run_title, cardTitle, run.id)
        val live = detail?.task?.let { chat.keryx.app.presentation.MissionStory.isLive(run, it) } ?: (run.endedAt == null)
        SessionTranscriptSheet(
            sessionId = sid,
            title = sessionTitle,
            meta = runSessionMeta(run, System.currentTimeMillis() / 1000L, cardRunning = live),
            live = live,
            fetch = { id -> viewModel.hub.sessionMessages(id) },
            onDismiss = { watchRun = null },
            onOpenInChat = {
                watchRun = null
                onOpenSession(sid, sessionTitle)
            },
        )
    }
}

/**
 * The mission as a story (3.0): the title, one sentence on what is happening, the one thing to
 * act on and the move that fits, what has happened in words, the alert, and everything technical
 * folded under Details. The other moves (hand over, pause, stop, done, archive) sit in the ⋯ menu.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.StoryCard(
    d: KanbanDetail,
    agent: String?,
    viewModel: ChatViewModel,
    profiles: List<String>,
    canEdit: Boolean,
    onEdit: () -> Unit,
    onWatch: (KanbanRun) -> Unit,
    onOpenTask: (String) -> Unit,
    onChanged: () -> Unit,
) {
    val story = chat.keryx.app.presentation.MissionStory
    val t = d.task
    val taskId = t.id
    val nowS = System.currentTimeMillis() / 1000L
    // A move that the gateway took lands with a commit tick, as the card is thrown to its lane.
    val haptics = LocalKeryxHaptics.current
    val headline = story.headline(t, d, agent, nowS)
    val focus = story.focus(t, d)
    val liveRun = story.liveRun(d, t)
    val primary = story.primary(t, liveRun)
    val tone = when (headline.mood) {
        chat.keryx.app.presentation.MissionStory.Mood.NEEDS_YOU -> KeryxStatus.warn
        chat.keryx.app.presentation.MissionStory.Mood.STUCK -> KeryxStatus.bad
        chat.keryx.app.presentation.MissionStory.Mood.DONE -> KeryxStatus.good
        chat.keryx.app.presentation.MissionStory.Mood.WORKING -> MaterialTheme.colorScheme.primary
        chat.keryx.app.presentation.MissionStory.Mood.WAITING -> KeryxStatus.idle
    }

    // The title, with Edit and the ⋯ moves beside it.
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(t.title, fontSize = KeryxType.headline, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (canEdit) TextButton(onClick = onEdit) { Text(stringResource(R.string.work_edit), fontSize = KeryxType.caption) }
        CardMovesMenu(
            status = t.status,
            currentAssignee = t.assignee,
            profiles = profiles,
            // The move the big button already makes isn't repeated in the menu.
            hide = when (primary) {
                chat.keryx.app.presentation.MissionStory.Primary.START -> setOf(CardMove.START)
                chat.keryx.app.presentation.MissionStory.Primary.UNBLOCK -> setOf(CardMove.UNBLOCK)
                else -> emptySet()
            },
            onMove = { move, note, assignee -> viewModel.missions.kanbanAction(taskId, move, note, assignee) { haptics.commit(); onChanged() } },
        )
    }
    // One sentence on what is happening, with a status dot that breathes while it works.
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
        KeryxBreathingDot(color = tone, alive = headline.mood == chat.keryx.app.presentation.MissionStory.Mood.WORKING)
        Spacer(Modifier.width(8.dp))
        Text(headline.text, fontSize = KeryxType.body, color = MaterialTheme.colorScheme.onSurface)
    }
    // The card's own record, small (A3): its id and who holds it, and the CLI switch that shows
    // each button's `hermes kanban` twin. Then the ask's status chips.
    var raw by remember(taskId) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        Text(
            listOfNotNull(taskId, t.assignee.takeIf { it.isNotBlank() }?.let { "@$it" }).joinToString(" · "),
            fontSize = KeryxType.micro,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            "CLI",
            fontSize = KeryxType.micro,
            fontFamily = FontFamily.Monospace,
            color = if (raw) contrastColorFor(MaterialTheme.colorScheme.onSurfaceVariant) else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(RoundedCornerShape(KeryxRadius.chip))
                .background(if (raw) MaterialTheme.colorScheme.onSurfaceVariant else Color.Transparent)
                .border(1.dp, MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), RoundedCornerShape(KeryxRadius.chip))
                .clickable { raw = !raw }
                .padding(horizontal = 8.dp, vertical = KeryxSpacing.xs),
        )
    }
    val ask = story.ask(t, d)
    val asked = story.askedTimes(d)
    if (ask != null) Row(horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s), modifier = Modifier.padding(top = KeryxSpacing.s)) {
        RecordChip(t.status, KeryxStatus.warn, filled = true)
        if (t.blockKind.isNotBlank() && t.status != "review") RecordChip(t.blockKind, KeryxStatus.warn)
        if (asked > 1) RecordChip(stringResource(R.string.p3_asked_times, asked), MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val storyList = rememberLazyListState()
    // The headline stays put while the rest scrolls under it: a hairline marks the edge once
    // anything has scrolled, so a half-hidden row doesn't read as a stray line of text.
    if (storyList.canScrollBackward) {
        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), modifier = Modifier.padding(top = KeryxSpacing.s))
    } else {
        Spacer(Modifier.height(KeryxSpacing.s))
    }

    LazyColumn(
        state = storyList,
        modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ask?.let { a -> item(key = "ask") { AskBlock(a, nowS) } }
        story.thing(t, d, ask)?.let { f -> item(key = "focus") { FocusBox(f) } }
        item(key = "act") {
            YourMove(
                task = t,
                agent = agent,
                reply = story.replyVerb(t),
                quick = story.quickMoves(t, liveRun),
                unlocks = d.children.filter { it.status != "done" && it.status != "archived" },
                raw = raw,
                onSend = { verb, text, done ->
                    when (verb) {
                        chat.keryx.app.presentation.MissionStory.ReplyVerb.UNBLOCK ->
                            viewModel.missions.kanbanReply(taskId, text, true) { done(); onChanged() }
                        chat.keryx.app.presentation.MissionStory.ReplyVerb.CHANGES ->
                            viewModel.missions.kanbanRequestChanges(taskId, text) { done(); onChanged() }
                        chat.keryx.app.presentation.MissionStory.ReplyVerb.NOTE ->
                            viewModel.missions.kanbanComment(taskId, text) { done(); onChanged() }
                        chat.keryx.app.presentation.MissionStory.ReplyVerb.NONE -> Unit
                    }
                },
                onQuick = { q, note, done ->
                    when (q) {
                        chat.keryx.app.presentation.MissionStory.Quick.APPROVE ->
                            viewModel.missions.kanbanApprove(taskId, note) { haptics.commit(); done(); onChanged() }
                        chat.keryx.app.presentation.MissionStory.Quick.DONE ->
                            viewModel.missions.kanbanAction(taskId, CardMove.DONE, note, "") { haptics.commit(); done(); onChanged() }
                        chat.keryx.app.presentation.MissionStory.Quick.ARCHIVE ->
                            viewModel.missions.kanbanAction(taskId, CardMove.ARCHIVE, "", "") { haptics.commit(); done(); onChanged() }
                        chat.keryx.app.presentation.MissionStory.Quick.START ->
                            viewModel.missions.kanbanAction(taskId, CardMove.START, "", "") { haptics.commit(); done(); onChanged() }
                        chat.keryx.app.presentation.MissionStory.Quick.UNBLOCK ->
                            viewModel.missions.kanbanAction(taskId, CardMove.UNBLOCK, "", "") { haptics.commit(); done(); onChanged() }
                        chat.keryx.app.presentation.MissionStory.Quick.WATCH -> liveRun?.let(onWatch)
                    }
                },
                onCloseToo = { ids, done ->
                    ids.forEach { id -> viewModel.missions.kanbanAction(id, CardMove.DONE, "", "") { done(); onChanged() } }
                },
            )
        }
        val moments = story.timeline(d, agent)
        if (moments.isNotEmpty()) item(key = "story") { Trail(moments, nowS) }
        item(key = "alert") { AlertToggle(taskId, viewModel) }
        item(key = "details") {
            DetailsSection(d, focus, nowS, viewModel, onWatch, onOpenTask, onChanged)
        }
        item(key = "foot") { Spacer(Modifier.height(20.dp)) }
    }
}

/** The thing to act on, boxed: the draft, the question, the error or the task itself. */
@Composable
private fun FocusBox(f: chat.keryx.app.presentation.MissionStory.Focus) {
    var open by remember(f.text) { mutableStateOf(false) }
    val long = f.text.length > 420
    KeryxCard(tint = if (f.error) KeryxStatus.bad else MaterialTheme.colorScheme.tertiary) {
        Text(
            f.label,
            fontSize = KeryxType.micro,
            fontWeight = FontWeight.SemiBold,
            color = if (f.error) KeryxStatus.bad else keryxAccentInk(MaterialTheme.colorScheme.tertiary),
        )
        Spacer(Modifier.height(4.dp))
        if (f.error) {
            Text(f.text, fontSize = KeryxType.body, color = KeryxStatus.bad, maxLines = if (open || !long) Int.MAX_VALUE else 8,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        } else if (long && !open) {
            Text(
                chat.keryx.core.protocol.MessageParser.extractKeryx(f.text).text.trim(),
                fontSize = KeryxType.body,
                maxLines = 8,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        } else MissionProse(f.text)
        if (long) Text(
            if (open) stringResource(R.string.work_less) else stringResource(R.string.work_more),
            fontSize = KeryxType.caption,
            fontWeight = FontWeight.Medium,
            color = keryxAccentInk(),
            modifier = Modifier
                .padding(top = 4.dp)
                .clip(RoundedCornerShape(KeryxRadius.chip))
                .clickable { open = !open }
                .padding(horizontal = 4.dp, vertical = 4.dp),
        )
    }
}

/** A small square-cornered chip in the board's own words: a status, a block kind, a count. */
@Composable
private fun RecordChip(label: String, color: Color, filled: Boolean = false) {
    Text(
        label,
        fontSize = KeryxType.micro,
        fontFamily = FontFamily.Monospace,
        fontWeight = if (filled) FontWeight.SemiBold else FontWeight.Normal,
        color = if (filled) contrastColorFor(color) else color,
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (filled) color else Color.Transparent)
            .border(1.dp, color.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
            .padding(horizontal = KeryxSpacing.s, vertical = KeryxSpacing.xs),
    )
}

/** The ask, in the worker's own words, quoted and signed: profile · run · when (A3). */
@Composable
private fun AskBlock(a: chat.keryx.app.presentation.MissionStory.Ask, nowS: Long) {
    Column {
        KeryxSectionHeader(label = stringResource(R.string.p3_ask_label), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(KeryxSpacing.s))
        Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(KeryxStatus.warn))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                MissionProse(a.text)
                Spacer(Modifier.height(4.dp))
                Text(
                    "— " + listOfNotNull(
                        a.by.takeIf { it.isNotBlank() },
                        a.runId?.let { "run #$it" },
                        a.atS?.let { chat.keryx.app.presentation.MissionStory.ago(it, nowS) },
                    ).joinToString(" · "),
                    fontSize = KeryxType.micro,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** What happened after you pressed something: the answer to "did that do anything?". */
private data class Receipt(val title: String, val next: String, val unlocks: List<chat.keryx.app.data.remote.HermesStreamClient.KanbanLink> = emptyList())

/**
 * Your move (A3): your own words first, always. Sending is a real board verb, named on the
 * button (comment + unblock, request changes, comment). Below it the moves that close the card
 * yourself (complete, archive) or start it, each naming its verb too, so nothing has to go
 * through the agent and come back. After any of them, a receipt says what happens next.
 */
@Composable
private fun YourMove(
    task: KanbanTask,
    agent: String?,
    reply: chat.keryx.app.presentation.MissionStory.ReplyVerb,
    quick: List<chat.keryx.app.presentation.MissionStory.Quick>,
    unlocks: List<chat.keryx.app.data.remote.HermesStreamClient.KanbanLink>,
    raw: Boolean,
    onSend: (chat.keryx.app.presentation.MissionStory.ReplyVerb, String, () -> Unit) -> Unit,
    onQuick: (chat.keryx.app.presentation.MissionStory.Quick, String, () -> Unit) -> Unit,
    onCloseToo: (List<String>, () -> Unit) -> Unit,
) {
    val who = agent ?: stringResource(R.string.work_your_agent)
    var text by remember(task.id) { mutableStateOf("") }
    var receipt by remember(task.id) { mutableStateOf<Receipt?>(null) }
    var busy by remember(task.id) { mutableStateOf(false) }
    // A refused move toasts and never calls back: free the buttons again after a moment.
    LaunchedEffect(busy) { if (busy) { delay(8000); busy = false } }
    val needsYou = task.needsYou || task.status == "review"
    if (reply == ReplyVerb.NONE && quick.isEmpty() && receipt == null) return
    val sent = stringResource(R.string.p3_rc_sent)
    val nextFor = mapOf(
        ReplyVerb.UNBLOCK to stringResource(R.string.p3_rc_next_unblock, who),
        ReplyVerb.CHANGES to stringResource(R.string.p3_rc_next_changes, who),
        ReplyVerb.NOTE to stringResource(R.string.p3_rc_next_note, who),
    )
    val closed = stringResource(R.string.p3_rc_closed)
    val archived = stringResource(R.string.p3_rc_archived)
    val nextClosed = stringResource(R.string.p3_rc_next_closed, who)
    val moved = stringResource(R.string.p3_rc_moved)
    val nextBoard = stringResource(R.string.p3_rc_next_board)
    val ink = MaterialTheme.colorScheme.onSurfaceVariant

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val r = receipt
        KeryxSectionHeader(
            label = when {
                r != null -> r.title
                needsYou -> stringResource(R.string.p3_move_yours)
                else -> stringResource(R.string.p3_move_optional)
            },
            color = when {
                r != null -> KeryxStatus.good
                needsYou -> KeryxStatus.warn
                else -> ink
            },
        )
        if (r != null) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(KeryxRadius.field))
                    .border(1.dp, KeryxStatus.good.copy(alpha = 0.5f), RoundedCornerShape(KeryxRadius.field))
                    .padding(KeryxSpacing.l),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(r.next, fontSize = KeryxType.body)
                r.unlocks.forEach { u ->
                    Text(stringResource(R.string.p3_rc_unlocks, u.title.ifBlank { u.id }), fontSize = KeryxType.caption, color = ink)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (r.unlocks.isNotEmpty()) MoveButton(stringResource(R.string.p3_rc_close_too), "complete", primary = false, cli = null) {
                        onCloseToo(r.unlocks.map { it.id }) { receipt = r.copy(unlocks = emptyList()) }
                    }
                    if (reply != ReplyVerb.NONE) TextButton(onClick = { receipt = null }) {
                        Text(stringResource(R.string.p3_rc_again), fontSize = KeryxType.caption)
                    }
                }
            }
            return@Column
        }
        if (reply != ReplyVerb.NONE) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text(
                        if (reply == ReplyVerb.CHANGES) stringResource(R.string.work_mission_note_approve, who)
                        else if (needsYou) stringResource(R.string.work_mission_note_answer, who)
                        else stringResource(R.string.work_mission_note_next_run, who),
                        fontSize = KeryxType.caption,
                    )
                },
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = KeryxType.body),
                shape = RoundedCornerShape(KeryxRadius.field),
                minLines = 2,
            )
            MoveButton(
                stringResource(R.string.p3_move_send),
                reply.verb,
                primary = true,
                enabled = text.isNotBlank() && !busy,
                cli = if (raw) chat.keryx.app.presentation.MissionStory.replyCli(task.id, reply) else null,
            ) {
                busy = true
                onSend(reply, text.trim()) {
                    busy = false
                    text = ""
                    receipt = Receipt(sent, nextFor[reply].orEmpty())
                }
            }
        }
        if (quick.isNotEmpty()) {
            val closing = quick.any { it == Quick.DONE || it == Quick.APPROVE || it == Quick.ARCHIVE }
            if (closing && reply != ReplyVerb.NONE) Text(
                stringResource(R.string.p3_move_or_close),
                fontSize = KeryxType.micro,
                fontWeight = FontWeight.SemiBold,
                color = ink,
                modifier = Modifier.padding(top = KeryxSpacing.s),
            )
            quick.forEach { q ->
                val label = when (q) {
                    Quick.APPROVE -> stringResource(R.string.work_mission_approve)
                    Quick.DONE -> stringResource(R.string.work_move_done)
                    Quick.ARCHIVE -> stringResource(R.string.work_move_archive)
                    Quick.WATCH -> stringResource(R.string.work_mission_watch)
                    Quick.START -> stringResource(R.string.work_move_start)
                    Quick.UNBLOCK -> if (task.status == "scheduled") stringResource(R.string.work_mission_start_now) else stringResource(R.string.work_move_unblock)
                }
                MoveButton(
                    label,
                    q.verb,
                    primary = reply == ReplyVerb.NONE && q == quick.first(),
                    enabled = !busy,
                    cli = if (raw) q.cli(task.id) else null,
                ) {
                    if (q == Quick.WATCH) { onQuick(q, "", {}); return@MoveButton }
                    busy = true
                    val note = text.trim()
                    onQuick(q, note) {
                        busy = false
                        text = ""
                        receipt = when (q) {
                            Quick.APPROVE, Quick.DONE -> Receipt(closed, nextClosed, unlocks)
                            Quick.ARCHIVE -> Receipt(archived, nextClosed)
                            else -> Receipt(moved, nextBoard)
                        }
                    }
                }
            }
        }
    }
}

/** One full-width move: what it does in words, the board verb it is, and (CLI on) the command. */
@Composable
private fun MoveButton(
    label: String,
    verb: String,
    primary: Boolean,
    enabled: Boolean = true,
    cli: String?,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val fg = if (primary) contrastColorFor(accent) else MaterialTheme.colorScheme.onSurface
    val shape = RoundedCornerShape(KeryxRadius.field)
    Column(
        Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .clip(shape)
            .then(if (primary) Modifier.background(accent) else Modifier.border(1.dp, MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f), shape))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(KeryxSpacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = KeryxType.body, fontWeight = FontWeight.Bold, color = fg, modifier = Modifier.weight(1f))
            if (verb.isNotBlank()) Text(
                verb,
                fontSize = KeryxType.micro,
                fontFamily = FontFamily.Monospace,
                color = fg.copy(alpha = 0.8f),
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(fg.copy(alpha = 0.1f))
                    .padding(horizontal = KeryxSpacing.s, vertical = 2.dp),
            )
        }
        cli?.let {
            Text("$ $it", fontSize = KeryxType.micro, fontFamily = FontFamily.Monospace, color = fg.copy(alpha = 0.65f))
        }
    }
}

/**
 * The trail (A3): the card's own events in words, each with the run and event kind it came
 * from. Asks in amber, failures in red; heartbeats and bookkeeping stay out. The last eight
 * show; the rest unfold on a tap.
 */
@Composable
private fun Trail(moments: List<chat.keryx.app.presentation.MissionStory.Moment>, nowS: Long) {
    var all by remember(moments.size) { mutableStateOf(false) }
    val shown = if (all) moments else moments.takeLast(8)
    Column {
        KeryxSectionHeader(label = stringResource(R.string.work_mission_what_happened), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(KeryxSpacing.s))
        if (moments.size > shown.size) Text(
            pluralStringResource(R.plurals.work_mission_earlier_steps, moments.size - shown.size, moments.size - shown.size),
            fontSize = KeryxType.micro,
            color = keryxAccentInk(),
            modifier = Modifier
                .padding(bottom = 4.dp)
                .clip(RoundedCornerShape(KeryxRadius.chip))
                .clickable { all = true }
                .padding(vertical = KeryxSpacing.s),
        )
        val last = shown.lastIndex
        shown.forEachIndexed { i, m ->
            val c = when (m.tone) {
                Tone.ASK -> KeryxStatus.warn
                Tone.BAD -> KeryxStatus.bad
                Tone.PLAIN -> MaterialTheme.colorScheme.onSurface
            }
            Row(Modifier.padding(vertical = 4.dp)) {
                Text(
                    chat.keryx.app.presentation.MissionStory.ago(m.atS, nowS).orEmpty(),
                    fontSize = KeryxType.micro,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(84.dp).padding(top = 1.dp),
                )
                Box(
                    Modifier
                        .padding(top = KeryxSpacing.xs, end = KeryxSpacing.m)
                        .size(if (i == last) 9.dp else 7.dp)
                        .clip(CircleShape)
                        .background(if (m.tone == Tone.PLAIN) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f) else c),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        m.text,
                        fontSize = KeryxType.caption,
                        fontWeight = if (i == last && m.tone != Tone.PLAIN) FontWeight.Bold else FontWeight.Normal,
                        color = if (m.tone == Tone.PLAIN) MaterialTheme.colorScheme.onSurface else c,
                    )
                    val meta = listOfNotNull(m.runId?.let { "run #$it" }, m.kind.takeIf { it.isNotBlank() }).joinToString(" · ")
                    if (meta.isNotBlank()) Text(
                        meta,
                        fontSize = KeryxType.micro,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * Everything technical, folded until asked: the card's status and id, its links, diagnostics,
 * runs, the handoff and result where the box above didn't already show them, the brief,
 * attachments, comments, steering and the raw event log.
 */
@Composable
private fun DetailsSection(
    d: KanbanDetail,
    focus: chat.keryx.app.presentation.MissionStory.Focus?,
    nowS: Long,
    viewModel: ChatViewModel,
    onWatch: (KanbanRun) -> Unit,
    onOpenTask: (String) -> Unit,
    onChanged: () -> Unit,
) {
    val t = d.task
    var open by remember(t.id) { mutableStateOf(false) }
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(KeryxRadius.chip)).clickable { open = !open }.padding(vertical = KeryxSpacing.s),
        ) {
            Text(stringResource(R.string.work_details), fontSize = KeryxType.body, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(KeryxSpacing.s))
            Text(if (open) "▾" else forwardChevron(), fontSize = KeryxType.body, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            if (!open) Text(
                listOfNotNull(
                    stringResource(R.string.work_details_task),
                    d.runs.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.work_details_runs) },
                    stringResource(R.string.work_details_settings),
                    d.events.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.work_details_log) },
                ).joinToString(" · "),
                fontSize = KeryxType.micro,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            DiagBadge(t)
        }
        if (!open) return@Column
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = KeryxSpacing.s)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                KeryxSectionHeader(label = t.status, dotColor = statusColor(t.status), color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (t.assignee.isNotBlank()) {
                    Spacer(Modifier.width(KeryxSpacing.m))
                    Text("@${t.assignee}", fontSize = KeryxType.micro, color = keryxAccentInk(), fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.weight(1f))
                Text(t.id, fontSize = KeryxType.micro, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (t.blockKind.isNotBlank() || t.blockRecurrences > 0) Text(
                listOfNotNull(
                    t.blockKind.takeIf { it.isNotBlank() }?.let { blockKindText(it, t.status) },
                    t.blockRecurrences.takeIf { it > 0 }?.let { stringResource(R.string.work_details_blocked_times, it + 1) },
                ).joinToString(" · "),
                fontSize = KeryxType.micro,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (d.parents.isNotEmpty() || d.children.isNotEmpty()) Column {
                if (d.parents.isNotEmpty()) LinkRow(stringResource(R.string.work_details_waits_on), d.parents, onOpenTask)
                if (d.parents.isNotEmpty() && d.children.isNotEmpty()) Spacer(Modifier.height(KeryxSpacing.s))
                if (d.children.isNotEmpty()) LinkRow(stringResource(R.string.work_details_unlocks), d.children, onOpenTask)
            }
            if (d.diagnostics.isNotEmpty()) {
                KeryxSectionHeader(label = stringResource(R.string.work_details_diagnostics), count = d.diagnostics.size, color = MaterialTheme.colorScheme.onSurfaceVariant)
                d.diagnostics.forEach { DiagnosticRow(it) }
            }
            if (d.runs.isNotEmpty()) RunDeck(d.runs, cardRunning = t.status == "running", onOpenRun = onWatch)
            val shownText = focus?.text.orEmpty()
            if (t.latestSummary.isNotBlank() && !sameWords(t.latestSummary, t.ask) && !sameWords(t.latestSummary, shownText)) Column {
                KeryxSectionHeader(label = stringResource(R.string.work_details_latest_handoff), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(KeryxSpacing.s))
                MissionProse(t.latestSummary)
            }
            if (t.result.isNotBlank() && !sameWords(t.result, shownText) && !sameWords(t.result, t.latestSummary)) Column {
                KeryxSectionHeader(label = stringResource(R.string.work_details_result), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(KeryxSpacing.s))
                MissionProse(t.result)
            }
            if (t.lastFailureError.isNotBlank() && !sameWords(t.lastFailureError, shownText)) Text(
                stringResource(R.string.work_details_last_error, t.lastFailureError),
                fontSize = KeryxType.micro,
                color = MaterialTheme.colorScheme.error,
            )
            if (t.body.isNotBlank() && !sameWords(t.body, shownText)) BriefSection(t.body)
            if (d.attachments.isNotEmpty()) Column {
                KeryxSectionHeader(label = stringResource(R.string.work_details_attachments), count = d.attachments.size, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                d.attachments.forEach { a ->
                    Text(
                        "📎 ${a.filename}" + (if (a.size > 0) "  ·  " + android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, a.size) else ""),
                        fontSize = KeryxType.caption,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
            if (d.comments.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                KeryxSectionHeader(label = stringResource(R.string.work_details_comments), color = MaterialTheme.colorScheme.onSurfaceVariant, count = d.comments.size)
                d.comments.forEach { c ->
                    // Comments wear the chat voice: author chip over a soft bubble.
                    Column {
                        Text(
                            c.author,
                            fontSize = KeryxType.micro,
                            fontWeight = FontWeight.SemiBold,
                            color = keryxAccentInk(),
                            modifier = Modifier
                                .clip(RoundedCornerShape(KeryxRadius.chip))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                                .padding(horizontal = KeryxSpacing.s, vertical = 1.dp),
                        )
                        Spacer(Modifier.height(KeryxSpacing.xs))
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(KeryxRadius.field))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                                .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
                        ) { MissionProse(c.body) }
                    }
                }
            }
            SteeringSection(t.id, t, viewModel) { onChanged() }
            if (d.events.isNotEmpty()) EventsSection(d.events)
        }
    }
}

/** Two texts saying the same thing (the block reason is often the run's summary verbatim). */
internal fun sameWords(a: String, b: String): Boolean {
    val x = a.trim()
    val y = b.trim()
    if (x.isEmpty() || y.isEmpty()) return x == y
    return x == y || x.startsWith(y.removeSuffix("…")) || y.startsWith(x.removeSuffix("…"))
}

/** Worker prose — a reason, a summary, a comment — set the way a chat bubble sets it: GFM,
 *  the chat's heading scale, parsed in composition so the sheet never flashes an empty box. */
@Composable
private fun MissionProse(text: String, color: Color = MaterialTheme.colorScheme.onSurface) {
    val source = remember(text) { chat.keryx.core.protocol.MessageParser.extractKeryx(text).text.trim() }
    val state = com.mikepenz.markdown.model.rememberMarkdownState(
        content = source,
        flavour = MarkdownCache.flavour,
        parser = MarkdownCache.parser,
        immediate = true,
    )
    com.mikepenz.markdown.m3.Markdown(
        markdownState = state,
        colors = chatMarkdownColors(color),
        typography = chatMarkdownTypography(color),
        padding = chatMarkdownPadding(),
        dimens = chatMarkdownDimens(),
        extendedSpans = chatExtendedSpans(),
        components = chatListComponents(color),
    )
}

/** The panel's one filled action: accent ground, ink chosen for contrast against it. */
@Composable
private fun VerdictButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Text(
        label,
        fontSize = KeryxType.body,
        fontWeight = FontWeight.SemiBold,
        color = contrastColorFor(accent),
        modifier = Modifier
            .alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(KeryxRadius.field))
            .background(accent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = KeryxSpacing.s),
    )
}

@Composable
private fun AlertToggle(taskId: String, viewModel: ChatViewModel) {
    val subs by viewModel.missions.kanbanSubs.collectAsState()
    val subscribed = subs[taskId]?.isNotEmpty() == true
    val roomName = viewModel.missions.alertRoomName()
    val alertCtx = androidx.compose.ui.platform.LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            Icons.Outlined.Notifications,
            contentDescription = null,
            tint = if (subscribed) MaterialTheme.colorScheme.tertiary
                   else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.work_alert_tell_me), fontSize = KeryxType.body)
            Text(
                // 3.0: the old line ("Lands in <chat> as a real message — no polling") named the
                // chat you last had open, which read like a bug on a card about something else.
                when {
                    subscribed -> stringResource(R.string.work_alert_on)
                    roomName != null -> stringResource(R.string.work_alert_in_room, roomName)
                    else -> viewModel.missions.alertUnavailableReason
                },
                fontSize = KeryxType.micro,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = subscribed,
            enabled = subscribed || roomName != null,
            onCheckedChange = { on ->
                viewModel.missions.kanbanSetAlert(taskId, on)
                // "Alert me" on the gateway door means the phone, not only the
                // chat: arm the background watcher too (no-op when already on).
                if (on) viewModel.missions.armPhoneAlerts(alertCtx)
            },
        )
    }
}

/** Parents and children as chips: status dot, title, tap to walk the graph. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun LinkRow(
    label: String,
    links: List<chat.keryx.app.data.remote.HermesStreamClient.KanbanLink>,
    onOpen: (String) -> Unit,
) {
    Column {
        Text(label, fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
            verticalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
        ) {
            links.forEach { link ->
                val color = statusColor(link.status)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(KeryxRadius.chip))
                        .background(color.copy(alpha = 0.10f))
                        .clickable { onOpen(link.id) }
                        .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(color))
                    Spacer(Modifier.width(KeryxSpacing.s))
                    Text(
                        link.title,
                        fontSize = KeryxType.caption,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 240.dp),
                    )
                    Text(
                        "  ${link.status}",
                        fontSize = KeryxType.micro,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** One diagnostic: severity rail, title, the suggested first step. A streak a later run has
 *  already outlived is history — dimmed and labelled, never a red alarm. */
@Composable
private fun DiagnosticRow(diag: chat.keryx.app.data.remote.HermesStreamClient.KanbanDiagnostic) {
    val color = if (diag.stale) KeryxStatus.idle else severityColor(diag.severity)
    KeryxCard(
        tint = if (diag.stale) null else color,
        modifier = if (diag.stale) Modifier.alpha(0.6f) else Modifier,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (diag.stale) stringResource(R.string.work_diag_outlived) else diag.severity,
                fontSize = KeryxType.micro,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = color,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                diag.kind.replace('_', ' '),
                fontSize = KeryxType.micro,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(diag.title, fontSize = KeryxType.caption, lineHeight = 16.sp, maxLines = 4,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        if (diag.stale) {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.work_diag_stale),
                fontSize = KeryxType.micro,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (diag.suggestedAction.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                "→ ${diag.suggestedAction}",
                fontSize = KeryxType.micro,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The run history as a crew deck, newest first — the same card Tap-In draws a helper with.
 *  A run whose worker session the gateway named (2.14.1) opens it: [onOpenRun]. A run reads
 *  live only on a card that runs ([cardRunning], 3.0). */
@Composable
private fun RunDeck(runs: List<KanbanRun>, cardRunning: Boolean, onOpenRun: (KanbanRun) -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    val newestFirst = runs.sortedByDescending { it.id }
    Column {
        KeryxSectionHeader(label = stringResource(R.string.work_runs), count = runs.size, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.m)) {
            items(newestFirst, key = { it.id }) { run ->
                val live = run.endedAt == null && cardRunning
                val outcome = run.outcome.ifBlank { run.status }
                val failed = outcome in setOf("crashed", "timed_out", "spawn_failed", "gave_up")
                val tint = when {
                    failed -> KeryxStatus.bad
                    live -> MaterialTheme.colorScheme.primary
                    outcome == "blocked" -> KeryxStatus.warn
                    outcome == "completed" -> KeryxStatus.good
                    else -> null
                }
                val summary = run.summary.ifBlank { run.error }
                val openable = run.sessionId != null
                Column(Modifier.width(236.dp)) {
                    KeryxRunCard(
                        glyph = runGlyph(outcome, live),
                        title = "#${run.id} · ${run.profile.ifBlank { stringResource(R.string.work_run_worker) }}",
                        ink = ink,
                        modifier = Modifier.width(236.dp),
                        tint = tint,
                        breathing = live,
                        meta = listOfNotNull(
                            outcome.replace('_', ' '),
                            runLength(run.durationSeconds ?: if (live) (System.currentTimeMillis() / 1000L) - run.startedAt else null),
                            missionClock(run.startedAt),
                        ),
                        activity = if (live) stringResource(R.string.work_run_working) else null,
                        alive = live,
                        summary = chat.keryx.core.protocol.MessageParser.extractKeryx(summary).text.trim(),
                        summaryColor = if (failed) KeryxStatus.bad else ink.copy(alpha = 0.78f),
                        onOpen = if (openable) ({ onOpenRun(run) }) else null,
                    )
                    // The quiet way in, under the card: an older gateway sends no session id and
                    // the deck looks exactly as it did.
                    if (openable) Text(
                        if (live) stringResource(R.string.work_run_watch_session) else stringResource(R.string.work_run_view_session),
                        fontSize = KeryxType.micro,
                        fontWeight = FontWeight.Medium,
                        color = keryxAccentInk(),
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .clip(RoundedCornerShape(KeryxRadius.chip))
                            .clickable { onOpenRun(run) }
                            .padding(horizontal = KeryxSpacing.s, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

internal fun runGlyph(outcome: String, live: Boolean): String = when {
    live -> "●"
    outcome == "completed" -> "✓"
    outcome == "blocked" -> "⊘"
    outcome in setOf("crashed", "spawn_failed", "gave_up") -> "✕"
    outcome == "timed_out" -> "⏱"
    outcome == "reclaimed" -> "↺"
    outcome == "review_requested" -> "◎"
    else -> "·"
}

/** "Sep 24 18:38" — when a run started, in the phone's own zone. */
private fun missionClock(epochSeconds: Long): String? {
    if (epochSeconds <= 0) return null
    val locale = java.util.Locale.getDefault()
    return java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMdHHmm"), locale)
        .format(java.util.Date(epochSeconds * 1000L))
}

/** The brief, folded to its first lines until asked — it's the card's past, not its present. */
@Composable
private fun BriefSection(body: String) {
    var open by remember(body) { mutableStateOf(false) }
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clickable { open = !open },
        ) {
            KeryxSectionHeader(label = stringResource(R.string.work_mission_brief), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(KeryxSpacing.s))
            Text(if (open) "▾" else "▸", fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(KeryxSpacing.s))
        if (open) MissionProse(body) else Text(
            body,
            fontSize = KeryxType.caption,
            lineHeight = 16.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.clickable { open = true },
        )
    }
}

/** The event log, collapsed by default: newest first, heartbeats folded into a count. */
@Composable
private fun EventsSection(events: List<chat.keryx.app.data.remote.HermesStreamClient.KanbanEvent>) {
    var open by remember { mutableStateOf(false) }
    val (rows, beats) = remember(events) { readableEvents(events) }
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 4.dp),
        ) {
            KeryxSectionHeader(label = stringResource(R.string.work_details_events), count = rows.size, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(KeryxSpacing.s))
            Text(if (open) "▾" else "▸", fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            if (beats > 0) Text(
                pluralStringResource(R.plurals.work_details_heartbeats, beats, beats),
                fontSize = KeryxType.micro,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (open) {
            Spacer(Modifier.height(4.dp))
            rows.forEach { e ->
                Row(Modifier.padding(vertical = KeryxSpacing.xs)) {
                    Text(
                        missionClock(e.createdAt).orEmpty(),
                        fontSize = KeryxType.micro,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(84.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            e.kind.replace('_', ' ') + (e.runId?.let { "  · " + stringResource(R.string.work_details_event_run, it) } ?: ""),
                            fontSize = KeryxType.micro,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (e.detail.isNotBlank()) Text(
                            e.detail,
                            fontSize = KeryxType.micro,
                            lineHeight = 15.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** v0.20 per-task steering: pin the thinking depth / model this mission runs with. Applies on
 *  the NEXT dispatch, so it's settable mid-run — repinning a rate-limited running task is the
 *  primary recovery flow. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SteeringSection(taskId: String, task: KanbanTask, viewModel: ChatViewModel, onChanged: () -> Unit) {
    Column {
        KeryxSectionHeader(
            label = stringResource(R.string.work_steering),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.work_steering_depth), fontSize = KeryxType.micro,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
            verticalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
        ) {
            val current = task.reasoningEffort
            (listOf("" to stringResource(R.string.work_steering_inherit)) +
                chat.keryx.core.model.ReasoningEffort.VALUES
                    .map { it to chat.keryx.core.model.ReasoningEffort.label(it) }).forEach { (value, label) ->
                val selected = value == current
                Text(
                    label,
                    fontSize = KeryxType.caption,
                    maxLines = 1,
                    softWrap = false,
                    color = if (selected) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(KeryxRadius.chip))
                        .background(
                            if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                        )
                        .clickable(enabled = !selected) {
                            viewModel.missions.kanbanSetReasoning(taskId, value) { onChanged() }
                        }
                        .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.xs),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        var modelDraft by remember(task.modelOverride) {
            mutableStateOf(task.modelOverride)
        }
        OutlinedTextField(
            value = modelDraft,
            onValueChange = { modelDraft = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.work_steering_model_pin), fontSize = KeryxType.caption) },
            textStyle = androidx.compose.ui.text.TextStyle(
                fontSize = KeryxType.body, fontFamily = FontFamily.Monospace),
            shape = RoundedCornerShape(KeryxRadius.field),
            singleLine = true,
            trailingIcon = {
                if (modelDraft.trim() != task.modelOverride) {
                    TextButton(onClick = {
                        viewModel.missions.kanbanSetModel(taskId, modelDraft.trim()) { onChanged() }
                    }) { Text(if (modelDraft.isBlank()) stringResource(R.string.work_clear) else stringResource(R.string.work_steering_pin)) }
                }
            },
        )
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun MissionCreateDialog(
    profiles: List<String>,
    canNotify: Boolean,
    notifyUnavailableReason: String = stringResource(R.string.work_alert_need_room),
    onCreate: (title: String, assignee: String, body: String, triage: Boolean, notify: Boolean, priority: Int, goalMode: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var priority by remember { mutableStateOf(0) }
    var goalMode by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var assignee by remember { mutableStateOf(profiles.firstOrNull() ?: "default") }
    // Default parked: a phone tap should not spawn a worker until the mission says it should.
    var triage by remember { mutableStateOf(true) }
    var notify by remember { mutableStateOf(canNotify) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(KeryxRadius.sheet),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                KeryxSectionHeader(stringResource(R.string.work_mission_new))
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.work_mission_title)) },
                    singleLine = true,
                    shape = RoundedCornerShape(KeryxRadius.field),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    modifier = Modifier.fillMaxWidth().height(110.dp),
                    label = { Text(stringResource(R.string.work_mission_brief_hint)) },
                    shape = RoundedCornerShape(KeryxRadius.field),
                )
                Spacer(Modifier.height(KeryxSpacing.s))
                Text(stringResource(R.string.work_mission_assignee), fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                // FlowRow, not Row: five profiles overflow a phone-width dialog, and a plain Row
                // squeezes the last chip to letter-per-line confetti instead of wrapping.
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
                    verticalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
                ) {
                    profiles.forEach { p ->
                        val selected = p == assignee
                        Text(
                            p.replaceFirstChar { it.uppercase() },
                            fontSize = KeryxType.caption,
                            maxLines = 1,
                            softWrap = false,
                            color = if (selected) MaterialTheme.colorScheme.onPrimary
                                    else MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(KeryxRadius.chip))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                )
                                .clickable { assignee = p }
                                .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.xs),
                        )
                    }
                }
                Spacer(Modifier.height(KeryxSpacing.s))
                MissionPriorityPicker(priority) { priority = it }
                Spacer(Modifier.height(KeryxSpacing.s))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.work_mission_goal), fontSize = KeryxType.body)
                        Text(
                            if (goalMode) stringResource(R.string.work_mission_goal_on)
                            else stringResource(R.string.work_mission_goal_off),
                            fontSize = KeryxType.micro,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = goalMode, onCheckedChange = { goalMode = it })
                }
                Spacer(Modifier.height(KeryxSpacing.s))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.work_mission_triage), fontSize = KeryxType.body)
                        Text(
                            if (triage) stringResource(R.string.work_mission_triage_on)
                            else stringResource(R.string.work_mission_triage_off),
                            fontSize = KeryxType.micro,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = triage, onCheckedChange = { triage = it })
                }
                Spacer(Modifier.height(KeryxSpacing.s))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.work_mission_notify), fontSize = KeryxType.body)
                        Text(
                            if (canNotify) stringResource(R.string.work_mission_notify_on)
                            else notifyUnavailableReason,
                            fontSize = KeryxType.micro,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = notify && canNotify,
                        enabled = canNotify,
                        onCheckedChange = { notify = it },
                    )
                }
                Spacer(Modifier.height(KeryxSpacing.l))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.mk_cancel)) }
                    TextButton(
                        enabled = title.isNotBlank(),
                        onClick = { onCreate(title.trim(), assignee, body.trim(), triage, notify && canNotify, priority, goalMode) },
                    ) { Text(stringResource(R.string.work_create)) }
                }
            }
        }
    }
}

/** Priority steps (2.16): the gateway orders higher numbers first, the card shows "P<n>". */
@Composable
internal fun MissionPriorityPicker(priority: Int, onPick: (Int) -> Unit) {
    Text(stringResource(R.string.work_mission_priority), fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(4.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s)) {
        val steps = (chat.keryx.app.presentation.MissionEditForm.PRIORITIES + priority).distinct().sorted()
        steps.forEach { p ->
            val on = p == priority
            Text(
                if (p <= 0) stringResource(R.string.work_mission_priority_normal) else chat.keryx.app.presentation.MissionEditForm.priorityLabel(p),
                fontSize = KeryxType.caption,
                maxLines = 1,
                color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(KeryxRadius.chip))
                    .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                    .clickable { onPick(p) }
                    .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.xs),
            )
        }
    }
}

/** Edit a mission after it was made (2.16): words, priority, owner. */
@Composable
internal fun MissionEditDialog(
    task: KanbanTask,
    owners: List<String>,
    onSave: (title: String, body: String, priority: Int, assignee: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember(task.id) { mutableStateOf(task.title) }
    var body by remember(task.id) { mutableStateOf(task.body) }
    var priority by remember(task.id) { mutableStateOf(task.priority) }
    var assignee by remember(task.id) { mutableStateOf(task.assignee) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(KeryxRadius.sheet), color = MaterialTheme.colorScheme.surface) {
            Column(modifier = Modifier.padding(20.dp).verticalScroll(rememberScrollState())) {
                KeryxSectionHeader(stringResource(R.string.work_mission_edit))
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = title, onValueChange = { title = it }, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.work_mission_title)) }, singleLine = true, shape = RoundedCornerShape(KeryxRadius.field),
                    isError = chat.keryx.app.presentation.MissionEditForm.problem(title) != null,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = body, onValueChange = { body = it }, modifier = Modifier.fillMaxWidth().height(140.dp),
                    label = { Text(stringResource(R.string.work_mission_brief)) }, shape = RoundedCornerShape(KeryxRadius.field),
                )
                Spacer(Modifier.height(KeryxSpacing.s))
                MissionPriorityPicker(priority) { priority = it }
                if (owners.isNotEmpty()) {
                    Spacer(Modifier.height(KeryxSpacing.s))
                    Text(stringResource(R.string.work_mission_owner), fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
                        verticalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
                    ) {
                        (owners + task.assignee).filter { it.isNotBlank() }.distinct().forEach { p ->
                            val on = p == assignee
                            Text(
                                p.replaceFirstChar { it.uppercase() },
                                fontSize = KeryxType.caption, maxLines = 1, softWrap = false,
                                color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(KeryxRadius.chip))
                                    .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                                    .clickable { assignee = p }
                                    .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.xs),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(KeryxSpacing.l))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.mk_cancel)) }
                    TextButton(
                        enabled = chat.keryx.app.presentation.MissionEditForm.problem(title) == null,
                        onClick = { onSave(title, body, priority, assignee) },
                    ) { Text(stringResource(R.string.work_save)) }
                }
            }
        }
    }
}

/**
 * The boards (3.0): every board the gateway keeps, with its count, the one on screen ticked, and
 * a new one named in place. Choosing is this phone's choice only; the gateway's current board
 * (the CLI's, the desktop's) stays where it is.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MissionBoardsSheet(
    boards: List<chat.keryx.app.presentation.MissionBoardInfo>,
    chosen: String?,
    onChoose: (String?) -> Unit,
    onCreate: (name: String, done: (Boolean) -> Unit) -> Unit,
    /** Archive a board (3.0); the gateway keeps its cards. Never offered for `default`. */
    onArchive: (slug: String, done: (Boolean) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    var naming by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    // The board waiting on "Archive?", by slug.
    var archiving by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var archiveBusy by remember { mutableStateOf(false) }
    boards.firstOrNull { it.slug == archiving }?.let { b ->
        AlertDialog(
            onDismissRequest = { if (!archiveBusy) archiving = null },
            title = { Text(stringResource(R.string.work_board_archive_title, b.name)) },
            text = {
                Text(
                    stringResource(R.string.work_board_archive_body) +
                        // Archiving the gateway's own current board moves the CLI and the desktop
                        // back to Default too: say so before, not after.
                        (if (b.isCurrent) "\n\n" + stringResource(R.string.work_board_archive_current) else ""),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !archiveBusy,
                    onClick = {
                        archiveBusy = true
                        onArchive(b.slug) { ok -> archiveBusy = false; if (ok) archiving = null }
                    },
                ) { Text(stringResource(R.string.work_board_archive), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(enabled = !archiveBusy, onClick = { archiving = null }) { Text(stringResource(R.string.chat_cancel)) }
            },
        )
    }
    var name by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val onScreen = chosen ?: boards.firstOrNull { it.isCurrent }?.slug
    KeryxSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = KeryxSpacing.gutter, vertical = 4.dp)) {
            Text(
                stringResource(R.string.work_boards),
                fontSize = KeryxType.title,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            boards.forEach { b ->
                val here = b.slug == onScreen
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(KeryxRadius.card))
                        .clickable { onChoose(if (b.isCurrent) null else b.slug) }
                        .background(if (here) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f) else androidx.compose.ui.graphics.Color.Transparent)
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                ) {
                    Icon(KeryxGlyphs.Board, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        b.name,
                        fontSize = KeryxType.body,
                        fontWeight = if (here) FontWeight.SemiBold else FontWeight.Normal,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text("${b.total}", fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (here) {
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    }
                    if (b.slug != chat.keryx.app.presentation.MissionBoards.DEFAULT) {
                        IconButton(onClick = { archiving = b.slug }, modifier = Modifier.size(40.dp)) {
                            Icon(
                                KeryxGlyphs.Archive,
                                contentDescription = stringResource(R.string.work_board_archive_a11y, b.name),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else Spacer(Modifier.width(40.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
            if (!naming) {
                TextButton(onClick = { naming = true }) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(KeryxSpacing.s))
                    Text(stringResource(R.string.work_board_new))
                }
            } else {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(64) },
                    label = { Text(stringResource(R.string.work_board_name)) },
                    singleLine = true,
                    shape = RoundedCornerShape(KeryxRadius.field),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(
                        enabled = name.isNotBlank() && !busy,
                        onClick = {
                            busy = true
                            onCreate(name) { ok -> busy = false; if (ok) { naming = false; name = "" } }
                        },
                    ) { Text(stringResource(R.string.work_create)) }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
