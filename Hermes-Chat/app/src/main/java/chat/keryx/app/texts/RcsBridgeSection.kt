package chat.keryx.app.texts

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import chat.keryx.app.KeryxApp
import chat.keryx.app.R
import chat.keryx.app.presentation.ui.components.KeryxStatus
import chat.keryx.app.presentation.ui.components.KeryxType
import kotlinx.coroutines.launch

/**
 * Settings → Texts → Google Messages (RCS): the server's Google Messages bridge, when the gateway
 * has one. Hidden when it doesn't (or is too old to say). Connected, the bridge reads every
 * conversation on the server; whether the agent may read them follows the "read texts" switch
 * ([readOn]), pushed to the server whenever it changes and once on open.
 */
@Composable
fun RcsBridgeSection(readOn: Boolean) {
    val context = LocalContext.current
    val app = context.applicationContext as? KeryxApp ?: return
    val client = remember(app) { RcsBridgeClient.of(app) } ?: return
    val scope = rememberCoroutineScope()

    var status by remember { mutableStateOf<RcsBridgeStatus?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var confirmOff by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    // Back from the connect screen (or the app) → ask again.
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        refresh++
        onPauseOrDispose { }
    }
    LaunchedEffect(refresh) {
        // A failed look keeps what was shown; a server that says "no bridge" hides it.
        client.status().onSuccess { status = it }
    }
    val connected = status?.connected == true
    LaunchedEffect(connected, readOn) {
        if (connected) client.setReads(readOn).onSuccess { on -> status = status?.copy(reads = on) }
    }

    val st = status ?: return
    Spacer(Modifier.height(10.dp))
    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.18f))
    Spacer(Modifier.height(10.dp))
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        Text(stringResource(R.string.texts_gm_title), fontSize = KeryxType.bodyLarge, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(2.dp))
        if (st.connected) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    st.name?.let { stringResource(R.string.texts_gm_connected_as, it) } ?: stringResource(R.string.texts_gm_connected),
                    fontSize = KeryxType.caption, color = KeryxStatus.good,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    enabled = !busy,
                    onClick = { confirmOff = true },
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                ) { Text(stringResource(R.string.texts_gm_disconnect), fontSize = KeryxType.caption) }
            }
            if (!readOn) {
                Text(stringResource(R.string.texts_gm_reads_off), fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            Text(stringResource(R.string.texts_gm_intro), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
            st.error?.let {
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.texts_gm_server_error, it), fontSize = KeryxType.caption, color = KeryxStatus.warn)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = {
                problem = null
                context.startActivity(Intent(context, RcsConnectActivity::class.java))
            }) { Text(stringResource(R.string.texts_gm_connect), fontSize = KeryxType.caption) }
        }
        problem?.let {
            Spacer(Modifier.height(4.dp))
            Text(it, fontSize = KeryxType.caption, color = KeryxStatus.warn)
        }
    }

    if (confirmOff) {
        val failedFmt = stringResource(R.string.texts_gm_disconnect_failed)
        AlertDialog(
            onDismissRequest = { confirmOff = false },
            title = { Text(stringResource(R.string.texts_gm_disconnect_q)) },
            text = { Text(stringResource(R.string.texts_gm_disconnect_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmOff = false
                    busy = true
                    scope.launch {
                        client.disconnect()
                            .onSuccess { problem = null }
                            .onFailure { problem = failedFmt.format(it.message ?: "") }
                        busy = false
                        refresh++
                    }
                }) { Text(stringResource(R.string.texts_gm_disconnect), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmOff = false }) { Text(stringResource(R.string.mk_cancel)) } },
        )
    }
}
