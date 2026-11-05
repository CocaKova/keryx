package chat.keryx.app

import chat.keryx.app.presentation.ui.components.RingSquare
import chat.keryx.app.presentation.ui.components.ringSquare
import org.junit.Assert.assertEquals
import org.junit.Test

/** The context ring is drawn in one centred square, so a squeezed box can't flatten it (11-05). */
class ContextRingSquareTest {
    @Test fun squareBoxIsUsedWhole() {
        assertEquals(RingSquare(0f, 0f, 42f), ringSquare(42f, 42f))
    }

    @Test fun shortBoxCentresHorizontally() {
        // The device case: 15dp wide, squeezed to ~9dp tall by the composer's footer.
        val sq = ringSquare(42f, 25f)
        assertEquals(25f, sq.side, 0f)
        assertEquals(8.5f, sq.left, 0f)
        assertEquals(0f, sq.top, 0f)
    }

    @Test fun narrowBoxCentresVertically() {
        val sq = ringSquare(20f, 42f)
        assertEquals(20f, sq.side, 0f)
        assertEquals(0f, sq.left, 0f)
        assertEquals(11f, sq.top, 0f)
    }

    @Test fun emptyBoxDrawsNothing() {
        assertEquals(0f, ringSquare(0f, 15f).side, 0f)
        assertEquals(0f, ringSquare(-3f, 15f).side, 0f)
    }
}
