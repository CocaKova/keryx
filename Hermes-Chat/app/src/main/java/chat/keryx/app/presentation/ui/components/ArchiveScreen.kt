package chat.keryx.app.presentation.ui.components

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import chat.keryx.app.R
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BookmarkRemove
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Image as ImageIcon
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.app.data.archive.ArchiveStore
import chat.keryx.core.model.MediaKind
import chat.keryx.core.model.Message
import chat.keryx.core.model.SenderType
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.app.presentation.ui.DaySeparator
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import chat.keryx.core.protocol.MessageParser

/**
 * The Archive (1.26 "Mnemosyne") — the room's whole history as a place: full-text search, saved
 * messages, every photo and file, and a calendar that opens any day. All of it reads from the
 * local [ArchiveStore] index; tapping anything opens a live context window around that moment
 * (see [ArchiveContextViewer]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveScreen(
    viewModel: ChatViewModel,
    onDismissRequest: () -> Unit,
) {
    val progress by viewModel.archive.progress.collectAsState()
    val roomId = viewModel.currentRoom.collectAsState().value?.id
    var tab by remember { mutableStateOf(ArchiveTab.SEARCH) }
    // The moment to open: the event and the room it lives in (2.10 — across sessions, a hit
    // names its own room; the open room is only the fallback).
    var contextAnchor by remember { mutableStateOf<Pair<String, String?>?>(null) }
    var showDatePicker by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // Every open kicks a sweep: the first ever is the big backfill, later ones just catch up on
    // what's new and stop within a few dozen events.
    LaunchedEffect(roomId) {
        viewModel.archive.startSweep()
        viewModel.archive.refreshSavedIds()
    }

    KeryxSpace(
        title = stringResource(R.string.chat_archive_title),
        onClose = onDismissRequest,
        standalone = false,
        liveSlot = {
            val p = progress
            Row(verticalAlignment = Alignment.CenterVertically) {
                when {
                    p == null -> {
                        KeryxBreathingDot(KeryxStatus.idle, alive = false)
                        Spacer(Modifier.width(6.dp))
                        StatusLine(stringResource(R.string.chat_archive_waking))
                    }
                    p.running -> {
                        KeryxBreathingDot(KeryxStatus.good, alive = true)
                        Spacer(Modifier.width(6.dp))
                        StatusLine(pluralStringResource(R.plurals.chat_archive_reaching, p.indexed, "%,d".format(p.indexed)))
                    }
                    p.error != null -> {
                        KeryxBreathingDot(KeryxStatus.warn, alive = false)
                        Spacer(Modifier.width(6.dp))
                        StatusLine(pluralStringResource(R.plurals.chat_archive_error, p.indexed, "%,d".format(p.indexed), archiveErrorShown(p.error.orEmpty())))
                    }
                    else -> {
                        KeryxBreathingDot(KeryxStatus.good, alive = false)
                        Spacer(Modifier.width(6.dp))
                        StatusLine(pluralStringResource(R.plurals.chat_archive_done, p.indexed, "%,d".format(p.indexed)))
                    }
                }
            }
        },
        actions = {
            IconButton(onClick = { showDatePicker = true }) {
                Icon(
                    Icons.Default.CalendarMonth,
                    contentDescription = stringResource(R.string.chat_archive_jump_date),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        },
    ) {
        // Tab chips, in the board's lane-jump voice.
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = KeryxSpacing.gutter, vertical = KeryxSpacing.m),
        ) {
            ArchiveTab.entries.forEach { t ->
                val selected = t == tab
                val accent = MaterialTheme.colorScheme.primary
                // Selection was accent text on a 14% wash of the SAME accent: 2.96:1 on paper,
                // 4.45:1 on the void — so the one signal telling you which tab you are on was
                // the least readable thing in the row. Ground keeps the wash, label takes the
                // ink. And 7dp of padding round a 12sp cap is a 28dp target for the space's
                // primary navigation; these are 44dp now.
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 44.dp)
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (selected) accent.copy(alpha = 0.14f)
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                        )
                        .keryxPressable { tab = t }
                        .padding(horizontal = 16.dp, vertical = 7.dp),
                ) {
                    Text(
                        stringResource(t.label),
                        fontSize = KeryxType.caption,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) keryxAccentInk(accent)
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        val rooms by viewModel.rooms.collectAsState()
        val names = remember(rooms, viewModel.archive.crossSession) {
            if (viewModel.archive.crossSession) rooms.associate { it.id to it.name } else null
        }
        androidx.compose.runtime.CompositionLocalProvider(LocalArchiveRooms provides names) {
        when (tab) {
            ArchiveTab.SEARCH -> SearchTab(viewModel, progress?.indexed ?: 0) { contextAnchor = it.eventId to it.roomId }
            ArchiveTab.SAVED -> SavedTab(viewModel) { contextAnchor = it.eventId to it.roomId }
            ArchiveTab.MEDIA -> MediaTab(viewModel, roomId) { contextAnchor = it.eventId to it.roomId }
        }
        }
    }

    if (showDatePicker) {
        val dateState = rememberDatePickerState()
        val nothingThatDay = stringResource(R.string.chat_archive_nothing_that_day)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    val utc = dateState.selectedDateMillis
                    showDatePicker = false
                    if (utc != null) scope.launch {
                        viewModel.archive.eventForDate(utcDayToLocalStart(utc))?.let { contextAnchor = it to roomId }
                            ?: viewModel.toast(nothingThatDay)
                    }
                }) { Text(stringResource(R.string.chat_open)) }
            },
            dismissButton = { TextButton(onClick = { showDatePicker = false }) { Text(stringResource(R.string.chat_cancel)) } },
        ) {
            DatePicker(state = dateState, showModeToggle = false)
        }
    }

    contextAnchor?.let { (anchor, room) ->
        ArchiveContextViewer(
            viewModel, anchorId = anchor, roomId = room, onDismiss = { contextAnchor = null },
            onLeave = { contextAnchor = null; onDismissRequest() },
        )
    }
}

private enum class ArchiveTab(@androidx.annotation.StringRes val label: Int) {
    SEARCH(R.string.chat_archive_tab_search), SAVED(R.string.chat_archive_tab_saved), MEDIA(R.string.chat_archive_tab_media),
}

@Composable
private fun StatusLine(text: String) {
    Text(text, fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// --- Search ------------------------------------------------------------------------------------

@Composable
private fun SearchTab(
    viewModel: ChatViewModel,
    indexedCount: Int,
    onOpen: (ArchiveStore.Entry) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<ArchiveStore.Hit>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }
    val myId by viewModel.currentUserId.collectAsState()

    // Before a query: the newest things remembered (2.10), so the tab is never a blank page
    // over a full index. Results follow the keystrokes, debounced.
    var recent by remember { mutableStateOf<List<ArchiveStore.Entry>>(emptyList()) }
    LaunchedEffect(query, indexedCount) {
        if (query.isBlank()) {
            hits = emptyList(); searched = false
            recent = viewModel.archive.recent()
            return@LaunchedEffect
        }
        delay(250)
        hits = viewModel.archive.search(query)
        searched = true
    }

    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        singleLine = true,
        placeholder = { Text(stringResource(R.string.chat_archive_search_hint)) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        shape = RoundedCornerShape(KeryxRadius.field),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = KeryxSpacing.gutter),
    )
    // ⚠️ Empty-state copy is the ONLY thing on screen when it shows, and it is the sentence that
    // tells you what to do next. It used to be the secondary ink dimmed a further 40%, which on
    // parchment measures **2.50:1** and on the void 3.40:1 — under AA in both themes. The
    // secondary ink at full strength (5.65:1 / 7.38:1) IS the quiet voice; it does not need help.
    when {
        query.isBlank() && recent.isNotEmpty() -> LazyColumn(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = KeryxSpacing.gutter, vertical = KeryxSpacing.m),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "recent-label") {
                Text(
                    stringResource(R.string.chat_archive_recent),
                    fontSize = KeryxType.micro, fontWeight = FontWeight.Bold, letterSpacing = 2.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(recent, key = { "recent-" + it.eventId }) { e ->
                KeryxCard(onClick = { onOpen(e) }) {
                    EntryHeader(e, myId, roomName(e.roomId))
                    Spacer(Modifier.height(4.dp))
                    if (e.mediaKind != null) MediaLine(e)
                    else Text(
                        unmarked(e.body.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()),
                        fontSize = KeryxType.body, maxLines = 3, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
        query.isBlank() && indexedCount == 0 -> KeryxEmptyState(
            title = stringResource(R.string.chat_archive_empty_title),
            body = stringResource(R.string.chat_archive_empty_body),
            illustration = { ArchiveScrollIllustration() },
        )
        query.isBlank() -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text(
                stringResource(R.string.chat_archive_search_idle),
                fontSize = KeryxType.body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        searched && hits.isEmpty() -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text(
                stringResource(R.string.chat_archive_no_hits, query.trim()),
                fontSize = KeryxType.body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        else -> LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = KeryxSpacing.gutter, vertical = 12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(hits, key = { it.entry.eventId }) { hit ->
                KeryxCard(onClick = { onOpen(hit.entry) }) {
                    EntryHeader(hit.entry, myId, roomName(hit.entry.roomId))
                    Spacer(Modifier.height(4.dp))
                    if (hit.entry.mediaKind != null) {
                        MediaLine(hit.entry)
                        if (hit.snippet.isNotBlank()) Spacer(Modifier.height(2.dp))
                    }
                    if (hit.snippet.isNotBlank() || hit.entry.mediaKind == null) {
                        Text(
                            snippetAnnotated(hit.snippet, MaterialTheme.colorScheme.primary),
                            fontSize = KeryxType.body,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * What a remembered line shows: its words without the markdown the bubble renders away (3.0).
 * The index keeps the body as written; only the row drops the `**`, `__` and backticks.
 */
