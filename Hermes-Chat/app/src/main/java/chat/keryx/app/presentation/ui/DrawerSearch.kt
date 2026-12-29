package chat.keryx.app.presentation.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import chat.keryx.app.R
import chat.keryx.app.data.archive.ArchiveStore
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.app.presentation.ui.components.GROUPED_PRESS_SCALE
import chat.keryx.app.presentation.ui.components.KeryxGlyphs
import chat.keryx.app.presentation.ui.components.KeryxRadius
import chat.keryx.app.presentation.ui.components.KeryxSpacing
import chat.keryx.app.presentation.ui.components.KeryxType
import chat.keryx.app.presentation.ui.components.contrastColorFor
import chat.keryx.app.presentation.ui.components.keryxPressScale
import chat.keryx.app.presentation.ui.components.senderLabel
import chat.keryx.app.presentation.ui.components.snippetRanges
import chat.keryx.app.presentation.ui.components.unmarked
import chat.keryx.core.model.MediaKind
import kotlinx.coroutines.delay

/*
 * The drawer's search (3.2 navigation): the one field reaches the sessions, the places and the
 * commands as it always did, and now the words inside every remembered message and every file
 * too. It reads the Archive's own local index (viewModel.archive — the same search, saved and
 * media calls the Archive place makes), so there is one index and two ways into it.
 */

/** What the search looks through. EVERYTHING is the field's own default. */
internal enum class DrawerSearchFilter { EVERYTHING, SAVED, MEDIA }

/** What the local index answered for the field. [loaded] is false until the first read lands. */
@Immutable
internal data class DrawerFinds(
    val messages: List<ArchiveStore.Hit> = emptyList(),
    val files: List<ArchiveStore.Hit> = emptyList(),
    val loaded: Boolean = false,
)

/**
 * Reads the Archive's index for the drawer. Everything: full-text hits for a query of two or
 * more letters, split into messages and files (a file also matches by its name). Saved and
 * Media: those lists, narrowed by the query when there is one and by [roomScope] when the chat's
 * ⋯ asked for one chat's files. Debounced, so typing doesn't spray reads; nothing runs while
 * [active] is false (the drawer is composed while shut).
 */
@Composable
internal fun rememberDrawerFinds(
    viewModel: ChatViewModel,
    query: String,
    filter: DrawerSearchFilter,
    roomScope: String?,
    active: Boolean,
): State<DrawerFinds> {
    val finds = remember { mutableStateOf(DrawerFinds()) }
    val progress by viewModel.archive.progress.collectAsState()
    // The index grows while a sweep runs: re-ask every hundred new entries, not every one.
    val growth = (progress?.indexed ?: 0) / 100
    LaunchedEffect(query, filter, roomScope, active, growth) {
        if (!active || !viewModel.archive.available) {
            finds.value = DrawerFinds()
            return@LaunchedEffect
        }
        val q = query.trim()
        val inScope: (ArchiveStore.Entry) -> Boolean = { e -> roomScope == null || e.roomId == roomScope }
        val matches: (ArchiveStore.Entry) -> Boolean = { e ->
            q.isEmpty() || e.body.contains(q, ignoreCase = true) || e.fileName.contains(q, ignoreCase = true)
        }
        when (filter) {
            DrawerSearchFilter.EVERYTHING -> {
                if (q.length < 2) {
                    finds.value = DrawerFinds()
                    return@LaunchedEffect
                }
                delay(250)
                val hits = viewModel.archive.search(q).filter { inScope(it.entry) }
                val byName = viewModel.archive.media(roomScope)
                    .filter { inScope(it) && it.fileName.contains(q, ignoreCase = true) }
                    .map { ArchiveStore.Hit(it, "") }
                finds.value = DrawerFinds(
                    messages = hits.filter { it.entry.mediaKind == null }.take(MESSAGE_HITS),
                    files = (hits.filter { it.entry.mediaKind != null } + byName)
                        .distinctBy { it.entry.eventId }
                        .take(FILE_HITS),
                    loaded = true,
                )
            }
            DrawerSearchFilter.SAVED -> {
                if (q.isNotEmpty()) delay(200)
                val kept = viewModel.archive.saved(roomScope).filter { inScope(it) && matches(it) }
                finds.value = DrawerFinds(messages = kept.map { ArchiveStore.Hit(it, "") }, loaded = true)
            }
            DrawerSearchFilter.MEDIA -> {
                if (q.isNotEmpty()) delay(200)
                val media = viewModel.archive.media(roomScope).filter { inScope(it) && matches(it) }.take(MEDIA_ROWS)
                finds.value = DrawerFinds(files = media.map { ArchiveStore.Hit(it, "") }, loaded = true)
            }
        }
    }
    return finds
}

private const val MESSAGE_HITS = 30
private const val FILE_HITS = 12
private const val MEDIA_ROWS = 80

/** A hit's words: the index's snippet with the match lit, else the entry's first line with the
 *  query lit (Saved and Media have no snippet), else the file's name. */
