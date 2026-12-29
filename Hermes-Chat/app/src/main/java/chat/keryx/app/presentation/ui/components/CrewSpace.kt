package chat.keryx.app.presentation.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import chat.keryx.app.R
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.core.model.CrewBoard
import chat.keryx.core.model.CrewGroup
import chat.keryx.core.model.CrewNode
import chat.keryx.core.model.CrewStanding
import chat.keryx.core.model.ToolGrammar
import kotlinx.coroutines.delay

/**
 * Crew (3.2, second look): how many helpers there are and how they stand, then one
 * short row each under the chat it all started from. A helper that sent helpers of its own holds
 * them folded; a finished one stays, and a tap reads what it found. The two switches that act on
 * everybody sit at the end, out of the way of reading.
 */
@Composable
fun CrewSpace(
    viewModel: ChatViewModel,
    /** (stored session id, title): open the chat a helper was sent from. */
    onOpenSession: (String, String) -> Unit,
    onClose: () -> Unit,
) {
    val crews by viewModel.crew.crews.collectAsState()
    val seen by viewModel.crew.seen.collectAsState()
    val botRoster by viewModel.bots.roster.collectAsState()
    val rooms by viewModel.rooms.collectAsState()
    val profiles = botRoster.data?.bots.orEmpty().map { it.name }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(profiles, owner) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.crew.refreshRoster()
            while (true) {
                now = System.currentTimeMillis()
                viewModel.crew.refreshCrews(profiles)
                delay(CREW_LOOK_MS)
            }
        }
    }
    val groups = remember(seen) { CrewBoard.groups(seen) }
    val everyone = remember(groups) { groups.flatMap { it.all() } }
    val anyOut = everyone.any { it.seen.flying }
    val allPaused = crews.isNotEmpty() && crews.all { it.paused }
    var full by remember { mutableStateOf<CrewNode?>(null) }

    KeryxSpace(
        title = stringResource(R.string.h37_crew).uppercase(),
        onClose = onClose,
        standalone = false,
    ) {
        LazyColumn(
            modifier = Modifier.weight(1f).keryxEdgeFade(bottom = KeryxSpacing.l),
            contentPadding = PaddingValues(
                start = KeryxSpacing.gutter, end = KeryxSpacing.gutter,
                top = KeryxSpacing.xs, bottom = KeryxSpacing.xl,
            ),
        ) {
            if (everyone.isEmpty()) item(key = "empty") {
                Text(
                    stringResource(R.string.h37_crew_empty),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = KeryxType.body,
                    modifier = Modifier.padding(KeryxSpacing.l),
                )
            } else item(key = "count") { CrewCount(everyone) }
            groups.forEach { g ->
                item(key = "chat:${g.rootSessionId}") {
                    val title = rooms.firstOrNull { it.id == g.rootSessionId }?.name?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.h37_crew_untitled)
                    CrewChatGroup(viewModel, g, title, now, onOpenSession, onOpenFull = { full = it })
                }
            }
            if (crews.isNotEmpty()) item(key = "all") {
                Column(Modifier.padding(top = KeryxSpacing.m)) {
                    KeryxHubGroup {
                        Column(Modifier.padding(horizontal = KeryxSpacing.m)) {
                            SettingsSwitchRow(
                                title = stringResource(R.string.h37_crew_pause),
                                subtitle = stringResource(R.string.h37_crew_pause_sub),
                                checked = allPaused,
                                onCheckedChange = { on -> crews.forEach { viewModel.crew.setPaused(it.profile, on) } },
                            )
                        }
                        if (anyOut) {
                            KeryxHubDivider()
                            StopAllRow { viewModel.crew.stopAll() }
                        }
                    }
                }
            }
        }
    }

    full?.let { node ->
        val root = CrewBoard.rootOf(node.seen, seen)
        val answer = viewModel.crew.answers.collectAsState().value[node.id]?.text.orEmpty()
        SubagentSessionSheet(
            run = node.seen.member.delegation.copy(
                state = if (node.standing == CrewStanding.STOPPED) chat.keryx.core.model.DelegationState.INTERRUPTED
                    else chat.keryx.core.model.DelegationState.DONE,
                summary = answer,
                durationSeconds = node.seen.ranMs?.let { it / 1000.0 },
            ),
            fetch = { id -> viewModel.hub.sessionMessages(id) },
            onDismiss = { full = null },
            crew = viewModel.turns.crewControls(root),
            resolveChild = { d -> viewModel.crew.childSessionOf(root, d.key) },
        )
    }
}

