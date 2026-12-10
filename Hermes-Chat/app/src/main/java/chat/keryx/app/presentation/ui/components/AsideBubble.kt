package chat.keryx.app.presentation.ui.components

import androidx.compose.ui.res.stringResource
import chat.keryx.app.R
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import chat.keryx.app.presentation.TurnControlDelegate

/**
 * An aside (2.16 `prompt.btw`): a question answered over a snapshot of the conversation while
 * the turn keeps going. It sits at the foot of the chat, dashed off from it in a hairline frame
 * and labelled as outside it, because it is: it never enters the history, the agent never sees
 * it, and it is gone when dismissed or when the app closes. It lives in the transcript's own
 * flow (not floating), so it covers nothing.
 */
@Composable
fun AsideBubble(aside: TurnControlDelegate.Aside, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val ink = MaterialTheme.colorScheme.onSurface
    Column(
        modifier
            .fillMaxWidth()
            .border(1.dp, quiet.copy(alpha = 0.35f), RoundedCornerShape(KeryxRadius.card))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.chat_aside_header),
                color = quiet,
                fontSize = KeryxType.micro,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDismiss, modifier = Modifier.size(width = 64.dp, height = 32.dp)) {
                Text(stringResource(R.string.chat_dismiss), fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.primary)
            }
        }
        Text(aside.question, color = quiet, fontSize = KeryxType.caption, fontStyle = FontStyle.Italic)
        Spacer(Modifier.height(4.dp))
        // "Answering…" gives way to the answer in one move: the old line fades as the new one
        // settles in, and the frame grows to hold it on the glide spring. Instant under reduced
        // motion.
        val reduced by rememberReducedMotion()
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            // Keyed by what kind of line it is, not by its text, so only the change of state moves.
            val answer = aside.answer
            val kind = when {
                answer == null -> ASIDE_ANSWERING
                aside.failed -> ASIDE_FAILED
                answer.isBlank() -> ASIDE_EMPTY
                else -> ASIDE_ANSWERED
            }
            AnimatedContent(
                targetState = kind,
                transitionSpec = {
                    if (reduced) EnterTransition.None togetherWith ExitTransition.None
                    else (fadeIn(KeryxMotion.settle) togetherWith fadeOut(KeryxMotion.leave))
                        .using(SizeTransform(clip = false) { _, _ -> KeryxGlideSize })
                },
                label = "asideAnswer",
            ) { shown ->
                when (shown) {
                    ASIDE_ANSWERING -> Text(stringResource(R.string.chat_aside_answering), color = quiet, fontSize = KeryxType.caption)
                    ASIDE_FAILED -> Text(stringResource(R.string.chat_aside_failed, answer.orEmpty()), color = MaterialTheme.colorScheme.error, fontSize = KeryxType.caption)
                    ASIDE_EMPTY -> Text(stringResource(R.string.chat_aside_no_answer), color = quiet, fontSize = KeryxType.caption)
                    else -> MessageContent(content = answer.orEmpty(), textColor = ink)
                }
            }
        }
    }
}

/** The aside's answer line, by kind (what its crossfade is keyed on). */
private const val ASIDE_ANSWERING = 0
private const val ASIDE_FAILED = 1
private const val ASIDE_EMPTY = 2
private const val ASIDE_ANSWERED = 3
