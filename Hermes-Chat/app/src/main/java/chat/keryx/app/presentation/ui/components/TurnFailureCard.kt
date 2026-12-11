package chat.keryx.app.presentation.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.app.R
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.core.model.ErrorKind
import chat.keryx.core.model.FixAction
import chat.keryx.core.model.Message
import chat.keryx.core.model.TurnFailure

/**
 * A failed turn as a recovery card (3.2, Hermes 1.0). It names what happened in one plain
 * sentence and offers the one thing that fixes it: compress a chat that grew too long, carry on
 * a reply that was cut short, wait for a limit to lift, sign in, pick another model. At most one
 * quiet second option sits beside it. The gateway's own words (layer, code, provider, model,
 * its message) are kept under Details, with Copy and the gateway's log, for a bug report.
 *
 * The fix comes from [TurnFailure.fix]; a send the owner may already have queued
 * ([ErrorKind.SESSION_UNCONFIRMED]) never offers a retry. A gateway that sends no descriptor gets
 * the old card: its words as the body and Try again.
 *
 * It arrives calmly ([inkArrive], layer only, so the transcript's anchoring never sees it). No
 * shake, no red wash: the error colour is on the glyph and the hairline only.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TurnFailureCard(
    message: Message,
    failure: TurnFailure,
    viewModel: ChatViewModel,
    textScale: Float,
) {
    val context = LocalContext.current
    val snack = LocalKeryxSnack.current
    val haptics = LocalKeryxHaptics.current
    val bad = KeryxStatus.bad
    var logOpen by remember { mutableStateOf(false) }
    var detailsOpen by rememberSaveable(message.id) { mutableStateOf(false) }
    // "Now" moves once, when a named reset passes, so a waiting card turns into Try again by itself.
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    LaunchedEffect(failure.resetsAt) {
        val at = failure.resetsAt ?: return@LaunchedEffect
        val wait = at - System.currentTimeMillis() / 1000
        if (wait > 0) kotlinx.coroutines.delay(wait * 1000 + 500)
        now = System.currentTimeMillis() / 1000
    }
    val fix = failure.fix(now)
    val described = failure.layer.isNotBlank()
    val (titleRes, bodyRes) = failureCopy(failure.kind)
    val words = failure.message.ifBlank { message.content }.trim()
    val shape = RoundedCornerShape(KeryxRadius.card)

    fun run(action: FixAction) {
        haptics.commit()
        when (action) {
            FixAction.COMPRESS -> viewModel.compressChat()
            FixAction.CONTINUE -> viewModel.continueTurn()
            FixAction.RETRY, FixAction.WAIT_UNTIL -> viewModel.retryLastTurn()
            FixAction.NEW_CHAT -> viewModel.newChatLikeThis()
            FixAction.SIGN_IN -> viewModel.openConnection()
            FixAction.CHOOSE_MODEL -> viewModel.askModelPicker()
            FixAction.NONE -> Unit
        }
    }

    Column(modifier = Modifier.fillMaxWidth().padding(vertical = KeryxSpacing.xs).inkArrive(key = "failure:" + message.id)) {
        Column(
            modifier = Modifier
                .widthIn(max = 340.dp)
                .clip(shape)
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.03f))
                .border(1.dp, bad.copy(alpha = 0.35f), shape)
                .padding(horizontal = KeryxSpacing.l, vertical = KeryxSpacing.m),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(KeryxGlyphs.Warning, contentDescription = null, tint = bad, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(KeryxSpacing.s))
                Text(
                    stringResource(titleRes),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = (14 * textScale).sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(KeryxSpacing.xs))
            // An older gateway names nothing, so its own words are all the card has to say.
            val body = if (described) stringResource(bodyRes) else words.ifBlank { stringResource(bodyRes) }
            Text(
                body,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                fontSize = (13 * textScale).sp,
                lineHeight = (18 * textScale).sp,
            )
            if (fix.primary != FixAction.NONE || fix.secondary != null) {
                Spacer(Modifier.height(KeryxSpacing.m))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s),
                    verticalArrangement = Arrangement.spacedBy(KeryxSpacing.xs),
                ) {
                    if (fix.primary != FixAction.NONE) {
                        val waiting = fix.primary == FixAction.WAIT_UNTIL
                        val fill = keryxAccentInk()
                        Button(
                            onClick = { run(fix.primary) },
                            enabled = !waiting,
                            shape = RoundedCornerShape(KeryxRadius.field),
                            colors = ButtonDefaults.buttonColors(containerColor = fill, contentColor = contrastColorFor(fill)),
                            modifier = Modifier.heightIn(min = KeryxSpacing.rowMin),
                        ) {
                            Text(fixLabel(fix.primary, failure.resetsAt), fontSize = KeryxType.body, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    fix.secondary?.takeIf { it != FixAction.NONE }?.let { second ->
                        TextButton(
                            onClick = { run(second) },
                            enabled = second != FixAction.WAIT_UNTIL,
                            modifier = Modifier.heightIn(min = KeryxSpacing.rowMin),
                        ) {
                            Text(fixLabel(second, failure.resetsAt), fontSize = KeryxType.body)
                        }
                    }
                }
            }
            // Details: the raw layer · code · provider · model and the gateway's words.
            Spacer(Modifier.height(KeryxSpacing.xs))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(KeryxRadius.chip))
                    .clickable { detailsOpen = !detailsOpen }
                    .heightIn(min = KeryxSpacing.rowMin)
                    .padding(end = KeryxSpacing.s),
            ) {
                Text(
                    "▸",
                    fontSize = KeryxType.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.keryxChevron(detailsOpen),
                )
                Spacer(Modifier.width(KeryxSpacing.xs))
                Text(stringResource(R.string.h1_details), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val detailLines = remember(failure, words) { failureDetails(failure, words) }
            AnimatedVisibility(visible = detailsOpen, enter = keryxReveal(), exit = keryxConceal()) {
                Column {
                    detailLines.forEach { line ->
                        Text(
                            line,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = KeryxType.micro,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 16.sp,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    Row {
                        TextButton(onClick = {
                            val report = buildString {
                                appendLine("Keryx ${chat.keryx.app.BuildConfig.VERSION_NAME}")
                                detailLines.forEach { appendLine(it) }
                                appendLine("Retryable: ${failure.retryable}")
                            }.trim()
                            context.getSystemService(android.content.ClipboardManager::class.java)
                                ?.setPrimaryClip(android.content.ClipData.newPlainText("Keryx failure", report))
                            snack.show(context.getString(R.string.chat_details_copied))
                        }) {
                            Text(stringResource(R.string.chat_copy_details), fontSize = KeryxType.caption)
                        }
                        if (viewModel.transportIsDirect) TextButton(onClick = { logOpen = true }) {
                            Text(stringResource(R.string.chat_gateway_log), fontSize = KeryxType.caption)
                        }
                    }
                }
            }
        }
    }
    if (logOpen) GatewayLogViewer(viewModel = viewModel, onDismiss = { logOpen = false })
}

/** The raw facts, one per line, in the gateway's own terms (not translated: they are for a report). */
private fun failureDetails(f: TurnFailure, words: String): List<String> = buildList {
    val head = listOf(f.layer, f.code).filter { it.isNotBlank() }.joinToString(" · ")
    if (head.isNotBlank()) add(head)
    val who = listOfNotNull(f.providerLabel ?: f.provider, f.model).joinToString(" · ")
    if (who.isNotBlank()) add(who)
    f.apiKeyEnv?.let { add(it) }
    f.surfaceMessage?.let { add(it) }
    if (words.isNotBlank() && words != f.surfaceMessage) add(words)
}

