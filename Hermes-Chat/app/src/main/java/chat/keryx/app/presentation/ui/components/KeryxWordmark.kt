package chat.keryx.app.presentation.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import chat.keryx.app.theme.CinzelFamily

/**
 * The Keryx brand wordmark: classical Cinzel caps in one solid accent and a touch of
 * tracking. Used in the app bar and the drawer identity header so the brand reads as one mark.
 */
@Composable
fun KeryxWordmark(
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 20.sp,
) {
    val accent = MaterialTheme.colorScheme.primary
    // One solid accent, no sheen: the mark is pressed ink, not lit foil (3.2 glow retirement).
    Text(
        text = "KERYX",
        modifier = modifier,
        style = TextStyle(
            color = accent,
            fontFamily = CinzelFamily,
            fontWeight = FontWeight.Bold,
            fontSize = fontSize,
            letterSpacing = (fontSize.value * 0.14f).sp,
        ),
    )
}

