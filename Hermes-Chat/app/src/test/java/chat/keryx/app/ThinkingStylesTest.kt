package chat.keryx.app

import chat.keryx.app.presentation.ui.components.THINKING_STYLES
import chat.keryx.app.presentation.ui.components.thinkingStyleOf
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * The loading animations (3.0): Quill and Constellation joined, Dots and the ASCII wave retired.
 * Someone who had picked a retired one lands on the Mascot (3.2's default), and Settings offers exactly what
 * the animation draws.
 */
class ThinkingStylesTest {

    @Test
    fun `the six on offer, in Settings order`() {
        assertEquals(listOf("Mascot", "Caduceus", "Quill", "Constellation", "Braille", "Ember Drift"), THINKING_STYLES)
    }

    @Test
    fun `a retired or unknown style reads as the Mascot, a current one as itself`() {
        assertEquals("Mascot", thinkingStyleOf("Dots"))
        assertEquals("Mascot", thinkingStyleOf("ASCII Wave"))
        assertEquals("Mascot", thinkingStyleOf(""))
        assertEquals("Mascot", thinkingStyleOf(null))
        for (s in THINKING_STYLES) assertEquals(s, thinkingStyleOf(s))
    }

    @Test
    fun `Settings offers exactly the styles the animation draws`() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.exists() }
        val dialog = root.walkTopDown().first { it.name == "SettingsDialog.kt" }.readText()
        val row = dialog.substringAfter("SettingsChoiceLabel(\"Loading animation\")").substringBefore("selected = animationStyle")
        val offered = Regex(""""([^"]+)" to """").findAll(row).map { it.groupValues[1] }.toList()
        assertEquals(THINKING_STYLES, offered)
    }
}
