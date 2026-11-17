package chat.keryx.app.presentation.ui.components

import chat.keryx.app.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import chat.keryx.app.data.remote.HermesStreamClient.SkillDetail
import chat.keryx.app.data.remote.HermesStreamClient.SkillFile
import chat.keryx.app.data.remote.HermesStreamClient.GatewayError
import chat.keryx.app.KeryxText
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import chat.keryx.app.presentation.ChatViewModel

/**
 * Opens the Skill Forge from anywhere a skill name surfaces without ViewModel access —
 * the in-chat SkillDistilled pill mainly. Provided at the app shell; default is a no-op so
 * previews and tests compose fine.
 */
val LocalSkillForgeOpener = staticCompositionLocalOf<(String) -> Unit> { {} }

/**
 * The Skill Forge (1.8): view and edit a skill's SKILL.md from the phone. View mode renders the
 * markdown; Edit swaps to a raw monospace editor. Saves go through the gateway's own frontmatter
 * validation + security scan — failures surface the gateway's message verbatim, successes carry
 * its "index refreshes for new sessions" note (running sessions keep their prompt; no restart).
 * Skills in external dirs arrive `readonly` and the pencil stays hidden.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkillForgeSheet(
    skillName: String,
    viewModel: ChatViewModel,
    onDismiss: () -> Unit,
) {
    var detail by remember { mutableStateOf<SkillDetail?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var statusLine by remember { mutableStateOf<String?>(null) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    // A sidecar file opened from the list under SKILL.md (3.1): an agent's edit often lands in
    // references/…, and a name you couldn't open hid it.
    var openFile by remember { mutableStateOf<String?>(null) }
    var fileBody by remember { mutableStateOf<SkillFile?>(null) }
    var fileError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(skillName) {
        viewModel.hub.skillDetail(skillName)
            .onSuccess { detail = it; loadError = null }
            .onFailure { loadError = it.message }
    }

    LaunchedEffect(openFile) {
        val path = openFile ?: return@LaunchedEffect
        val name = detail?.name ?: skillName
        fileBody = null
        fileError = null
        viewModel.hub.skillFile(name, path)
            .onSuccess { fileBody = it }
            .onFailure { e ->
                // An older keryx-stream has no file route: its 404 carries no JSON message.
                fileError = if ((e as? GatewayError)?.httpStatus == 404 && e.message.orEmpty().startsWith("HTTP"))
                    KeryxText.get(R.string.agent_forge_file_needs_update)
                else e.message
            }
    }

    val dirty = editing && draft != detail?.content
    val requestClose = {
        when {
            openFile != null -> openFile = null
            dirty -> confirmDiscard = true
            else -> onDismiss()
        }
    }

    // 1.23: the Forge joins the KeryxSpace family — same dusk chrome as the Hub and Missions,
    // its skill path riding the live slot, edit/save as space actions.
    KeryxSpace(
        title = stringResource(R.string.agent_forge_title),
        onClose = requestClose,
        liveSlot = {
            Text(
                detail?.let { d ->
                    (d.category?.let { "$it/" } ?: "") + d.name +
                        if (d.readonly) " · " + stringResource(R.string.agent_forge_read_only) else ""
                } ?: skillName,
                fontSize = KeryxType.micro,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        actions = {
            val d = detail
            if (d != null && !d.readonly && !editing && openFile == null) {
                IconButton(onClick = { confirmDelete = true }) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = stringResource(R.string.agent_forge_delete_skill),
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
                IconButton(onClick = { draft = d.content; editing = true; statusLine = null }) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = stringResource(R.string.agent_edit),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (editing) {
                TextButton(
                    enabled = !saving && draft.isNotBlank(),
                    onClick = {
                        saving = true
                        statusLine = null
                        viewModel.hub.skillSave(d!!.name, draft) { ok, message ->
                            saving = false
                            statusLine = message
                            if (ok) {
                                detail = d.copy(content = draft)
                                editing = false
                            }
                        }
                    },
                ) { Text(if (saving) stringResource(R.string.agent_saving) else stringResource(R.string.agent_save)) }
            }
        },
    ) {
                Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                    statusLine?.let {
                        Text(
                            it,
                            fontSize = KeryxType.micro,
                            color = if (editing) MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                    }
                    val d = detail
                    when {
                        loadError != null -> Text(
                            stringResource(R.string.agent_forge_load_failed, loadError.orEmpty()),
                            color = MaterialTheme.colorScheme.error,
                            fontSize = KeryxType.caption,
                            modifier = Modifier.padding(vertical = 20.dp),
                        )
                        d == null -> Text(
                            stringResource(R.string.agent_loading),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = KeryxType.caption,
                            modifier = Modifier.padding(vertical = 20.dp),
                        )
                        editing -> OutlinedTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            modifier = Modifier.fillMaxSize().padding(bottom = 12.dp),
                            textStyle = androidx.compose.ui.text.TextStyle(
                                fontSize = KeryxType.caption,
                                fontFamily = FontFamily.Monospace,
                            ),
                        )
                        openFile != null -> SkillFileView(
                            path = openFile.orEmpty(),
                            file = fileBody,
                            error = fileError,
                            onBack = { openFile = null },
                        )
                        else -> Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                        ) {
                            // The chat's own renderer: sync parse (the async overload flashed an
                            // empty box first), plus Keryx's tables, code blocks and math.
                            MessageContent(
                                content = d.content,
                                textColor = MaterialTheme.colorScheme.onSurface,
                                isAgent = false,
                            )
                            if (d.files.isNotEmpty()) {
                                Spacer(Modifier.height(16.dp))
                                Text(
                                    stringResource(R.string.agent_forge_sidecar_files),
                                    fontSize = KeryxType.micro,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                d.files.forEach { f ->
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 40.dp)
                                            .clickable(
                                                onClickLabel = stringResource(R.string.agent_forge_open_file),
                                                role = Role.Button,
                                            ) { openFile = f },
                                    ) {
                                        Text("·", fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(
                                            f,
                                            fontSize = KeryxType.caption,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text("›", fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            Spacer(Modifier.height(24.dp))
                        }
                    }
                }
    }

    if (confirmDelete) {
        val d = detail
        AlertDialog(
            shape = androidx.compose.foundation.shape.RoundedCornerShape(KeryxRadius.sheet),
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.agent_forge_delete_title), fontSize = KeryxType.titleLarge) },
            text = {
                Text(
                    stringResource(R.string.agent_forge_delete_body, d?.name ?: skillName),
                    fontSize = KeryxType.body,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    viewModel.hub.skillDelete(d?.name ?: skillName) { ok, message ->
                        if (ok) onDismiss() else statusLine = message
                    }
                }) { Text(stringResource(R.string.agent_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.agent_keep_it)) }
            },
        )
    }

    if (confirmDiscard) {
        AlertDialog(
            shape = androidx.compose.foundation.shape.RoundedCornerShape(KeryxRadius.sheet),
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.agent_forge_discard_title), fontSize = KeryxType.titleLarge) },
            text = { Text(stringResource(R.string.agent_forge_discard_body), fontSize = KeryxType.body) },
            confirmButton = {
                TextButton(onClick = { confirmDiscard = false; onDismiss() }) {
                    Text(stringResource(R.string.agent_discard), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.agent_keep_editing)) }

            },
        )
    }
}

/**
 * One sidecar file, read-only. Markdown and plain text read like SKILL.md does; anything else
 * (a script, a template) shows as a code block so its whitespace survives.
 */
