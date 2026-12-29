package chat.keryx.app.presentation.ui.components

import androidx.compose.ui.res.stringResource
import chat.keryx.app.R
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.core.model.ContextBreakdown

/**
 * What is in the window (2.10). The ring says how full; this says of what — system prompt,
 * tools, skills, memory, the conversation — as one bar and a list, the Desktop's Context Usage
 * popover as a sheet. Fetched on open, never polled: a number you asked to see, not a meter.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun ContextBreakdownSheet(viewModel: ChatViewModel, onDismiss: () -> Unit) {
    var data by remember { mutableStateOf<ContextBreakdown?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    // Live while the sheet is up (the transport's meta flow; the ~1 s usage tick moves it).
    val numbers by remember { viewModel.sessionNumbers() }.collectAsState(null)
    val directOnly = stringResource(R.string.chat_context_direct_only)
    val readFailed = stringResource(R.string.chat_context_read_failed)
    LaunchedEffect(Unit) {
        val r = viewModel.contextBreakdown()
        if (r == null) error = directOnly
        else r.onSuccess { data = it }.onFailure { error = it.message ?: readFailed }
    }
    KeryxSheet(onDismiss = onDismiss, title = stringResource(R.string.chat_context_title)) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            val d = data
            when {
                error != null -> Text(error!!, color = MaterialTheme.colorScheme.error, fontSize = KeryxType.body)
                d == null -> PanelLoading()
                else -> {
                    // The sheet's one moment (3.2): the bar inks itself in from the reading edge
                    // on the settle, and the big number counts up with it. Once per opening;
                    // reduced motion shows both at once.
                    val reduced by rememberReducedMotion()
                    val drawn = remember { Animatable(if (reduced) 1f else 0f) }
                    LaunchedEffect(Unit) { if (drawn.value < 1f) drawn.animateTo(1f, KeryxMotion.settle) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Its own scope: the count recomposes this one Text, not the sheet.
                        CountedPercent(d.percent) { drawn.value }
                        Spacer(Modifier.width(KeryxSpacing.m))
                        Column {
                            Text(
                                stringResource(R.string.chat_context_used, compact(d.used), compact(d.max)),
                                fontSize = KeryxType.body,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (d.model.isNotBlank()) Text(
                                d.model, fontSize = KeryxType.micro, fontFamily = FontFamily.Monospace,
                                color = chat.keryx.app.theme.quietInk(alpha = 0.8f),
                            )
                        }
                    }
                    Spacer(Modifier.height(KeryxSpacing.l))
                    // One bar, the categories laid end to end in the gateway's order; each a
                    // step between the two accents so the legend and the bar share a hue.
                    val accent = MaterialTheme.colorScheme.primary
                    val accent2 = MaterialTheme.colorScheme.tertiary
                    val n = d.categories.size.coerceAtLeast(1)
                    fun hue(i: Int): Color = lerp(accent, accent2, if (n == 1) 0f else i.toFloat() / (n - 1))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(percent = 50))
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)),
                    ) {
                        Row(
                            Modifier.fillMaxSize().drawWithContent {
                                val w = size.width * drawn.value.coerceIn(0f, 1f)
                                if (layoutDirection == LayoutDirection.Rtl) {
                                    clipRect(left = size.width - w) { this@drawWithContent.drawContent() }
                                } else {
                                    clipRect(right = w) { this@drawWithContent.drawContent() }
                                }
                            },
                        ) {
                            d.categories.forEachIndexed { i, c ->
                                val w = (c.tokens.toFloat() / d.total).coerceAtLeast(0.004f)
                                Box(Modifier.weight(w).height(10.dp).background(hue(i)))
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    d.categories.forEachIndexed { i, c ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        ) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(hue(i)))
                            Spacer(Modifier.width(KeryxSpacing.m))
                            Text(
                                c.label, fontSize = KeryxType.body,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                compact(c.tokens), fontSize = KeryxType.caption, fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(KeryxSpacing.m))
                            Text(
                                "${(100f * c.tokens / d.total).let { if (it < 1f) "<1" else it.toInt().toString() }}%",
                                fontSize = KeryxType.caption, fontFamily = FontFamily.Monospace,
                                color = chat.keryx.app.theme.quietInk(alpha = 0.7f),
                                modifier = Modifier.width(38.dp),
                            )
                        }
                    }
                    if (d.categories.isEmpty()) Text(
                        stringResource(R.string.chat_context_no_agent),
                        fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(16.dp))
                }
            }
            SessionNumbers(numbers, modifier = Modifier.padding(bottom = 16.dp))
        }
    }
}

@Composable
private fun CountedPercent(percent: Int, progress: () -> Float) {
    Text(
        "${(percent * progress().coerceIn(0f, 1f)).toInt()}%",
        fontSize = KeryxType.hero,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

private fun compact(n: Long): String = when {
    n >= 1_000_000 -> String.format("%.1fM", n / 1_000_000f)
    n >= 10_000 -> "${n / 1000}k"
    n >= 1_000 -> String.format("%.1fk", n / 1000f)
    else -> n.toString()
}
