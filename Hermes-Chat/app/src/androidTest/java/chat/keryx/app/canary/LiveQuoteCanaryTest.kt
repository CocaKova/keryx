package chat.keryx.app.canary

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import chat.keryx.app.presentation.ui.components.MessageContent
import chat.keryx.app.theme.HermesChatTheme
import java.io.File
import org.junit.Rule
import org.junit.Test

/**
 * A `> [!WARNING]` box while it types: its raw header is never on screen, and it looks the same
 * the moment before it is done and the moment after. Run with `-e shots 1` for the pictures.
 */
class LiveQuoteCanaryTest {

    @get:Rule val compose = createComposeRule()

    private val before = "The backup is next to the ledger, and the report says what changed.\n\n"
    private val box = "> [!WARNING]\n> **\$2,050 isn't the whole income.** Stripe wasn't checked. The **\$56.61 Mercari** and **\$260 ATM deposit** credits are not sorted yet."

    @Test fun aWarningIsABoxFromItsFirstWord() {
        val body = mutableStateOf(before.trim())
        val live = mutableStateOf(true)
        val dark = mutableStateOf(false)
        compose.setContent {
            HermesChatTheme(darkTheme = dark.value) {
                Surface {
                    // A chat scrolls; in a fixed height the first paragraph fills the screen.
                    Box(Modifier.verticalScroll(rememberScrollState()).testTag("bubble").fillMaxWidth().padding(16.dp)) {
                        MessageContent(content = body.value, textColor = MaterialTheme.colorScheme.onSurface, isStreaming = live.value)
                    }
                }
            }
        }
        val cuts = listOf("header" to 12, "bold" to 30, "words" to box.indexOf("Mercari") + 11, "whole" to box.length)
        for (isDark in listOf(false, true)) {
            for ((name, n) in cuts) {
                compose.runOnUiThread { dark.value = isDark; live.value = true; body.value = before + box.take(n) }
                compose.waitForIdle()
                compose.onAllNodesWithText("[!", substring = true).assertCountEquals(0)
                if (n > 12) compose.onNode(hasText("Warning")).assertIsDisplayed()
                if (n == box.length) compose.onNode(hasText("not sorted yet.", substring = true)).assertIsDisplayed()
                shot("live-$name", isDark)
            }
            val typed = compose.onNodeWithTag("bubble").fetchSemanticsNode().size.height
            compose.runOnUiThread { live.value = false }
            compose.waitForIdle()
            compose.onNode(hasText("Warning")).assertIsDisplayed()
            shot("settled", isDark)
            val done = compose.onNodeWithTag("bubble").fetchSemanticsNode().size.height
            org.junit.Assert.assertEquals("the box moved when it finished", typed, done)
        }
    }

    private fun shot(name: String, isDark: Boolean) {
        if (InstrumentationRegistry.getArguments().getString("shots") != "1") return
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "shots").apply { mkdirs() }
        File(dir, "quote-$name-${if (isDark) "dark" else "light"}.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