internal fun drawerHitText(hit: ArchiveStore.Hit, query: String, accent: Color): AnnotatedString {
    val lit = SpanStyle(color = accent, fontWeight = FontWeight.SemiBold)
    if (hit.snippet.isNotBlank()) {
        val (plain, ranges) = snippetRanges(hit.snippet)
        return buildAnnotatedString {
            append(plain)
            ranges.forEach { addStyle(lit, it.first, it.last + 1) }
        }
    }
    val e = hit.entry
    val line = unmarked(e.body.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty())
        .ifBlank { e.fileName }
    val q = query.trim()
    return buildAnnotatedString {
        append(line)
        if (q.isNotEmpty()) {
            var at = line.indexOf(q, ignoreCase = true)
            while (at >= 0) {
                addStyle(lit, at, at + q.length)
                at = line.indexOf(q, at + q.length, ignoreCase = true)
            }
        }
    }
}

/** When a hit happened: the time today, the day this year, the full date before. */
internal fun drawerHitTime(ts: Long): String {
    if (ts <= 0L) return ""
    val now = java.util.Calendar.getInstance()
    val then = java.util.Calendar.getInstance().apply { timeInMillis = ts }
    val locale = java.util.Locale.getDefault()
    val sameDay = now.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR) &&
        now.get(java.util.Calendar.DAY_OF_YEAR) == then.get(java.util.Calendar.DAY_OF_YEAR)
    if (sameDay) return java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, locale).format(then.time)
    val skeleton = if (now.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR)) "MMMd" else "yMMMd"
    return java.text.SimpleDateFormat(
        android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton), locale,
    ).format(then.time)
}

/**
 * One message hit (3.2 search): who said it and in which chat, when, then the words with the
 * match lit, two lines at most. A row of a [chat.keryx.app.presentation.ui.components.KeryxHubGroup].
 */
@Composable
internal fun DrawerMessageHit(
    hit: ArchiveStore.Hit,
    chatName: String?,
    myId: String?,
    query: String,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val text = remember(hit, query, accent) { drawerHitText(hit, query, accent) }
    val who = senderLabel(hit.entry.sender, myId, stringResource(R.string.chat_you), stringResource(R.string.chat_agent))
    val source = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .keryxPressScale(source, scale = GROUPED_PRESS_SCALE)
            .clip(RoundedCornerShape(KeryxRadius.field))
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), onClick = onClick)
            .heightIn(min = KeryxSpacing.rowMin)
            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.m),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                chat.keryx.app.presentation.ui.components.whoAndWhere(who, chatName),
                fontSize = KeryxType.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(KeryxSpacing.s))
            Text(
                drawerHitTime(hit.entry.timestamp),
                fontSize = KeryxType.micro,
                color = chat.keryx.app.theme.quietInk(alpha = 0.7f),
                maxLines = 1,
            )
        }
        Spacer(Modifier.size(KeryxSpacing.xs))
        Text(
            text,
            fontSize = KeryxType.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** One file hit: its kind in an accent disc, its name, who sent it and where, and when. */
@Composable
internal fun DrawerFileHit(
    hit: ArchiveStore.Hit,
    chatName: String?,
    myId: String?,
    query: String,
    onClick: () -> Unit,
) {
    val e = hit.entry
    val accent = MaterialTheme.colorScheme.primary
    val who = senderLabel(e.sender, myId, stringResource(R.string.chat_you), stringResource(R.string.chat_agent))
    val title = e.fileName.ifBlank { drawerHitText(hit, query, accent).text }
        .ifBlank { e.mediaKind?.lowercase().orEmpty() }
    val source = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .keryxPressScale(source, scale = GROUPED_PRESS_SCALE)
            .clip(RoundedCornerShape(KeryxRadius.field))
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), onClick = onClick)
            .heightIn(min = KeryxSpacing.rowMin)
            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(36.dp).clip(CircleShape).background(accent.copy(alpha = 0.85f)),
        ) {
            Icon(
                when (e.mediaKind) {
                    MediaKind.IMAGE.name -> KeryxGlyphs.Image
                    MediaKind.VIDEO.name -> KeryxGlyphs.Play
                    MediaKind.AUDIO.name -> KeryxGlyphs.Volume
                    else -> KeryxGlyphs.FileClip
                },
                contentDescription = null,
                tint = contrastColorFor(accent),
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(KeryxSpacing.m))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                fontSize = KeryxType.title,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                chat.keryx.app.presentation.ui.components.whoAndWhere(who, chatName),
                fontSize = KeryxType.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(KeryxSpacing.s))
        Text(
            drawerHitTime(e.timestamp),
            fontSize = KeryxType.micro,
            color = chat.keryx.app.theme.quietInk(alpha = 0.7f),
            maxLines = 1,
        )
    }
}

/** A quiet line in the results: what is empty, or what is still being read. */
@Composable
internal fun DrawerQuietLine(text: String) {
    Text(
        text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = KeryxType.bodyLarge,
        modifier = Modifier.padding(horizontal = KeryxSpacing.s, vertical = KeryxSpacing.m),
    )
}
