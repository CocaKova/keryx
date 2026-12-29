package chat.keryx.app.presentation.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.app.R
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.core.model.CronDigest
import chat.keryx.core.model.CronHumanize
import chat.keryx.core.model.CronRun
import chat.keryx.core.model.CronToday

/*
 * The Schedule's Today page (3.2): what comes next (a countdown ring), what came in (reports
 * you can read without opening them), and today in order on one gilded rail. The Jobs pane is
 * the old list; this is where you land, because people open Schedule to read, then to look ahead.
 */

/** The two panes of the Schedule, in the bottom bar's order. */
internal enum class SchedulePane { TODAY, JOBS }

/** A run's headline and first line, fetched once and cached by the hub. Null while it loads. */
@Composable
internal fun rememberRunDigest(viewModel: ChatViewModel, runId: String): State<CronDigest?> =
    produceState<CronDigest?>(initialValue = null, runId) {
        // produceState keeps its state across a key change: drop the last run's digest first, so
        // a row handed another run never shows the old one's headline while the new one loads.
        value = null
        value = viewModel.hub.cronDigest(runId)
    }

@Composable
internal fun clockOf(ms: Long): String {
    val context = LocalContext.current
    return remember(ms) { android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(ms)) }
}

/**
 * Today · Jobs, the bottom bar's segmented control. Jobs carries the failing count in the bad
 * hue, so a broken job is visible from Today too.
 */
@Composable
internal fun SchedulePanes(
    pane: SchedulePane,
    failing: Int,
    onPane: (SchedulePane) -> Unit,
    modifier: Modifier = Modifier,
) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val lit = MaterialTheme.colorScheme.primary
    Row(
        horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.xs),
        modifier = modifier
            .height(textRoom(40.dp))
            .clip(RoundedCornerShape(KeryxRadius.field))
            .background(onSurface.copy(alpha = 0.06f))
            .selectableGroup()
            .padding(KeryxSpacing.xs),
    ) {
        SchedulePane.entries.forEach { p ->
            val on = p == pane
            val fill by androidx.compose.animation.animateColorAsState(
                if (on) lit.copy(alpha = 0.18f) else Color.Transparent, label = "sched-pane",
            )
            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(KeryxRadius.chip))
                    .background(fill)
                    .selectable(selected = on, role = Role.Tab, onClick = { onPane(p) }),
            ) {
                Text(
                    stringResource(if (p == SchedulePane.TODAY) R.string.sched32_pane_today else R.string.sched32_pane_jobs),
                    fontSize = KeryxType.caption, maxLines = 1,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (on) onSurface else quiet,
                )
                if (p == SchedulePane.JOBS && failing > 0) {
                    Spacer(Modifier.width(KeryxSpacing.xs))
                    Text("$failing", fontSize = KeryxType.micro, fontWeight = FontWeight.SemiBold, color = KeryxStatus.bad)
                }
            }
        }
    }
}

/** What the page can do: one bundle, so every row offers the same verbs. */
internal class TodayVerbs(
    val openRun: (CronRun) -> Unit,
    /** A job by name: its row in the Jobs pane. */
    val openJob: (String) -> Unit,
    /** Run a job now (by name); null where the job can't be run from here. */
    val runNow: ((String) -> Unit)?,
    /** Hand a failing job to the agent (by name). */
    val fix: (String) -> Unit,
)