/** While the page is on screen. One small read per agent. */
private const val CREW_LOOK_MS = 5_000L

/** "9 helpers", how they stand, and one short bar each. */
@Composable
private fun CrewCount(all: List<CrewNode>) {
    val working = all.count { it.standing == CrewStanding.WORKING }
    val waiting = all.count { it.standing == CrewStanding.WAITING }
    val done = all.size - working - waiting
    val work = keryxAccentInk()
    val good = KeryxStatus.good
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val parts = buildList {
        if (working > 0) add(stringResource(R.string.h37_crew_working, working) to work)
        if (waiting > 0) add(stringResource(R.string.h37_crew_waiting, waiting) to quiet)
        if (done > 0) add(stringResource(R.string.h37_done, done) to good)
    }
    Column(Modifier.fillMaxWidth().padding(start = KeryxSpacing.xs, end = KeryxSpacing.xs, top = KeryxSpacing.s)) {
        Text(
            pluralStringResource(R.plurals.h37_helpers, all.size, all.size),
            fontSize = KeryxType.display,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            buildAnnotatedString {
                parts.forEachIndexed { i, (word, ink) ->
                    if (i > 0) withStyle(SpanStyle(color = quiet)) { append(" · ") }
                    withStyle(SpanStyle(color = ink)) { append(word) }
                }
            },
            fontSize = KeryxType.bodyLarge,
            modifier = Modifier.padding(top = KeryxSpacing.xs),
        )
        val idle = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        // The words above already say it.
        Canvas(Modifier.fillMaxWidth().padding(top = KeryxSpacing.m).height(KeryxSpacing.xs).clearAndSetSemantics {}) {
            val gap = KeryxSpacing.xs.toPx()
            val w = ((size.width - gap * (all.size - 1)) / all.size).coerceAtLeast(1f)
            repeat(all.size) { i ->
                val ink = when { i < working -> work; i < working + waiting -> idle; else -> good }
                val x = i * (w + gap)
                drawRoundRect(ink, Offset(if (rtl) size.width - x - w else x, 0f), Size(w, size.height), CornerRadius(size.height / 2))
            }
        }
    }
}

@Composable
private fun CrewChatGroup(
    viewModel: ChatViewModel,
    group: CrewGroup,
    title: String,
    now: Long,
    onOpenSession: (String, String) -> Unit,
    onOpenFull: (CrewNode) -> Unit,
) {
    val root = group.rootSessionId
    val flying = group.all().any { it.seen.flying }
    Column(Modifier.fillMaxWidth().padding(top = KeryxSpacing.m)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = KeryxSpacing.rowMin)
                .then(if (root.isNotBlank()) Modifier.clickable(role = Role.Button) { onOpenSession(root, title) } else Modifier)
                .padding(horizontal = KeryxSpacing.xs),
        ) {
            KeryxSectionHeader(label = title, modifier = Modifier.weight(1f))
            if (flying && group.startedAtMs in 1 until now) Text(
                minutes(now - group.startedAtMs),
                fontSize = KeryxType.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = KeryxSpacing.m),
            )
        }
        KeryxHubGroup {
            group.rows.forEachIndexed { i, n ->
                if (i > 0) KeryxHubDivider()
                CrewRow(viewModel, n, 0, onOpenFull)
            }
        }
    }
}

@Composable
private fun minutes(ms: Long): String = stringResource(R.string.chat_age_minutes, (ms / 60_000L).toInt().coerceAtLeast(1))

