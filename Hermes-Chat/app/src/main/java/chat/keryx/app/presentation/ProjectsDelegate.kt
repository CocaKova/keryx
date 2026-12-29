package chat.keryx.app.presentation

import chat.keryx.app.KeryxText
import chat.keryx.app.R
import chat.keryx.core.model.FolderPage
import chat.keryx.core.model.ProjectInfo
import chat.keryx.core.model.ProjectTreeNode
import chat.keryx.core.model.ProjectsCatalog
import chat.keryx.core.model.ProjectsTree
import chat.keryx.core.transport.ChatTransport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Projects — the gateway's native workspace grouping, harvested from Talaria (08-28). A
 * project is folders on the host; a session belongs to whichever project claims its cwd. The
 * door exists only where the gateway serves `projects.*` (no dead doors): the probe is the
 * overview fetch itself, sticky for the process once it has answered.
 */
class ProjectsDelegate(
    deps: GatewayDeps,
    private val transport: ChatTransport,
    private val openSession: (id: String, title: String) -> Unit,
    /** A session this door minted (2.10): the sticky model applies before it opens. */
    private val onSessionCreated: (id: String) -> Unit = {},
) {
    private val scope = deps.scope
    private val settings = deps.settings
    private val gateway get() = transport.gateway

    private val _tree = MutableStateFlow<ProjectsTree?>(null)
    val projectsTree: StateFlow<ProjectsTree?> = _tree.asStateFlow()

    private val _catalog = MutableStateFlow<ProjectsCatalog?>(null)

    /** Explicit, unarchived projects that can CLAIM a session (they have a folder). */
    val projectMoveTargets: StateFlow<List<ProjectInfo>> =
        _catalog.map { cat -> cat?.projects?.filter { !it.archived && it.anchorPath != null } ?: emptyList() }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Parents of every path the gateway already treats as a workspace, commonest first —
     *  where a folder browse is worth starting. Derived, never hardcoded. */
    val workspaceRoots: StateFlow<List<String>> =
        _tree.map { tree ->
            (tree?.projects ?: emptyList())
                .mapNotNull { it.path }
                .mapNotNull { it.trimEnd('/').substringBeforeLast('/', "").takeIf { p -> p.isNotBlank() } }
                .groupingBy { it }.eachCount()
                .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .map { it.key }
                .take(4)
        }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val _hasProjects = MutableStateFlow(false)
    val hasProjects: StateFlow<Boolean> = _hasProjects.asStateFlow()

    private val _detail = MutableStateFlow<ProjectTreeNode?>(null)
    val projectDetail: StateFlow<ProjectTreeNode?> = _detail.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val projectsError: StateFlow<String?> = _error.asStateFlow()

    /**
     * Sessions that belong to a project YOU made (2.10) — the ones the drawer's recents list
     * leaves under Projects. Not the tree's `scopedSessionIds`: the gateway puts every session
     * in that set, including the auto-detected repo buckets and the "no project" home bucket,
     * so excluding it emptied the drawer of everything but the open row (the first-walk bug).
     * Membership of an explicit project is only whole on the drill-in payload, so this reads
     * one per project after the overview; a handful of small calls, once per drawer open.
     */
    private val _explicitSessionIds = MutableStateFlow<Set<String>>(emptySet())
    val explicitSessionIds: StateFlow<Set<String>> = _explicitSessionIds.asStateFlow()

    /** One probe = the door AND the overview. A no-op on Matrix (no gateway seam). */
    private val _hidden = MutableStateFlow(settings.hiddenProjects)
    /** Auto projects this install hides (3.0), by id; per gateway, so re-read on every refresh. */
    val hiddenProjects: StateFlow<Set<String>> = _hidden.asStateFlow()

    /** Hide or show again an auto project in Keryx only; the gateway is not told. */
    fun setProjectHidden(projectId: String, hidden: Boolean) {
        val next = if (hidden) _hidden.value + projectId else _hidden.value - projectId
        settings.hiddenProjects = next
        _hidden.value = next
    }

    fun refreshProjects() {
        _hidden.value = settings.hiddenProjects
        val gw = gateway ?: return
        scope.launch {
            gw.projectsTree()
                .onSuccess { tree ->
                    _tree.value = tree; _hasProjects.value = true; _error.value = null
                    val explicit = tree.projects.filter { !it.isAuto && !it.isNoProject }
                    val ids = HashSet<String>()
                    for (node in explicit) {
                        gw.projectSessions(node.id).onSuccess { detail ->
                            detail?.flatSessions()?.forEach { (room, _) -> ids += room.id }
                        }
                    }
                    _explicitSessionIds.value = ids
                }
                // Said even when nothing has ever loaded: the page is reachable by link, and
                // swallowing the first failure left it on "Loading projects…" for good.
                .onFailure { _error.value = it.message?.take(120) ?: KeryxText.get(R.string.agent_unavailable) }
            gw.projectsCatalog().onSuccess { _catalog.value = it }
        }
    }

    /** Bumped on every open and close of a drill-in: a slow read for the project tapped first
     *  (or for one already closed) is dropped, never drawn over the one on screen. */
    private var detailGeneration = 0L

    fun openProjectDetail(projectId: String) {
        val gw = gateway ?: return
        _detail.value = null
        val gen = ++detailGeneration
        scope.launch {
            gw.projectSessions(projectId)
                .onSuccess { if (gen == detailGeneration) _detail.value = it }
                .onFailure { if (gen == detailGeneration) _error.value = it.message?.take(120) }
        }
    }

    fun closeProjectDetail() { detailGeneration++; _detail.value = null }

    fun createProject(name: String, folderPath: String, onDone: (String?) -> Unit) {
        val gw = gateway ?: return onDone(KeryxText.get(R.string.work_proj_not_gateway))
        scope.launch {
            val bad = folderComplaint(folderPath)
            if (bad != null) { onDone(bad); return@launch }
            gw.createProject(name, folderPath.ifBlank { null })
                .onSuccess { refreshProjects(); onDone(null) }
                .onFailure { onDone(it.message?.take(160) ?: KeryxText.get(R.string.work_proj_create_failed)) }
        }
    }

    /**
     * Why this folder can't anchor a project, or null. `projects.create` stores any string
     * without looking at the disk — a typo yields a project that fails every move later
     * (Talaria live-caught 08-17). The check belongs BEFORE the row exists; a gateway that
     * can't answer the probe is not blocked.
     */
    private suspend fun folderComplaint(folderPath: String): String? {
        val gw = gateway ?: return null
        val path = folderPath.trim()
        if (path.isBlank()) return null
        if (!path.startsWith("/") && !path.startsWith("~")) {
            return KeryxText.get(R.string.work_proj_full_folder)
        }
        val probe = gw.folderExists(path)
        if (probe.isFailure || probe.getOrDefault(true)) return null
        // A new project usually means a new folder: make it on the gateway's machine.
        return if (gw.makeFolder(path).isSuccess) null
        else KeryxText.get(R.string.work_proj_no_folder, path)
    }

    fun browseFolders(query: String, onResult: (FolderPage?) -> Unit) {
        val gw = gateway ?: return onResult(null)
        scope.launch { onResult(gw.listFolders(query).getOrNull()) }
    }

    fun deleteProject(projectId: String, onDone: (String?) -> Unit) {
        val gw = gateway ?: return onDone(KeryxText.get(R.string.work_proj_not_gateway))
        scope.launch {
            gw.deleteProject(projectId)
                .onSuccess { refreshProjects(); onDone(null) }
                .onFailure { onDone(it.message?.take(160) ?: KeryxText.get(R.string.work_proj_delete_failed)) }
        }
    }

    fun archiveProject(projectId: String, onDone: (String?) -> Unit) {
        val gw = gateway ?: return onDone(KeryxText.get(R.string.work_proj_not_gateway))
        scope.launch {
            gw.archiveProject(projectId)
                .onSuccess { refreshProjects(); onDone(null) }
                .onFailure { onDone(it.message?.take(160) ?: KeryxText.get(R.string.work_proj_archive_failed)) }
        }
    }

    /** "Pin" a session into a project = re-home its workspace. The gateway refuses mid-turn;
     *  that refusal is surfaced, not retried. */
    fun moveSessionToProject(sessionId: String, target: ProjectInfo, onDone: (String?) -> Unit) {
        val gw = gateway ?: return onDone(KeryxText.get(R.string.work_proj_not_gateway))
        val cwd = target.anchorPath ?: return onDone(KeryxText.get(R.string.work_proj_no_anchor, target.name))
        scope.launch {
            gw.moveSessionToProject(sessionId, cwd)
                .onSuccess { refreshProjects(); onDone(null) }
                .onFailure { e ->
                    val msg = e.message ?: ""
                    onDone(
                        when {
                            "busy" in msg -> KeryxText.get(R.string.work_proj_move_busy)
                            "does not exist" in msg ->
                                KeryxText.get(R.string.work_proj_move_missing, target.name, cwd)
                            else -> msg.take(160).ifBlank { KeryxText.get(R.string.work_proj_move_failed) }
                        }
                    )
                }
        }
    }

    /** New chat born inside a project's workspace; opens directly (a zero-message session
     *  isn't listed yet, so an id-lookup would park forever). */
    fun newChatInProject(node: ProjectTreeNode, onDone: (String?) -> Unit) {
        val gw = gateway ?: return onDone(KeryxText.get(R.string.work_proj_not_gateway))
        val cwd = node.path ?: return onDone(KeryxText.get(R.string.work_proj_no_folder_here))
        scope.launch {
            gw.createSessionIn(null, cwd)
                .onSuccess { id -> onSessionCreated(id); openSession(id, "New session"); onDone(null) }
                .onFailure { onDone(it.message?.take(120) ?: KeryxText.get(R.string.work_proj_session_failed)) }
        }
    }
}