/** The Today pane, as items of the Schedule's list. */
internal fun LazyListScope.scheduleToday(
    page: CronToday.Page,
    board: chat.keryx.app.presentation.HubDelegate.CronBoard,
    nowMs: Long,
    viewModel: ChatViewModel,
    verbs: TodayVerbs,
    showAllFresh: Boolean,
    onShowAllFresh: () -> Unit,
) {
    page.next?.let { next ->
        item(key = "today-next") {
            val schedule = board.jobsByName[next.job]?.scheduleDisplay?.let { CronHumanize.schedule(it) }.orEmpty()
            NextUpCard(next, schedule, nowMs, onOpen = { verbs.openJob(next.job) }, onRunNow = verbs.runNow?.let { run -> { run(next.job) } })
        }
    }
    page.failing.forEach { name ->
        item(key = "today-failing-$name") {
            FailingLine(name, onOpen = { board.cards.firstOrNull { it.name == name }?.latest?.let(verbs.openRun) ?: verbs.openJob(name) }, onFix = { verbs.fix(name) })
        }
    }
    if (page.fresh.isNotEmpty()) {
        item(key = "today-new-head") {
            KeryxSectionHeader(
                stringResource(R.string.sched32_new) + " · " + (page.fresh.size + page.moreFresh),
                modifier = Modifier.padding(start = KeryxSpacing.l, top = KeryxSpacing.xl, bottom = KeryxSpacing.s),
            )
        }
        page.fresh.forEach { f ->
            item(key = "today-new-${f.run.id}") {
                FreshCard(f, viewModel, onOpen = { verbs.openRun(f.run) })
            }
        }
        if (page.moreFresh > 0 && !showAllFresh) item(key = "today-new-more") {
            Text(
                stringResource(R.string.sched32_more, page.moreFresh),
                fontSize = KeryxType.body, fontWeight = FontWeight.Medium,
                color = keryxAccentInk(),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(KeryxRadius.field))
                    .clickable(onClick = onShowAllFresh)
                    .heightIn(min = KeryxSpacing.rowMin)
                    .padding(horizontal = KeryxSpacing.l, vertical = KeryxSpacing.m),
            )
        }
    }
    if (page.timeline.isNotEmpty()) {
        item(key = "today-day-head") {
            KeryxSectionHeader(
                stringResource(R.string.sched32_today),
                modifier = Modifier.padding(start = KeryxSpacing.l, top = KeryxSpacing.xl, bottom = KeryxSpacing.xs),
            )
        }
        // The first thing still to come is "next" on the rail: the line is lit up to it.
        val firstAhead = page.timeline.indexOfFirst { it !is CronToday.Item.Ran }
        page.timeline.forEachIndexed { i, item ->
            val key = when (item) {
                is CronToday.Item.Ran -> "ran-${item.run.id}"
                is CronToday.Item.Running -> "running-${item.job}"
                is CronToday.Item.Due -> "due-${item.job}-${item.atMs}"
            }
            item(key = "today-$key") {
                TimelineRow(
                    item = item,
                    first = i == 0,
                    last = i == page.timeline.lastIndex,
                    past = firstAhead == -1 || i < firstAhead,
                    isNext = i == firstAhead,
                    viewModel = viewModel,
                    board = board,
                    onClick = {
                        when (item) {
                            is CronToday.Item.Ran -> verbs.openRun(item.run)
                            is CronToday.Item.Running -> verbs.openJob(item.job)
                            is CronToday.Item.Due -> verbs.openJob(item.job)
                        }
                    },
                )
            }
        }
    }
    if (page.next == null && page.fresh.isEmpty() && page.timeline.isEmpty() && page.failing.isEmpty()) {
        item(key = "today-quiet") {
            Text(
                stringResource(R.string.sched32_quiet_day),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = KeryxType.body,
                modifier = Modifier.padding(horizontal = KeryxSpacing.l, vertical = KeryxSpacing.xl),
            )
        }
    }
}

/** "42 min", "3 h", "2 d": the number and its unit, for the ring's centre. */
@Composable
private fun countdown(atMs: Long, nowMs: Long): Pair<String, String> {
    val mins = ((atMs - nowMs).coerceAtLeast(0L) + 59_999L) / 60_000L
    return when {
        mins < 60 -> "${mins.coerceAtLeast(1)}" to stringResource(R.string.sched32_unit_min)
        mins < 48 * 60 -> "${(mins + 30) / 60}" to stringResource(R.string.sched32_unit_hour)
        else -> "${(mins + 720) / 1440}" to stringResource(R.string.sched32_unit_day)
    }
}

/**
 * The one job that fires soonest, as a countdown ring: the arc is how much of the wait since its
 * last run has passed. Gilded edge and a soft glow, the page's one lit thing.
 */
