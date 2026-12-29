package chat.keryx.app.presentation.ui.components

import chat.keryx.app.R
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.core.model.ProjectTreeNode
import chat.keryx.core.model.RoomProfile
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.app.presentation.ui.formatRelativeTime

/**
 * PROJECTS — the gateway's native workspace grouping, rendered for a phone.
 *
 * A project is a workspace (folders on the host); a session belongs to whichever project
 * claims its cwd. This space lists every project the gateway knows — explicit ones from
 * projects.db and auto-discovered repos — and drills into one as a flat, recency-ordered
 * session list (lanes become quiet group labels, not a tree: nobody walks a repo tree on a
 * phone). Sessions open on the chat floor like any other; the Home bucket stays out of
 * the list because the drawer already IS the Home bucket.
 *
 * 3.2 "Ordered" (docs/FEEL.md): the place's one primary action sits in the bar along the bottom
 * edge (a new project on the list, a new chat inside one); projects and sessions are calm rows
 * in inset groups; a project's other verbs are its long-press; "show hidden" waits in the ⋯.
 */
@Composable
fun ProjectsSpace(
    viewModel: ChatViewModel,
    /** (session id, session title) — the title travels because project sessions can be
     *  excluded from the conversation list (cron runs, other-machine work), so nothing on
     *  the chat floor could name them (0.6.7 invariant). */
    onOpenSession: (String, String) -> Unit,
    onClose: () -> Unit,
) {
    val tree by viewModel.projects.projectsTree.collectAsState()
    val detail by viewModel.projects.projectDetail.collectAsState()
    val error by viewModel.projects.projectsError.collectAsState()
    LaunchedEffect(Unit) { viewModel.projects.refreshProjects() }

    // Two-level place: the overview list, or one project's sessions. Back inside the space
    // returns to the overview before the space itself closes.
    var openId by remember { mutableStateOf<String?>(null) }
    androidx.activity.compose.BackHandler(enabled = openId != null) {
        openId = null
        viewModel.projects.closeProjectDetail()
    }

    var showCreate by remember { mutableStateOf(false) }
    if (showCreate) {
        CreateProjectDialog(
            viewModel = viewModel,
            onDismiss = { showCreate = false },
            onCreate = { name, path, done -> viewModel.projects.createProject(name, path, done) },
        )
    }

    val hidden by viewModel.projects.hiddenProjects.collectAsState()
    var showHidden by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val allNodes = (tree?.projects ?: emptyList()).filter { !it.isNoProject }
    // Only auto projects can be hidden; an id left over from one that has since gone counts for nothing.
    val hiddenCount = allNodes.count { it.isAuto && it.id in hidden }
    val nodes = if (showHidden) allNodes else allNodes.filterNot { it.isAuto && it.id in hidden }
    val openNode = openId?.let { id -> nodes.firstOrNull { it.id == id } }
    // The empty state carries its own "make the first one" button, so no bar then: two buttons
    // for one thing would be two primary actions.
    val noProjects = openNode == null && tree != null && nodes.isEmpty()
    val hiddenLabel = if (showHidden) stringResource(R.string.work_proj_hide_hidden)
        else stringResource(R.string.work_proj_show_hidden, hiddenCount)
    val newProjectLabel = stringResource(R.string.work_proj_new)
    val newChatLabel = stringResource(R.string.work_proj_new_chat_here)
    // The one primary action (glyph, label, what it does), or none: a new chat inside a project
    // that has a folder, a new project on the list, nothing over the empty state.
    val shownNode = openNode?.let { detail ?: it }
    val barAction: Triple<ImageVector, String, () -> Unit>? = when {
        shownNode != null -> if (shownNode.path == null) null else Triple(KeryxGlyphs.NewChat, newChatLabel, {
            viewModel.projects.newChatInProject(shownNode) { err ->
                if (err == null) onClose() // straight to the fresh chat
            }
        })
        noProjects -> null
        else -> Triple(KeryxGlyphs.Plus, newProjectLabel, { showCreate = true })
    }

    KeryxSpace(
        title = openNode?.label?.uppercase() ?: stringResource(R.string.work_projects),
        // 3.0: one meaning per button, as in every place. The arrow steps out of a project to
        // the list; the X leaves Projects from wherever you are.
        onClose = onClose,
        onBack = if (openId != null) ({ openId = null; viewModel.projects.closeProjectDetail() }) else null,
        standalone = false,
        actions = {
            // Everything on the list that is not its primary action. Showing the hidden ones
            // used to be a link under the last card; it is here now, and reachable even when
            // every project is hidden (the list was the empty state then, with no link on it).
            if (openNode == null) KeryxMoreMenu(
                contentDescription = stringResource(R.string.places32_projects_more),
                items = buildList {
                    if (hiddenCount > 0) add(KeryxMenuItem(KeryxGlyphs.Scope, hiddenLabel) { showHidden = !showHidden })
                },
            )
        },
        // The one primary action, full width along the bottom edge, in the thumb's seat: a new
        // project on the list; inside a project, a new chat in its folder.
        bottomBar = if (barAction != null) {
            { ProjectsEdgeBar(barAction.first, barAction.second, barAction.third) }
        } else null,
    ) {
        if (openNode != null) {
            ProjectDetail(
                node = detail ?: openNode,
                hydrating = detail == null,
                onOpenSession = onOpenSession,
            )
            return@KeryxSpace
        }

        if (noProjects) {
            KeryxEmptyState(
                title = stringResource(R.string.work_proj_none),
                body = stringResource(R.string.work_proj_none_body),
                illustration = { ProjectsFolderIllustration() },
                actionLabel = stringResource(R.string.work_proj_new),
                onAction = { showCreate = true },
            )
            return@KeryxSpace
        }

        LazyColumn(
            // The list fades as it reaches the edge bar, so rows slide under the edge instead of
            // being sliced by it; the bottom padding lets the last row clear it.
            modifier = Modifier.weight(1f).keryxEdgeFade(bottom = KeryxSpacing.l),
            contentPadding = PaddingValues(
                start = KeryxSpacing.gutter, end = KeryxSpacing.gutter,
                top = KeryxSpacing.xs, bottom = KeryxSpacing.xl,
            ),
        ) {
            if (nodes.isEmpty()) {
                item(key = "loading") {
                    Text(
                        error ?: stringResource(R.string.work_proj_loading),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = KeryxType.body,
                        lineHeight = 19.sp,
                        modifier = Modifier.padding(KeryxSpacing.l),
                    )
                }
            }
            // One inset group: every project is the same kind of thing.
            if (nodes.isNotEmpty()) item(key = "projects") {
                KeryxHubGroup {
                    nodes.forEachIndexed { i, node ->
                        // Keyed: a row's open menu or delete confirmation stays with its project when the
                        // list changes under it, so delete never lands on whichever project slid into place.
                        key(node.id) {
                            if (i > 0) KeryxHubDivider()
                            ProjectRow(
                                node = node,
                                onOpen = {
                                    openId = node.id
                                    viewModel.projects.openProjectDetail(node.id)
                                },
                                // Only an EXPLICIT project is a row someone made and can unmake; an
                                // auto-discovered repo has nothing to delete but the repo itself.
                                onArchive = if (node.isAuto) null else { done ->
                                    viewModel.projects.archiveProject(node.id, done)
                                },
                                onDelete = if (node.isAuto) null else { done ->
                                    viewModel.projects.deleteProject(node.id, done)
                                },
                                // An auto project can't be removed on stock Hermes, only hidden here (3.0).
                                hidden = node.isAuto && node.id in hidden,
                                onHide = if (!node.isAuto) null else { hide ->
                                    viewModel.projects.setProjectHidden(node.id, hide)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The place's one primary action, in the bar along the bottom edge (as on Bots). */
@Composable
private fun ProjectsEdgeBar(icon: ImageVector, label: String, onClick: () -> Unit) {
    KeryxEdgeBar {
        val fill = keryxAccentInk()
        Button(
            onClick = onClick,
            shape = RoundedCornerShape(KeryxRadius.field),
            colors = ButtonDefaults.buttonColors(containerColor = fill, contentColor = contrastColorFor(fill)),
            modifier = Modifier.weight(1f).heightIn(min = KeryxSpacing.rowMin),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(KeryxSpacing.s))
            Text(label, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A project wears a room's light: the same stable identity hue the drawer gives a room
 *  (hash of the id, darkened on parchment by [roomLight]); an explicit server `color` wins. */
@Composable
private fun tintFor(node: ProjectTreeNode): Color {
    node.color?.let { hex ->
        runCatching { return Color(android.graphics.Color.parseColor(hex)) }
    }
    return roomLight(node.id)
}

/**
 * One project, as a calm row (3.2): its folder in the project's own light, the name, one line
 * of what is in it, a chevron. Tap opens it; long-press shows what else it can do (archive,
 * hide, delete), with the folder and the newest sessions at the menu's head.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProjectRow(
    node: ProjectTreeNode,
    onOpen: () -> Unit,
    /** Shelve this project (null where the row isn't someone's to unmake). */
    onArchive: ((done: (String?) -> Unit) -> Unit)? = null,
    /** Forget the row entirely — folder and sessions untouched. */
    onDelete: ((done: (String?) -> Unit) -> Unit)? = null,
    /** This auto project is hidden in Keryx and only on screen because hidden ones are shown. */
    hidden: Boolean = false,
    /** Hide (true) or show again (false) an auto project, in Keryx only. */
    onHide: ((Boolean) -> Unit)? = null,
) {
    val haptics = LocalKeryxHaptics.current
    val snack = LocalKeryxSnack.current
    var menuOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    fun report(err: String?, ok: String) {
        snack.show(err ?: ok)
    }
    val source = remember { MutableInteractionSource() }
    val sessions = pluralStringResource(R.plurals.work_proj_sessions, node.sessionCount.toInt(), node.sessionCount.toInt())
    // A discovered repo, not a project someone declared: labeled in the detail line so the
    // difference stays visible instead of silently blended.
    val autoTag = if (node.isAuto) stringResource(R.string.work_proj_auto) else null
    val meta = listOfNotNull(
        autoTag,
        sessions,
        node.lastActiveMs.takeIf { it > 0L }?.let { formatRelativeTime(it) },
    ).joinToString(" · ")
    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                // A hidden one, shown on request, reads as set aside.
                .then(if (hidden) Modifier.alpha(0.5f) else Modifier)
                .keryxPressScale(source, scale = GROUPED_PRESS_SCALE)
                .clip(RoundedCornerShape(KeryxRadius.field))
                .combinedClickable(
                    interactionSource = source,
                    indication = androidx.compose.material3.ripple(),
                    onLongClickLabel = stringResource(R.string.work_proj_actions, node.label),
                    onLongClick = { haptics.press(); menuOpen = true },
                    onClick = onOpen,
                )
                .heightIn(min = KeryxSpacing.rowMin)
                .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.m),
        ) {
            // The project's identity hue (it was a rail down the card's edge) on its folder.
            Icon(
                KeryxGlyphs.Folder, contentDescription = null,
                tint = tintFor(node),
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(KeryxSpacing.l))
            Column(Modifier.weight(1f)) {
                Text(
                    text = node.label,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = KeryxType.title,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = meta,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = KeryxType.caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(KeryxSpacing.s))
            Icon(
                KeryxGlyphs.ChevronRight, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.size(20.dp),
            )
        }
        val archivedMsg = stringResource(R.string.work_proj_archived, node.label)
        val hiddenMsg = stringResource(R.string.work_proj_hidden_toast, node.label)
        KeryxMenu(expanded = menuOpen, onDismiss = { menuOpen = false }) {
            // The head: the facts the calm row leaves out (the folder, the newest sessions), one
            // long-press away instead of gone.
            Column(Modifier.padding(horizontal = KeryxSpacing.gutter, vertical = KeryxSpacing.s)) {
                Text(node.label, fontSize = KeryxType.body, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                node.path?.let {
                    Text(
                        it, fontSize = KeryxType.micro, fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                node.previewSessions.take(3).forEach { s ->
                    Text(
                        s.name, fontSize = KeryxType.micro,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            androidx.compose.material3.HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
            )
            KeryxMenuRow(KeryxGlyphs.ChevronRight, stringResource(R.string.chat_open)) {
                menuOpen = false
                onOpen()
            }
            onArchive?.let { archive ->
                KeryxMenuRow(KeryxGlyphs.Archive, stringResource(R.string.work_proj_archive)) {
                    menuOpen = false
                    archive { report(it, archivedMsg) }
                }
            }
            onHide?.let { hide ->
                KeryxMenuRow(KeryxGlyphs.Scope, stringResource(if (hidden) R.string.work_proj_unhide else R.string.work_proj_hide)) {
                    menuOpen = false
                    hide(!hidden)
                    if (!hidden) snack.show(hiddenMsg)
                }
            }
            onDelete?.let {
                KeryxMenuRow(KeryxGlyphs.Trash, stringResource(R.string.work_proj_delete), destructive = true) {
                    menuOpen = false
                    confirmDelete = true
                }
            }
        }
    }
    if (confirmDelete && onDelete != null) {
        val deletedMsg = stringResource(R.string.work_proj_deleted, node.label)
        AlertDialog(
            shape = RoundedCornerShape(KeryxRadius.sheet),
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.work_proj_delete_title, node.label), fontSize = KeryxType.titleLarge) },
            text = {
                Text(
                    // The reassurance that makes this safe to tap: a project is a grouping
                    // row, and deleting it is not deleting anyone's work.
                    stringResource(R.string.work_proj_delete_body),
                    fontSize = KeryxType.body,
                    lineHeight = 18.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete { report(it, deletedMsg) }
                }) { Text(stringResource(R.string.work_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.mk_cancel)) } },
        )
    }
}

/**
 * One project's sessions, newest first. A run of sessions on one lane is one inset group under
 * the lane's name (lanes were captions between loose rows); "New chat here" is the bar below.
 */
@Composable
private fun ProjectDetail(
    node: ProjectTreeNode,
    hydrating: Boolean,
    onOpenSession: (String, String) -> Unit,
) {
    val flat = node.flatSessions()
    // Consecutive sessions on the same lane share a group, so the order stays newest first.
    val runs = remember(flat) {
        buildList<Pair<String, MutableList<RoomProfile>>> {
            flat.forEach { (session, lane) ->
                val last = lastOrNull()
                if (last != null && last.first == lane) last.second.add(session)
                else add(lane to mutableListOf(session))
            }
        }
    }
    // Opening a project fans its sessions out (FEEL "Projects"): they come down out of the
    // project's head one after another, once per opening. Reduce motion shows them in place.
    val fan = rememberKeryxDeal(node.id)
    val reducedFan by rememberReducedMotion()
    LazyColumn(
        modifier = Modifier.fillMaxSize().keryxEdgeFade(bottom = KeryxSpacing.l),
        contentPadding = PaddingValues(
            start = KeryxSpacing.gutter, end = KeryxSpacing.gutter,
            top = KeryxSpacing.xs, bottom = KeryxSpacing.xl,
        ),
    ) {
        node.path?.let { path ->
            item(key = "path") {
                Text(
                    path,
                    fontSize = KeryxType.micro,
                    fontFamily = FontFamily.Monospace,
                    color = chat.keryx.app.theme.quietInk(alpha = 0.55f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = KeryxSpacing.l, bottom = KeryxSpacing.xs),
                )
            }
        }
        if (flat.isEmpty()) {
            item(key = "empty") {
                Text(
                    if (hydrating) stringResource(R.string.work_proj_loading_sessions) else stringResource(R.string.work_proj_no_sessions),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = KeryxType.body,
                    modifier = Modifier.padding(KeryxSpacing.l),
                )
            }
        }
        runs.forEachIndexed { r, (lane, sessions) ->
            item(key = "lane-$r-${sessions.first().id}") {
                KeryxHubGroup(label = lane.takeIf { it.isNotBlank() && flat.size > 1 }) {
                    sessions.forEachIndexed { i, session ->
                        if (i > 0) KeryxHubDivider()
                        Box(Modifier.keryxDealt(fan, session.id, reducedFan, fromY = -KeryxSpacing.m)) {
                            ProjectSessionRow(session) { onOpenSession(session.id, session.name) }
                        }
                    }
                }
            }
        }
    }
}

/** A session in a project: a live dot when it is working, its title, one line of facts, a chevron. */
@Composable
private fun ProjectSessionRow(session: RoomProfile, onOpen: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val meta = buildList {
        if (session.timestamp > 0L) add(formatRelativeTime(session.timestamp))
        if (session.messageCount > 0L) add(pluralStringResource(R.plurals.work_proj_msgs, session.messageCount.toInt(), session.messageCount.toInt()))
        session.source.takeIf { it.isNotBlank() && it != "unknown" }?.let { add(it) }
    }.joinToString(" · ")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .keryxPressScale(source, scale = GROUPED_PRESS_SCALE)
            .clip(RoundedCornerShape(KeryxRadius.field))
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), onClick = onOpen)
            .heightIn(min = KeryxSpacing.rowMin)
            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.m),
    ) {
        // The leading seat is the same 22 dp as a project's folder, so the dividers line up.
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(8.dp).clip(CircleShape).background(
                    if (session.isActive) MaterialTheme.colorScheme.secondary
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                ),
            )
        }
        Spacer(Modifier.width(KeryxSpacing.l))
        Column(Modifier.weight(1f)) {
            Text(
                text = session.name,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = KeryxType.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = KeryxType.caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(KeryxSpacing.s))
        Icon(
            KeryxGlyphs.ChevronRight, contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun CreateProjectDialog(
    viewModel: ChatViewModel,
    onDismiss: () -> Unit,
    onCreate: (name: String, path: String, done: (String?) -> Unit) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var path by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val roots by viewModel.projects.workspaceRoots.collectAsState()
    AlertDialog(
        shape = RoundedCornerShape(KeryxRadius.sheet),
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.work_proj_new), fontSize = KeryxType.titleLarge) },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = { Text(stringResource(R.string.work_proj_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                GatewayFolderField(
                    viewModel = viewModel,
                    value = path,
                    onValueChange = { path = it; err = null },
                    suggestions = roots,
                )
                Text(
                    // The one fact that makes this form make sense: grouping is by workspace.
                    stringResource(R.string.work_proj_new_body),
                    fontSize = KeryxType.micro,
                    lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                err?.let {
                    Text(
                        it, color = MaterialTheme.colorScheme.error, fontSize = KeryxType.micro,
                        modifier = Modifier.padding(top = KeryxSpacing.s),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && !busy,
                onClick = {
                    busy = true
                    onCreate(name.trim(), path.trim()) { e ->
                        busy = false
                        if (e == null) onDismiss() else err = e
                    }
                },
            ) { Text(if (busy) stringResource(R.string.work_creating) else stringResource(R.string.work_create)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.mk_cancel)) } },
    )
}