/** A row, and under it, once opened: the helpers it sent, or what it found. */
@Composable
private fun CrewRow(viewModel: ChatViewModel, n: CrewNode, depth: Int, onOpenFull: (CrewNode) -> Unit) {
    val answers by viewModel.crew.answers.collectAsState()
    val d = n.seen.member.delegation
    val landed = !n.seen.flying
    val holds = n.children.isNotEmpty()
    var open by rememberSaveable(n.id) { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    // Read as soon as it lands: the row's own line is the start of the answer. Opening the row
    // asks again if that failed.
    LaunchedEffect(n.id, landed, open) {
        if (landed) viewModel.crew.readAnswer(n.id) { id, profile -> viewModel.hub.sessionMessages(id, profile) }
    }
    val answer = answers[n.id]
    val name = n.name.ifBlank { stringResource(R.string.agent_sub_delegated_task) }
    val unfolds = holds || landed
    val inset = KeryxSpacing.xl * depth
    val ground = if (depth > 0) Modifier.background(MaterialTheme.colorScheme.background.copy(alpha = 0.35f)) else Modifier
    val foldWord = if (holds) pluralStringResource(R.plurals.h37_helpers, n.children.size, n.children.size) else stringResource(R.string.h37_crew_read)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .then(ground)
            .heightIn(min = KeryxSpacing.rowMin)
            .then(
                if (unfolds) Modifier.clickable(role = Role.Button, onClickLabel = foldWord) { open = !open } else Modifier,
            )
            .padding(start = KeryxSpacing.m + inset, end = KeryxSpacing.xs),
    ) {
        StandingMark(n.standing)
        Spacer(Modifier.width(KeryxSpacing.m))
        Column(Modifier.weight(1f).padding(vertical = KeryxSpacing.s), verticalArrangement = Arrangement.Center) {
            Text(
                name,
                fontSize = KeryxType.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                // One line each, as a list should be; at large text sizes one line holds too little.
                maxLines = if (LocalDensity.current.fontScale > 1.3f) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                underline(n, answer?.text),
                fontSize = KeryxType.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // A fold's own Stop waits until it is opened, so a closed row is only a row.
        if (!landed && d.hasGatewayId && !n.seen.stopped && (!holds || open)) TextButton(onClick = { confirm = true }) {
            Text(stringResource(R.string.chat_stop), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = KeryxType.body)
        }
        if (unfolds) {
            val quiet = MaterialTheme.colorScheme.onSurfaceVariant
            val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            Row(Modifier.padding(horizontal = KeryxSpacing.m).clearAndSetSemantics {}, verticalAlignment = Alignment.CenterVertically) {
                val word = if (holds) n.children.size.toString() else if (open) "" else stringResource(R.string.h37_crew_read)
                Text(word, fontSize = KeryxType.body, color = quiet)
                Spacer(Modifier.width(KeryxSpacing.s))
                Text("›", fontSize = KeryxType.title, color = quiet, modifier = Modifier.rotate(if (!open) 0f else if (rtl) -90f else 90f))
            }
        }
    }
    AnimatedVisibility(visible = open && unfolds, enter = keryxReveal(), exit = keryxConceal()) {
        Column(Modifier.fillMaxWidth()) {
            n.children.forEach { c ->
                KeryxHubDivider()
                CrewRow(viewModel, c, (depth + 1).coerceAtMost(3), onOpenFull)
            }
            if (landed) Column(
                Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.35f))
                    .padding(start = KeryxSpacing.m + inset + MARK + KeryxSpacing.m, end = KeryxSpacing.m, top = KeryxSpacing.m, bottom = KeryxSpacing.xs),
            ) {
                when {
                    answer?.error != null -> Text(stringResource(R.string.agent_sub_open_failed, answer.error), fontSize = KeryxType.body, color = MaterialTheme.colorScheme.error)
                    answer == null || answer.reading -> Text(stringResource(R.string.agent_sub_opening), fontSize = KeryxType.body, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    answer.text.isBlank() -> Text(stringResource(R.string.h37_crew_no_answer), fontSize = KeryxType.body, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> MessageContent(content = answer.text, textColor = MaterialTheme.colorScheme.onSurface)
                }
                Text(
                    stringResource(R.string.h37_crew_open_chat),
                    fontSize = KeryxType.body,
                    fontWeight = FontWeight.Medium,
                    color = keryxAccentInk(),
                    modifier = Modifier
                        .clickable(role = Role.Button) { onOpenFull(n) }
                        .heightIn(min = KeryxSpacing.rowMin)
                        .padding(vertical = KeryxSpacing.m),
                )
            }
        }
    }
    if (confirm) CrewConfirm(
        title = stringResource(R.string.agent_sub_stop_title, name),
        body = stringResource(R.string.agent_sub_stop_body),
        yes = stringResource(R.string.agent_sub_stop_it),
        onDismiss = { confirm = false },
    ) { viewModel.crew.stop(n.id) { root, id, onStopped -> viewModel.turns.stopCrew(root, id, name, onStopped) } }
}

private val MARK = 12.dp

/** Working: a full dot. Waiting: a broken ring. Done: a tick. Stopped: a bar. */
@Composable
private fun StandingMark(standing: CrewStanding) {
    val work = keryxAccentInk()
    val good = KeryxStatus.good
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val word = when (standing) {
        CrewStanding.WORKING -> stringResource(R.string.h37_crew_working, 1)
        CrewStanding.WAITING -> stringResource(R.string.h37_crew_waiting, 1)
        CrewStanding.DONE -> stringResource(R.string.agent_done)
        CrewStanding.STOPPED -> stringResource(R.string.app_stopped)
    }
    Canvas(Modifier.size(MARK).semantics { stateDescription = word }) {
        val w = 2.dp.toPx()
        when (standing) {
            CrewStanding.WORKING -> drawCircle(work, size.minDimension / 2 - 1.dp.toPx())
            CrewStanding.WAITING -> drawCircle(
                quiet, size.minDimension / 2 - w / 2,
                style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(w * 1.6f, w * 1.2f))),
            )
            CrewStanding.DONE -> {
                val a = Offset(size.width * 0.08f, size.height * 0.55f)
                val b = Offset(size.width * 0.38f, size.height * 0.85f)
                drawLine(good, a, b, w, StrokeCap.Round)
                drawLine(good, b, Offset(size.width * 0.95f, size.height * 0.18f), w, StrokeCap.Round)
            }
            CrewStanding.STOPPED -> drawLine(quiet, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), w, StrokeCap.Round)
        }
    }
}