@Composable
private fun SkillFileView(path: String, file: SkillFile?, error: String?, onBack: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp)
                .clickable(role = Role.Button, onClick = onBack),
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                stringResource(R.string.agent_forge_back_to_skill),
                fontSize = KeryxType.caption,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Text(
            path,
            fontSize = KeryxType.micro,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 10.dp),
        )
        when {
            error != null -> Text(
                stringResource(R.string.agent_forge_load_failed, error),
                color = MaterialTheme.colorScheme.error,
                fontSize = KeryxType.caption,
            )
            file == null -> Text(
                stringResource(R.string.agent_loading),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = KeryxType.caption,
            )
            file.content == null -> Text(
                stringResource(R.string.agent_forge_file_not_text, file.note.orEmpty()),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = KeryxType.caption,
            )
            else -> MessageContent(
                content = skillFileMarkdown(path, file.content),
                textColor = MaterialTheme.colorScheme.onSurface,
                isAgent = false,
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** Markdown/text files render as written; any other file goes in a fence long enough that a
 *  ``` inside it can't close the block early. */
internal fun skillFileMarkdown(path: String, content: String): String {
    val ext = path.substringAfterLast('.', "").lowercase()
    if (ext in setOf("md", "markdown", "txt", "")) return content
    val longestRun = Regex("`+").findAll(content).maxOfOrNull { it.value.length } ?: 0
    val fence = "`".repeat(maxOf(3, longestRun + 1))
    val lang = when (ext) { "py" -> "python"; "sh", "bash" -> "bash"; "js", "mjs" -> "javascript"; "ts" -> "typescript"; "yml" -> "yaml"; else -> ext }
    return "$fence$lang\n${content.trimEnd('\n')}\n$fence"
}
