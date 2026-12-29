package chat.keryx.app.presentation.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import chat.keryx.app.R
import chat.keryx.app.presentation.LinkHealth
import kotlinx.coroutines.flow.MutableStateFlow

// Settings' home (3.2 places): Settings is only the app now. The agent's own settings moved to
// its page, and the three doors to the wire (Gateway, Connection, Hermes Link) became one row.

/**
 * A Settings search hit for a row that lives on the agent's page (3.2). Settings sets the row's
 * id here and asks its host to open the agent's place; the place opens its settings spoke, which
 * scrolls to the row, lights it and clears this. Without a host that can open the place, Settings
 * shows the same cards on a page of its own instead, so a hit never goes nowhere.
 */
object AgentPageJump {
    val target = MutableStateFlow<String?>(null)
}

/** The section keys this release has, by the keys earlier ones saved (a restored page, a hit). */
internal fun settingsSectionHome(key: String?): String? = when (key) {
    "Account", "Gateway", "Hermes Link" -> "Connection"
    "Companion", "Language" -> "Appearance"
    "Sessions" -> "Advanced"
    else -> key
}

/**
 * The Connection row (3.2 places): one door to the wire, whichever transport is in use. It is a
 * hub row with one addition: the link's health beats on the row's glyph, so the row says
 * whether the agent can hear you before you open it. That pulse is Settings' one signature
 * moment, and it stills under Reduce motion with the colour kept.
 */
@Composable
internal fun SettingsConnectionRow(
    title: String,
    subtitle: String,
    health: LinkHealth,
    trailing: String?,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val healthLabel = linkHealthLabel(health)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .keryxPressScale(source, scale = GROUPED_PRESS_SCALE)
            .clip(RoundedCornerShape(KeryxRadius.field))
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), onClick = onClick)
            .heightIn(min = KeryxSpacing.rowMin)
            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.m),
    ) {
        Box(modifier = Modifier.size(22.dp)) {
            Icon(
                Icons.Default.Dns, contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 4.dp, y = 4.dp)
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .semantics { contentDescription = healthLabel },
            ) {
                // 3.2: the link's health as a heartbeat: even while good, uneven while it is
                // still being checked, still when the gateway can't be reached.
                LinkHeartDot(health = health, color = linkHealthColor(health), size = 8.dp)
            }
        }
        Spacer(Modifier.width(KeryxSpacing.l))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = KeryxType.title, color = MaterialTheme.colorScheme.onSurface)
            if (subtitle.isNotBlank()) Text(
                subtitle, fontSize = KeryxType.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (!trailing.isNullOrBlank()) {
            Spacer(Modifier.width(KeryxSpacing.s))
            Text(trailing, fontSize = KeryxType.body, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        Spacer(Modifier.width(KeryxSpacing.xs))
        Icon(
            KeryxGlyphs.ChevronRight, contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * The Phone context row's subtitle: how many of this phone's senses ride along, read straight
 * from their own preferences file (it is re-read each time the list composes, so coming back
 * from the page shows the switch just flipped).
 */
@Composable
internal fun phoneContextSummary(): String {
    val context = LocalContext.current
    val prefs = chat.keryx.app.senses.SensesPrefs(context)
    val on = listOf(prefs.batteryEnabled, prefs.timeEnabled, prefs.placeEnabled).count { it }
    return if (on == 0) stringResource(R.string.place32_phone_none) else stringResource(R.string.place32_phone_shared, on, 3)
}

/** The line under the last group: where everything that left Settings went. */
@Composable
internal fun SettingsHomeFooter() {
    Text(
        stringResource(R.string.place32_settings_footer),
        fontSize = KeryxType.caption,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = KeryxSpacing.l, end = KeryxSpacing.l, top = KeryxSpacing.l),
    )
}
