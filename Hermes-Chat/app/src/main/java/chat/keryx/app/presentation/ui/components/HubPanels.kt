package chat.keryx.app.presentation.ui.components

import chat.keryx.app.R
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.repeatOnLifecycle
import chat.keryx.app.data.remote.HermesStreamClient.HubJob
import chat.keryx.app.data.remote.HermesStreamClient.HubMessage
import chat.keryx.app.data.remote.HermesStreamClient.HubSession
import chat.keryx.app.data.remote.HubJson
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.app.presentation.LinkHealth
import kotlinx.coroutines.launch

/** The panel-degradation row every tab shares: stale data stays visible, the error rides on top. */
@Composable
internal fun PanelErrorLine(error: String?) {
    if (error == null) return
    Text(
        "⚠ ${chat.keryx.core.model.FriendlyError.of(error)}",
        fontSize = KeryxType.micro,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
    )
}

@Composable
internal fun PanelLoading() {
    // Makeover: the list's shape while the gateway answers, not a sentence about it.
    KeryxSkeleton(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
}

@Composable
internal fun SectionLabel(text: String) {
    KeryxSectionHeader(text, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
}

@Composable
private fun connStateColor(state: String): Color = when (state) {
    "connected" -> KeryxStatus.good
    "retrying", "connecting" -> KeryxStatus.warn
    "disconnected" -> KeryxStatus.idle
    else -> KeryxStatus.bad
}

// --- Status ------------------------------------------------------------------------------------

@Composable
internal fun StatusTab(
    viewModel: ChatViewModel,
    health: LinkHealth,
    onDismiss: () -> Unit,
    /** The hub's spokes (2.10), laid after the brain and the last turn — what the machine is
     *  doing first, then where to go. Null on a landing with none. */
    spokes: (androidx.compose.foundation.lazy.LazyListScope.() -> Unit)? = null,
) {
    val panel by viewModel.hub.health.collectAsState()
    val models by viewModel.hub.models.collectAsState()
    val console by viewModel.console.ui.collectAsState()
    val caps by viewModel.hub.reasoningCaps.collectAsState()
    val currentRoom by viewModel.currentRoom.collectAsState()
    val accent = MaterialTheme.colorScheme.primary

    LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(
        start = 20.dp, end = 20.dp, bottom = 20.dp)) {
        item { PanelErrorLine(panel.error) }

        // 3.2 Connection: the gateway's health as a heartbeat, ink that draws itself across the
        // page: even while the link is good, quicker while tokens flow, uneven while it is still
        // being checked, a flat still line when it can't be reached. It says its state in words
        // to a screen reader; the header keeps the status line for everyone else.
        item(key = "heartbeat") {
            LinkHeartbeatLine(
                health = health,
                color = linkHealthColor(health),
                modifier = Modifier.fillMaxWidth().padding(top = KeryxSpacing.s).height(28.dp),
            )
        }

        // A phone-launched turn is streaming (a Sessions-tab Resume) — surface it here too.
        if (console.live) {
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .clip(RoundedCornerShape(KeryxRadius.field))
                        .background(accent.copy(alpha = 0.12f))
                        .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
                ) {
                    Text("▶", fontSize = KeryxType.caption, color = accent)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.agent_turn_live, console.prompt.take(60)),
                        fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // The live brain, from the capabilities probe.
        item {
            SectionLabel(stringResource(R.string.agent_section_brain))
            val rows = listOfNotNull(
                caps?.model?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.agent_row_model) to it },
                caps?.let {
                    val level = chat.keryx.core.model.ReasoningEffort.label(it.current, it.labels).ifBlank { "—" }
                    stringResource(R.string.agent_row_reasoning) to
                        if (it.mode == "binary") stringResource(R.string.agent_reasoning_binary, level)
                        else stringResource(R.string.agent_reasoning_scale, level)
                },
                panel.data?.version?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.agent_row_gateway) to "hermes-agent $it" },
                panel.data?.gatewayState?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.agent_row_state) to it },
                panel.data?.takeIf { it.activeAgents > 0 || it.busy }?.let {
                    stringResource(R.string.agent_row_activity) to
                        pluralStringResource(R.plurals.agent_turns_in_flight, it.activeAgents, it.activeAgents)
                },
            )
            if (rows.isEmpty()) {
                Text(
                    if (health == LinkHealth.UNREACHABLE) stringResource(R.string.agent_gateway_unreachable_info)
                    else stringResource(R.string.agent_probing_gateway),
                    fontSize = KeryxType.body, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else rows.forEach { (k, v) ->
                Row(modifier = Modifier.padding(vertical = KeryxSpacing.xs)) {
                    Text(k, fontSize = KeryxType.body, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(86.dp))
                    Text(v, fontSize = KeryxType.body, fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        // The last turn's runtime-footer telemetry (2.1): a living context meter + latency, parsed
        // from the `model · 42% · 22s · ~/dir` line the gateway appends per answer. No footer seen
        // yet (or the knob is off — Controls → Display) → the section simply isn't there.
        item {
            val footer by viewModel.runtimeFooter.collectAsState()
            footer?.let { f ->
                if (f.contextPct != null || f.latency != null) {
                    SectionLabel(stringResource(R.string.agent_section_last_turn))
                    f.contextPct?.let { pct ->
                        Row(verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(vertical = KeryxSpacing.xs)) {
                            Text(stringResource(R.string.agent_row_context), fontSize = KeryxType.body,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(86.dp))
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(8.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(pct.coerceIn(0, 100) / 100f)
                                        .clip(CircleShape)
                                        .background(when {
                                            pct >= 80 -> KeryxStatus.bad
                                            pct >= 50 -> KeryxStatus.warn
                                            else -> KeryxStatus.good
                                        }),
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text("$pct%", fontSize = KeryxType.body, fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    f.latency?.let { lat ->
                        Row(modifier = Modifier.padding(vertical = KeryxSpacing.xs)) {
                            Text(stringResource(R.string.agent_row_latency), fontSize = KeryxType.body,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(86.dp))
                            Text(lat, fontSize = KeryxType.body, fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }

        spokes?.invoke(this)

        // Per-platform adapter states from /health/detailed.
        val platforms = panel.data?.platforms.orEmpty()
        if (platforms.isNotEmpty()) {
            item { SectionLabel(stringResource(R.string.agent_section_platforms)) }
            items(platforms, key = { it.name }) { p ->
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(vertical = KeryxSpacing.xs)) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(connStateColor(p.state)))
                    Spacer(Modifier.width(KeryxSpacing.s))
                    Text(p.name, fontSize = KeryxType.body, color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.width(120.dp))
                    Text(
                        p.state + (p.errorMessage.takeIf { it.isNotBlank() }?.let { " — $it" } ?: ""),
                        fontSize = KeryxType.micro,
                        color = if (p.errorMessage.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.error,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Models the gateway serves (`/v1/models`): its own name plus configured route aliases.
        val modelRows = models.data.orEmpty()
        if (modelRows.isNotEmpty()) {
            item { SectionLabel(stringResource(R.string.agent_section_models)) }
            items(modelRows, key = { "model:" + it.id }) { m ->
                Row(modifier = Modifier.padding(vertical = KeryxSpacing.xs)) {
                    Text(m.id, fontSize = KeryxType.body, fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f))
                    if (m.resolvesTo.isNotBlank() && m.resolvesTo != m.id) {
                        Text("→ ${m.resolvesTo}", fontSize = KeryxType.micro,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        // Quick actions: the session-management commands you reach for most, one tap away.
        item {
            SectionLabel(stringResource(R.string.agent_section_quick_actions))
            val actions = listOf(
                Triple("/status", stringResource(R.string.agent_qa_status_title), stringResource(R.string.agent_qa_status_desc)),
                Triple("/new", stringResource(R.string.agent_qa_new_title), stringResource(R.string.agent_qa_new_desc)),
                Triple("/compress", stringResource(R.string.agent_qa_compress_title), stringResource(R.string.agent_qa_compress_desc)),
                Triple("/handoff", stringResource(R.string.agent_qa_handoff_title), stringResource(R.string.agent_qa_handoff_desc)),
            )
            val haveRoom = currentRoom != null
            actions.forEach { (cmd, title, desc) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(KeryxRadius.field))
                        .clickable(enabled = haveRoom) {
                            viewModel.composer.recordCommandUse(cmd)
                            viewModel.sendMessage(cmd)
                            onDismiss()
                        }
                        .padding(horizontal = KeryxSpacing.s, vertical = KeryxSpacing.m),
                ) {
                    Text(cmd, fontSize = KeryxType.body, fontWeight = FontWeight.SemiBold,
                        color = if (haveRoom) accent else accent.copy(alpha = 0.4f),
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.width(96.dp))
                    Column {
                        Text(title, fontSize = KeryxType.bodyLarge, color = MaterialTheme.colorScheme.onSurface
                            .copy(alpha = if (haveRoom) 1f else 0.45f))
                        Text(desc, fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (!haveRoom) {
                Text(viewModel.lexicon.openOneFirst, fontSize = KeryxType.micro,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp, top = 2.dp))
            }
            Spacer(Modifier.height(KeryxSpacing.m))
            OutlinedButton(onClick = { viewModel.testGatewayLink() }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.agent_test_link))
            }
        }
    }
}

// --- Jobs --------------------------------------------------------------------------------------

@Composable
internal fun JobsTab(viewModel: ChatViewModel) {
    val panel by viewModel.hub.jobs.collectAsState()
    var createOpen by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<HubJob?>(null) }
    var editTarget by remember { mutableStateOf<HubJob?>(null) }

    Column(Modifier.fillMaxSize()) {
        PanelErrorLine(panel.error)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        ) {
            Text(
                stringResource(R.string.agent_jobs_intro),
                fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { createOpen = true }) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.agent_new_job), fontSize = KeryxType.caption)
            }
        }
        val jobs = panel.data
        when {
            jobs == null -> if (panel.error == null) PanelLoading()
            jobs.isEmpty() -> Text(
                stringResource(R.string.agent_jobs_empty),
                fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            )
            else -> LazyColumn(
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 14.dp, end = 14.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(jobs, key = { it.id }) { job ->
                    JobCard(
                        job = job,
                        onToggle = { viewModel.hub.jobAction(job.id, if (job.enabled) "pause" else "resume") },
                        onRunNow = { viewModel.hub.jobAction(job.id, "run") },
                        onDelete = { deleteTarget = job },
                        onEdit = { editTarget = job },
                    )
                }
            }
        }
    }

    // One editor for jobs (2.16): the Runs page's. It replaced the two dialogs that lived here
    // and asked for a raw cron line and a raw `matrix:<room>` string.
    if (createOpen) {
        JobEditorSheet(viewModel = viewModel, job = null, onDismiss = { createOpen = false })
    }
    editTarget?.let { job ->
        JobEditorSheet(viewModel = viewModel, job = job, onDismiss = { editTarget = null })
    }
    deleteTarget?.let { job ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.agent_delete_job_title, job.name), fontSize = KeryxType.titleLarge) },
            text = { Text(stringResource(R.string.agent_delete_job_body),
                fontSize = KeryxType.body) },
            confirmButton = {
                TextButton(onClick = { viewModel.hub.jobDelete(job.id); deleteTarget = null }) {
                    Text(stringResource(R.string.agent_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text(stringResource(R.string.agent_keep)) } },
        )
    }
}

@Composable
private fun JobCard(
    job: HubJob,
    onToggle: () -> Unit,
    onRunNow: () -> Unit,
    onDelete: () -> Unit,
    onEdit: () -> Unit,
) {
    val shape = RoundedCornerShape(KeryxRadius.field)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f), shape)
            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.m),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Tap the job's identity to edit it (PATCH — the 1.20 verb); the icons keep their jobs.
            Column(Modifier.weight(1f).clickable(onClick = onEdit)) {
                Text(job.name, fontSize = KeryxType.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 2)
                Spacer(Modifier.height(KeryxSpacing.xs))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(job.scheduleDisplay, fontSize = KeryxType.micro, fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.tertiary)
                    nextRunEta(job)?.let {
                        Spacer(Modifier.width(8.dp))
                        Text(it, fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            IconButton(onClick = onRunNow) {
                Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.agent_run_now),
                    tint = MaterialTheme.colorScheme.primary)
            }
            Switch(checked = job.enabled, onCheckedChange = { onToggle() })
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.DeleteOutline, contentDescription = stringResource(R.string.agent_delete),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val ok = job.lastStatus == "ok"
            if (!job.lastStatus.isNullOrBlank()) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(
                    if (ok) KeryxStatus.good else KeryxStatus.bad))
                Spacer(Modifier.width(KeryxSpacing.s))
                Text(
                    stringResource(R.string.agent_job_last_run, job.lastStatus.orEmpty()) +
                        (job.lastError?.takeIf { it.isNotBlank() }?.let { " — ${it.take(60)}" } ?: "") +
                        if (job.repeatCompleted > 0) " · " + pluralStringResource(R.plurals.agent_job_runs, job.repeatCompleted, job.repeatCompleted) else "",
                    fontSize = KeryxType.micro,
                    color = if (ok) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.error,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (!job.enabled) {
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.agent_paused), fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** "next in 8h 12m" from the gateway's ISO timestamp; null (hidden) when unparsable or paused. */
@Composable
private fun nextRunEta(job: HubJob): String? {
    if (!job.enabled) return null
    val at = HubJson.isoToMillis(job.nextRunAt) ?: return job.nextRunAt?.take(16)
    val mins = ((at - System.currentTimeMillis()) / 60_000L).toInt()
    return when {
        mins < 0 -> stringResource(R.string.agent_next_due)
        mins < 1 -> stringResource(R.string.agent_next_under_minute)
        mins < 60 -> stringResource(R.string.agent_next_in_m, mins)
        mins < 60 * 24 -> stringResource(R.string.agent_next_in_hm, mins / 60, mins % 60)
        else -> stringResource(R.string.agent_next_in_d, mins / (60 * 24))
    }
}

// --- Sessions ----------------------------------------------------------------------------------

@Composable
internal fun SessionsTab(viewModel: ChatViewModel, closeSpace: () -> Unit = {}) {
    val panel by viewModel.hub.sessions.collectAsState()
    var open by remember { mutableStateOf<HubSession?>(null) }

    open?.let { session ->
        SessionTranscript(
            session = session,
            viewModel = viewModel,
            onBack = { open = null },
            // A fork is made to be continued: the direct door adopts it as a real room; the
            // Matrix door swaps this detail view to it, composer and all.
            onForked = { fork ->
                if (viewModel.transportIsDirect) {
                    viewModel.openSessionById(fork.id, fork.title ?: fork.model)
                    closeSpace()
                } else {
                    open = fork
                }
            },
        )
        return
    }

    var pruneOpen by remember { mutableStateOf(false) }
    if (pruneOpen) {
        SessionPruneDialog(viewModel = viewModel, onDismiss = { pruneOpen = false })
    }

    Column(Modifier.fillMaxSize()) {
        PanelErrorLine(panel.error)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.agent_sessions_intro),
                fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).padding(start = 20.dp, top = 4.dp, bottom = 4.dp),
            )
            // The 1.8 pruner: dry-run preview + count-restating confirm + app-lock gate.
            TextButton(onClick = { pruneOpen = true }) { Text(stringResource(R.string.agent_prune), fontSize = KeryxType.caption) }
        }
        val sessions = panel.data
        when {
            sessions == null -> if (panel.error == null) PanelLoading()
            sessions.isEmpty() -> Text(
                stringResource(R.string.agent_sessions_empty),
                fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            )
            else -> LazyColumn(
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 14.dp, end = 14.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(
                    sessions.sortedByDescending { it.lastActive },
                    key = { it.id },
                ) { s -> SessionCard(s, onClick = { open = s }) }
            }
        }
    }
}

@Composable
private fun SessionCard(s: HubSession, onClick: () -> Unit) {
    val shape = RoundedCornerShape(KeryxRadius.field)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.m),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                s.title?.takeIf { it.isNotBlank() } ?: s.model.ifBlank { s.id },
                fontSize = KeryxType.body, fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                s.source,
                fontSize = KeryxType.micro,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(KeryxRadius.chip))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                    .padding(horizontal = KeryxSpacing.s, vertical = 1.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            listOfNotNull(
                pluralStringResource(R.plurals.agent_session_msgs, s.messageCount, s.messageCount),
                pluralStringResource(R.plurals.agent_session_tools, s.toolCallCount, s.toolCallCount).takeIf { s.toolCallCount > 0 },
                pluralStringResource(R.plurals.agent_session_calls, s.apiCallCount, s.apiCallCount),
                stringResource(R.string.agent_tokens_in_out, compactCount(s.inputTokens), compactCount(s.outputTokens)),
                epochAgo(s.lastActive),
            ).joinToString(" · "),
            fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (s.preview.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(s.preview, fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun SessionTranscript(
    session: HubSession,
    viewModel: ChatViewModel,
    onBack: () -> Unit,
    /** Where to take the user when a fork succeeds; null keeps the old stay-put behavior. */
    onForked: ((HubSession) -> Unit)? = null,
    /** False when the place's own header already holds the way back (Runs, 3.0). */
    backArrow: Boolean = true,
) {
    // 3.0: back steps out of the transcript to the list it was opened from, never past it.
    androidx.activity.compose.BackHandler(onBack = onBack)
    var messages by remember { mutableStateOf<List<HubMessage>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var renameOpen by remember { mutableStateOf(false) }
    var deleteOpen by remember { mutableStateOf(false) }
    var reloads by remember { mutableStateOf(0) }
    val console by viewModel.console.ui.collectAsState()
    // The live-turn panel belongs to THIS transcript only when the streaming turn targets it.
    val liveHere = console.runId == "session:${session.id}" && console.status != "idle"
    LaunchedEffect(session.id, reloads) {
        viewModel.hub.sessionMessages(session.id)
            .onSuccess { messages = it }
            .onFailure { error = it.message }
    }
    // A resumed turn just finished — pull the transcript again so the new exchange shows.
    LaunchedEffect(console.status, liveHere) {
        if (liveHere && console.status == "completed") reloads++
    }

    if (renameOpen) {
        var title by remember { mutableStateOf(session.title.orEmpty()) }
        AlertDialog(
            onDismissRequest = { renameOpen = false },
            title = { Text(stringResource(R.string.agent_rename_session), fontSize = KeryxType.titleLarge) },
            text = {
                OutlinedTextField(
                    value = title, onValueChange = { title = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.agent_title_label)) },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = title.isNotBlank(),
                    onClick = {
                        viewModel.hub.sessionRename(session.id, title.trim())
                        renameOpen = false
                    },
                ) { Text(stringResource(R.string.agent_rename)) }
            },
            dismissButton = { TextButton(onClick = { renameOpen = false }) { Text(stringResource(R.string.mk_cancel)) } },
        )
    }
    if (deleteOpen) {
        AlertDialog(
            onDismissRequest = { deleteOpen = false },
            title = { Text(stringResource(R.string.agent_delete_session_title), fontSize = KeryxType.titleLarge) },
            text = { Text(
                pluralStringResource(R.plurals.agent_delete_session_body, session.messageCount, session.messageCount),
                fontSize = KeryxType.body) },
            confirmButton = {
                TextButton(onClick = {
                    deleteOpen = false
                    viewModel.hub.sessionDelete(session.id) { ok -> if (ok) onBack() }
                }) { Text(stringResource(R.string.agent_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteOpen = false }) { Text(stringResource(R.string.agent_keep)) } },
        )
    }

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = if (backArrow) KeryxSpacing.xs else 20.dp, end = 20.dp)) {
            if (backArrow) IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.agent_back_to_sessions))
            }
            Column {
                Text(session.title?.takeIf { it.isNotBlank() } ?: session.model,
                    fontSize = KeryxType.body, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(session.id, fontSize = KeryxType.micro, fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // The 1.20 verbs: this console can now DO things to a session, not just read it.
        // (Resume is the composer at the bottom — type into the past session directly.)
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 16.dp),
        ) {
            TextButton(onClick = {
                viewModel.hub.sessionFork(session.id) { fork ->
                    if (fork != null) onForked?.invoke(fork)
                }
            }) { Text(stringResource(R.string.agent_fork), fontSize = KeryxType.caption) }
            TextButton(onClick = { renameOpen = true }) { Text(stringResource(R.string.agent_rename), fontSize = KeryxType.caption) }
            TextButton(onClick = { deleteOpen = true }) {
                Text(stringResource(R.string.agent_delete), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.error)
            }
        }
        when {
            error != null -> PanelErrorLine(error)
            messages == null -> PanelLoading()
            else -> LazyColumn(
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 20.dp, end = 20.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(KeryxSpacing.m),
                modifier = Modifier.weight(1f),
            ) {
                items(messages.orEmpty()) { m ->
                    Column {
                        Text(
                            when {
                                m.role == "tool" && m.toolName.isNotBlank() -> "tool · ${m.toolName}"
                                else -> m.role
                            },
                            fontSize = KeryxType.micro, fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            color = when (m.role) {
                                "user" -> MaterialTheme.colorScheme.primary
                                "tool" -> MaterialTheme.colorScheme.tertiary
                                "system" -> MaterialTheme.colorScheme.onSurfaceVariant
                                else -> MaterialTheme.colorScheme.onSurface
                            },
                        )
                        if (m.content.isNotBlank()) {
                            // Prose rows get the real markdown renderer — a cron report or an
                            // agent answer is a formatted document, and showing its raw `**`
                            // was most of what made these transcripts hard to digest. Tool and
                            // system rows stay raw text: their payloads are machine output and
                            // markdown-rendering them would garble more than it helps.
                            if (m.role == "user" || m.role == "assistant") {
                                MessageContent(
                                    content = m.content.trim(),
                                    textColor = MaterialTheme.colorScheme.onSurface,
                                    isAgent = m.role == "assistant",
                                    inlineTools = true,
                                    inlineReasoning = true,
                                )
                            } else {
                                Text(m.content, fontSize = KeryxType.caption, maxLines = 8,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (m.toolCallCount > 0) {
                            Text(pluralStringResource(R.plurals.agent_tool_calls, m.toolCallCount, m.toolCallCount),
                                fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.tertiary)
                        }
                    }
                }
            }
        }

        // Resume, in place: the live turn streams right under the transcript it extends.
        if (liveHere) {
            SessionLiveTurn(viewModel)
        }
        var resumePrompt by remember { mutableStateOf("") }
        Row(
            verticalAlignment = Alignment.Bottom,
            modifier = Modifier.padding(horizontal = KeryxSpacing.gutter, vertical = KeryxSpacing.s),
        ) {
            OutlinedTextField(
                value = resumePrompt,
                onValueChange = { resumePrompt = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text(stringResource(R.string.agent_continue_session), fontSize = KeryxType.body) },
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = KeryxType.body),
                enabled = !console.live,
                maxLines = 4,
            )
            Spacer(Modifier.width(8.dp))
            IconButton(
                enabled = resumePrompt.isNotBlank() && !console.live,
                onClick = {
                    viewModel.console.reset()
                    viewModel.console.setSessionTarget(session)
                    viewModel.console.launch(resumePrompt.trim())
                    resumePrompt = ""
                },
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Send,
                    contentDescription = stringResource(R.string.agent_send_into_session),
                    tint = if (resumePrompt.isNotBlank() && !console.live) MaterialTheme.colorScheme.primary
                           else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                )
            }
        }
    }
}

private fun compactCount(n: Long): String = when {
    n >= 1_000_000 -> "%.1fM".format(n / 1_000_000.0)
    n >= 1_000 -> "%.1fK".format(n / 1_000.0)
    else -> n.toString()
}

@Composable
private fun epochAgo(epochSec: Double): String? {
    if (epochSec <= 0) return null
    val mins = (((System.currentTimeMillis() / 1000L) - epochSec.toLong()) / 60).toInt()
    return when {
        mins < 1 -> stringResource(R.string.agent_just_now)
        mins < 60 -> stringResource(R.string.agent_ago_m, mins)
        mins < 60 * 24 -> stringResource(R.string.agent_ago_h, mins / 60)
        else -> stringResource(R.string.agent_ago_d, mins / (60 * 24))
    }
}

// --- Skills ------------------------------------------------------------------------------------

@Composable
internal fun SkillsTab(viewModel: ChatViewModel) {
    val panel by viewModel.hub.skills.collectAsState()
    val trash by viewModel.hub.skillTrash.collectAsState()
    var filter by remember { mutableStateOf("") }
    // 1.25: the library and its trash are one tab — deleting somewhere you can't see the
    // undo would make "recoverable" a claim rather than an affordance.
    var showTrash by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { viewModel.hub.refreshSkillTrash() }

    Column(Modifier.fillMaxSize()) {
        PanelErrorLine(panel.error)
        val skills = panel.data
        when {
            skills == null -> if (panel.error == null) PanelLoading()
            else -> {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = filter, onValueChange = { filter = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text(pluralStringResource(R.plurals.agent_filter_skills, skills.size, skills.size), fontSize = KeryxType.caption) },
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = KeryxType.body),
                        singleLine = true,
                    )
                    IconButton(onClick = { creating = true }) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = stringResource(R.string.agent_new_skill),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                if (trash.isNotEmpty()) {
                    TextButton(
                        onClick = { showTrash = !showTrash },
                        modifier = Modifier.padding(start = 12.dp),
                    ) {
                        Text(
                            if (showTrash) pluralStringResource(R.plurals.agent_back_to_skills, skills.size, skills.size)
                            else stringResource(R.string.agent_trash_count, trash.size),
                            fontSize = KeryxType.caption,
                        )
                    }
                }
                if (showTrash) {
                    SkillTrashList(trash, viewModel)
                } else {
                    // A to Z (makeover): the gateway's own order is its scan order, which reads as none.
                    val shown = skills.filter {
                        filter.isBlank() || it.name.contains(filter, ignoreCase = true) ||
                            it.description.contains(filter, ignoreCase = true)
                    }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                    LazyColumn(
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(KeryxSpacing.m),
                    ) {
                        // Makeover: how many are on, when the source knows (the dashboard does).
                        if (skills.any { it.enabled != null }) item(key = "skills-on") {
                            Text(
                                stringResource(R.string.agent_skills_on, skills.count { it.enabled != false }, skills.size),
                                fontSize = KeryxType.micro,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        items(shown, key = { it.name }) { s ->
                            val dim by androidx.compose.animation.core.animateFloatAsState(
                                if (s.enabled == false) 0.55f else 1f, KeryxMotion.glide, label = "skillDim",
                            )
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                // Tap opens the Skill Forge (1.8): full SKILL.md, edit, save, delete.
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .graphicsLayer { alpha = dim }
                                        .clickable { viewModel.hub.openSkillForge(s.name) },
                                ) {
                                    Text(s.name, fontSize = KeryxType.body, fontWeight = FontWeight.SemiBold)
                                    if (s.description.isNotBlank()) {
                                        Text(s.description, fontSize = KeryxType.micro,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 3, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                // The lock (3.0): only where the gateway can lock (it sends the flag).
                                // Locked reads in the accent; open is the quiet outline.
                                s.locked?.let { locked ->
                                    androidx.compose.material3.IconToggleButton(
                                        checked = locked,
                                        onCheckedChange = { viewModel.hub.setSkillLocked(s.name, it) },
                                    ) {
                                        Icon(
                                            if (locked) KeryxGlyphs.Lock else KeryxGlyphs.LockOpen,
                                            contentDescription = if (locked) stringResource(R.string.agent_skill_unlock_a11y, s.name)
                                                else stringResource(R.string.agent_skill_lock_a11y, s.name),
                                            tint = if (locked) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                                s.enabled?.let { on ->
                                    Spacer(Modifier.width(KeryxSpacing.m))
                                    Switch(checked = on, onCheckedChange = { viewModel.hub.setSkillEnabled(s.name, it) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (creating) NewSkillDialog(viewModel) { creating = false }
}

/** Trashed skills, newest first. A skill whose name was taken again since can't be restored
 *  onto its old path, so it offers Purge only — the gateway would refuse the restore anyway. */
@Composable
private fun SkillTrashList(
    trash: List<chat.keryx.app.data.remote.HermesStreamClient.TrashedSkill>,
    viewModel: ChatViewModel,
) {
    LazyColumn(
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(KeryxSpacing.m),
    ) {
        items(trash, key = { it.id }) { t ->
            var confirmPurge by remember(t.id) { mutableStateOf(false) }
            Column(Modifier.fillMaxWidth()) {
                Text(t.name, fontSize = KeryxType.body, fontWeight = FontWeight.SemiBold)
                Text(
                    listOfNotNull(t.category, stringResource(R.string.agent_deleted_at, t.deletedAt)).joinToString(" · "),
                    fontSize = KeryxType.micro,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (t.restorable) {
                        TextButton(onClick = { viewModel.hub.skillRestore(t.id, t.name) }) {
                            Text(stringResource(R.string.agent_restore), fontSize = KeryxType.caption)
                        }
                    } else {
                        Text(
                            stringResource(R.string.agent_skill_name_taken),
                            fontSize = KeryxType.micro,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = KeryxSpacing.m),
                        )
                    }
                    TextButton(onClick = { confirmPurge = true }) {
                        Text(stringResource(R.string.agent_purge), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            if (confirmPurge) {
                AlertDialog(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(KeryxRadius.sheet),
                    onDismissRequest = { confirmPurge = false },
                    title = { Text(stringResource(R.string.agent_purge_title, t.name), fontSize = KeryxType.titleLarge) },
                    text = { Text(stringResource(R.string.agent_purge_body), fontSize = KeryxType.body) },
                    confirmButton = {
                        TextButton(onClick = {
                            confirmPurge = false
                            viewModel.hub.skillPurge(t.id, t.name)
                        }) { Text(stringResource(R.string.agent_purge), color = MaterialTheme.colorScheme.error) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmPurge = false }) { Text(stringResource(R.string.agent_keep_it)) }
                    },
                )
            }
        }
    }
}

/** Create a skill from the phone. The body is pre-filled with valid frontmatter because the
 *  gateway rejects anything without it — an empty box would just produce an error on save. */
@Composable
private fun NewSkillDialog(viewModel: ChatViewModel, onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    val slug = name.trim().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
    LaunchedEffect(slug) {
        if (content.isBlank() && slug.isNotBlank()) {
            content = "---\nname: $slug\ndescription: \n---\n\n"
        }
    }

    AlertDialog(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(KeryxRadius.sheet),
        onDismissRequest = { if (!saving) onClose() },
        title = { Text(stringResource(R.string.agent_new_skill), fontSize = KeryxType.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text(stringResource(R.string.agent_name_label), fontSize = KeryxType.caption) },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = KeryxType.body),
                )
                OutlinedTextField(
                    value = content, onValueChange = { content = it },
                    label = { Text("SKILL.md", fontSize = KeryxType.caption) },
                    modifier = Modifier.height(200.dp),
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontSize = KeryxType.caption, fontFamily = FontFamily.Monospace),
                )
                status?.let {
                    Text(it, fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving && slug.isNotBlank() && content.isNotBlank(),
                onClick = {
                    saving = true
                    status = null
                    viewModel.hub.skillCreate(slug, content, null) { ok, message ->
                        saving = false
                        if (ok) onClose() else status = message
                    }
                },
            ) { Text(if (saving) stringResource(R.string.agent_creating) else stringResource(R.string.agent_create)) }
        },
        dismissButton = { TextButton(onClick = onClose, enabled = !saving) { Text(stringResource(R.string.mk_cancel)) } },
    )
}

// --- Tools -------------------------------------------------------------------------------------

@Composable
internal fun ToolsTab(viewModel: ChatViewModel) {
    val panel by viewModel.hub.toolsets.collectAsState()

    Column(Modifier.fillMaxSize()) {
        PanelErrorLine(panel.error)
        val hub = panel.data
        Text(
            if (hub?.canToggle == true) stringResource(R.string.agent_tools_intro_toggle)
            // Legacy gateway: read-only, and only its own (api_server) platform surface exists.
            else stringResource(R.string.agent_tools_intro_readonly),
            fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )
        when {
            hub == null -> if (panel.error == null) PanelLoading()
            else -> LazyColumn(
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 14.dp, end = 14.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(hub.toolsets, key = { it.name }) { t ->
                    val shape = RoundedCornerShape(KeryxRadius.field)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f), shape)
                            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.m),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (!hub.canToggle) {
                                Box(Modifier.size(7.dp).clip(CircleShape).background(
                                    if (t.enabled) KeryxStatus.good
                                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)))
                                Spacer(Modifier.width(KeryxSpacing.s))
                            }
                            Text(t.label.ifBlank { t.name }, fontSize = KeryxType.body,
                                fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            if (!t.configured) {
                                Text(stringResource(R.string.agent_needs_keys), fontSize = KeryxType.micro,

                                    color = MaterialTheme.colorScheme.error)
                            }
                            if (hub.canToggle) {
                                Spacer(Modifier.width(8.dp))
                                Switch(
                                    checked = t.enabled,
                                    onCheckedChange = { viewModel.hub.toolsetToggle(t.name, it) },
                                    // Operator-pinned (config-guard invariants): show state, refuse input.
                                    enabled = !t.locked && !panel.refreshing,
                                )
                            }
                        }
                        if (t.tools.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                t.tools.joinToString(", "),
                                fontSize = KeryxType.micro, fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 4, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
