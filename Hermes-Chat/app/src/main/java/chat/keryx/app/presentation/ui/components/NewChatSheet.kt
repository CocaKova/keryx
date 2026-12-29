package chat.keryx.app.presentation.ui.components

import androidx.compose.ui.res.stringResource
import chat.keryx.app.R
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.app.presentation.ChatViewModel

/**
 * The drawer's one "start a conversation" surface. On Matrix: three compact rows (direct
 * message, new room, join by address) that expand in place — no navigation, no extra chrome.
 * On the direct door a conversation is a gateway session, so the sheet is a single pane: an
 * optional title and Create. Errors render inline; success closes the sheet and the room opens
 * as soon as the list surfaces it (ChatViewModel.openRoomById handles the deferral).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewChatSheet(
    viewModel: ChatViewModel,
    onDismiss: () -> Unit,
    // Fired once, after a conversation was actually made (or joined) — the host uses it to
    // get out of the way (close the drawer) so the new room is what you land on. A cancel
    // is only [onDismiss].
    onCreated: () -> Unit = {},
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // Which row is expanded: "dm", "room", "join" (one at a time keeps the sheet short).
    var expanded by rememberSaveable { mutableStateOf("dm") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun done(err: String?) {
        busy = false
        error = err
        if (err == null) { onDismiss(); onCreated() }
    }

    KeryxSheet(onDismiss = onDismiss, title = if (viewModel.transportIsDirect) stringResource(R.string.chat_new_session) else stringResource(R.string.chat_new_conversation), sheetState = sheetState) {
        Column(Modifier.padding(horizontal = KeryxSpacing.gutter).padding(bottom = 28.dp)) {
            Spacer(Modifier.height(4.dp))

            if (viewModel.transportIsDirect) {
                var title by rememberSaveable { mutableStateOf("") }
                var temporary by rememberSaveable { mutableStateOf(false) }
                // Who the session runs as (2.17.3). Starts on the agent of the session you came
                // from, so "another one of these" is the default; the launch profile is "".
                var agentName by rememberSaveable {
                    mutableStateOf(viewModel.bots.agentOf(viewModel.currentRoom.value?.id)?.name.orEmpty())
                }
                androidx.compose.runtime.LaunchedEffect(Unit) { viewModel.bots.refresh() }
                val roster by viewModel.bots.roster.collectAsState()
                val agents = roster.data?.bots.orEmpty()
                    .filter { !it.hidden || it.name == agentName }
                    .sortedByDescending { it.isDefault }
                Text(
                    stringResource(R.string.chat_new_session_body),
                    fontSize = KeryxType.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(KeryxSpacing.s))
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    placeholder = { Text(stringResource(R.string.chat_title_optional)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(KeryxRadius.field),
                )
                if (agents.size > 1) {
                    Spacer(Modifier.height(KeryxSpacing.s))
                    Text(stringResource(R.string.chat_agent), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(KeryxSpacing.s),
                    ) {
                        agents.forEach { bot ->
                            val key = if (bot.isDefault) "" else bot.name
                            AgentPill(bot = bot, selected = key == agentName) { agentName = key }
                        }
                    }
                }
                Spacer(Modifier.height(KeryxSpacing.s))
                // Temporary: a scratch conversation that owes the roster nothing. It behaves
                // like any session while the app lives; the next cold start deletes it from
                // the gateway (the drawer marks it with the hourglass meanwhile).
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { temporary = !temporary }
                        .padding(vertical = KeryxSpacing.s),
                ) {
                    Icon(
                        Icons.Default.HourglassEmpty,
                        contentDescription = null,
                        tint = if (temporary) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.chat_temporary),
                            fontSize = KeryxType.body,
                            fontWeight = FontWeight.Medium,
                            color = if (temporary) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            stringResource(R.string.chat_temporary_body),
                            fontSize = KeryxType.micro,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    androidx.compose.material3.Switch(checked = temporary, onCheckedChange = { temporary = it })
                }
                SheetActionRow(busy = busy, enabled = true, label = stringResource(R.string.chat_create)) {
                    busy = true; error = null
                    // Picked by name, so a roster that has not landed yet still creates on it.
                    val agent = agentName.takeIf { it.isNotBlank() }?.let { n ->
                        agents.firstOrNull { it.name == n } ?: chat.keryx.core.model.BotProfile(name = n)
                    }
                    viewModel.sessions.createSession(title, temporary, profile = agent, onDone = ::done)
                }
                error?.let {
                    Spacer(Modifier.height(KeryxSpacing.s))
                    Text(stringResource(R.string.chat_error_line, it), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.error)
                }
                return@Column
            }

            NewChatRow(
                icon = Icons.Default.Person,
                title = stringResource(R.string.chat_direct_message),
                subtitle = stringResource(R.string.chat_direct_message_sub),
                open = expanded == "dm",
                onClick = { expanded = "dm"; error = null },
            ) {
                var userId by rememberSaveable { mutableStateOf("") }
                OutlinedTextField(
                    value = userId,
                    onValueChange = { userId = it },
                    placeholder = { Text("@user:server") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(KeryxRadius.field),
                )
                SheetActionRow(busy = busy, enabled = userId.isNotBlank(), label = stringResource(R.string.chat_start)) {
                    busy = true; error = null
                    viewModel.matrixRooms.startDirectMessage(userId.trim(), ::done)
                }
            }

            NewChatRow(
                icon = Icons.Default.Groups,
                title = stringResource(R.string.chat_new_room),
                subtitle = stringResource(R.string.chat_new_room_sub),
                open = expanded == "room",
                onClick = { expanded = "room"; error = null },
            ) {
                var name by rememberSaveable { mutableStateOf("") }
                var invitee by rememberSaveable { mutableStateOf("") }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = { Text(stringResource(R.string.chat_room_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(KeryxRadius.field),
                )
                Spacer(Modifier.height(KeryxSpacing.s))
                OutlinedTextField(
                    value = invitee,
                    onValueChange = { invitee = it },
                    placeholder = { Text(stringResource(R.string.chat_invite_optional)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(KeryxRadius.field),
                )
                SheetActionRow(busy = busy, enabled = name.isNotBlank(), label = stringResource(R.string.chat_create)) {
                    busy = true; error = null
                    viewModel.matrixRooms.createRoom(name.trim(), invitee.trim(), ::done)
                }
            }

            NewChatRow(
                icon = Icons.AutoMirrored.Filled.Login,
                title = stringResource(R.string.chat_join_by_address),
                subtitle = stringResource(R.string.chat_join_sub),
                open = expanded == "join",
                onClick = { expanded = "join"; error = null },
            ) {
                var address by rememberSaveable { mutableStateOf("") }
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    placeholder = { Text("#alias:server") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(KeryxRadius.field),
                )
                SheetActionRow(busy = busy, enabled = address.isNotBlank(), label = stringResource(R.string.chat_join)) {
                    busy = true; error = null
                    viewModel.matrixRooms.joinRoomByAddress(address.trim(), ::done)
                }
            }

            error?.let {
                Spacer(Modifier.height(KeryxSpacing.s))
                Text(stringResource(R.string.chat_error_line, it), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun NewChatRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    open: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                icon, contentDescription = null,
                tint = if (open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column {
                Text(title, fontSize = KeryxType.bodyLarge, fontWeight = FontWeight.Medium)
                Text(subtitle, fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        AnimatedVisibility(visible = open, enter = keryxReveal(), exit = keryxConceal()) {
            Column(Modifier.padding(top = 8.dp, start = 32.dp)) { content() }
        }
    }
}

/** One agent to start the session as: its sigil in its own light, its name. */
@Composable
private fun AgentPill(bot: chat.keryx.core.model.BotProfile, selected: Boolean, onClick: () -> Unit) {
    val light = botLightFor(bot.name, bot.label, bot.isDefault)
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(KeryxRadius.chip)
    val haptics = LocalKeryxHaptics.current
    // The pick sinks under the finger, pops as it is chosen and ticks once (3.2 feel).
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .keryxSelectPop(selected)
            .clip(shape)
            .background(if (selected) light.accent.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
            .border(1.dp, if (selected) light.accent else Color.Transparent, shape)
            .keryxPressable { if (!selected) haptics.commit(); onClick() }
            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
    ) {
        HeraldSigil(light, fontSize = KeryxType.caption)
        Spacer(Modifier.width(KeryxSpacing.xs))
        Text(
            bot.label,
            fontSize = KeryxType.body,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) keryxAccentInk(light.accent) else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}

@Composable
private fun SheetActionRow(busy: Boolean, enabled: Boolean, label: String, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(KeryxSpacing.m))
        }
        TextButton(onClick = onAction, enabled = enabled && !busy) { Text(label) }
    }
}
