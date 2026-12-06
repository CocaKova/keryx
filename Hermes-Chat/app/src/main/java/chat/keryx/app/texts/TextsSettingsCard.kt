package chat.keryx.app.texts

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import chat.keryx.app.KeryxApp
import chat.keryx.app.R
import chat.keryx.app.presentation.ui.components.KeryxRadius
import chat.keryx.app.presentation.ui.components.KeryxSectionHeader
import chat.keryx.app.presentation.ui.components.KeryxStatus
import chat.keryx.app.presentation.ui.components.KeryxType
import chat.keryx.app.presentation.ui.components.SettingsSwitchRow
import chat.keryx.core.model.TextActivity
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

/**
 * Settings → Texts (3.1). Off until the user says otherwise, twice: reading and sending are
 * separate switches, each behind Android's own permission. The card says plainly where texts
 * go once read (the gateway and whichever model answers), that every send waits for a tap,
 * what can't be read (RCS chats), and keeps a log of what the agent read and sent.
 */
@Composable
fun TextsSettingsCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = context.applicationContext as? KeryxApp ?: return
    val settings = app.settingsRepository
    val texts = app.texts
    val sms = remember(context) { SmsAccess(context) }

    var readOn by remember { mutableStateOf(settings.textsRead && sms.canRead) }
    var sendOn by remember { mutableStateOf(settings.textsSend && sms.canSend) }
    var codesOn by remember { mutableStateOf(settings.textsCodes) }
    val rcs = app.rcs
    var rcsOn by remember { mutableStateOf(settings.textsRcs && rcs.accessGranted()) }
    var rcsAsked by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // Back from Android's notification-access screen: on once they allowed it. Keyed on Unit so
    // asking doesn't re-run this at once (that would read "not granted" before they got there).
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        if (rcsAsked && rcs.accessGranted()) {
            rcsAsked = false
            rcsOn = true; settings.textsRcs = true
            rcs.rebind()
        }
        onPauseOrDispose { }
    }
    var refused by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }

    // Both SMS permissions in every request: Android asks once for the SMS group, and a later lone
    // SEND_SMS request after a READ_SMS grant is refused without any prompt (seen on a Samsung
    // Android 16 phone), which left the send switch impossible to turn on.
    val askRead = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { got ->
        val ok = got[Manifest.permission.READ_SMS] == true || sms.canRead
        readOn = ok; settings.textsRead = ok; refused = !ok
    }
    val askSend = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { got ->
        val ok = got[Manifest.permission.SEND_SMS] == true || sms.canSend
        sendOn = ok; settings.textsSend = ok; refused = !ok
    }

    Column(modifier = modifier.fillMaxWidth()) {
        KeryxSectionHeader(
            stringResource(R.string.texts_settings_title),
            modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 8.dp),
        )
        Surface(
            shape = RoundedCornerShape(KeryxRadius.card),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(16.dp)) {
                if (texts == null) {
                    Text(stringResource(R.string.texts_settings_direct_only), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    return@Column
                }
                Text(stringResource(R.string.texts_settings_intro), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                SettingsSwitchRow(
                    title = stringResource(R.string.texts_settings_read),
                    subtitle = stringResource(R.string.texts_settings_read_sub),
                    checked = readOn,
                    onCheckedChange = { want ->
                        if (!want) { readOn = false; settings.textsRead = false }
                        else if (sms.canRead) { readOn = true; settings.textsRead = true; refused = false }
                        else askRead.launch(arrayOf(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.READ_CONTACTS))
                    },
                )
                SettingsSwitchRow(
                    title = stringResource(R.string.texts_settings_send),
                    subtitle = stringResource(R.string.texts_settings_send_sub),
                    checked = sendOn,
                    onCheckedChange = { want ->
                        if (!want) { sendOn = false; settings.textsSend = false }
                        else if (sms.canSend) { sendOn = true; settings.textsSend = true; refused = false }
                        else askSend.launch(arrayOf(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.READ_CONTACTS))
                    },
                )
                if (readOn) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.texts_settings_codes),
                        subtitle = stringResource(R.string.texts_settings_codes_sub),
                        checked = codesOn,
                        onCheckedChange = { codesOn = it; settings.textsCodes = it },
                    )
                }
                if (readOn) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.texts_settings_rcs),
                        subtitle = stringResource(R.string.texts_settings_rcs_sub),
                        checked = rcsOn,
                        onCheckedChange = { want ->
                            if (!want) {
                                rcsOn = false; settings.textsRcs = false
                                scope.launch { rcs.clear() }
                            } else if (rcs.accessGranted()) {
                                rcsOn = true; settings.textsRcs = true; rcs.rebind()
                            } else {
                                rcsAsked = true
                                runCatching { context.startActivity(rcs.accessSettingsIntent()) }
                            }
                        },
                    )
                    if (rcsOn) RcsStatusLine(rcs) { scope.launch { rcs.clear() } }
                }
                // The server's Google Messages bridge, when the gateway has one.
                RcsBridgeSection(readOn = readOn)
                if (refused) {
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(R.string.texts_settings_refused), fontSize = KeryxType.caption, color = KeryxStatus.warn)
                    TextButton(
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                        onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        },
                    ) { Text(stringResource(R.string.texts_settings_open_app_info), fontSize = KeryxType.caption) }
                }
                Spacer(Modifier.height(10.dp))
                Text(stringResource(R.string.texts_settings_privacy), fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.texts_settings_limits), fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
                ActivityLog(texts, showLog) { showLog = !showLog }
            }
        }
    }
}

