package chat.keryx.app.presentation.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import chat.keryx.app.R
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.core.model.CrewMember
import chat.keryx.core.model.Delegation

/**
 * Crew (3.2): every helper out right now, wherever it was sent from — one group per chat, under
 * that chat's agent, each helper a threaded row in its colour with a way to stop it. Above the
 * groups, one switch holds new helpers back on every agent; the running ones finish.
 */
@Composable
fun CrewSpace(
    viewModel: ChatViewModel,
    /** (stored session id, title): open the chat a helper was sent from. */
    onOpenSession: (String, String) -> Unit,
    onClose: () -> Unit,
) {
    val crews by viewModel.crew.crews.collectAsState()
    val botRoster by viewModel.bots.roster.collectAsState()
    val rooms by viewModel.rooms.collectAsState()
    val profiles = botRoster.data?.bots.orEmpty().map { it.name }
    LaunchedEffect(profiles) {
        viewModel.crew.refreshCrews(profiles)
        viewModel.crew.refreshRoster()
    }

    // One group per chat that sent helpers, in the order the crews answered.
    val groups = remember(crews) {
        crews.flatMap { it.active }
            .groupBy { it.ownerSessionId }
            .toList()
    }
    val allPaused = crews.isNotEmpty() && crews.all { it.paused }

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
            if (crews.isNotEmpty()) item(key = "pause") {
                KeryxHubGroup {
                    SettingsSwitchRow(
                        title = stringResource(R.string.h37_crew_pause),
                        subtitle = stringResource(R.string.h37_crew_pause_sub),
                        checked = allPaused,
                        onCheckedChange = { on -> crews.forEach { viewModel.crew.setPaused(it.profile, on) } },
                    )
                }
            }
            if (groups.isEmpty()) {
                item(key = "empty") {
                    Text(
                        stringResource(R.string.h37_crew_empty),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = KeryxType.body,
                        modifier = Modifier.padding(KeryxSpacing.l),
                    )
                }
            }
            groups.forEach { (owner, members) ->
                item(key = "chat:$owner") {
                    val title = rooms.firstOrNull { it.id == owner }?.name?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.h37_crew_untitled)
                    CrewChatGroup(viewModel, owner, title, members, onOpenSession)
                }
            }
        }
    }
}

@Composable
private fun CrewChatGroup(
    viewModel: ChatViewModel,
    owner: String,
    title: String,
    members: List<CrewMember>,
    onOpenSession: (String, String) -> Unit,
) {
    val roster by viewModel.bots.roster.collectAsState()
    val bot = remember(owner, roster) {
        viewModel.bots.agentOf(owner.ifBlank { null }) ?: roster.data?.bots?.firstOrNull { it.isDefault }
    }
    val hues = rememberHelperHues(members.map { it.delegation.key })
    Column(Modifier.fillMaxWidth().padding(top = KeryxSpacing.l)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = KeryxSpacing.rowMin)
                .then(if (owner.isNotBlank()) Modifier.clickable(role = Role.Button) { onOpenSession(owner, title) } else Modifier),
        ) {
            if (bot != null) {
                BotFace(bot = bot, viewModel = viewModel, size = 28.dp, working = true)
                Spacer(Modifier.width(KeryxSpacing.m))
            }
            KeryxSectionHeader(label = title, count = members.size, modifier = Modifier.weight(1f))
        }
        KeryxHubGroup {
            members.forEachIndexed { i, m ->
                if (i > 0) KeryxHubDivider()
                CrewRow(viewModel, m, hues[m.delegation.key])
            }
        }
    }
}

@Composable
private fun CrewRow(viewModel: ChatViewModel, m: CrewMember, hue: Color?) {
    val d: Delegation = m.delegation
    val ink = helperInk(d, hue)
    val role = remember(d.goal) { chat.keryx.app.presentation.tapin.TapIn.roleOf(d.goal) }
    val shownRole = role.ifBlank { stringResource(R.string.agent_sub_this_helper) }
    var confirm by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = KeryxSpacing.rowMin)
            .padding(start = KeryxSpacing.m + if (m.parentId.isNotBlank()) KeryxSpacing.l else 0.dp, end = KeryxSpacing.xs),
    ) {
        // The branch glyph: a short thread with a knot, in the helper's colour.
        Canvas(Modifier.size(22.dp)) {
            val y = size.height / 2
            drawLine(ink.copy(alpha = 0.25f), Offset(0f, 0f), Offset(0f, y), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
            drawLine(ink, Offset(0f, 0f), Offset(0f, y), strokeWidth = 1.5.dp.toPx(), cap = StrokeCap.Round)
            drawLine(ink, Offset(0f, y), Offset(size.width * 0.7f, y), strokeWidth = 1.5.dp.toPx(), cap = StrokeCap.Round)
            if (d.running) drawCircle(ink, 3.dp.toPx(), Offset(size.width * 0.7f, y), style = Stroke(1.5.dp.toPx()))
            else drawCircle(ink, 3.dp.toPx(), Offset(size.width * 0.7f, y))
        }
        Spacer(Modifier.width(KeryxSpacing.l))
        Column(Modifier.weight(1f).padding(vertical = KeryxSpacing.s), verticalArrangement = Arrangement.Center) {
            Text(
                d.goal.ifBlank { stringResource(R.string.chat_delegated_task_lower) },
                fontSize = KeryxType.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = d.activity.ifBlank { d.lastTool }.ifBlank {
                if (d.toolCount > 0) pluralStringResource(R.plurals.h37_steps, d.toolCount, d.toolCount) else ""
            }
            if (sub.isNotBlank()) Text(
                sub,
                fontSize = KeryxType.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (d.running && d.hasGatewayId && m.ownerSessionId.isNotBlank()) {
            TextButton(onClick = { confirm = true }) {
                Text(stringResource(R.string.agent_sub_stop_it), color = MaterialTheme.colorScheme.error, fontSize = KeryxType.caption)
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.agent_sub_stop_title, shownRole)) },
            text = { Text(stringResource(R.string.agent_sub_stop_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    viewModel.turns.stopCrew(m.ownerSessionId, d.key, role.ifBlank { shownRole })
                }) { Text(stringResource(R.string.agent_sub_stop_it)) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.agent_sub_keep_going)) } },
        )
    }
}
