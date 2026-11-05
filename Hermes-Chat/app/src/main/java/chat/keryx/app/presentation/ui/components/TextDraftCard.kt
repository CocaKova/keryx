package chat.keryx.app.presentation.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import chat.keryx.app.R
import chat.keryx.app.texts.TextsCoordinator
import chat.keryx.core.model.TextRules
import kotlinx.coroutines.delay

/**
 * A text the agent wants to send (3.1), above the composer like an approval: who it goes to
 * (a choice when the name matched several numbers), a warning for a number that isn't a saved
 * contact or is a short code, the exact words in a field the user can change, then Send or
 * Don't send. Nothing leaves the phone without the Send tap. The time left is shown so a
 * draft that is about to lapse isn't a surprise.
 */
@Composable
fun TextDraftCard(draft: TextsCoordinator.Draft, texts: TextsCoordinator) {
    val sending by texts.sending.collectAsState()
    val busy = draft.callId in sending
    var body by rememberSaveable(draft.callId) { mutableStateOf(draft.call.body) }
    var choice by rememberSaveable(draft.callId) { mutableIntStateOf(0) }
    // A stale chat reply drops out of the choices: keep the index in range.
    if (choice >= draft.choices.size) choice = 0
    var error by remember(draft.callId) { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(draft.callId) { while (true) { delay(15_000); now = System.currentTimeMillis() } }
    val to = draft.choices.getOrElse(choice) { draft.choices.first() }
    val caution = TextRules.caution(to.number, to.saved)
    val accent = MaterialTheme.colorScheme.primary
    val haptics = LocalKeryxHaptics.current
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(KeryxRadius.chip))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = AskCardFloor.ALPHA))
            .background(accent.copy(alpha = 0.06f))
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(KeryxRadius.chip))
            .padding(12.dp),
    ) {
        Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive }) {
            KeryxSectionHeader(stringResource(R.string.texts_card_title))
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.texts_card_to, to.display),
                fontSize = KeryxType.title, fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                listOfNotNull(to.number.takeIf { to.name != null && it.isNotBlank() }, to.label).joinToString(" · "),
                fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Which way it goes, before the tap: a reply in the texting app's chat (RCS when that
            // chat is RCS), or a plain SMS from Keryx.
            Text(
                stringResource(if (to.viaChat) R.string.texts_card_via_chat else R.string.texts_card_via_sms),
                fontSize = KeryxType.caption, color = accent,
            )
        }
        if (draft.choices.size > 1) {
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                draft.choices.forEachIndexed { i, r ->
                    val sel = i == choice
                    Text(
                        (listOfNotNull(r.name, r.label).joinToString(" · ").ifBlank { r.number } + " · " +
                            stringResource(if (r.viaChat) R.string.texts_card_chip_chat else R.string.texts_card_chip_sms)),
                        fontSize = KeryxType.caption,
                        color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .padding(bottom = 6.dp)
                            .clip(RoundedCornerShape(KeryxRadius.chip))
                            .background(if (sel) accent else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .clickable(enabled = !busy, role = Role.RadioButton) { choice = i }
                            .semantics { selected = sel }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }
        caution?.let {
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(if (it == TextRules.Caution.SHORT_CODE) R.string.texts_card_short_code else R.string.texts_card_not_contact),
                fontSize = KeryxType.caption, color = KeryxStatus.warn,
            )
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = body, onValueChange = { body = it.take(TextRules.BODY_MAX); error = null },
            enabled = !busy,
            minLines = 2, maxLines = 6,
            label = { Text(stringResource(R.string.texts_card_message)) },
            supportingText = {
                val mins = ((draft.expiresAt - now) / 60_000L).coerceAtLeast(0) + 1
                Text(
                    if (body.trim() != draft.call.body) stringResource(R.string.texts_card_edited)
                    else stringResource(R.string.texts_card_expires, mins.toInt()),
                    fontSize = KeryxType.micro,
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
        error?.let { Text(it, color = KeryxStatus.bad, fontSize = KeryxType.caption) }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = !busy, onClick = { haptics.commit(); texts.decline(draft.callId) }) {
                Text(stringResource(R.string.texts_card_decline), color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.weight(1f))
            if (to.number.isNotBlank()) {
                TextButton(enabled = !busy && body.isNotBlank(), onClick = {
                    haptics.commit()
                    if (!texts.openInMessages(draft.callId, body, choice)) error = context.getString(R.string.texts_card_open_failed)
                }) { Text(stringResource(R.string.texts_card_open_messages)) }
            }
            Button(
                enabled = !busy && body.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = accent),
                onClick = {
                    haptics.commit()
                    texts.approve(draft.callId, body, choice) { err -> error = err }
                },
            ) {
                Text(stringResource(if (busy) R.string.texts_card_sending else R.string.texts_card_send))
            }
            Spacer(Modifier.width(2.dp))
        }
    }
}