@Composable
private fun RcsStatusLine(rcs: RcsStore, onClear: () -> Unit) {
    val st by rcs.status.collectAsState()
    val ago = st.lastMessageAt?.let {
        android.text.format.DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS).toString()
    }
    val line = when {
        !st.connected -> stringResource(R.string.texts_rcs_status_paused)
        ago == null -> stringResource(R.string.texts_rcs_status_waiting)
        else -> stringResource(R.string.texts_rcs_status_on, st.count, ago)
    }
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp)) {
        Text(
            line, fontSize = KeryxType.caption,
            color = if (st.connected) MaterialTheme.colorScheme.onSurfaceVariant else KeryxStatus.warn,
            modifier = Modifier.weight(1f),
        )
        if (st.count > 0) TextButton(onClick = onClear, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
            Text(stringResource(R.string.texts_rcs_clear), fontSize = KeryxType.caption)
        }
    }
    if (!st.connected) LaunchedEffect(Unit) { rcs.rebind() }
}

@Composable
private fun ColumnScope.ActivityLog(texts: TextsCoordinator, open: Boolean, onToggle: () -> Unit) {
    val log by texts.log.collectAsState()
    Spacer(Modifier.height(8.dp))
    Row {
        TextButton(onClick = onToggle, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
            Text(
                if (open) stringResource(R.string.texts_log_hide) else stringResource(R.string.texts_log_show, log.size),
                fontSize = KeryxType.caption,
            )
        }
        if (open && log.isNotEmpty()) {
            TextButton(onClick = texts::clearLog, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
                Text(stringResource(R.string.texts_log_clear), fontSize = KeryxType.caption)
            }
        }
    }
    if (!open) return
    if (log.isEmpty()) {
        Text(stringResource(R.string.texts_log_empty), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    log.take(30).forEach { a ->
        val what = when (a.kind) {
            TextActivity.Kind.READ -> stringResource(R.string.texts_log_read, a.count, a.who)
            TextActivity.Kind.SENT -> stringResource(R.string.texts_log_sent, a.who)
            TextActivity.Kind.DECLINED -> stringResource(R.string.texts_log_declined, a.who)
            TextActivity.Kind.EXPIRED -> stringResource(R.string.texts_log_expired, a.who)
            TextActivity.Kind.FAILED -> stringResource(R.string.texts_log_failed, a.who)
            TextActivity.Kind.HANDED_OFF -> stringResource(R.string.texts_log_handoff, a.who)
        }
        Column(Modifier.padding(vertical = 3.dp)) {
            Text(what, fontSize = KeryxType.caption, fontWeight = FontWeight.Medium)
            Text(fmt.format(Date(a.at)), fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
