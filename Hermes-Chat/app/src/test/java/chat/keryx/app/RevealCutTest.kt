package chat.keryx.app

import chat.keryx.app.presentation.ui.components.revealCut
import chat.keryx.core.protocol.MessageParser.Segment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The paced reveal cuts the arrived parse's last prose segment instead of re-parsing per frame. */
class RevealCutTest {
    private val table = Segment.Table(header = listOf("a"), rows = listOf(listOf("1")))

    @Test fun theHiddenTailComesOffTheLastProseSegment() {
        val arrived = "Intro\n\nSecond paragraph grows"
        val segments = listOf(Segment.Text(arrived))
        val cut = revealCut(segments, arrived, "Intro\n\nSecond par")
        assertEquals(listOf(Segment.Text("Intro\n\nSecond par")), cut)
    }

    @Test fun blocksBeforeTheLastSegmentAreKept() {
        val arrived = "| a |\n|---|\n| 1 |\n\nAfter the table"
        val segments = listOf(table, Segment.Text("After the table"))
        val cut = revealCut(segments, arrived, "| a |\n|---|\n| 1 |\n\nAfter")
        assertEquals(listOf(table, Segment.Text("After")), cut)
    }

    @Test fun trailingNewlinesAreTrimmedLikeTheParseDoes() {
        val arrived = "One\n\nTwo three\n\n"
        val cut = revealCut(listOf(Segment.Text("One\n\nTwo three")), arrived, "One\n\n")
        assertEquals(listOf(Segment.Text("One")), cut)
    }

    @Test fun aHiddenPartReachingIntoABlockFallsBackToAParse() {
        val arrived = "Before\n\n| a |\n|---|\n| 1 |"
        assertNull(revealCut(listOf(Segment.Text("Before"), table), arrived, "Before\n\n| a"))
    }

    @Test fun textTheParserChangedFallsBackToAParse() {
        // The last segment doesn't end with what is still hidden (a marker the parser trimmed).
        val arrived = "Hello there <partial"
        assertNull(revealCut(listOf(Segment.Text("Hello there")), arrived, "Hello th"))
    }

    @Test fun nothingHiddenOrNotAPrefixFallsBack() {
        assertNull(revealCut(listOf(Segment.Text("Done")), "Done", "Done"))
        assertNull(revealCut(listOf(Segment.Text("Other")), "Other", "Oz"))
        // Cutting the whole segment away: let the parse decide what an empty tail draws.
        assertNull(revealCut(listOf(table, Segment.Text("Tail")), "x\n\nTail", "x\n\n"))
    }
}
