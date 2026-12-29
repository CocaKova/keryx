package chat.keryx.app.presentation.ui.components

import chat.keryx.app.R
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.core.model.ShipyardFile
import chat.keryx.core.model.ShipyardRepo
import chat.keryx.core.model.ShipyardStatus

/**
 * The Shipyard — review the agent's work and ship it, from the phone (roadmap §2 "The Forge",
 * renamed: the app already has a Skill Forge). Three levels inside one place: the repo roster,
 * one repo's changed files, one file's diff. Stage/unstage per file or all; a commit sheet
 * pre-armed with the recent subjects; push; the PR line says the true thing.
 *
 * 3.2 "Ordered" (docs/FEEL.md): each level has one primary action in the bar along the bottom
 * edge (a repo: Commit…, or Push once there is nothing left to commit; a file: Stage/Unstage).
 * Refresh and Stage all wait behind the header's ⋯; a file row's long-press opens or stages it.
 *
 * Deliberately absent (the roadmap's own traps): revert — it destroys work no git object
 * holds — and create-PR, which opens a PR as the gateway's user. Both wait for a landing that
 * can name the file and confirm.
 */
@Composable
fun ShipyardSpace(
    viewModel: ChatViewModel,
    onClose: () -> Unit,
) {
    val yard = viewModel.shipyard
    val repos by yard.repos.collectAsState()
    val repo by yard.openRepo.collectAsState()
    val status by yard.status.collectAsState()
    val scope by yard.reviewScope.collectAsState()
    val review by yard.review.collectAsState()
    val openFile by yard.openFile.collectAsState()
    val diff by yard.diff.collectAsState()
    val shipInfo by yard.shipInfo.collectAsState()
    val busy by yard.busy.collectAsState()
    val error by yard.error.collectAsState()
    val haptics = LocalKeryxHaptics.current
    LaunchedEffect(Unit) { yard.refreshRepos() }

    // Back walks up one level before the place itself closes.
    androidx.activity.compose.BackHandler(enabled = repo != null) {
        if (openFile != null) yard.closeFile() else yard.closeRepo()
    }

    var showCommit by remember { mutableStateOf(false) }
    if (showCommit && repo != null) {
        CommitSheet(
            viewModel = viewModel,
            status = status,
            onDismiss = { showCommit = false },
        )
    }

    val title = when {
        openFile != null -> openFile!!.substringAfterLast('/')
        repo != null -> repo!!.label
        else -> stringResource(R.string.work_shipyard)
    }

    // What the edge bar offers, read once: the tree has something to commit, the branch has
    // something to push.
    val st = status
    val hasChanges = st != null && !st.clean
    val canPush = st != null && st.ahead > 0 && !st.detached
    val pushLabel = if (st != null && st.ahead > 0) stringResource(R.string.work_ship_push_ahead, st.ahead)
    else stringResource(R.string.work_ship_push)
    val commitLabel = stringResource(R.string.work_ship_commit_more)
    val fileRow: ShipyardFile? = openFile?.let { p -> review?.files?.firstOrNull { it.path == p } }
    val stageFileLabel = if (fileRow?.staged == true) stringResource(R.string.work_ship_unstage)
    else stringResource(R.string.work_ship_stage)

    // The level's one primary action, along the bottom edge in the thumb's seat.
    //  - a file (working tree): Stage / Unstage it — was a chip above the diff;
    //  - a repo (working tree): Commit…, or Push when the tree is clean and the branch is ahead;
    //    Push sits beside Commit… when both apply — were a row of chips under the file list;
    //  - the roster, and the branch scope (read-only, as before): no bar.
    val bar: (@Composable () -> Unit)? = if (repo != null && openFile != null) {
        if (fileRow != null && scope == "uncommitted") {
            {
                KeryxEdgeBar {
                    ShipBarButton(
                        label = stageFileLabel,
                        icon = if (fileRow.staged) KeryxGlyphs.Close else KeryxGlyphs.Check,
                        enabled = !busy,
                        onClick = { haptics.press(); yard.stage(fileRow.path, fileRow.staged) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else null
    } else if (repo != null && scope == "uncommitted") {
        {
            KeryxEdgeBar {
                val pushFirst = !hasChanges && canPush
                ShipBarButton(
                    label = if (pushFirst) pushLabel else commitLabel,
                    icon = if (pushFirst) KeryxGlyphs.ArrowUp else KeryxGlyphs.Check,
                    enabled = !busy && (hasChanges || canPush),
                    onClick = {
                        if (pushFirst) {
                            haptics.commit()
                            yard.push()
                        } else {
                            yard.loadCommitContext()
                            showCommit = true
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                if (hasChanges && canPush) {
                    KeryxEdgeGap()
                    ShipBarButton(
                        label = pushLabel,
                        icon = KeryxGlyphs.ArrowUp,
                        enabled = !busy,
                        outlined = true,
                        onClick = { haptics.commit(); yard.push() },
                    )
                }
            }
        }
    } else null

    KeryxSpace(
        title = title,
        // 3.0: the arrow is up one level (a file → its repo → the yard); the X leaves the
        // Shipyard from wherever you are, as in every place.
        onClose = onClose,
        onBack = when {
            openFile != null -> ({ yard.closeFile() })
            repo != null -> ({ yard.closeRepo() })
            else -> null
        },
        standalone = false,
        actions = {
            // 3.2: Refresh and Stage all were chips on the page; they are the repo's "everything
            // else", so they wait behind the one ⋯. Empty items draw nothing (roster, a file).
            val refreshLabel = stringResource(R.string.work_ship_refresh)
            val stageAllLabel = stringResource(R.string.work_ship_stage_all)
            KeryxMoreMenu(
                items = if (repo != null && openFile == null) buildList {
                    add(KeryxMenuItem(KeryxGlyphs.Refresh, refreshLabel) { yard.refreshTree() })
                    if (scope == "uncommitted" && hasChanges) {
                        add(KeryxMenuItem(KeryxGlyphs.Check, stageAllLabel) { yard.stage(null, false) })
                    }
                } else emptyList(),
            )
        },
        bottomBar = bar,
    ) {
        // The failure was a bare red sentence whose only dismissal was knowing the sentence was
        // tappable. It is a card now — the app's own recipe, tinted by the status that produced
        // it — and the way out is a glyph you can see and a target you can hit.
        error?.let { msg ->
            Box(Modifier.padding(horizontal = KeryxSpacing.gutter, vertical = KeryxSpacing.s)) {
                KeryxCard(tint = KeryxStatus.bad) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            msg,
                            color = KeryxStatus.bad,
                            fontSize = KeryxType.caption,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(KeryxSpacing.s))
                        androidx.compose.material3.IconButton(
                            onClick = { yard.clearError() },
                            modifier = Modifier.size(KeryxSpacing.rowMin),
                        ) {
                            Icon(
                                KeryxGlyphs.Close,
                                contentDescription = stringResource(R.string.work_dismiss_error),
                                tint = KeryxStatus.bad,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }

        val openRepo = repo
        if (openRepo == null) {
            if (repos.isEmpty()) {
                // The empty state in the app's own voice, centred, instead of a card-shaped
                // paragraph at the top of an empty list.
                KeryxEmptyState(
                    title = stringResource(R.string.work_ship_nothing),
                    body = stringResource(R.string.work_ship_nothing_body),
                )
            } else {
                RepoRoster(repos, onOpen = yard::openRepo, modifier = Modifier.weight(1f))
            }
            return@KeryxSpace
        }

        val file = openFile
        if (file != null) {
            val d = diff
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = KeryxSpacing.gutter, vertical = KeryxSpacing.s),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        file,
                        fontFamily = FontFamily.Monospace,
                        fontSize = KeryxType.micro,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                    )
                    if (fileRow != null) {
                        Spacer(Modifier.width(KeryxSpacing.s))
                        DiffStat(fileRow.added, fileRow.removed)
                    }
                }
                Spacer(Modifier.height(KeryxSpacing.s))
                when {
                    d == null -> Text(stringResource(R.string.work_ship_reading_diff), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    d.diff.isBlank() -> Text(stringResource(R.string.work_ship_no_diff), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> {
                        // The diff takes the room that is left and scrolls in it; with the Stage
                        // bar below, it fades as it slides under the edge instead of being cut.
                        Box(
                            Modifier
                                .weight(1f, fill = false)
                                .then(if (bar != null) Modifier.keryxEdgeFade(bottom = KeryxSpacing.l) else Modifier),
                        ) {
                            DiffPanel(
                                diff = d.diff,
                                truncated = false,
                                baseColor = MaterialTheme.colorScheme.onSurface,
                                maxHeight = 2000.dp,
                            )
                        }
                        if (d.clipped) {
                            Spacer(Modifier.height(KeryxSpacing.s))
                            Text(
                                stringResource(R.string.work_ship_clipped, d.omittedLines, d.totalLines),
                                fontSize = KeryxType.micro,
                                color = KeryxStatus.warn,
                            )
                        }
                    }
                }
            }
            return@KeryxSpace
        }

        RepoReview(
            repo = openRepo,
            status = status,
            scope = scope,
            files = review?.files,
            hydrating = review == null,
            busy = busy,
            shipInfoLine = shipInfo?.let { si ->
                when {
                    si.prUrl != null -> "PR #${si.prNumber ?: "?"} ${si.prState ?: ""}".trim()
                    !si.ghReady -> null
                    else -> null
                }
            },
            underBar = bar != null,
            onScope = yard::setScope,
            onOpenFile = { yard.openFile(it.path, it.staged) },
            onStage = { f -> yard.stage(f.path, f.staged) },
            modifier = Modifier.weight(1f),
        )
    }
}

/** The repos the gateway will let a phone review: one inset group of calm rows. */
@Composable
private fun RepoRoster(repos: List<ShipyardRepo>, onOpen: (ShipyardRepo) -> Unit, modifier: Modifier = Modifier) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(
            start = KeryxSpacing.gutter, end = KeryxSpacing.gutter,
            top = KeryxSpacing.s, bottom = KeryxSpacing.xl,
        ),
    ) {
        item(key = "repos") {
            KeryxHubGroup {
                repos.forEachIndexed { i, r ->
                    if (i > 0) KeryxHubDivider()
                    RepoRow(r, onOpen = { onOpen(r) })
                }
            }
        }
    }
}

/** A repo: its room light on the branch glyph, name, path, and the branch it is on. */
@Composable
private fun RepoRow(r: ShipyardRepo, onOpen: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .keryxPressScale(source, scale = GROUPED_PRESS_SCALE)
            .clip(RoundedCornerShape(KeryxRadius.field))
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), onClick = onOpen)
            .heightIn(min = KeryxSpacing.rowMin)
            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
    ) {
        Icon(
            KeryxGlyphs.GitBranch,
            contentDescription = null,
            tint = roomLight(r.path),
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(KeryxSpacing.l))
        Column(Modifier.weight(1f)) {
            Text(
                r.label,
                fontWeight = FontWeight.SemiBold,
                fontSize = KeryxType.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                r.path,
                fontSize = KeryxType.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(KeryxSpacing.s))
        val branch = r.branch
        if (branch != null) {
            Text(
                branch,
                fontFamily = FontFamily.Monospace,
                fontSize = KeryxType.micro,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 120.dp),
            )
        } else {
            Icon(
                KeryxGlyphs.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun RepoReview(
    repo: ShipyardRepo,
    status: ShipyardStatus?,
    scope: String,
    files: List<ShipyardFile>?,
    hydrating: Boolean,
    busy: Boolean,
    shipInfoLine: String?,
    underBar: Boolean,
    onScope: (String) -> Unit,
    onOpenFile: (ShipyardFile) -> Unit,
    onStage: (ShipyardFile) -> Unit,
    modifier: Modifier = Modifier,
) {
    val treeLabel = stringResource(R.string.work_ship_working_tree)
    val branchLabel = stringResource(R.string.work_ship_branch)
    LazyColumn(
        // The list fades as it reaches the edge bar, so rows slide under the edge instead of
        // being sliced by it; the bottom padding lets the last row clear it.
        modifier = modifier.then(if (underBar) Modifier.keryxEdgeFade(bottom = KeryxSpacing.l) else Modifier),
        contentPadding = PaddingValues(
            start = KeryxSpacing.gutter, end = KeryxSpacing.gutter,
            top = 0.dp, bottom = KeryxSpacing.xl,
        ),
    ) {
        item(key = "branch") {
            // Where we are, and whether the remote agrees: one row in its own group.
            KeryxHubGroup {
                BranchRow(repo = repo, status = status, shipInfoLine = shipInfoLine)
            }
        }
        item(key = "scope") {
            KeryxSegmented(
                options = listOf("uncommitted" to treeLabel, "branch" to branchLabel),
                selected = scope,
                onSelect = onScope,
                modifier = Modifier.padding(top = KeryxSpacing.m),
            )
        }
        item(key = "files") {
            val st = status
            val count = files?.size ?: 0
            val summary = when {
                st == null -> stringResource(R.string.work_ship_reading_tree)
                scope == "branch" -> pluralStringResource(R.plurals.work_ship_branch_files, count, count)
                st.clean -> stringResource(R.string.work_ship_clean)
                st.conflicted > 0 -> stringResource(R.string.work_ship_summary_conflicted, st.changed, st.staged, st.untracked, st.conflicted)
                else -> stringResource(R.string.work_ship_summary, st.changed, st.staged, st.untracked)
            }
            val list = files.orEmpty()
            if (list.isEmpty() && !hydrating) {
                // Nothing to list: the summary alone ("Clean — nothing to commit."), no empty card.
                KeryxSectionHeader(
                    summary,
                    modifier = Modifier.padding(start = KeryxSpacing.l, top = KeryxSpacing.xl),
                )
            } else {
                KeryxHubGroup(label = summary) {
                    // Was a literal one-character "…"; the rest of the app's loading voice is a
                    // sentence naming the wait, so this speaks the same way, seated as a row.
                    if (hydrating) {
                        Text(
                            stringResource(R.string.work_ship_reading_working_tree),
                            fontSize = KeryxType.caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .heightIn(min = KeryxSpacing.rowMin)
                                .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.l),
                        )
                    }
                    list.forEachIndexed { i, f ->
                        if (i > 0) KeryxHubDivider()
                        FileRow(
                            f = f,
                            stageable = scope == "uncommitted",
                            busy = busy,
                            onOpen = { onOpenFile(f) },
                            onStage = { onStage(f) },
                        )
                    }
                }
            }
        }
    }
}

/** The branch, the PR or the path under it, and the one thing the remote says (↑↓ or in step). */
@Composable
private fun BranchRow(repo: ShipyardRepo, status: ShipyardStatus?, shipInfoLine: String?) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = KeryxSpacing.rowMin)
            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
    ) {
        Icon(
            KeryxGlyphs.GitBranch,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(KeryxSpacing.l))
        Column(Modifier.weight(1f)) {
            Text(
                status?.branch ?: repo.branch ?: stringResource(R.string.work_ship_detached),
                fontFamily = FontFamily.Monospace,
                fontSize = KeryxType.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(shipInfoLine, repo.path).joinToString(" · "),
                fontSize = KeryxType.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        status?.let { st ->
            val drift = listOfNotNull(
                if (st.ahead > 0) "↑${st.ahead}" else null,
                if (st.behind > 0) "↓${st.behind}" else null,
            ).joinToString(" ")
            when {
                drift.isNotEmpty() -> {
                    Spacer(Modifier.width(KeryxSpacing.s))
                    Text(drift, fontSize = KeryxType.caption, fontWeight = FontWeight.SemiBold, color = KeryxStatus.warn, maxLines = 1)
                }
                !st.detached -> {
                    Spacer(Modifier.width(KeryxSpacing.s))
                    Text(stringResource(R.string.work_ship_in_step), fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        }
    }
}

/**
 * A changed file: on the working tree the checkbox leads (staged is the row's whole state, and
 * one tap flips it); on the branch the status letter does. Name, then the status and folder,
 * then the diff stat. Tap opens the diff; long-press offers open and stage/unstage.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    f: ShipyardFile,
    stageable: Boolean,
    busy: Boolean,
    onOpen: () -> Unit,
    onStage: () -> Unit,
) {
    val haptics = LocalKeryxHaptics.current
    var menu by remember { mutableStateOf(false) }
    val source = remember { MutableInteractionSource() }
    val name = f.path.substringAfterLast('/')
    val dir = f.path.substringBeforeLast('/', "")
    val tint = statusTint(f.status)
    val subtitle = buildAnnotatedString {
        if (stageable) {
            withStyle(SpanStyle(color = tint, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)) {
                append(f.status)
            }
            if (dir.isNotEmpty()) append("  ")
        }
        append(dir)
    }
    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .keryxPressScale(source, scale = GROUPED_PRESS_SCALE)
                .clip(RoundedCornerShape(KeryxRadius.field))
                .combinedClickable(
                    interactionSource = source,
                    indication = androidx.compose.material3.ripple(),
                    onLongClickLabel = stringResource(R.string.bots32_actions_for, name),
                    onLongClick = { haptics.press(); menu = true },
                    onClick = onOpen,
                )
                .heightIn(min = KeryxSpacing.rowMin)
                // The checkbox brings its own 48dp target, so it sits closer to the group's edge.
                .padding(start = if (stageable) KeryxSpacing.xs else KeryxSpacing.m, end = KeryxSpacing.m)
                .padding(vertical = KeryxSpacing.xs),
        ) {
            if (stageable) {
                Checkbox(checked = f.staged, onCheckedChange = { onStage() }, enabled = !busy)
                Spacer(Modifier.width(KeryxSpacing.xs))
            } else {
                Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                    Text(
                        f.status,
                        fontFamily = FontFamily.Monospace,
                        fontSize = KeryxType.caption,
                        fontWeight = FontWeight.Bold,
                        color = tint,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.width(KeryxSpacing.l))
            }
            Column(Modifier.weight(1f).padding(vertical = KeryxSpacing.xs)) {
                Text(
                    name,
                    fontFamily = FontFamily.Monospace,
                    fontSize = KeryxType.body,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotEmpty()) {
                    Text(
                        subtitle,
                        fontFamily = FontFamily.Monospace,
                        fontSize = KeryxType.micro,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(KeryxSpacing.s))
            DiffStat(f.added, f.removed)
        }
        KeryxMenu(expanded = menu, onDismiss = { menu = false }) {
            KeryxMenuRow(KeryxGlyphs.FileClip, stringResource(R.string.agent_forge_open_file)) {
                menu = false
                onOpen()
            }
            if (stageable) {
                KeryxMenuRow(
                    if (f.staged) KeryxGlyphs.Close else KeryxGlyphs.Check,
                    if (f.staged) stringResource(R.string.work_ship_unstage) else stringResource(R.string.work_ship_stage),
                ) {
                    menu = false
                    if (!busy) onStage()
                }
            }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun CommitSheet(
    viewModel: ChatViewModel,
    status: ShipyardStatus?,
    onDismiss: () -> Unit,
) {
    val yard = viewModel.shipyard
    val ctx by yard.commitContext.collectAsState()
    val busy by yard.busy.collectAsState()
    var message by remember { mutableStateOf("") }
    var push by remember { mutableStateOf(false) }
    val haptics = LocalKeryxHaptics.current
    KeryxSheet(onDismiss = onDismiss, title = stringResource(R.string.work_ship_commit)) {
        Column(Modifier.padding(horizontal = KeryxSpacing.gutter).padding(bottom = KeryxSpacing.gutter)) {
            val st = status
            Text(
                if (st != null && st.staged > 0) pluralStringResource(R.plurals.work_ship_staged_files, st.staged, st.staged)
                else stringResource(R.string.work_ship_nothing_staged),
                fontSize = KeryxType.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(KeryxSpacing.m))
            OutlinedTextField(
                value = message,
                onValueChange = { message = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.work_ship_message)) },
                shape = RoundedCornerShape(KeryxRadius.field),
                minLines = 2,
                maxLines = 6,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
            )
            ctx?.recentSubjects?.takeIf { it.isNotEmpty() }?.let { recent ->
                Spacer(Modifier.height(KeryxSpacing.m))
                Text(stringResource(R.string.work_ship_recent), fontSize = KeryxType.micro, letterSpacing = 1.4.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                recent.take(4).forEach { s ->
                    Text(s, fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = KeryxSpacing.xs))
                }
            }
            Spacer(Modifier.height(KeryxSpacing.s))
            // A switch-like row: the whole row flips it, not only the box.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(KeryxRadius.field))
                    .clickable { push = !push }
                    .heightIn(min = KeryxSpacing.rowMin),
            ) {
                Checkbox(checked = push, onCheckedChange = { push = it })
                Text(stringResource(R.string.work_ship_push_after), fontSize = KeryxType.body)
            }
            Spacer(Modifier.height(KeryxSpacing.m))
            ShipBarButton(
                label = if (push) stringResource(R.string.work_ship_commit_push) else stringResource(R.string.work_ship_commit),
                icon = if (push) KeryxGlyphs.ArrowUp else KeryxGlyphs.Check,
                enabled = message.isNotBlank() && !busy,
                onClick = {
                    haptics.commit()
                    yard.commit(message, push) { ok -> if (ok) onDismiss() }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun statusTint(letter: String): Color = when (letter) {
    "A", "?" -> KeryxStatus.good
    "D" -> KeryxStatus.bad
    "U" -> KeryxStatus.warn
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

/**
 * The Shipyard's action button, in the edge bar and the commit sheet: the same filled accent
 * button as every place's primary action ([outlined] for the one beside it), a row tall.
 */
@Composable
private fun ShipBarButton(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    outlined: Boolean = false,
) {
    val shape = RoundedCornerShape(KeryxRadius.field)
    if (outlined) {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            shape = shape,
            modifier = modifier.heightIn(min = KeryxSpacing.rowMin),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(KeryxSpacing.s))
            Text(label, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    } else {
        val fill = keryxAccentInk()
        Button(
            onClick = onClick,
            enabled = enabled,
            shape = shape,
            colors = ButtonDefaults.buttonColors(containerColor = fill, contentColor = contrastColorFor(fill)),
            modifier = modifier.heightIn(min = KeryxSpacing.rowMin),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(KeryxSpacing.s))
            Text(label, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
