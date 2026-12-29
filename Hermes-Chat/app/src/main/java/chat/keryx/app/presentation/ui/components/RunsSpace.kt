package chat.keryx.app.presentation.ui.components

import chat.keryx.app.R
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.app.data.remote.HermesStreamClient.HubJob
import chat.keryx.app.data.remote.HermesStreamClient.HubSession
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.core.model.CronHumanize
import chat.keryx.core.model.CronJobCard
import chat.keryx.core.model.CronRun
import chat.keryx.core.model.CronHealth
import chat.keryx.core.model.CronJobFacts
import chat.keryx.core.model.CronRow
import chat.keryx.core.model.CronTick
import chat.keryx.core.model.CronTriage
import chat.keryx.core.model.CronTab
import chat.keryx.core.model.CronToday
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * RUNS — everything the agent does on a schedule, as a place of its own (was the hub's 4th
 * tab; three taps deep it went unread — feedback: "the crons are hard to get to and digest").
 * On the direct door a run opens as a real room (the full renderer), on the Matrix door in the
 * transcript reader.
 *
 * 11-16: three tabs split on the switch — Active, Paused, Failing — each job one row with its
 * pause switch on it; a row opens in place to its outcome strip, failure, newest headline and
 * runs.
 *
 * 3.2 (docs/FEEL.md "Ordered"): the page is laid out like the rest of the app. The tabs and
 * the one primary action (a new job) live in a bar along the bottom edge, in the thumb's seat;
 * the header holds only the magnifier and the ⋯. Jobs sit in inset groups (Active: needs
 * attention, running, up next) and each row is face, name, one line of when, and one trailing
 * thing: the pause switch. Everything else a job can do is one long-press away.
 *
 * Every run row answers a long press with the same small menu: keep it / release it, and read
 * it when it's new. The pin is the gateway's own keep flag (Desktop parity), so a report pinned
 * on the phone is pinned everywhere and exempt from the auto-archive sweep.
 */