@Composable
private fun NextUpCard(next: CronToday.Next, schedule: String, nowMs: Long, onOpen: () -> Unit, onRunNow: (() -> Unit)?) {
    val accent = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val shape = RoundedCornerShape(KeryxRadius.sheet)
    val target = next.sinceMs?.let { since ->
        ((nowMs - since).toFloat() / (next.atMs - since).coerceAtLeast(1L)).coerceIn(0f, 1f)
    } ?: 0f
    val sweep by animateFloatAsState(target, KeryxMotion.glide, label = "next-ring")
    val (num, unit) = countdown(next.atMs, nowMs)
    val source = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = KeryxSpacing.s)
            .keryxPressScale(source, scale = GROUPED_PRESS_SCALE)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.dp, accent.copy(alpha = 0.35f), shape)
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), onClick = onOpen)
            .padding(horizontal = KeryxSpacing.l, vertical = KeryxSpacing.m),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(56.dp)) {
            val track = onSurface.copy(alpha = 0.1f)
            Canvas(Modifier.size(56.dp)) {
                val stroke = 5.dp.toPx()
                val inset = stroke / 2
                val arcSize = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
                drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
                drawArc(accent, -90f, 360f * sweep, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(num, fontSize = KeryxType.title, fontWeight = FontWeight.Bold, color = onSurface, lineHeight = 16.sp)
                Text(unit, fontSize = KeryxType.micro, color = quiet, lineHeight = 12.sp)
            }
        }
        Spacer(Modifier.width(KeryxSpacing.l))
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.sched32_next_up).uppercase(),
                fontSize = KeryxType.micro, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp,
                color = keryxAccentInk(),
            )
            Text(next.job, fontSize = KeryxType.headline, fontWeight = FontWeight.SemiBold, color = onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(clockOf(next.atMs), schedule).filter { it.isNotBlank() }.joinToString(" · "),
                fontSize = KeryxType.body, color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (onRunNow != null) {
            val runLabel = stringResource(R.string.sched32_run_now, next.job)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(onSurface.copy(alpha = 0.08f))
                    .clickable(onClick = onRunNow)
                    .semantics { contentDescription = runLabel },
            ) {
                Icon(KeryxGlyphs.Play, contentDescription = null, tint = onSurface, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** A failing job, one slim line in the bad hue: tap reads what happened, Fix asks the agent. */
@Composable
private fun FailingLine(name: String, onOpen: () -> Unit, onFix: () -> Unit) {
    val bad = KeryxStatus.bad
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = KeryxSpacing.s)
            .clip(RoundedCornerShape(KeryxRadius.field))
            .background(bad.copy(alpha = 0.12f))
            .clickable(onClick = onOpen)
            .heightIn(min = KeryxSpacing.rowMin)
            .padding(start = KeryxSpacing.l, end = KeryxSpacing.xs),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(bad))
        Spacer(Modifier.width(KeryxSpacing.m))
        Text(
            stringResource(R.string.sched32_didnt_finish, name),
            fontSize = KeryxType.bodyLarge, color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        Text(
            stringResource(R.string.sched32_fix),
            fontSize = KeryxType.bodyLarge, fontWeight = FontWeight.SemiBold, color = bad,
            modifier = Modifier
                .clip(RoundedCornerShape(KeryxRadius.field))
                .clickable(onClick = onFix)
                .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.m),
        )
    }
}

