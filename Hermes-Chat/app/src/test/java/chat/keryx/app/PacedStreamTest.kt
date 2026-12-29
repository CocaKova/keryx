package chat.keryx.app

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import chat.keryx.app.presentation.ui.components.rememberPacedStream
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The paced reveal, composed for real and driven one frame at a time. */
@OptIn(ExperimentalCoroutinesApi::class)
class PacedStreamTest {
    private object NoNodes : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) = Unit
        override fun insertBottomUp(index: Int, instance: Unit) = Unit
        override fun remove(index: Int, count: Int) = Unit
        override fun move(from: Int, to: Int, count: Int) = Unit
        override fun onClear() = Unit
    }

    private val first = "Here is what each"
    private val whole = "$first plan costs. The family plan is the better deal for most homes, by a good way."

    /** What is on screen in the end when the rest of the answer lands [frames] frames in. */
    private fun TestScope.shownWhenTheRestLandsAfter(frames: Int): String {
        val clock = BroadcastFrameClock()
        val recomposer = Recomposer(coroutineContext + clock)
        val running = launch(clock) { recomposer.runRecomposeAndApplyChanges() }
        val content = mutableStateOf(first)
        val live = mutableStateOf(true)
        var shown = ""
        val composition = Composition(NoNodes, recomposer)
        composition.setContent { shown = rememberPacedStream(content.value, live.value).text }
        var nanos = 0L
        fun frame() {
            Snapshot.sendApplyNotifications()
            runCurrent()
            nanos += 16_666_667L
            clock.sendFrame(nanos)
            runCurrent()
        }
        repeat(frames) { frame() }
        content.value = whole
        live.value = false
        repeat(400) { frame() }
        composition.dispose()
        recomposer.cancel()
        running.cancel()
        return shown
    }

    /** 12-28: text landing on the very frame the reveal caught up left the answer cut off there. */
    @Test fun aFinishedAnswerIsShownWholeWheneverItsLastWordsLand() = runTest {
        for (frames in 0..60) assertEquals("landing after $frames frames", whole, shownWhenTheRestLandsAfter(frames))
    }
}