@Composable
fun RunsSpace(
    viewModel: ChatViewModel,
    /** (session id, title) — a cron run lives outside every roster, so the title travels. */
    onOpenSession: (String, String) -> Unit,
    onClose: () -> Unit,
) {
    val panel by viewModel.hub.cron.collectAsState()
    var openSession by remember { mutableStateOf<HubSession?>(null) }

    // The tab's poll cadence, kept: runs land on the gateway's clock, not the user's.
    // Only while the app is on screen: a Runs tab left open in the background polled
    // 150 rows every 10 s for as long as the process lived (2.13.10 battery audit).
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                viewModel.hub.refreshCron()
                delay(10_000)
            }
        }
    }

    val board = panel.data
    // The job editor (2.16): Runs is where jobs are made and changed now, not only read.
    // Null job = a new one. The job row is the one the sheet opened on — a poll mid-edit
    // must not rewrite what is being typed.
    var editorOpen by remember { mutableStateOf(false) }
    var editorJob by remember { mutableStateOf<HubJob?>(null) }
    fun openEditor(job: HubJob?) { editorJob = job; editorOpen = true }
    fun openRun(run: CronRun) {
        viewModel.hub.cronMarkSeen(run.id)
        if (viewModel.transportIsDirect) {
            onOpenSession(run.id, run.title)
        } else {
            openSession = board?.runsById?.get(run.id)
        }
    }
    val verbs = RunVerbs(
        open = ::openRun,
        setPinned = { run, pinned -> viewModel.hub.cronSetPinned(run.id, pinned) },
        markRead = { run -> viewModel.hub.cronMarkSeen(run.id) },
        edit = { job -> openEditor(job) },
        askFix = { card, job ->
            // A fresh chat rather than the open one: a repair is its own thread, and the brief
            // lands in the composer, not sent — you read what the agent is about to be told.
            viewModel.sessions.createSession("Fix cron: ${card.name}") { err ->
                if (err == null) {
                    viewModel.prefillComposer(fixBrief(job))
                    onClose()
                }
            }
        },
    )

    // --- The viewer's controls ---------------------------------------------------------------
    // The tab and the search are the visit's: coming back to a page you don't remember
    // narrowing is how a broken job hides.
    // 3.2: Today (next up, new reports, the day in order) is where Schedule opens; Jobs is the list.
    var paneName by rememberSaveable("sched-pane") { mutableStateOf(SchedulePane.TODAY.name) }
    val pane = SchedulePane.entries.firstOrNull { it.name == paneName } ?: SchedulePane.TODAY
    var showAllFresh by rememberSaveable("sched-all-fresh") { mutableStateOf(false) }
    var searchOpen by rememberSaveable("runs-search-open") { mutableStateOf(false) }
    var query by rememberSaveable("runs-query") { mutableStateOf("") }

    // Triage once per board (a poll or a read-mark makes a new board); the clock is taken with
    // it, so rows move when the data does and never mid-scroll.
    val rows = remember(board) {
        board?.let { b ->
            CronTriage.rows(b.cards, factsOf(b.jobsByName), b.unread, System.currentTimeMillis())
        }.orEmpty()
    }
    val nowMs = remember(board) { System.currentTimeMillis() }

    // Headlines for search, job name → newest report title. Filled by ONE sequential walk,
    // only while a query is typed — never a fetch per row. The delegate caches digests.
    val headlines = remember { mutableStateMapOf<String, String>() }
    val searching = query.isNotBlank()
    val latestIds = remember(board) { board?.cards?.map { it.latest?.id }.orEmpty() }
    LaunchedEffect(searching, latestIds) {
        if (!searching) return@LaunchedEffect
        board?.cards?.forEach { card ->
            val latest = card.latest ?: return@forEach
            viewModel.hub.cronDigest(latest.id)?.title?.let { headlines[card.name] = it }
        }
    }

    openSession?.let { session ->
        // 3.0: a run's transcript stands in the place's own header, so the arrow (back to the
        // runs) and the X (out of Runs) sit where they sit everywhere else.
        KeryxSpace(
            title = stringResource(R.string.chat_place_runs),
            onClose = onClose,
            onBack = { openSession = null },
            standalone = false,
        ) {
            SessionTranscript(
                session = session,
                viewModel = viewModel,
                onBack = { openSession = null },
                onForked = { fork ->
                    if (viewModel.transportIsDirect) onOpenSession(fork.id, fork.title ?: fork.model)
                    else openSession = fork
                },
                backArrow = false,
            )
        }
        return
    }

    // Action buttons (3.2) are jobs on the gateway too, but never on a clock: their own group.
    val buttonBoard = if (viewModel.transportIsDirect) rememberButtonBoard() else null
    LaunchedEffect(buttonBoard) { buttonBoard?.refresh() }

    val counts = remember(rows) { CronTriage.tabCounts(rows) }
    val today = remember(rows, board, showAllFresh) {
        board?.let { b ->
            val page = CronToday.page(
                rows, b.unread, nowMs, chat.keryx.app.presentation.ui.localMidnightMs(nowMs),
                dayEndMs = chat.keryx.app.presentation.ui.localMidnightMs(nowMs, dayOffset = 1),
            )
            if (!showAllFresh || page.moreFresh == 0) page
            else page.copy(
                fresh = b.unread.runs.map { run ->
                    val row = rows.firstOrNull { r -> r.card.runs.any { it.id == run.id } }
                    CronToday.Fresh(row?.name ?: run.title, run, row?.facts?.lastFailed == true && row.card.latest?.id == run.id &&
                        !CronTriage.orphanFailure(row.card, row.facts))
                },
                moreFresh = 0,
            )
        }
    }
    val todayVerbs = TodayVerbs(
        openRun = ::openRun,
        openJob = { name -> query = name; searchOpen = true; paneName = SchedulePane.JOBS.name },
        runNow = { name -> board?.jobsByName?.get(name)?.let { viewModel.hub.jobAction(it.id, "run") } },
        fix = { name ->
            val card = board?.cards?.firstOrNull { it.name == name }
            val job = board?.jobsByName?.get(name)
            if (card != null && job != null) verbs.askFix(card, job)
        },
    )
    val haptics = LocalKeryxHaptics.current
    val hasJobs = board != null && board.cards.isNotEmpty()
    // Only where there is something to clear: a "mark all read" on a quiet screen is a button
    // that does nothing, which teaches people not to press buttons.
    val unread = board?.unread
    val markAllLabel = if (unread != null && unread.any) stringResource(R.string.work_runs_mark_n_read, unread.total) else null

    KeryxSpace(
        title = stringResource(R.string.chat_place_runs),
        hint = chat.keryx.app.presentation.tour.KeryxHints.RUNS,
        onClose = onClose,
        standalone = false,
        actions = {
            // 3.2: the header holds the magnifier and the ⋯, nothing else. The new-job "+" moved
            // to the bar along the bottom edge; "mark all read" waits in the ⋯.
            if (hasJobs && pane == SchedulePane.JOBS) {
                IconButton(onClick = {
                    searchOpen = !searchOpen
                    if (!searchOpen) query = ""
                }) {
                    Icon(
                        KeryxGlyphs.Search,
                        contentDescription = stringResource(if (searchOpen) R.string.work_clear_search else R.string.chat_archive_tab_search),
                        tint = if (searchOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            KeryxMoreMenu(
                contentDescription = stringResource(R.string.runs32_more),
                items = buildList {
                    if (markAllLabel != null) add(KeryxMenuItem(KeryxGlyphs.Check, markAllLabel) { viewModel.hub.cronMarkAllSeen() })
                },
            )
        },
        // The bottom edge: Active · Paused · Failing beside the one primary action, in the
        // thumb's seat. The empty state carries its own "schedule a job" button, so no bar
        // there: two buttons for one thing would be two primary actions.
        bottomBar = if (hasJobs) {
            {
                KeryxEdgeBar {
                    SchedulePanes(
                        pane = pane,
                        failing = counts[CronTab.FAILING] ?: 0,
                        onPane = { haptics.press(); paneName = it.name },
                        modifier = Modifier.weight(1f),
                    )
                    KeryxEdgeGap(KeryxSpacing.m)
                    NewJobButton(onClick = { openEditor(null) })
                }
            }
        } else null,
    ) {
        // Nothing to ask and nothing kept: say what lives here and offer the way in, not a red
        // line on an empty page (the launcher shortcut lands here from the demo too).
        val unlinked = board == null && panel.error != null && viewModel.hub.linkOff
        if (!unlinked) PanelErrorLine(panel.error)
        when {
            unlinked -> KeryxEmptyState(
                title = stringResource(if (viewModel.isDemo) R.string.work_runs_empty else R.string.agent_link_off_short),
                body = stringResource(R.string.app_hint_runs_text),
                illustration = { RunsClockIllustration() },
                actionLabel = stringResource(if (viewModel.isDemo) R.string.chat_demo_connect else R.string.chat_connect),
                onAction = viewModel::openConnection,
            )
            board == null -> if (panel.error == null) PanelLoading()
            board.cards.isEmpty() -> KeryxEmptyState(
                title = stringResource(R.string.work_runs_empty),
                body = stringResource(R.string.work_runs_empty_body),
                illustration = { RunsClockIllustration() },
                actionLabel = stringResource(R.string.work_runs_schedule_job),
                onAction = { openEditor(null) },
            )
            else -> {
                if (searchOpen && pane == SchedulePane.JOBS) RunsSearchField(query = query, onQuery = { query = it })
                // The Jobs pane: what's on (split by what it needs from you), then what's off.
                val onRows = CronTriage.tabRows(rows, CronTab.ACTIVE, query, headlines)
                val offRows = CronTriage.tabRows(rows, CronTab.PAUSED, query, headlines)
                val groups = jobGroups(onRows, CronTab.ACTIVE) +
                    (if (offRows.isEmpty()) emptyList() else listOf(JobGroup.OFF to offRows))
                val unreadIds = board.unread.ids
                LazyColumn(
                    // The list fades as it reaches the edge bar, so rows slide under the edge
                    // instead of being sliced by it; the bottom padding lets the last row clear it.
                    modifier = Modifier.weight(1f).keryxEdgeFade(top = KeryxSpacing.s, bottom = KeryxSpacing.l),
                    contentPadding = PaddingValues(
                        start = KeryxSpacing.gutter, end = KeryxSpacing.gutter,
                        bottom = KeryxSpacing.xl,
                    ),
                ) {
                    if (pane == SchedulePane.TODAY) {
                        if (today != null) scheduleToday(
                            page = today,
                            board = board,
                            nowMs = nowMs,
                            viewModel = viewModel,
                            verbs = todayVerbs,
                            showAllFresh = showAllFresh,
                            onShowAllFresh = { showAllFresh = true },
                        )
                    } else {
                        if (groups.isEmpty()) {
                            item(key = "runs-none") {
                                Text(
                                    if (searching) stringResource(R.string.work_runs_no_match, query.trim())
                                    else stringResource(R.string.work_runs_empty),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = KeryxType.body,
                                    modifier = Modifier.padding(horizontal = KeryxSpacing.l, vertical = KeryxSpacing.xl),
                                )
                            }
                        }
                        // One inset group per kind of job, under its label (only when there is
                        // another group to tell it apart from).
                        groups.forEach { (group, groupRows) ->
                            item(key = "group-${group.name}") {
                                KeryxHubGroup(label = if (groups.size > 1) groupLabel(group) else null) {
                                    groupRows.forEachIndexed { i, row ->
                                        key(row.name) {
                                            if (i > 0) JobDivider()
                                            JobRow(
                                                row = row,
                                                job = board.jobsByName[row.name],
                                                unreadIds = unreadIds,
                                                nowMs = nowMs,
                                                viewModel = viewModel,
                                                verbs = verbs,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (!searching && buttonBoard != null) item(key = "buttons") { ButtonsGroup(buttonBoard) }
                    }
                }
            }
        }
    }
    if (editorOpen) {
        JobEditorSheet(viewModel = viewModel, job = editorJob, onDismiss = { editorOpen = false })
    }
}

/** The inset groups a tab's rows fall into. Paused and Failing are one kind each. */
private enum class JobGroup { ATTENTION, RUNNING, UPCOMING, ALL, OFF }

/** Active splits by what the job needs from you; the order [CronTriage.tabRows] gave is kept. */
private fun jobGroups(rows: List<CronRow>, tab: CronTab): List<Pair<JobGroup, List<CronRow>>> {
    if (rows.isEmpty()) return emptyList()
    if (tab != CronTab.ACTIVE) return listOf(JobGroup.ALL to rows)
    return rows
        .groupBy {
            when (it.health) {
                CronHealth.FAILED -> JobGroup.ATTENTION
                CronHealth.RUNNING -> JobGroup.RUNNING
                else -> JobGroup.UPCOMING
            }
        }
        .toList()
        .sortedBy { it.first.ordinal }
}

@Composable
private fun groupLabel(g: JobGroup): String = stringResource(
    when (g) {
        JobGroup.ATTENTION -> R.string.work_runs_section_attention
        JobGroup.RUNNING -> R.string.runs32_group_running
        JobGroup.UPCOMING -> R.string.runs32_group_upcoming
        JobGroup.ALL -> R.string.work_runs_filter_all
        JobGroup.OFF -> R.string.sched32_off
    },
)

/** The one primary action: the sunset thread (the app's two accents) on a round "+". */
@Composable
private fun NewJobButton(onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val source = remember { MutableInteractionSource() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(40.dp)
            .keryxPressScale(source)
            .clip(CircleShape)
            .background(accent)
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), onClick = onClick),
    ) {
        Icon(KeryxGlyphs.Plus, contentDescription = stringResource(R.string.work_job_new), tint = contrastColorFor(accent))
    }
}

/** The app's job rows → :core's facts. By name, like every other pairing on this page. */
private fun factsOf(jobs: Map<String, HubJob>): Map<String, CronJobFacts> =
    jobs.mapValues { (_, j) ->
        CronJobFacts(
            enabled = j.enabled,
            state = j.state,
            lastStatus = j.lastStatus,
            lastError = j.lastError,
            lastRunAt = j.lastRunAt,
            nextRunAt = j.nextRunAt,
            schedule = j.scheduleDisplay,
            scriptOnly = j.scriptOnly,
            failureStreak = j.failureStreak,
        )
    }

/** What a run row can do — one bundle so every row offers the same verbs. */
private class RunVerbs(
    val open: (CronRun) -> Unit,
    val setPinned: (CronRun, Boolean) -> Unit,
    val markRead: (CronRun) -> Unit,
    /** Open the job editor on this job (2.16). */
    val edit: (HubJob) -> Unit,
    /** Hand a failing job to the agent: a fresh chat, the brief in the composer. */
    val askFix: (CronJobCard, HubJob) -> Unit,
)

/**
 * The run menu — the same three verbs wherever a run is a row. "Pin" is worded as what it
 * does on the gateway (keep), because that is the promise: a kept run survives the sweep.
 */
@Composable
private fun RunMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    run: CronRun,
    unread: Boolean,
    verbs: RunVerbs,
) {
    KeryxMenu(expanded = expanded, onDismiss = onDismiss) {
        KeryxMenuRow(
            if (run.pinned) KeryxGlyphs.PinFilled else KeryxGlyphs.Pin,
            if (run.pinned) stringResource(R.string.work_runs_unpin) else stringResource(R.string.work_runs_pin_keep),
        ) { onDismiss(); verbs.setPinned(run, !run.pinned) }
        if (unread) {
            KeryxMenuRow(KeryxGlyphs.Check, stringResource(R.string.work_runs_mark_read)) { onDismiss(); verbs.markRead(run) }
        }
        KeryxMenuRow(KeryxGlyphs.ChevronRight, stringResource(R.string.work_artifact_open)) { onDismiss(); verbs.open(run) }
    }
}

/** Identity hues — a human finds "the gold one" faster than a name in a column of names.
 *  Fixed mid-lightness values that read on both themes; assignment is a stable hash of the
 *  job name ([CronHumanize.tintIndex]), so a job keeps its color for life. */
internal val RUN_TINTS = listOf(
    Color(0xFFF0B429), // gold
    Color(0xFF6FA8DC), // sky
    // Two of Talaria's hues are shifted here: its emerald and amber are byte-identical to
    // KeryxStatus's good/warn literals, and identity must never read as verdict (the
    // PaperContrastTest guard bans those exact values outside the palette).
    Color(0xFF58A06E), // emerald
    Color(0xFFA78BFA), // violet
    Color(0xFF4DB6AC), // teal
    Color(0xFFDFA032), // amber
    Color(0xFFC97BA4), // rose
    Color(0xFF8FA3AD), // slate
)

/** "4h ago" — run rows answer "how stale" faster than a clock time does. */
@Composable
private fun relativeWhen(ts: Long, nowMs: Long = System.currentTimeMillis()): String {
    val mins = ((nowMs - ts) / 60_000L).coerceAtLeast(0).toInt()
    return when {
        mins < 1 -> stringResource(R.string.work_ago_now)
        mins < 60 -> stringResource(R.string.work_ago_m, mins)
        mins < 60 * 24 -> stringResource(R.string.work_ago_h, mins / 60)
        else -> stringResource(R.string.work_ago_d, mins / (60 * 24))
    }
}

/** [relativeWhen] with [CronTriage.ago]'s dash for "never". */
@Composable
private fun agoOrDash(ts: Long, nowMs: Long): String = if (ts <= 0L) "—" else relativeWhen(ts, nowMs)

/**
 * A job's runs, newest first — the list a job row opens to. Same unread dot, same pin glyph,
 * same menu on every run.
 */
@Composable
private fun RunList(
    card: CronJobCard,
    isNew: (String) -> Boolean,
    verbs: RunVerbs,
) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val haptics = LocalKeryxHaptics.current
    card.runs.take(20).forEach { run ->
        var menuOpen by remember(run.id) { mutableStateOf(false) }
        val source = remember(run.id) { MutableInteractionSource() }
        Box {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .keryxPressScale(source, scale = GROUPED_PRESS_SCALE)
                    .clip(RoundedCornerShape(KeryxRadius.chip))
                    .combinedClickable(
                        interactionSource = source,
                        indication = androidx.compose.material3.ripple(),
                        onClick = { verbs.open(run) },
                        onLongClick = { haptics.press(); menuOpen = true },
                    )
                    .heightIn(min = KeryxSpacing.rowMin)
                    .padding(horizontal = KeryxSpacing.xs),
            ) {
                // The unread dot dies the moment the run is opened — the ledger, visible.
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(
                            if (isNew(run.id)) MaterialTheme.colorScheme.primary
                            else Color.Transparent,
                        ),
                )
                Spacer(Modifier.width(KeryxSpacing.s))
                Text(
                    // The gateway titles runs "<job> · <when>"; the job half is the row above.
                    run.title.substringAfter(" · ", run.title),
                    fontSize = KeryxType.caption, color = onSurface.copy(alpha = 0.8f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (run.pinned) {
                    Icon(
                        KeryxGlyphs.PinFilled,
                        contentDescription = stringResource(R.string.work_runs_pinned),
                        tint = onSurface.copy(alpha = 0.45f),
                        modifier = Modifier.size(12.dp),
                    )
                    Spacer(Modifier.width(KeryxSpacing.s))
                }
                Text(
                    relativeWhen(run.timestamp),
                    fontSize = KeryxType.micro, fontFamily = FontFamily.Monospace,
                    color = quiet.copy(alpha = 0.6f),
                )
            }
            RunMenu(
                expanded = menuOpen,
                onDismiss = { menuOpen = false },
                run = run,
                unread = isNew(run.id),
                verbs = verbs,
            )
        }
    }
    if (card.runs.size > 20) {
        Text(
            stringResource(R.string.work_runs_older, card.runs.size - 20),
            fontSize = KeryxType.micro, color = quiet.copy(alpha = 0.6f),
            modifier = Modifier.padding(top = KeryxSpacing.xs),
        )
    }
}

/**
 * The job's sheet — about the JOB, not a run ("Details" from a job's long-press or from a
 * failing job's actions). The whole error, and the verbs the gateway already had — run it now,
 * pause/resume, delete — plus the one that fixes what the phone can't: hand the failure to the
 * agent. Then the job's history.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun JobMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    card: CronJobCard,
    jobPinned: Boolean,
    viewModel: ChatViewModel,
    verbs: RunVerbs,
) {
    if (!expanded) return
    val board by viewModel.hub.cron.collectAsState()
    val job = board.data?.jobsByName?.get(card.name)
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    var confirmDelete by remember { mutableStateOf(false) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    // Full height from the start: half-open, the verbs sat under the fold and the first back
    // only collapsed the sheet (device walk 09-27).
    val sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    KeryxSheet(onDismiss = onDismiss, title = card.name, sheetState = sheetState) {
        // Scrolls: with the history under the verbs (2.16) a tall error no longer fits a screen.
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = KeryxSpacing.gutter)
                .padding(bottom = KeryxSpacing.xl),
        ) {
            if (job != null) {
                val paused = !job.enabled || job.state.equals("paused", ignoreCase = true)
                Text(
                    buildString {
                        append(CronHumanize.schedule(job.scheduleDisplay))
                        append(" · ")
                        append(
                            when {
                                paused -> stringResource(R.string.work_runs_paused)
                                job.state.equals("completed", ignoreCase = true) -> stringResource(R.string.work_runs_finished)
                                else -> job.state.ifBlank { stringResource(R.string.work_runs_scheduled) }
                            },
                        )
                        if (job.scriptOnly) append(" · ").append(stringResource(R.string.work_runs_script_no_transcript))
                    },
                    fontSize = KeryxType.caption, fontFamily = FontFamily.Monospace, color = quiet,
                )
                val err = job.lastError?.takeIf { it.isNotBlank() }
                if (err != null) {
                    Spacer(Modifier.height(KeryxSpacing.m))
                    Text(
                        if (job.failureStreak > 1) stringResource(R.string.work_runs_failed_streak, job.failureStreak) else stringResource(R.string.work_runs_last_failed),
                        fontSize = KeryxType.micro, letterSpacing = 1.5.sp, color = KeryxStatus.bad,
                    )
                    Spacer(Modifier.height(KeryxSpacing.xs))
                    Text(
                        CronTriage.errorGist(err),
                        fontSize = KeryxType.body, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(KeryxSpacing.s))
                    // The whole error, selectable: the one-line clip on the row is a pointer,
                    // this is the thing itself — what gets pasted into an issue or a chat.
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(
                            err.take(ERROR_SHOWN),
                            fontSize = KeryxType.caption, lineHeight = 16.sp, fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp)
                                .clip(RoundedCornerShape(KeryxRadius.field))
                                .verticalScroll(rememberScrollState())
                                .background(KeryxStatus.bad.copy(alpha = 0.08f))
                                .padding(KeryxSpacing.m),
                        )
                    }
                    TextButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(err)) }) {
                        Icon(KeryxGlyphs.Copy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(KeryxSpacing.s))
                        Text(stringResource(R.string.work_runs_copy_error), fontSize = KeryxType.caption)
                    }
                    SheetAction(KeryxGlyphs.Wrench, stringResource(R.string.work_runs_ask_fix), stringResource(R.string.work_runs_ask_fix_detail)) {
                        onDismiss(); verbs.askFix(card, job)
                    }
                }
                Spacer(Modifier.height(KeryxSpacing.s))
                SheetAction(KeryxGlyphs.Play, stringResource(R.string.work_runs_run_now), if (err != null) stringResource(R.string.work_runs_run_now_retry) else stringResource(R.string.work_runs_run_now_detail)) {
                    onDismiss(); viewModel.hub.jobAction(job.id, "run")
                }
                SheetAction(
                    if (paused) KeryxGlyphs.Play else KeryxGlyphs.StopSquare,
                    if (paused) stringResource(R.string.work_runs_resume) else stringResource(R.string.work_move_pause),
                    if (paused) stringResource(R.string.work_runs_resume_detail) else stringResource(R.string.work_runs_pause_detail),
                ) {
                    onDismiss(); viewModel.hub.jobAction(job.id, if (paused) "resume" else "pause")
                }
                SheetAction(KeryxGlyphs.Sliders, stringResource(R.string.work_job_edit), stringResource(R.string.work_runs_edit_detail)) {
                    onDismiss(); verbs.edit(job)
                }
            }
            SheetAction(
                if (jobPinned) KeryxGlyphs.PinFilled else KeryxGlyphs.Pin,
                if (jobPinned) stringResource(R.string.work_runs_unpin_sessions) else stringResource(R.string.work_runs_pin_sessions),
                null,
            ) { onDismiss(); viewModel.hub.cronSetJobPinned(card.name, !jobPinned) }
            card.latest?.let { latest ->
                SheetAction(KeryxGlyphs.ChevronRight, stringResource(R.string.work_runs_open_newest), null) { onDismiss(); verbs.open(latest) }
            }
            if (job != null) {
                SheetAction(KeryxGlyphs.Trash, stringResource(R.string.work_runs_delete_job), stringResource(R.string.work_runs_delete_job_detail), tint = KeryxStatus.bad) {
                    confirmDelete = true
                }
                // Every run, script fires included, where the dashboard serves the list.
                JobHistorySection(viewModel, job.id) { run ->
                    onDismiss(); verbs.open(CronRun(id = run.id, title = run.title, timestamp = run.startedAt))
                }
            }
        }
    }
    if (confirmDelete && job != null) {
        DeleteJobConfirm(
            name = card.name,
            onConfirm = { confirmDelete = false; onDismiss(); viewModel.hub.jobDelete(job.id) },
            onDismiss = { confirmDelete = false },
        )
    }
}

/** "Delete this job?" — shared by the job sheet and a row's long-press menu. */
@Composable
private fun DeleteJobConfirm(name: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.work_runs_delete_title, name)) },
        text = { Text(stringResource(R.string.work_runs_delete_body)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.work_delete), color = KeryxStatus.bad)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.work_keep)) } },
    )
}

