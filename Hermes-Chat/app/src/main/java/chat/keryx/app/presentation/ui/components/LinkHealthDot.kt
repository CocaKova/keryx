package chat.keryx.app.presentation.ui.components

import chat.keryx.app.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

/**
 * Hermes Link health, whispered: a tiny dot that beats while tokens flow, dims when idle,
 * warms red when the gateway is unreachable. Lived in HermesApp until 2.10; the drawer's status
 * strip wears the same dot now, so it is one composable in one place.
 */
@Composable
internal fun LinkHealthDot(
    health: chat.keryx.app.presentation.LinkHealth,
    onClick: (() -> Unit)? = null,
    /** The dot alone, no tap box — for a row that is itself the control (the drawer's status
     *  strip). Off-link it still draws, idle-grey, because the strip has words beside it. */
    compact: Boolean = false,
) {
    if (health == chat.keryx.app.presentation.LinkHealth.OFF && !compact) return
    val accent = MaterialTheme.colorScheme.primary
    // 3.2 (docs/FEEL.md, Connection): the link's health as a heartbeat, not a breath. This dot
    // lives in the top bar and the drawer, which stay composed for as long as the app runs, so
    // it beats only while tokens flow (a turn's length) and holds still otherwise; the full
    // vocabulary (even, uneven, still) plays where the connection is the subject: the Settings
    // row, the Gateway's header and its Status page. Still under Reduce motion, colour kept.
    val color = when (health) {
        chat.keryx.app.presentation.LinkHealth.LIVE -> accent
        chat.keryx.app.presentation.LinkHealth.OK -> accent.copy(alpha = 0.75f)
        chat.keryx.app.presentation.LinkHealth.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
        else -> chat.keryx.app.presentation.ui.components.KeryxStatus.bad.copy(alpha = 0.85f)
    }
    val beating = health == chat.keryx.app.presentation.LinkHealth.LIVE
    val snack = LocalKeryxSnack.current
    val label = when (health) {
        chat.keryx.app.presentation.LinkHealth.LIVE -> stringResource(R.string.agent_dot_live)
        chat.keryx.app.presentation.LinkHealth.OK -> stringResource(R.string.agent_dot_ok)
        chat.keryx.app.presentation.LinkHealth.UNKNOWN -> stringResource(R.string.agent_dot_checking)
        else -> stringResource(R.string.agent_dot_unreachable)

    }
    // The dot is 7dp because it is a whisper. The TAP is not: the click used to sit on the dot
    // itself — a 7dp target, under 3mm, in a top bar whose neighbours are 48dp icon buttons, so
    // opening the Gateway from here was a coin toss. The target is the 44dp box; the dot inside
    // it stays exactly the size it was.
    if (compact) {
        LinkHeartDot(
            health = health,
            color = if (health == chat.keryx.app.presentation.LinkHealth.OFF)
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
            else color,
            size = 7.dp,
            beating = beating,
        )
        return
    }
    Box(
        contentAlignment = androidx.compose.ui.Alignment.Center,
        modifier = Modifier
            // 48dp: a tap target's floor; 44 measured 46 with its padding (3.0 accessibility pass).
            .size(48.dp)
            .clip(CircleShape)
            .clickable(
                // The dot draws no glyph and carries no text, so without this the link's whole
                // state was invisible to TalkBack — a control that announced nothing at all.
                onClickLabel = label,
                role = androidx.compose.ui.semantics.Role.Button,
            ) {
                onClick?.invoke()
                    ?: snack.show(label)
            },
    ) {
        LinkHeartDot(health = health, color = color, size = 7.dp, beating = beating)
    }
}