internal fun unmarked(text: String): String = MARKDOWN_MARKS.replace(text, "")

private val MARKDOWN_MARKS = Regex("""\*\*|__|`""")

/** ⟪match⟫ markers from the FTS snippet become bold accent spans. */
internal fun snippetRanges(raw: String): Pair<String, List<IntRange>> {
    val snippet = unmarked(raw)
    val plain = StringBuilder()
    val ranges = mutableListOf<IntRange>()
    var i = 0
    var start = -1
    while (i < snippet.length) {
        when (snippet[i]) {
            ArchiveStore.SNIP_START.single() -> start = plain.length
            ArchiveStore.SNIP_END.single() -> {
                if (start >= 0) ranges += start until plain.length
                start = -1
            }
            else -> plain.append(snippet[i])
        }
        i++
    }
    return plain.toString() to ranges
}

private fun snippetAnnotated(snippet: String, accent: androidx.compose.ui.graphics.Color): AnnotatedString {
    val (plain, ranges) = snippetRanges(snippet)
    return buildAnnotatedString {
        append(plain)
        ranges.forEach {
            addStyle(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold), it.first, it.last + 1)
        }
    }
}

// --- Saved -------------------------------------------------------------------------------------

@Composable
private fun SavedTab(
    viewModel: ChatViewModel,
    onOpen: (ArchiveStore.Entry) -> Unit,
) {
    var entries by remember { mutableStateOf<List<ArchiveStore.Entry>>(emptyList()) }
    var refreshKey by remember { mutableStateOf(0) }
    var loaded by remember { mutableStateOf(false) }
    val myId by viewModel.currentUserId.collectAsState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(refreshKey) {
        entries = viewModel.archive.saved()
        loaded = true
    }
    // Before `loaded` flips, this guard was skipped and an EMPTY LazyColumn rendered — the tab
    // opened onto a blank sheet with nothing to say for the length of the read. The wait is now
    // a state of its own, in the same voice as the emptiness it may turn into.
    if (!loaded) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text(
                stringResource(R.string.chat_archive_opening),
                fontSize = KeryxType.body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    if (entries.isEmpty()) {
        KeryxEmptyState(
            title = stringResource(R.string.chat_archive_saved_empty_title),
            body = stringResource(R.string.chat_archive_saved_empty_body),
            illustration = { ArchiveBookmarkIllustration() },
        )
        return
    }
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = KeryxSpacing.gutter, vertical = 12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(entries, key = { it.eventId }) { e ->
            KeryxCard(onClick = { onOpen(e) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        EntryHeader(e, myId, roomName(e.roomId))
                        Spacer(Modifier.height(4.dp))
                        if (e.mediaKind != null) MediaLine(e)
                        if (e.body.isNotBlank()) {
                            Text(
                                unmarked(e.body),
                                fontSize = KeryxType.body,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                                maxLines = 5,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    IconButton(onClick = {
                        scope.launch {
                            viewModel.archive.toggleSaved(
                                Message(
                                    id = e.eventId,
                                    roomId = e.roomId,
                                    sender = SenderType.OTHER,
                                    content = e.body,
                                    timestamp = e.timestamp,
                                    senderId = e.sender,
                                )
                            )
                            // toggleSaved is fire-and-forget on IO; give it a beat, then re-pull.
                            delay(150)
                            refreshKey++
                        }
                    }) {
                        Icon(
                            Icons.Default.BookmarkRemove,
                            contentDescription = stringResource(R.string.chat_action_unsave),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

// --- Media -------------------------------------------------------------------------------------

@Composable
private fun MediaTab(
    viewModel: ChatViewModel,
    roomId: String?,
    onOpen: (ArchiveStore.Entry) -> Unit,
) {
    var entries by remember { mutableStateOf<List<ArchiveStore.Entry>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    val progress by viewModel.archive.progress.collectAsState()
    LaunchedEffect(roomId, progress?.indexed) {
        entries = viewModel.archive.media()
        loaded = true
    }
    // Same blank-sheet gap as SavedTab: the guard needed `loaded`, so the unloaded case fell
    // through to an empty grid.
    if (!loaded) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text(
                stringResource(R.string.chat_archive_looking),
                fontSize = KeryxType.body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    if (entries.isEmpty()) {
        KeryxEmptyState(
            title = stringResource(R.string.chat_archive_media_empty_title),
            body = stringResource(R.string.chat_archive_media_empty_body),
            illustration = { ArchiveMediaIllustration() },
        )
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = KeryxSpacing.gutter, vertical = 12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(entries, key = { it.eventId }) { e ->
            MediaCell(e, viewModel, onOpen)
        }
    }
}

@Composable
private fun MediaCell(e: ArchiveStore.Entry, viewModel: ChatViewModel, onOpen: (ArchiveStore.Entry) -> Unit) {
    val shape = RoundedCornerShape(KeryxRadius.chip)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .aspectRatio(1f)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .clickable { onOpen(e) },
    ) {
        if (e.mediaKind == MediaKind.IMAGE.name) {
            // Grid-sized decode under an archive-only cache key: the chat's full bubbles keep
            // their own 1024px entries, the grid keeps small ones — neither evicts the other.
            val cacheKey = "arch|${e.eventId}"
            val cached = remember(cacheKey) { KeryxBitmapCache.get(cacheKey) }
            val bitmap by produceState<ImageBitmap?>(initialValue = cached, cacheKey) {
                if (cached != null) return@produceState
                value = viewModel.media.loadMessageMedia(e.roomId, e.eventId)?.let { bytes ->
                    decodeSampledAsync(bytes, targetPx = 384)?.also { KeryxBitmapCache.put(cacheKey, it) }
                }
            }
            val bmp = bitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = e.fileName.ifBlank { stringResource(R.string.chat_image) },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                KeryxBreathingDot(KeryxStatus.idle, alive = true)
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(6.dp)) {
                Icon(
                    when (e.mediaKind) {
                        MediaKind.VIDEO.name -> Icons.Default.PlayCircle
                        MediaKind.AUDIO.name -> Icons.AutoMirrored.Filled.VolumeUp
                        else -> Icons.Default.InsertDriveFile
                    },
                    contentDescription = e.mediaKind,
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                    modifier = Modifier.size(28.dp),
                )
                if (e.fileName.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        e.fileName,
                        fontSize = KeryxType.micro,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

// --- Shared bits -------------------------------------------------------------------------------

/** Across sessions a card says whose session it came from; on Matrix the room is the screen. */
@Composable
private fun roomName(roomId: String): String? {
    val vm = LocalArchiveRooms.current ?: return null
    return vm[roomId]
}

/** Session id → title, provided by the screen for the cards (null on the Matrix door). */
private val LocalArchiveRooms = androidx.compose.runtime.staticCompositionLocalOf<Map<String, String>?> { null }

@Composable
private fun EntryHeader(e: ArchiveStore.Entry, myId: String?, roomName: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = senderLabel(e.sender, myId, stringResource(R.string.chat_you)) + (roomName?.let { " · $it" } ?: ""),
            fontSize = KeryxType.micro,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = archiveDate(e.timestamp),
            fontSize = KeryxType.micro,
            color = chat.keryx.app.theme.quietInk(alpha = 0.7f),
        )
    }
}

@Composable
private fun MediaLine(e: ArchiveStore.Entry) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            when (e.mediaKind) {
                MediaKind.IMAGE.name -> Icons.Default.ImageIcon
                MediaKind.VIDEO.name -> Icons.Default.PlayCircle
                MediaKind.AUDIO.name -> Icons.AutoMirrored.Filled.VolumeUp
                else -> Icons.Default.InsertDriveFile
            },
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            e.fileName.ifBlank { e.mediaKind?.lowercase() ?: stringResource(R.string.chat_reply_attachment) },
            fontSize = KeryxType.caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal fun senderLabel(sender: String, myId: String?, you: String = "You"): String =
    if (sender == myId) you else sender.removePrefix("@").substringBefore(':')

private fun archiveDate(ts: Long): String =
    java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT, java.util.Locale.getDefault())
        .format(java.util.Date(ts))

/** The M3 date picker hands back UTC midnight; the archive thinks in local days. */
internal fun utcDayToLocalStart(utcMidnight: Long): Long {
    val utc = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
        .apply { timeInMillis = utcMidnight }
    return java.util.Calendar.getInstance().apply {
        clear()
        set(
            utc.get(java.util.Calendar.YEAR),
            utc.get(java.util.Calendar.MONTH),
            utc.get(java.util.Calendar.DAY_OF_MONTH),
        )
    }.timeInMillis
}

// --- Context viewer ----------------------------------------------------------------------------

/**
 * A live window into the timeline around one moment: the anchor highlighted, ~25 messages each
 * way, "earlier" / "later" reaching further (server-fetching gaps as needed). Read-only on
 * purpose — this is a viewing instrument, the conversation stays in the chat.
 */
@Composable
fun ArchiveContextViewer(
    viewModel: ChatViewModel,
    anchorId: String,
    roomId: String? = null,
    onDismiss: () -> Unit,
    /** Leave the Archive itself (3.0): the X does that; the arrow and back step out to the list. */
    onLeave: (() -> Unit)? = null,
) {
    var items by remember(anchorId) { mutableStateOf<List<Message>>(emptyList()) }
    var loading by remember(anchorId) { mutableStateOf(true) }
    var extending by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(anchorId) {
        val loadedItems = viewModel.archive.context(anchorId, roomId).filter { visibleInContext(it) }
        items = loadedItems
        loading = false
        val anchorIndex = loadedItems.indexOfFirst { it.id == anchorId }
        if (anchorIndex >= 0) listState.scrollToItem((anchorIndex + 1).coerceAtLeast(0))
    }

    val title = items.firstOrNull { it.id == anchorId }
        ?.let { java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, java.util.Locale.getDefault()).format(java.util.Date(it.timestamp)) }
        ?: stringResource(R.string.chat_archive_context)

    KeryxSpace(title = title, onClose = onLeave ?: onDismiss, onBack = if (onLeave != null) onDismiss else null) {
        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                KeryxBreathingDot(KeryxStatus.good, alive = true, size = 10.dp)
            }
            return@KeryxSpace
        }
        if (items.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.chat_archive_context_failed),
                    fontSize = KeryxType.body,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@KeryxSpace
        }
        LazyColumn(
            state = listState,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = KeryxSpacing.gutter, vertical = KeryxSpacing.s),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "earlier") {
                ReachButton(stringResource(R.string.chat_archive_reach_earlier), extending) {
                    val first = items.firstOrNull() ?: return@ReachButton
                    scope.launch {
                        extending = true
                        val older = viewModel.archive.context(first.id, roomId, before = 25, after = 0)
                            .filter { visibleInContext(it) }
                        items = (older + items).distinctBy { it.id }.sortedBy { it.timestamp }
                        extending = false
                    }
                }
            }
            itemsIndexed(items, key = { _, m -> m.id }) { index, m ->
                Column {
                    val prev = items.getOrNull(index - 1)
                    if (prev == null || !sameDay(prev.timestamp, m.timestamp)) DaySeparator(m.timestamp)
                    ContextRow(m, anchor = m.id == anchorId, viewModel)
                }
            }
            item(key = "later") {
                ReachButton(stringResource(R.string.chat_archive_reach_later), extending) {
                    val last = items.lastOrNull() ?: return@ReachButton
                    scope.launch {
                        extending = true
                        val newer = viewModel.archive.context(last.id, roomId, before = 0, after = 25)
                            .filter { visibleInContext(it) }
                        items = (items + newer).distinctBy { it.id }.sortedBy { it.timestamp }
                        extending = false
                    }
                }
            }
        }
    }
}

/** Same visibility rule the chat applies: telemetry and empty tool-carrier chunks stay out.
 *  Marker-stripping is agent-only — a human quoting a ⟦keryx⟧ marker is using words (mention,
 *  not use), so their text is judged and rendered as-is. */
private fun visibleInContext(m: Message): Boolean {
    if (m.sender == SenderType.HERMES && isTelemetryMessage(m)) return false
    if (m.mediaKind != null) return true
    return if (m.sender == SenderType.HERMES) {
        MessageParser.extractKeryx(m.content).text.isNotBlank()
    } else {
        m.content.isNotBlank()
    }
}

private fun sameDay(a: Long, b: Long): Boolean {
    val ca = java.util.Calendar.getInstance().apply { timeInMillis = a }
    val cb = java.util.Calendar.getInstance().apply { timeInMillis = b }
    return ca.get(java.util.Calendar.YEAR) == cb.get(java.util.Calendar.YEAR) &&
        ca.get(java.util.Calendar.DAY_OF_YEAR) == cb.get(java.util.Calendar.DAY_OF_YEAR)
}

@Composable
private fun ReachButton(label: String, busy: Boolean, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
        if (busy) {
            KeryxBreathingDot(KeryxStatus.good, alive = true)
        } else {
            TextButton(onClick = onClick) {
                Text(label, fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun ContextRow(m: Message, anchor: Boolean, viewModel: ChatViewModel) {
    val isMe = m.sender == SenderType.ME
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(KeryxRadius.card)
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = if (isMe) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.86f)
                .clip(shape)
                .background(
                    if (isMe) accent.copy(alpha = 0.13f)
                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                )
                .let {
                    if (anchor) it.background(accent.copy(alpha = 0.10f))
                        .padding(1.dp)
                    else it
                }
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (isMe) stringResource(R.string.chat_you) else senderLabel(m.senderName.ifBlank { m.senderId }, null),
                    fontSize = KeryxType.micro,
                    fontWeight = FontWeight.SemiBold,
                    color = if (anchor) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                        .format(java.util.Date(m.timestamp)),
                    fontSize = KeryxType.micro,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(3.dp))
            // Bound to a local: `mediaKind` is a public property of a different module now
            // (:core), and Kotlin will not smart-cast across that boundary.
            val mediaKind = m.mediaKind
            if (mediaKind != null) {
                MessageMedia(
                    loadKey = m.id,
                    kind = mediaKind,
                    fileName = m.fileName,
                    textColor = MaterialTheme.colorScheme.onSurface,
                    loader = { viewModel.media.loadMessageMedia(m.roomId, m.id) },
                    roomId = m.roomId,
                    mediaPath = m.mediaUrl?.takeIf { it.startsWith("/") },
                )
                if (MessageParser.extractKeryx(m.content).text.isNotBlank() && m.content != m.fileName) {
                    Spacer(Modifier.height(3.dp))
                }
            }
            val body = if (m.sender == SenderType.HERMES) {
                MessageParser.extractKeryx(m.content).text.trim()
            } else {
                m.content.trim()
            }
            if (body.isNotBlank() && (m.mediaKind == null || body != m.fileName.trim())) {
                MessageContent(
                    content = body,
                    textColor = MaterialTheme.colorScheme.onSurface,
                    isAgent = m.sender == SenderType.HERMES,
                    // The Archive reads one stored message at a time — there is no run here to
                    // lift a tool call into and no message-level reasoning field to ride, so this
                    // is the one surface that draws both inline.
                    inlineTools = true,
                    inlineReasoning = true,
                )
            }
        }
    }
}

/**
 * The indexers' own status words are English and fixed (they also land in logs); say the known
 * ones in the app's language. Anything else is the transport's error text, passed through.
 */
@Composable
private fun archiveErrorShown(error: String): String = when (error) {
    "sweep failed" -> stringResource(R.string.p2_archive_sweep_failed)
    "no timeline yet" -> stringResource(R.string.p2_archive_no_timeline)
    "backfill resume failed — will restart" -> stringResource(R.string.p2_archive_resume_failed)
    "gateway not connected" -> stringResource(R.string.p2_archive_not_connected)
    else -> error
}