/** One verb in the job sheet: glyph, label, what it will do. */
@Composable
private fun SheetAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    detail: String?,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .keryxPressScale(source, scale = GROUPED_PRESS_SCALE)
            .clip(RoundedCornerShape(KeryxRadius.field))
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), onClick = onClick)
            .heightIn(min = KeryxSpacing.rowMin)
            .padding(vertical = KeryxSpacing.s, horizontal = KeryxSpacing.xs),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(KeryxSpacing.l))
        Column {
            Text(label, fontSize = KeryxType.bodyLarge, color = tint)
            if (detail != null) Text(detail, fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * What a failing job offers without a long-press: the two verbs that usually settle it, and the
 * door to the rest. Sits under the red line in an opened row — a heading that says "needs
 * attention" and then offers nothing to do with the attention was the complaint.
 */
@Composable
private fun FailureActions(card: CronJobCard, job: HubJob?, viewModel: ChatViewModel, verbs: RunVerbs, onDetails: () -> Unit) {
    if (job == null) return
    Row(
        horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(top = KeryxSpacing.s).horizontalScroll(rememberScrollState()),
    ) {
        FailureChip(KeryxGlyphs.Play, stringResource(R.string.work_runs_run_now)) { viewModel.hub.jobAction(job.id, "run") }
        FailureChip(KeryxGlyphs.Wrench, stringResource(R.string.work_runs_fix_with_agent)) { verbs.askFix(card, job) }
        FailureChip(null, stringResource(R.string.work_details)) { onDetails() }
    }
}

@Composable
private fun FailureChip(icon: androidx.compose.ui.graphics.vector.ImageVector?, label: String, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val source = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .height(textRoom(32.dp))
            .keryxPressScale(source)
            .clip(RoundedCornerShape(KeryxRadius.chip))
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(KeryxRadius.chip))
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), onClick = onClick)
            .padding(horizontal = KeryxSpacing.m),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(KeryxSpacing.xs))
        }
        Text(label, fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** The job sheet shows this much of an error; a traceback past it is a copy, not a read. */
private const val ERROR_SHOWN = 4000

/** The scheduler's own failure text, in the verdict colour. Mono, because it IS machine text. */
@Composable
private fun FailureLine(error: String, maxLines: Int) {
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(top = KeryxSpacing.xs)) {
        Icon(
            KeryxGlyphs.Warning,
            contentDescription = null,
            tint = KeryxStatus.bad,
            modifier = Modifier.padding(top = 2.dp).size(12.dp),
        )
        Spacer(Modifier.width(KeryxSpacing.xs))
        Text(
            // The cause, not the wrapper: the full text lives in the job sheet.
            CronTriage.errorGist(error).ifBlank { error.trim() },
            fontSize = KeryxType.micro, lineHeight = 14.sp, fontFamily = FontFamily.Monospace,
            color = KeryxStatus.bad,
            maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The search line, opened from the header's magnifier. Sits above the list, not in it. */
@Composable
private fun RunsSearchField(query: String, onQuery: (String) -> Unit) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val focus = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    // Opened from the magnifier means "I want to type": the keyboard comes with it.
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    // A 40dp field rather than the 56dp OutlinedTextField: on this page the field is chrome
    // above the list, and every dp it takes is a row it hides.
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = KeryxSpacing.gutter, end = KeryxSpacing.gutter, top = KeryxSpacing.s)
            .height(textRoom(40.dp))
            .clip(RoundedCornerShape(KeryxRadius.field))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .border(
                1.dp,
                MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
                RoundedCornerShape(KeryxRadius.field),
            )
            .padding(start = KeryxSpacing.m, end = KeryxSpacing.xs),
    ) {
        Icon(
            KeryxGlyphs.Search,
            contentDescription = null,
            tint = quiet,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(KeryxSpacing.s))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text(
                    stringResource(R.string.work_runs_search_hint),
                    fontSize = KeryxType.body, color = quiet.copy(alpha = 0.7f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = TextStyle(textDirection = androidx.compose.ui.text.style.TextDirection.Content, fontSize = KeryxType.body, color = onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            )
        }
        if (query.isNotEmpty()) {
            IconButton(onClick = { onQuery("") }, modifier = Modifier.size(32.dp)) {
                Icon(KeryxGlyphs.Close, contentDescription = stringResource(R.string.work_clear_search), modifier = Modifier.size(16.dp))
            }
        }
    }
}

/** A job's face: its identity hue round its initial, its verdict as a dot on the corner. */
internal val JOB_FACE = 32.dp

/** Where a job row's text column starts: row inset + face + gap. Dividers and the opened
 *  part of a row start here, so everything under a name lines up with it. */
private val JOB_TEXT_INSET = KeryxSpacing.m + JOB_FACE + KeryxSpacing.m

@Composable
internal fun JobFace(name: String, tint: Color, status: Color, running: Boolean) {
    // The first character, whole (an emoji is two chars): the face says which job at a glance.
    val initial = remember(name) {
        name.trim().let { if (it.isEmpty()) "·" else it.substring(0, Character.charCount(it.codePointAt(0))).uppercase() }
    }
    // 3.2 Schedule: a running job has a pulse, two hairline ink rings a heartbeat apart
    // widening from the face. Only while it runs and the row is on screen; still under Reduce motion.
    Box(Modifier.size(JOB_FACE).inkPulse(active = running, color = status)) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxSize().clip(CircleShape).background(tint.copy(alpha = 0.24f)),
        ) {
            Text(
                initial,
                fontSize = KeryxType.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
            )
        }
        // The verdict on the face's corner, ringed in the page so it reads on any hue.
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(12.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface),
        ) {
            // The rings are the life; the verdict dot holds still under them.
            KeryxBreathingDot(color = status, alive = false, size = 8.dp)
        }
    }
}

