package chat.keryx.app.presentation.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.app.presentation.HermesUpdateDelegate
import chat.keryx.core.model.ChannelText
import chat.keryx.core.model.PluginUpdateStatus
import chat.keryx.core.model.UpdateChannel
import chat.keryx.core.model.UpdateOutcome
import chat.keryx.core.model.UpdatePhase
import chat.keryx.core.model.UpdatePlan
import chat.keryx.core.model.UpdatePlanner
import chat.keryx.core.model.UpdateReceipt
import chat.keryx.core.model.UpdateText
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import chat.keryx.app.R
import kotlinx.coroutines.delay

/**
 * The Update spoke (2.16): is Hermes current, what would change, and the button that updates it
 * — which restarts the gateway the phone is talking to, so the confirm says exactly that.
 *
 * Revived from the 2.4.1 Controls panel (archived as `archive/hub-hermes-update`), keeping what
 * it got right: a count nobody could take reads "unknown", never "up to date"; the operator's
 * own command (and its preflight) wins over a bare `hermes update`; "not run" is not "passed".
 * New here: the dashboard's commit list, its live log, and its receipts, which survive the
 * restart that would otherwise leave the phone guessing how the update went.
 */
@Composable
internal fun UpdateTab(viewModel: ChatViewModel) {
    val board by viewModel.hermesUpdate.board.collectAsState()
    val runView by viewModel.hermesUpdate.run.collectAsState()
    var confirm by remember { mutableStateOf<UpdatePlan?>(null) }
    /** Edge → Stable on a build newer than the release: the stay-or-go-back choice is open. */
    var channelChoice by remember { mutableStateOf(false) }

    // The panel's own loop, on screen only: it reads only while something it started is in
    // flight (an update, a fetch, a preflight), and stops the moment you leave or background.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                if (viewModel.hermesUpdate.needsPoll()) viewModel.hermesUpdate.pollTick()
                delay(POLL_MS)
            }
        }
    }

    val b = board
    Column(Modifier.fillMaxSize()) {
        PanelErrorLine(b?.error)
        if (b == null) {
            PanelLoading()
            return@Column
        }
        val plugin = b.plugin
        val check = b.check
        val plan = UpdatePlanner.plan(plugin, check)
        val behind = UpdatePlanner.behind(plugin, check)
        val now = System.currentTimeMillis()
        LazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Stable / Edge (3.0): only where keryx-stream can switch it; an older plugin hides it.
            b.channel?.let { ch ->
                item(key = "channel") {
                    ChannelCard(ch, busy = b.channelBusy) { to ->
                        when {
                            to == ch.channel -> Unit
                            ChannelText.needsChoice(ch, to) -> channelChoice = true
                            // Stable without the choice: forward-only, so nothing ever moves back.
                            to == "stable" -> viewModel.hermesUpdate.setChannel("stable", stay = true)
                            else -> viewModel.hermesUpdate.setChannel(to, stay = false)
                        }
                    }
                }
            }

            item(key = "here") {
                KeryxCard {
                    Text(
                        stringResource(R.string.settings_update_hermes_version, (check?.currentVersion?.takeIf { it.isNotBlank() } ?: plugin?.version.orEmpty())
                            .ifBlank { stringResource(R.string.settings_update_version_unknown) }),
                        fontSize = KeryxType.title,
                        fontWeight = FontWeight.SemiBold,
                    )
                    plugin?.takeIf { it.head.isNotBlank() }?.let { p ->
                        Text(
                            listOfNotNull(
                                p.headBranch.takeIf { it.isNotBlank() }?.let { stringResource(R.string.settings_update_at_head_branch, p.head, it) }
                                    ?: stringResource(R.string.settings_update_at_head, p.head),
                                if (p.ahead > 0) pluralStringResource(R.plurals.settings_update_ahead, p.ahead, p.ahead) else null,
                            ).joinToString(" · "),
                            fontSize = KeryxType.micro,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    check?.installMethod?.takeIf { it.isNotBlank() }?.let {
                        Text(stringResource(R.string.settings_update_installed_via, it), fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            item(key = "upstream") {
                KeryxCard {
                    Text(
                        UpdatePlanner.behindLine(behind),
                        fontSize = KeryxType.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = when (behind?.count) {
                            0 -> KeryxStatus.good
                            null, -1 -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> KeryxStatus.warn
                        },
                    )
                    if (behind?.fromLocalRefs == true) {
                        Text(
                            UpdateText.ago(behind.checkedAt, now)?.let { stringResource(R.string.settings_update_local_refs_fetched, it) }
                                ?: stringResource(R.string.settings_update_local_refs),
                            fontSize = KeryxType.micro,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (behind?.count == -1) {
                        Text(
                            stringResource(R.string.settings_update_count_unknown),
                            fontSize = KeryxType.micro,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (b.checkedAtMs > 0L && !b.checking) {
                        Text(
                            stringResource(R.string.settings_update_checked_ago, UpdateText.agoMs(b.checkedAtMs, now)),
                            fontSize = KeryxType.micro,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    plugin?.checkError?.takeIf { it.isNotBlank() }?.let {
                        Text(stringResource(R.string.settings_update_fetch_failed, it), fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(enabled = !b.checking, onClick = { viewModel.hermesUpdate.checkNow() }) {
                        Text(if (b.checking) stringResource(R.string.settings_update_checking) else stringResource(R.string.settings_update_check), fontSize = KeryxType.caption)
                    }
                }
            }

            val commits = check?.commits.orEmpty()
            if (commits.isNotEmpty()) {
                item(key = "commits-label") { SectionLabel(stringResource(R.string.settings_update_what_changes)) }
                commits.forEach { c ->
                    item(key = "commit-" + c.sha) {
                        Column(Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.Top) {
                                Text(
                                    c.sha.take(7),
                                    fontSize = KeryxType.micro,
                                    fontFamily = FontFamily.Monospace,
                                    color = keryxAccentInk(),
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(c.summary, fontSize = KeryxType.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Text(
                                listOfNotNull(
                                    c.author.takeIf { it.isNotBlank() },
                                    c.atEpochS.takeIf { it > 0 }?.let { UpdateText.agoMs(it * 1000, now) },
                                ).joinToString(" · "),
                                fontSize = KeryxType.micro,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 56.dp),
                            )
                        }
                    }
                }
                val more = (check?.behind ?: 0) - commits.size
                if (more > 0) item(key = "commits-more") {
                    Text(pluralStringResource(R.plurals.settings_update_more, more, more), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }


            val rv = runView
            item(key = "action") {
                when {
                    rv != null -> RunCard(rv, onDismiss = { viewModel.hermesUpdate.dismissRun() })
                    plan == null -> Text(
                        UpdatePlanner.noPlanReason(plugin, check),
                        fontSize = KeryxType.caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    UpdatePlanner.worthOffering(behind) -> Column {
                        OutlinedButton(onClick = { confirm = plan }) {
                            Text(stringResource(R.string.settings_update_now), fontSize = KeryxType.body, color = KeryxStatus.warn)
                        }
                        Text(
                            stringResource(R.string.settings_update_runs_cmd, plan.command),
                            fontSize = KeryxType.micro,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    else -> Unit
                }
            }

            val receipt = b.receipt?.takeIf { it.isUpdateRun }
            val showingRunReceipt = (rv?.phase as? UpdatePhase.Finished)?.receipt != null
            if (!b.receiptMissing && !showingRunReceipt) {
                item(key = "last") {
                    if (receipt == null) {
                        Text(
                            stringResource(R.string.settings_update_no_receipts),
                            fontSize = KeryxType.micro,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Column {
                            SectionLabel(stringResource(R.string.settings_update_last))
                            ReceiptCard(receipt, now, updating = rv?.phase is UpdatePhase.Working)
                        }
                    }
                }
            }
        }
    }

    confirm?.let { p ->
        val n = landingCount(board)
        AlertDialog(
            shape = RoundedCornerShape(KeryxRadius.sheet),
            onDismissRequest = { confirm = null },
            title = { Text(ChannelText.confirmTitle(board?.check), fontSize = KeryxType.titleLarge) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.settings_update_confirm_cmd, p.command),
                        fontSize = KeryxType.body,
                    )
                    Text(
                        stringResource(R.string.settings_update_confirm_warn),
                        fontSize = KeryxType.body,
                        fontWeight = FontWeight.SemiBold,
                    )
                    n?.let { Text(pluralStringResource(R.plurals.settings_update_will_land, it, it), fontSize = KeryxType.body) }
                }
            },
            confirmButton = {
                TextButton(onClick = { confirm = null; viewModel.hermesUpdate.start(p) }) {
                    Text(stringResource(R.string.settings_update_and_restart), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.settings_update_not_now)) } },
        )
    }

    if (channelChoice) board?.channel?.let { ch ->
        ChannelChoiceSheet(
            stableVersion = ch.stableVersion,
            onStay = { channelChoice = false; viewModel.hermesUpdate.setChannel("stable", stay = true) },
            onGoBack = { channelChoice = false; viewModel.hermesUpdate.setChannel("stable", stay = false) },
            onDismiss = { channelChoice = false },
        )
    }
}

/**
 * Stable or Edge (3.0): which updates this install follows. Two plain choices, the meaning of
 * the one picked, and where the install stands on it. Where updates are managed elsewhere the
 * server's own reason shows instead of a switch.
 */
@Composable
private fun ChannelCard(ch: UpdateChannel, busy: Boolean, onPick: (String) -> Unit) {
    KeryxCard {
        Text(
            stringResource(R.string.settings_update_updates),
            fontSize = KeryxType.micro,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        if (!ch.canSet) {
            Text(ch.message ?: stringResource(R.string.settings_update_managed_outside), fontSize = KeryxType.caption)
            return@KeryxCard
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            ChannelChoice(stringResource(R.string.settings_update_stable), selected = !ch.isEdge, enabled = !busy) { onPick("stable") }
            ChannelChoice(stringResource(R.string.settings_update_edge), selected = ch.isEdge, enabled = !busy) { onPick("main") }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            if (ch.isEdge) ChannelText.EDGE_BLURB else ChannelText.STABLE_BLURB,
            fontSize = KeryxType.caption,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            if (busy) stringResource(R.string.settings_update_switching) else ChannelText.status(ch),
            fontSize = KeryxType.micro,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ChannelChoice(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val follow = stringResource(R.string.settings_update_follow, label)
    Text(
        label,
        fontSize = KeryxType.body,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (selected) contrastColorFor(accent) else keryxAccentInk(),
        modifier = Modifier
            .clip(RoundedCornerShape(KeryxRadius.chip))
            .background(if (selected) accent else accent.copy(alpha = 0.12f))
            .clickable(enabled = enabled && !selected, onClickLabel = follow, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** The one switch with a real choice in it: this build is newer than the stable release. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ChannelChoiceSheet(
    stableVersion: String?,
    onStay: () -> Unit,
    onGoBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    val release = stableVersion?.takeIf { it.isNotBlank() }?.let { "v$it" } ?: stringResource(R.string.settings_update_last_release)
    KeryxSheet(onDismiss = onDismiss, title = stringResource(R.string.settings_update_to_stable)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.settings_update_newer_than, release), fontSize = KeryxType.body)
            KeryxCard(onClick = onStay, tint = MaterialTheme.colorScheme.primary) {
                Text(stringResource(R.string.settings_update_stay), fontSize = KeryxType.body, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.settings_update_stay_sub), fontSize = KeryxType.micro,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            KeryxCard(onClick = onGoBack) {
                Text(stringResource(R.string.settings_update_go_back, release), fontSize = KeryxType.body, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.settings_update_go_back_sub),
                    fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.mk_cancel)) }
            Spacer(Modifier.height(8.dp))
        }
    }
}

private const val POLL_MS = 3_000L

/** A positive known count for the confirm's "N commits will land", else null. */
private fun landingCount(b: HermesUpdateDelegate.Board?): Int? =
    UpdatePlanner.behind(b?.plugin, b?.check)?.count?.takeIf { it > 0 }

@Composable
private fun RunCard(rv: HermesUpdateDelegate.RunView, onDismiss: () -> Unit) {
    val phase = rv.phase
    val tint: Color? = when (phase) {
        is UpdatePhase.Finished -> outcomeColor(phase.outcome)
        UpdatePhase.Silent -> KeryxStatus.warn
        else -> null
    }
    // Once the gateway has gone away and come back, the run is in its last stretch (2.19).
    var sawRestart by remember(rv.run.startedAtMs) { mutableStateOf(false) }
    if (phase is UpdatePhase.Working && phase.restarting) sawRestart = true
    KeryxCard(tint = tint, breathing = phase is UpdatePhase.Working) {
        when (phase) {
            is UpdatePhase.Working -> {
                UpdateStages(
                    stage = when {
                        phase.restarting -> 1
                        sawRestart -> 2
                        else -> 0
                    },
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    if (phase.restarting) stringResource(R.string.settings_update_restarting_title) else stringResource(R.string.settings_update_updating_with, rv.run.plan.command),
                    fontSize = KeryxType.body,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    if (phase.restarting) stringResource(R.string.settings_update_restarting_sub)
                    else stringResource(R.string.settings_update_started, UpdateText.agoMs(rv.run.startedAtMs, System.currentTimeMillis())),
                    fontSize = KeryxType.micro,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LogTail(rv.lines)
            }
            is UpdatePhase.Finished -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (phase.outcome == UpdateOutcome.SUCCESS) {
                        SuccessMark(outcomeColor(phase.outcome))
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(UpdateText.outcomeTitle(phase.outcome), fontSize = KeryxType.body, fontWeight = FontWeight.SemiBold,
                        color = outcomeColor(phase.outcome))
                }
                Text(phase.detail, fontSize = KeryxType.caption)
                phase.receipt?.let { ReceiptLines(it) }
                LogTail(rv.lines)
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_update_done), fontSize = KeryxType.caption) }
            }
            UpdatePhase.Silent -> {
                Text(stringResource(R.string.settings_update_silent), fontSize = KeryxType.body, fontWeight = FontWeight.SemiBold, color = KeryxStatus.warn)
                Text(
                    stringResource(R.string.settings_update_silent_sub),
                    fontSize = KeryxType.caption,
                )
                LogTail(rv.lines)
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_update_dismiss), fontSize = KeryxType.caption) }
            }
        }
    }
}

@Composable
private fun ReceiptCard(r: UpdateReceipt, now: Long, updating: Boolean) {
    val outcome = UpdateText.receiptOutcome(r.outcome)
    // A receipt left at "running" with nothing running now: Hermes never wrote how it ended
    // (it happens when the update restarts the dashboard mid-run). Say that, not "Running".
    val unfinished = r.outcome == "running" && !updating
    val noRecord = stringResource(R.string.settings_update_no_record)
    KeryxCard(tint = outcome?.let { outcomeColor(it) }) {
        Text(
            (outcome?.let { UpdateText.outcomeTitle(it) }
                ?: if (unfinished) noRecord else r.outcome.replaceFirstChar { it.uppercase() }) +
                ((r.finishedAt ?: r.startedAt).let { UpdateText.ago(it, now) }?.let { " · $it" } ?: ""),
            fontSize = KeryxType.body,
            fontWeight = FontWeight.SemiBold,
            color = outcome?.let { outcomeColor(it) } ?: MaterialTheme.colorScheme.onSurface,
        )
        if (r.preSha.isNotBlank() || r.postSha.isNotBlank()) {
            Text(
                r.preSha.take(8) + (r.postSha.take(8).takeIf { it.isNotBlank() }?.let { " → $it" } ?: "") +
                    (r.postVersion.takeIf { it.isNotBlank() }?.let { "  ($it)" } ?: ""),
                fontSize = KeryxType.micro,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ReceiptLines(r)
    }
}

/** What the receipt says went wrong or was left out — the honest small print. */
@Composable
private fun ReceiptLines(r: UpdateReceipt) {
    val context = androidx.compose.ui.platform.LocalContext.current
    (r.failedSteps.map { "✕ $it" } + r.restartProblems.map { "✕ $it" } +
        r.skips.map { "– " + context.getString(R.string.settings_update_skipped, it) })
        .forEach { line ->
            Text(
                line,
                fontSize = KeryxType.micro,
                color = if (line.startsWith("✕")) KeryxStatus.bad else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
}

/**
 * Where an update is (2.19): three steps, the current one lit and pulsing, the ones behind it
 * checked, with a sweeping bar under them. An update through the operator's wrapper sends no
 * log to the phone, so this is the whole picture — the gateway going away IS step two.
 */
@Composable
private fun UpdateStages(stage: Int) {
    val reduced by rememberReducedMotion()
    val labels = listOf(
        stringResource(R.string.settings_update_stage_installing),
        stringResource(R.string.settings_update_stage_restarting),
        stringResource(R.string.settings_update_stage_back),
    )
    val accent = MaterialTheme.colorScheme.primary
    val pulse = breathingAlpha(active = true, low = 0.35f, periodMillis = 1200)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        labels.forEachIndexed { i, label ->
            val done = i < stage
            val current = i == stage
            val dot by androidx.compose.animation.animateColorAsState(
                when {
                    done -> KeryxStatus.good
                    current -> accent
                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                },
                label = "stageDot",
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer { alpha = if (current) pulse else 1f }
                        .clip(CircleShape)
                        .background(dot),
                ) {
                    if (done) {
                        Icon(
                            KeryxGlyphs.Check, contentDescription = null,
                            tint = contrastColorFor(KeryxStatus.good), modifier = Modifier.size(12.dp),
                        )
                    }
                }
                Spacer(Modifier.width(5.dp))
                Text(
                    label,
                    fontSize = KeryxType.micro,
                    fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (current || done) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (i < labels.lastIndex) {
                androidx.compose.foundation.layout.Box(
                    Modifier
                        .weight(1f)
                        .padding(horizontal = 6.dp)
                        .height(1.5.dp)
                        .background(if (done) KeryxStatus.good else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f)),
                )
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    if (reduced) {
        androidx.compose.material3.LinearProgressIndicator(
            progress = { (stage + 0.5f) / labels.size },
            color = accent,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(2.dp)),
        )
    } else {
        androidx.compose.material3.LinearProgressIndicator(
            color = accent,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(2.dp)),
        )
    }
}

/** The finished update's check: it springs in once, then sits still. */
@Composable
private fun SuccessMark(color: Color) {
    val reduced by rememberReducedMotion()
    val scale = remember { androidx.compose.animation.core.Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!reduced) scale.animateTo(
            1f,
            androidx.compose.animation.core.spring(dampingRatio = 0.45f, stiffness = 380f),
        )
    }
    androidx.compose.foundation.layout.Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(24.dp)
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .clip(CircleShape)
            .background(color),
    ) {
        Icon(KeryxGlyphs.Check, contentDescription = stringResource(R.string.settings_update_updated), tint = contrastColorFor(color), modifier = Modifier.size(15.dp))
    }
}

@Composable
private fun LogTail(lines: List<String>) {
    val tail = lines.filter { it.isNotBlank() }.takeLast(12)
    if (tail.isEmpty()) return
    Text(
        tail.joinToString("\n"),
        fontSize = KeryxType.micro,
        fontFamily = FontFamily.Monospace,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp),
    )
}

@Composable
private fun outcomeColor(o: UpdateOutcome): Color = when (o) {
    UpdateOutcome.SUCCESS -> KeryxStatus.good
    UpdateOutcome.PARTIAL, UpdateOutcome.ROLLED_BACK, UpdateOutcome.UNVERIFIED -> KeryxStatus.warn
    UpdateOutcome.FAILED, UpdateOutcome.REFUSED -> KeryxStatus.bad
}

/** The spoke row's second line. */
@Composable
internal fun updateSubtitle(viewModel: ChatViewModel): String {
    val board by viewModel.hermesUpdate.board.collectAsState()
    val run by viewModel.hermesUpdate.run.collectAsState()
    val p = run?.phase
    if (p is UpdatePhase.Working) return if (p.restarting) stringResource(R.string.settings_update_sub_restarting) else stringResource(R.string.settings_update_sub_updating)
    val b = board ?: return stringResource(R.string.settings_update_sub_unknown)
    val version = b.check?.currentVersion?.takeIf { it.isNotBlank() } ?: b.plugin?.version.orEmpty()
    val behind = UpdatePlanner.behind(b.plugin, b.check)
    val count = when (val n = behind?.count) {
        null -> null
        -1 -> behind?.version?.takeIf { it.isNotBlank() }
            ?.let { stringResource(R.string.settings_update_sub_release_available, it) }
            ?: stringResource(R.string.settings_update_sub_behind_unknown)
        0 -> stringResource(R.string.settings_update_sub_current)
        else -> (n ?: 0).let { pluralStringResource(R.plurals.settings_update_sub_behind, it, it) }
    }
    return listOfNotNull(version.takeIf { it.isNotBlank() }, count).joinToString(" · ").ifBlank { stringResource(R.string.settings_update_sub_unknown) }
}