@Composable
private fun fixLabel(action: FixAction, resetsAt: Long?): String = when (action) {
    FixAction.COMPRESS -> stringResource(R.string.h1_fix_compress)
    FixAction.CONTINUE -> stringResource(R.string.h1_fix_continue)
    FixAction.RETRY, FixAction.NONE -> stringResource(R.string.h1_fix_retry)
    FixAction.NEW_CHAT -> stringResource(R.string.h1_fix_new_chat)
    FixAction.SIGN_IN -> stringResource(R.string.h1_fix_sign_in)
    FixAction.CHOOSE_MODEL -> stringResource(R.string.h1_fix_choose_model)
    FixAction.WAIT_UNTIL -> {
        val context = LocalContext.current
        if (resetsAt == null) stringResource(R.string.h1_fix_retry)
        else stringResource(
            R.string.h1_fix_wait_until,
            android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(resetsAt * 1000)),
        )
    }
}

/** A plain title and one sentence for each kind of failure. */
private fun failureCopy(kind: ErrorKind): Pair<Int, Int> = when (kind) {
    ErrorKind.CONTEXT_FULL -> R.string.h1_err_context_full_title to R.string.h1_err_context_full_body
    ErrorKind.TRUNCATED -> R.string.h1_err_truncated_title to R.string.h1_err_truncated_body
    ErrorKind.RATE_LIMITED -> R.string.h1_err_rate_limited_title to R.string.h1_err_rate_limited_body
    ErrorKind.PROVIDER_DOWN -> R.string.h1_err_provider_down_title to R.string.h1_err_provider_down_body
    ErrorKind.NETWORK -> R.string.h1_err_network_title to R.string.h1_err_network_body
    ErrorKind.TLS -> R.string.h1_err_tls_title to R.string.h1_err_tls_body
    ErrorKind.AUTH -> R.string.h1_err_auth_title to R.string.h1_err_auth_body
    ErrorKind.BILLING -> R.string.h1_err_billing_title to R.string.h1_err_billing_body
    ErrorKind.USAGE_WINDOW -> R.string.h1_err_usage_window_title to R.string.h1_err_usage_window_body
    ErrorKind.FREE_TIER -> R.string.h1_err_free_tier_title to R.string.h1_err_free_tier_body
    ErrorKind.MODEL_UNAVAILABLE -> R.string.h1_err_model_unavailable_title to R.string.h1_err_model_unavailable_body
    ErrorKind.POLICY_BLOCKED -> R.string.h1_err_policy_blocked_title to R.string.h1_err_policy_blocked_body
    ErrorKind.BAD_RESPONSE -> R.string.h1_err_bad_response_title to R.string.h1_err_bad_response_body
    ErrorKind.SESSION_BUSY -> R.string.h1_err_session_busy_title to R.string.h1_err_session_busy_body
    ErrorKind.SESSION_UNCONFIRMED -> R.string.h1_err_session_unconfirmed_title to R.string.h1_err_session_unconfirmed_body
    ErrorKind.SESSION_NOT_OWNED -> R.string.h1_err_session_not_owned_title to R.string.h1_err_session_not_owned_body
    ErrorKind.CRON_READ_ONLY -> R.string.h1_err_cron_read_only_title to R.string.h1_err_cron_read_only_body
    ErrorKind.READ_ONLY -> R.string.h1_err_read_only_title to R.string.h1_err_read_only_body
    ErrorKind.WORKSPACE_MISSING -> R.string.h1_err_workspace_missing_title to R.string.h1_err_workspace_missing_body
    ErrorKind.CREDENTIALS_CHANGED -> R.string.h1_err_credentials_changed_title to R.string.h1_err_credentials_changed_body
    ErrorKind.LOCAL_RUNTIME_DOWN -> R.string.h1_err_local_runtime_down_title to R.string.h1_err_local_runtime_down_body
    ErrorKind.AGENT_INIT -> R.string.h1_err_agent_init_title to R.string.h1_err_agent_init_body
    ErrorKind.DISK_FULL -> R.string.h1_err_disk_full_title to R.string.h1_err_disk_full_body
    ErrorKind.NO_REPLY -> R.string.h1_err_no_reply_title to R.string.h1_err_no_reply_body
    ErrorKind.UNKNOWN -> R.string.h1_err_unknown_title to R.string.h1_err_unknown_body
}