/** The hairline between two job rows, starting under the names. */
@Composable
private fun JobDivider() {
    androidx.compose.material3.HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
        modifier = Modifier.padding(start = JOB_TEXT_INSET, end = KeryxSpacing.m),
    )
}

/**
 * One job as one row: face (identity hue + verdict dot), name, one line of when (verdict, next
 * fire, schedule in words), and one trailing thing — the pause switch (or, where there is no job
 * to switch, the fold mark). Tap opens it in place: the outcome strip, the failure text and its
 * fixes, the newest headline, then the runs. Long-press lists everything else the job can do.
 *
 * No headline fetch while closed: at two hundred rows a `produceState` per row is two hundred
 * transcript fetches for a page that only needed names. It starts when the row is opened.
 */
@Composable
private fun JobRow(
    row: CronRow,
    /** The live job behind the row; null when only runs of a deleted job remain (no switch). */
    job: HubJob?,
    unreadIds: Set<String>,
    nowMs: Long,
    viewModel: ChatViewModel,
    verbs: RunVerbs,
) {
    val card = row.card
    val facts = row.facts
    val onSurface = MaterialTheme.colorScheme.onSurface
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val haptics = LocalKeryxHaptics.current
    var open by rememberSaveable("runs-${card.name}") { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var detailsOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val pinnedJobs by viewModel.hub.pinnedJobs.collectAsState()
    val jobPinned = card.name in pinnedJobs
    val tint = RUN_TINTS[CronHumanize.tintIndex(card.name, RUN_TINTS.size)]
    val failed = row.health == CronHealth.FAILED
    val ticks = remember(card, facts, unreadIds) { CronTriage.strip(card, facts, unreadIds) }
    val done = facts?.state.equals("completed", ignoreCase = true)
    val jobPaused = job != null && (!job.enabled || job.state.equals("paused", ignoreCase = true))

    val dotColor = when (row.health) {
        CronHealth.FAILED -> KeryxStatus.bad
        CronHealth.RUNNING -> MaterialTheme.colorScheme.primary
        CronHealth.OK -> KeryxStatus.good
        CronHealth.PAUSED, CronHealth.IDLE -> KeryxStatus.idle
    }
    // The subtitle, most urgent word first so an ellipsis eats the schedule, never the verdict.
    val meta = buildList {
        when (row.health) {
            CronHealth.FAILED -> add(stringResource(R.string.work_runs_failed_ago, agoOrDash(row.lastActivity, nowMs)))
            CronHealth.RUNNING -> add(stringResource(R.string.work_runs_running_now))
            CronHealth.PAUSED -> {
                add(if (done) stringResource(R.string.work_runs_done) else stringResource(R.string.work_runs_paused))
                if (row.lastActivity > 0L) add(stringResource(R.string.work_runs_last_ago, agoOrDash(row.lastActivity, nowMs)))
            }
            CronHealth.IDLE -> add(stringResource(R.string.work_runs_never_run))
            CronHealth.OK -> add(agoOrDash(row.lastActivity, nowMs))
        }
        if (row.unread > 0) add(stringResource(R.string.work_runs_n_new, row.unread))
        if (row.health != CronHealth.PAUSED) {
            facts?.nextRunAt?.let { CronHumanize.nextIn(it, nowMs) }?.let { add(it) }
        }
        facts?.schedule?.let { CronHumanize.schedule(it) }?.takeIf { it.isNotBlank() }?.let { add(it) }
        if (!card.scheduled) add(stringResource(R.string.work_runs_unscheduled))
    }
    val actionsFor = stringResource(R.string.runs32_actions_for, card.name)

    // The pause switch's state (11-16), shared with the sideways flick (3.2): shown flipped at
    // once; the next poll brings the gateway's word. A refused or unsent switch goes straight
    // back, and any fresh word from the gateway about this job replaces the guess.
    val canSwitch = job != null && !done
    val isOn = row.health != CronHealth.PAUSED
    var pending by remember(isOn) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(row, job) { pending = null }
    val switchedOn = pending ?: isOn
    val setOn: (Boolean) -> Unit = { want ->
        if (job != null) {
            pending = want
            viewModel.hub.jobAction(job.id, if (want) "resume" else "pause", onResult = { ok ->
                if (!ok && pending == want) pending = null
            })
        }
    }

    val source = remember { MutableInteractionSource() }
    Column(Modifier.fillMaxWidth().animateContentSize(KeryxMotion.settleSize)) {
        // The menu is anchored to the row: it opens from the job that was pressed.
        Box {
            // 3.2 Schedule: flick a job sideways to pause it (or to resume a paused one). The row
            // follows the finger and springs home; past a third of its width the switch flips.
            FlickRow(
                enabled = canSwitch,
                glyph = if (switchedOn) KeryxGlyphs.StopSquare else KeryxGlyphs.Play,
                tint = quiet,
                onCommit = { setOn(!switchedOn) },
            ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .keryxPressScale(source, scale = GROUPED_PRESS_SCALE)
                    .clip(RoundedCornerShape(KeryxRadius.field))
                    .combinedClickable(
                        interactionSource = source,
                        indication = androidx.compose.material3.ripple(),
                        onLongClickLabel = actionsFor,
                        onLongClick = { haptics.press(); menuOpen = true },
                        onClick = { open = !open },
                    )
                    .heightIn(min = KeryxSpacing.rowMin)
                    .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.xs),
            ) {
                JobFace(name = card.name, tint = tint, status = dotColor, running = row.health == CronHealth.RUNNING)
                Spacer(Modifier.width(KeryxSpacing.m))
                Column(Modifier.weight(1f).padding(vertical = KeryxSpacing.xs)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            card.name,
                            fontSize = KeryxType.bodyLarge, fontWeight = FontWeight.SemiBold,
                            color = onSurface.copy(alpha = if (row.health == CronHealth.PAUSED) 0.6f else 1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (jobPinned) {
                            // The job sits at the top of the sessions: say so where its name is.
                            Spacer(Modifier.width(KeryxSpacing.xs))
                            Icon(
                                KeryxGlyphs.PinFilled,
                                contentDescription = stringResource(R.string.work_runs_pinned_sessions),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                        if (row.unread > 0) {
                            Spacer(Modifier.width(KeryxSpacing.s))
                            Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                        }
                    }
                    Text(
                        meta.joinToString(" · "),
                        fontSize = KeryxType.caption,
                        color = if (failed) KeryxStatus.bad else quiet,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                // The pause switch, on the row (11-16): pausing a job was three taps into a
                // long-press menu. A one-shot that has done its one thing has nothing to
                // resume, and runs of a deleted job have no job to switch; those rows show
                // the fold mark instead, so every row has exactly one thing at its end.
                Spacer(Modifier.width(KeryxSpacing.s))
                if (canSwitch) {
                    val label = stringResource(if (switchedOn) R.string.work_move_pause else R.string.work_runs_resume) + " " + card.name
                    KeryxSwitch(
                        checked = switchedOn,
                        onCheckedChange = { want ->
                            haptics.press()
                            setOn(want)
                        },
                        modifier = Modifier.semantics { contentDescription = label },
                    )
                } else {
                    Icon(
                        KeryxGlyphs.ChevronDown,
                        contentDescription = null,
                        tint = quiet.copy(alpha = 0.5f),
                        modifier = Modifier.size(20.dp).rotate(if (open) 180f else 0f),
                    )
                }
            }
            }
            KeryxMenu(expanded = menuOpen, onDismiss = { menuOpen = false }) {
                if (job != null) {
                    KeryxMenuRow(KeryxGlyphs.Play, stringResource(R.string.work_runs_run_now)) {
                        menuOpen = false
                        viewModel.hub.jobAction(job.id, "run")
                    }
                    if (job.lastError?.isNotBlank() == true) {
                        KeryxMenuRow(KeryxGlyphs.Wrench, stringResource(R.string.work_runs_fix_with_agent)) {
                            menuOpen = false
                            verbs.askFix(card, job)
                        }
                    }
                    if (!done) {
                        KeryxMenuRow(
                            if (jobPaused) KeryxGlyphs.Play else KeryxGlyphs.StopSquare,
                            if (jobPaused) stringResource(R.string.work_runs_resume) else stringResource(R.string.work_move_pause),
                        ) {
                            menuOpen = false
                            viewModel.hub.jobAction(job.id, if (jobPaused) "resume" else "pause")
                        }
                    }
                    KeryxMenuRow(KeryxGlyphs.Sliders, stringResource(R.string.work_job_edit)) {
                        menuOpen = false
                        verbs.edit(job)
                    }
                }
                KeryxMenuRow(
                    if (jobPinned) KeryxGlyphs.PinFilled else KeryxGlyphs.Pin,
                    if (jobPinned) stringResource(R.string.work_runs_unpin_sessions) else stringResource(R.string.work_runs_pin_sessions),
                ) {
                    menuOpen = false
                    viewModel.hub.cronSetJobPinned(card.name, !jobPinned)
                }
                card.latest?.let { latest ->
                    KeryxMenuRow(KeryxGlyphs.ChevronRight, stringResource(R.string.work_runs_open_newest)) {
                        menuOpen = false
                        verbs.open(latest)
                    }
                }
                KeryxMenuRow(KeryxGlyphs.Bars, stringResource(R.string.work_details)) {
                    menuOpen = false
                    detailsOpen = true
                }
                if (job != null) {
                    KeryxMenuRow(KeryxGlyphs.Trash, stringResource(R.string.work_runs_delete_job), destructive = true) {
                        menuOpen = false
                        confirmDelete = true
                    }
                }
            }
        }
        if (open) {
            Column(Modifier.fillMaxWidth().padding(start = JOB_TEXT_INSET, end = KeryxSpacing.m, bottom = KeryxSpacing.m)) {
                if (ticks.isNotEmpty()) OutcomeStrip(ticks)
                if (failed) {
                    facts?.lastError?.takeIf { it.isNotBlank() }?.let { FailureLine(it, maxLines = 4) }
                    FailureActions(card, job, viewModel, verbs, onDetails = { detailsOpen = true })
                }
                OpenedHeadline(card = card, viewModel = viewModel)
                if (card.runs.isNotEmpty()) {
                    Spacer(Modifier.height(KeryxSpacing.xs))
                    RunList(card = card, isNew = { it in unreadIds }, verbs = verbs)
                } else if (!failed) {
                    Text(
                        stringResource(R.string.work_runs_no_transcripts),
                        fontSize = KeryxType.micro, color = quiet.copy(alpha = 0.7f),
                        modifier = Modifier.padding(top = KeryxSpacing.xs),
                    )
                }
            }
        }
    }
    JobMenu(
        expanded = detailsOpen,
        onDismiss = { detailsOpen = false },
        card = card,
        jobPinned = jobPinned,
        viewModel = viewModel,
        verbs = verbs,
    )
    if (confirmDelete && job != null) {
        DeleteJobConfirm(
            name = card.name,
            onConfirm = { confirmDelete = false; viewModel.hub.jobDelete(job.id) },
            onDismiss = { confirmDelete = false },
        )
    }
}

/** The newest report's headline and lead — composed only inside an OPENED row, so its
 *  fetch is paid for by the one row you asked about. The delegate caches it after that. */
@Composable
private fun OpenedHeadline(card: CronJobCard, viewModel: ChatViewModel) {
    val latest = card.latest ?: return
    val digest by produceState<chat.keryx.core.model.CronDigest?>(null, latest.id) {
        value = viewModel.hub.cronDigest(latest.id)
    }
    val d = digest ?: return
    val title = d.title ?: return
    Text(
        title,
        fontSize = KeryxType.body, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
        maxLines = 2, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = KeryxSpacing.xs),
    )
    d.lead?.let {
        Text(
            it,
            fontSize = KeryxType.caption, lineHeight = 15.sp,
            color = chat.keryx.app.theme.quietInk(alpha = 0.85f),
            maxLines = 3, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 1.dp),
        )
    }
}

/**
 * The last [CronTriage.STRIP_MAX] outcomes as ticks, newest at the right edge: accent = unread,
 * verdict red = failed, faded good = delivered. Fixed width, right-aligned, so every opened
 * row's newest tick sits in the same column.
 */
@Composable
private fun OutcomeStrip(ticks: List<CronTick>) {
    val good = KeryxStatus.good
    val bad = KeryxStatus.bad
    val accent = MaterialTheme.colorScheme.primary
    val failedCount = ticks.count { it.failed }
    val stripLabel = when {
        ticks.isEmpty() -> stringResource(R.string.work_job_no_runs)
        failedCount > 0 -> pluralStringResource(R.plurals.work_runs_strip_failed, ticks.size, ticks.size, failedCount)
        else -> pluralStringResource(R.plurals.work_runs_strip, ticks.size, ticks.size)
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(vertical = KeryxSpacing.xs)
            .width((CronTriage.STRIP_MAX * 5).dp)
            .semantics {
                contentDescription = stripLabel
            },
    ) {
        ticks.forEach { t ->
            // Square ticks: at 3 dp wide a rounded corner is a smudge, not a shape.
            Box(
                Modifier
                    .width(3.dp)
                    .height(if (t.failed) 14.dp else 11.dp)
                    .background(
                        when {
                            t.failed -> bad
                            t.unread -> accent
                            else -> good.copy(alpha = 0.5f)
                        },
                    ),
            )
        }
    }
}

/** The brief a failing job hands the agent: what it is, how it fails, and what "fixed" means. */
private fun fixBrief(job: HubJob): String = buildString {
    append("The scheduled job “${job.name}” (id ${job.id}, ${job.scheduleDisplay}")
    if (job.scriptOnly) append(", script job")
    append(") is failing")
    if (job.failureStreak > 1) append(" — ${job.failureStreak} runs in a row")
    append(". Last error:\n\n```\n")
    append(job.lastError.orEmpty().take(1500).trim())
    append("\n```\n\nFind out why and fix it. Check the job with the cronjob tool and whatever it runs; ")
    append("when it's fixed, trigger one run and confirm it passes. Tell me what was wrong and what you changed.")
}
