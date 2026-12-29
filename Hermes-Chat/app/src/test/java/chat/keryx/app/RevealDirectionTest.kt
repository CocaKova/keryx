package chat.keryx.app

import chat.keryx.app.presentation.ui.components.revealClosing
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The container reveal reads its direction off its own progress. The way home keeps its own curve
 * (solid until it folds onto its row), so a back-scrub that wobbles forward for a frame must not
 * flip the page onto the opening curve: that was a visible flicker.
 */
class RevealDirectionTest {

    /** Feeds a run of progress frames through the latch and returns the direction per frame. */
    private fun run(vararg frames: Float): List<Boolean> {
        var last = 0f
        var closing = false
        return frames.map { g ->
            closing = revealClosing(last, g, closing)
            last = g
            closing
        }
    }

    @Test
    fun `an opening stays on the opening curve`() {
        assertTrue(run(0f, 0.2f, 0.5f, 0.9f, 1f).none { it })
    }

    @Test
    fun `a close latches through a forward wobble`() {
        val way = run(1f, 0.9f, 0.8f, 0.82f, 0.81f, 0.6f)
        assertFalse(way[0])
        assertTrue(way.drop(1).all { it })
    }

    @Test
    fun `back whole or landed resets to opening`() {
        assertFalse(run(1f, 0.7f, 0.9f, 1f).last())
        assertFalse(run(1f, 0.5f, 0f).last())
        // And the next open from 0 is an opening again.
        assertFalse(run(1f, 0.5f, 0f, 0.3f).last())
    }
}
