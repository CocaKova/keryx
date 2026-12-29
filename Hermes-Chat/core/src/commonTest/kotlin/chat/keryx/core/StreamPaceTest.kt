package chat.keryx.core

import chat.keryx.core.model.StreamPace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StreamPaceTest {
    private fun run(s0: StreamPace.State, length: Int, seconds: Float, live: Boolean): StreamPace.State {
        var s = s0
        repeat((seconds * 60).toInt()) { s = StreamPace.step(s, length, 1f / 60f, live) }
        return s
    }

    @Test fun aBurstFlowsInInsteadOfPopping() {
        var s = StreamPace.start(0, 0)
        s = StreamPace.arrived(s, 600, 1_000)
        val oneFrame = StreamPace.step(s, 600, 1f / 60f, live = true)
        assertTrue(oneFrame.shown < 60f, "one frame shows a sliver, not the burst: ${oneFrame.shown}")
        val later = run(s, 600, 2f, live = true)
        assertEquals(600f, later.shown, "drained within a couple of seconds")
    }

    @Test fun keepsUpWithASteadyStream() {
        var s = StreamPace.start(0, 0)
        var len = 0
        var t = 0L
        repeat(60) {
            t += 100; len += 20
            s = StreamPace.arrived(s, len, t)
            s = run(s, len, 0.1f, live = true)
        }
        assertTrue(len - s.shown < 40f, "trails a steady 200 cps stream by under 40 chars: ${len - s.shown}")
    }

    @Test fun finishesQuicklyOnceDone() {
        val s = StreamPace.State(shown = 100f, lastLen = 400, lastAtMs = 0)
        assertEquals(400f, run(s, 400, 1.2f, live = false).shown)
    }

    @Test fun aBigStartIsShownWhole() {
        assertEquals(5_000f, StreamPace.start(5_000, 0).shown)
        assertEquals(0f, StreamPace.start(200, 0).shown)
        assertEquals(150f, StreamPace.start(200, 0, from = 150).shown)
    }

    @Test fun aRewrittenTailPullsBack() {
        val s = StreamPace.State(shown = 300f, lastLen = 320, lastAtMs = 0)
        assertEquals(280f, StreamPace.arrived(s, 280, 10).shown)
    }

    @Test fun neverSplitsAnEmoji() {
        val text = "hi 😀 there"
        assertEquals(5, StreamPace.cut(text, 4f))
        assertEquals(3, StreamPace.cut(text, 3.9f))
    }
}
