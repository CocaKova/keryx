package chat.keryx.app.presentation.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp

/**
 * Words in things with a set size, at the phone's large text settings (3.2 walk): at 200% a count
 * was cut in half by its badge and a tab lost the bottom of its letters. Two answers, by what the
 * thing is: a strip of words grows ([textRoom]); a mark (a badge's count, a face's letter) stays
 * the size of its circle ([MarkText]), as its words are said in full to a screen reader anyway.
 */
@Composable
fun textRoom(base: Dp): Dp = base * LocalDensity.current.fontScale.coerceIn(1f, 1.5f)

/** Draws [content]'s text for a circle of a set size: it follows the text setting only a little. */
@Composable
fun MarkText(content: @Composable () -> Unit) {
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale.coerceAtMost(1.15f)), content = content)
}