/** An unread report you can read without opening it: job and time, headline, first line. */
@Composable
private fun FreshCard(f: CronToday.Fresh, viewModel: ChatViewModel, onOpen: () -> Unit) {
    val digest by rememberRunDigest(viewModel, f.run.id)
    val accent = MaterialTheme.colorScheme.primary
    val edge = if (f.failed) KeryxStatus.bad.copy(alpha = 0.4f) else accent.copy(alpha = 0.22f)
    val shape = RoundedCornerShape(KeryxRadius.card)
    val source = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = KeryxSpacing.s)
            .keryxPressScale(source, scale = GROUPED_PRESS_SCALE)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, edge, shape)
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), onClick = onOpen)
            .padding(horizontal = KeryxSpacing.l, vertical = KeryxSpacing.m),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (f.failed) KeryxStatus.bad else accent))
            Spacer(Modifier.width(KeryxSpacing.s))
            Text(
                f.job, fontSize = KeryxType.caption, fontWeight = FontWeight.SemiBold,
                color = if (f.failed) KeryxStatus.bad else keryxAccentInk(),
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Text(clockOf(f.run.timestamp), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val title = if (f.failed) stringResource(R.string.sched32_didnt_finish_short) else digest?.title ?: f.run.title
        Text(
            title,
            fontSize = KeryxType.titleLarge, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = KeryxSpacing.xs),
        )
        digest?.lead?.takeIf { it.isNotBlank() && it != title }?.let { lead ->
            Text(
                lead,
                fontSize = KeryxType.bodyLarge, lineHeight = 20.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/**
 * One moment of today on the rail: the time, a dot on the line, the job and one line of what
 * happened (or will). The rail is lit up to the next thing still to come, dim after it.
 */
@Composable
private fun TimelineRow(
    item: CronToday.Item,
    first: Boolean,
    last: Boolean,
    past: Boolean,
    isNext: Boolean,
    viewModel: ChatViewModel,
    board: chat.keryx.app.presentation.HubDelegate.CronBoard,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val good = KeryxStatus.good
    val bad = KeryxStatus.bad
    val dim = onSurface.copy(alpha = 0.12f)
    val job = when (item) {
        is CronToday.Item.Ran -> item.job
        is CronToday.Item.Running -> item.job
        is CronToday.Item.Due -> item.job
    }
    val dot = when {
        item is CronToday.Item.Ran && item.failed -> bad
        item is CronToday.Item.Ran -> good
        item is CronToday.Item.Running || isNext -> accent
        else -> onSurface.copy(alpha = 0.3f)
    }
    val sub: String = when (item) {
        is CronToday.Item.Ran -> if (item.failed) stringResource(R.string.sched32_didnt_finish_short)
            else rememberRunDigest(viewModel, item.run.id).value?.title ?: stringResource(R.string.sched32_ran)
        is CronToday.Item.Running -> stringResource(R.string.sched32_running)
        is CronToday.Item.Due -> board.jobsByName[item.job]?.scheduleDisplay?.let { CronHumanize.schedule(it) }.orEmpty()
    }
    val subInk = when {
        item is CronToday.Item.Ran && item.failed -> bad
        item is CronToday.Item.Running || isNext -> keryxAccentInk()
        else -> quiet
    }
    // The rail above this dot is lit when this moment is past or next; below it, only when past.
    val railAbove = if (past || isNext) good.copy(alpha = 0.55f) else dim
    val railBelow = if (past && !isNext) good.copy(alpha = 0.55f) else dim
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(KeryxRadius.field))
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp),
    ) {
        Text(
            if (item is CronToday.Item.Running) "" else clockOf(item.atMs),
            fontSize = KeryxType.body, textAlign = TextAlign.End,
            color = if (isNext) keryxAccentInk() else quiet.copy(alpha = if (past) 0.75f else 1f),
            maxLines = 1,
            modifier = Modifier.width(72.dp),
        )
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .width(32.dp)
                .height(56.dp)
                .drawBehind {
                    val x = size.width / 2
                    val w = 2.dp.toPx()
                    if (!first) drawLine(railAbove, Offset(x, 0f), Offset(x, size.height / 2), w)
                    if (!last) drawLine(railBelow, Offset(x, size.height / 2), Offset(x, size.height), w)
                },
        ) {
            // 3.2 Schedule: the running job's live pulse, ink rings a heartbeat apart.
            if (item is CronToday.Item.Running) Box(Modifier.size(10.dp).inkPulse(active = true, color = accent)) {
                KeryxBreathingDot(color = accent, alive = false, size = 10.dp)
            }
            else Box(
                Modifier
                    .size(12.dp)
                    .then(if (isNext) Modifier.border(1.dp, accent, CircleShape).padding(2.dp) else Modifier)
                    .clip(CircleShape)
                    .background(dot),
            )
        }
        Column(Modifier.weight(1f).padding(start = KeryxSpacing.s, end = KeryxSpacing.m)) {
            Text(
                job, fontSize = KeryxType.title, fontWeight = FontWeight.Medium,
                color = onSurface.copy(alpha = if (past) 0.8f else 1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (sub.isNotBlank()) Text(sub, fontSize = KeryxType.caption, color = subInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The drawer's "New from your jobs" (3.2): unread reports at the top of your chats, each one
 * line of what it said, so a scheduled report reaches you without a trip to Schedule.
 */
@Composable
internal fun DrawerReports(
    viewModel: ChatViewModel,
    runs: List<Pair<String, CronRun>>,
    total: Int,
    onOpenRun: (CronRun) -> Unit,
    onSeeAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    Column(modifier.fillMaxWidth().padding(bottom = KeryxSpacing.s)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            KeryxSectionHeader(
                stringResource(R.string.sched32_from_jobs) + " · " + total,
                modifier = Modifier.weight(1f).padding(start = KeryxSpacing.s),
            )
            Text(
                stringResource(R.string.sched32_see_all),
                fontSize = KeryxType.body, fontWeight = FontWeight.Medium, color = keryxAccentInk(),
                modifier = Modifier
                    .clip(RoundedCornerShape(KeryxRadius.field))
                    .clickable(onClick = onSeeAll)
                    .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.m),
            )
        }
        val shape = RoundedCornerShape(KeryxRadius.card)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .border(1.dp, accent.copy(alpha = 0.22f), shape),
        ) {
            runs.forEachIndexed { i, (job, run) ->
                // Keyed by run, so a row's digest and press state travel with it as new runs land on top.
                key(run.id) {
                    if (i > 0) androidx.compose.material3.HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                        modifier = Modifier.padding(start = KeryxSpacing.m + JOB_FACE + KeryxSpacing.m),
                    )
                    val digest by rememberRunDigest(viewModel, run.id)
                    val tint = RUN_TINTS[CronHumanize.tintIndex(job, RUN_TINTS.size)]
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenRun(run) }
                            .heightIn(min = 60.dp)
                            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
                    ) {
                        JobFace(name = job, tint = tint, status = accent, running = false)
                        Spacer(Modifier.width(KeryxSpacing.m))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    job, fontSize = KeryxType.title, fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                                )
                                Text(clockOf(run.timestamp), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            val line = digest?.let { d -> listOfNotNull(d.title, d.lead).firstOrNull { it.isNotBlank() } }
                            Text(
                                line ?: run.title,
                                fontSize = KeryxType.body,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
