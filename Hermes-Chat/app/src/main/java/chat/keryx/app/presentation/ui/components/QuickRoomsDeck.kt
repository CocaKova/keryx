package chat.keryx.app.presentation.ui.components

import android.graphics.BitmapFactory
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.core.model.RoomProfile
import chat.keryx.core.model.RoomSigil
import chat.keryx.core.model.RoomSigils
import kotlin.math.min

/**
 * Quick Rooms shown as a horizontal deck of monogram avatars. The selected room wears a living
 * Braille-dot ring (the same motif as the connect screen) as the "you are here" indicator.
 */
@Composable
fun QuickRoomsDeck(
    rooms: List<RoomProfile>,
    selectedRoomId: String?,
    onRoomClick: (RoomProfile) -> Unit,
    avatarLoader: suspend (String) -> ByteArray?,
    onRoomLongPress: (RoomProfile) -> Unit,
    modifier: Modifier = Modifier,
    /** Which tiles have already landed; the host keeps it when the deck scrolls out of a list. */
    deal: KeryxDeal = rememberKeryxDeal(),
) {
    if (rooms.isEmpty()) return
    // A pinned chat is dealt into the deck (3.2 feel): it lands on a settle spring the moment it
    // is pinned, and the tiles already there stay put. Each tile keeps its own state by id.
    val reduced by rememberReducedMotion()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(vertical = KeryxSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.l),
    ) {
        rooms.forEach { room ->
            androidx.compose.runtime.key(room.id) {
                QuickRoomAvatar(
                    room = room,
                    selected = room.id == selectedRoomId,
                    onClick = { onRoomClick(room) },
                    onLongPress = { onRoomLongPress(room) },
                    avatarLoader = avatarLoader,
                    modifier = Modifier.keryxDealt(deal, room.id, reduced, fromY = 0.dp, fromX = KeryxSpacing.m),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuickRoomAvatar(
    room: RoomProfile,
    selected: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    avatarLoader: suspend (String) -> ByteArray?,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    // The tile sinks under the finger, as every pressed surface does.
    val press = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val avatarUrl = room.avatarUrl
    val cachedAvatar = androidx.compose.runtime.remember(avatarUrl) { avatarUrl?.let { KeryxBitmapCache.get(it) } }
    val avatarBitmap by produceState<ImageBitmap?>(initialValue = cachedAvatar, avatarUrl) {
        if (cachedAvatar != null || avatarUrl == null) return@produceState
        value = avatarLoader(avatarUrl)?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
                ?.also { KeryxBitmapCache.put(avatarUrl, it) }
        }
    }
    // Unread signal, deck-style: no badge — the avatar wears a slow breathing halo in the
    // accent pair (same dream motif as the selected ring). Clears itself once the room's read
    // marker advances; the open room never glows (you're already looking at it).
    val unread = room.hasUnread && !selected
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .width(60.dp)
            .keryxPressScale(press)
            .combinedClickable(
                interactionSource = press,
                indication = androidx.compose.material3.ripple(),
                onClick = onClick,
                onLongClick = onLongPress,
            ),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(58.dp)) {
            if (unread) {
                // The halo carries state, not decoration, so Battery Saver stills it rather than
                // hiding it — it holds mid-breath, bright enough to still read as unread. The
                // transition itself only exists while it animates; a deck of unread rooms would
                // otherwise be one frame-clock client per avatar.
                val reduced by rememberReducedMotion()
                val breath = if (!reduced) {
                    rememberInfiniteTransition(label = "unreadBreath").animateFloat(
                        initialValue = 0.22f,
                        targetValue = 0.60f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(2200, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Reverse,
                        ),
                        label = "unreadBreathAlpha",
                    ).value
                } else 0.41f
                val tertiary = MaterialTheme.colorScheme.tertiary
                Canvas(Modifier.fillMaxSize()) {
                    drawCircle(
                        brush = androidx.compose.ui.graphics.Brush.radialGradient(
                            0.45f to accent.copy(alpha = breath),
                            0.75f to tertiary.copy(alpha = breath * 0.45f),
                            1.0f to Color.Transparent,
                        ),
                        radius = size.minDimension / 2f,
                    )
                }
            }
            if (selected) {
                BrailleSnakeAnimation(
                    modifier = Modifier.fillMaxSize(),
                    color = accent,
                    color2 = MaterialTheme.colorScheme.tertiary,
                    snakeLength = 16,
                    periodMillis = 2800,
                    glyphSize = 9f,
                    pathProvider = ::ringPath,
                )
            }
            val bmp = avatarBitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = room.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(44.dp).clip(CircleShape),
                )
            } else {
                val sigil = RoomSigils.of(room.heraldIds)
                if (sigil != RoomSigil.None) {
                    RoomSigilAvatar(
                        sigil = sigil,
                        base = deckAvatarBase(room.name, accent, selected),
                        size = 44.dp,
                        highlighted = selected,
                    )
                } else {
                    MonogramAvatar(name = room.name, accent = accent, highlighted = selected)
                }
            }
        }
        Spacer(modifier = Modifier.height(KeryxSpacing.s))
        Text(
            text = shortLabel(room.name),
            color = when {
                selected -> accent
                unread -> MaterialTheme.colorScheme.onSurface
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            fontSize = KeryxType.micro,
            fontWeight = if (selected || unread) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** The deck's plate colour for a room — shared so a sigil and a monogram sit on the same ground. */
private fun deckAvatarBase(name: String, accent: Color, highlighted: Boolean): Color {
    val base = avatarColor(name)
    return if (highlighted) lerp(base, accent, 0.35f) else base
}

@Composable
private fun MonogramAvatar(name: String, accent: Color, highlighted: Boolean) {
    // The room's tinted plate (3.0), the same one its drawer row wears: soft ground, deep Cinzel
    // monogram on paper (light on the void), every pair past 4.5:1. Highlighted leans on the accent.
    val tint = roomTint(name)
    val ground = if (highlighted) androidx.compose.ui.graphics.lerp(tint.ground, accent, 0.18f) else tint.ground
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(ground),
    ) {
        Text(
            text = monogram(name),
            color = tint.ink,
            fontFamily = chat.keryx.app.theme.CinzelFamily,
            fontSize = KeryxType.headline,
            fontWeight = FontWeight.Bold,
        )
    }
}

/** A near-circular ring path for the Braille snake to trace around an avatar. */
private fun ringPath(size: Size): Path {
    val path = Path()
    val r = min(size.width, size.height) / 2f * 0.94f
    val cx = size.width / 2f
    val cy = size.height / 2f
    path.addOval(Rect(cx - r, cy - r, cx + r, cy + r))
    return path
}

private fun monogram(name: String): String {
    val cleaned = name.trimStart('@', '#', '!').trim()
    return cleaned.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "•"
}

private fun shortLabel(name: String): String = name.trimStart('@', '#', '!').trim()

/** Deterministic, tasteful avatar color derived from the room name. */
// The palette lives in RoomLight.kt — it was duplicated here and in the drawer.
private fun avatarColor(name: String): Color = roomLightRaw(name)