/** The line under a name: what it is doing, what it waits for, or how it ended. */
@Composable
private fun underline(n: CrewNode, answer: String?): String {
    val d = n.seen.member.delegation
    return when (n.standing) {
        CrewStanding.WAITING -> stringResource(R.string.h37_crew_waits)
        CrewStanding.WORKING -> listOfNotNull(
            d.lastTool.takeIf { it.isNotBlank() }?.let { ToolGrammar.title(it, "", running = true) },
            d.toolCount.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.h37_steps, it, it) },
        ).joinToString(" · ").ifBlank { stringResource(R.string.agent_sub_running) }
        CrewStanding.STOPPED -> stringResource(R.string.app_stopped)
        CrewStanding.DONE -> listOfNotNull(
            n.seen.ranMs?.let { stringResource(R.string.h37_crew_done_in, minutes(it)) } ?: stringResource(R.string.agent_done),
            answer?.let(::gist)?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
    }
}

/** The answer's first line of words, without its markdown. */
private fun gist(answer: String): String =
    answer.lineSequence().map { it.trim().trimStart('#', '*', '-', '>', '|', ' ').replace("**", "").replace("`", "").trimEnd('*', ':') }
        .firstOrNull { line -> line.any { it.isLetter() } }.orEmpty().take(120)

@Composable
private fun StopAllRow(onStop: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = KeryxSpacing.rowMin)
            .clickable(role = Role.Button) { confirm = true }
            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
    ) {
        Column {
            Text(stringResource(R.string.h37_crew_stop_all), fontSize = KeryxType.bodyLarge, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.error)
            Text(stringResource(R.string.h37_crew_stop_all_sub), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (confirm) CrewConfirm(
        title = stringResource(R.string.h37_crew_stop_all_title),
        body = stringResource(R.string.h37_crew_stop_all_body),
        yes = stringResource(R.string.h37_crew_stop_all),
        onDismiss = { confirm = false },
        onYes = onStop,
    )
}

@Composable
private fun CrewConfirm(title: String, body: String, yes: String, onDismiss: () -> Unit, onYes: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = { onDismiss(); onYes() }) { Text(yes, color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.agent_sub_keep_going), color = keryxAccentInk()) } },
    )
}
