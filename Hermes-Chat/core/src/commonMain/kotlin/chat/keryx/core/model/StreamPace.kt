package chat.keryx.core.model

import kotlin.math.max
import kotlin.math.min

/**
 * How fast a live answer's text comes up on screen (3.2). Text arrives in bursts: a network
 * hiccup, the gateway flushing a backlog, the last stretch landing with the final message. Shown
 * as it arrives, each burst pops in as a block. Paced, the screen reveals at the rate text has
 * been arriving and drains any backlog over about [DRAIN_S], so a burst flows in instead.
 *
 * Pure Kotlin (KMP rule): the app calls [step] once a frame and [arrived] when the text grows.
 */
object StreamPace {
    /** The slowest the text ever comes up, in characters a second. */
    const val MIN_CPS = 45f
    /** While the answer is live, a backlog drains over about this long. */
    const val DRAIN_S = 0.5f
    /** Once it is done, the rest comes up a little quicker than that... */
    const val FINISH_S = 0.3f
    /** ...and never trickles: its last few characters still come up briskly. */
    const val FINISH_MIN_CPS = 150f
    /** A backlog this big (opening a chat mid-answer) is shown at once, not played back. */
    const val JUMP_CHARS = 1_500
    /** How much a new arrival moves the arrival rate (an average over the last few bursts). */
    const val ARRIVAL_WEIGHT = 0.3f

    data class State(
        /** Characters revealed, fractional so a slow rate still advances every frame. */
        val shown: Float = 0f,
        /** The smoothed rate text has been arriving at, in characters a second. */
        val arrivalCps: Float = 0f,
        /** Length the text had at the last arrival, and when (ms). */
        val lastLen: Int = 0,
        val lastAtMs: Long = -1L,
    )

    /** A fresh pace for text first seen at [length]: a big start is shown whole. */
    fun start(length: Int, nowMs: Long, from: Int = 0): State {
        val shown = if (length - from > JUMP_CHARS) length else from.coerceIn(0, length)
        return State(shown = shown.toFloat(), lastLen = length, lastAtMs = nowMs)
    }

    /** The text is now [length] long. A shorter text (rewritten tail) pulls [State.shown] back. */
    fun arrived(s: State, length: Int, nowMs: Long): State {
        if (length < s.lastLen) return s.copy(shown = min(s.shown, length.toFloat()), lastLen = length, lastAtMs = nowMs)
        if (length == s.lastLen) return s
        val grew = length - s.lastLen
        val rate = if (s.lastAtMs < 0) 0f else {
            val dt = max(0.05f, (nowMs - s.lastAtMs) / 1000f)
            grew / dt
        }
        val avg = if (s.arrivalCps <= 0f) rate else s.arrivalCps + ARRIVAL_WEIGHT * (rate - s.arrivalCps)
        val shown = if (length - s.shown > JUMP_CHARS) (length - JUMP_CHARS / 4).toFloat() else s.shown
        return s.copy(shown = shown, arrivalCps = avg, lastLen = length, lastAtMs = nowMs)
    }

    /** One frame of [dtS] seconds toward [length]; [live] = still being written. */
    fun step(s: State, length: Int, dtS: Float, live: Boolean): State {
        val backlog = length - s.shown
        if (backlog <= 0f) return if (s.shown == length.toFloat()) s else s.copy(shown = length.toFloat())
        val drain = backlog / (if (live) DRAIN_S else FINISH_S)
        val rate = max(if (live) MIN_CPS else FINISH_MIN_CPS, max(if (live) s.arrivalCps else 0f, drain))
        return s.copy(shown = min(length.toFloat(), s.shown + rate * dtS.coerceIn(0f, 0.1f)))
    }

    /** How much of [text] to show for [shown]: never half of a surrogate pair. */
    fun cut(text: String, shown: Float): Int {
        var n = shown.toInt().coerceIn(0, text.length)
        if (n in 1 until text.length && text[n - 1].isHighSurrogate()) n++
        return n
    }
}
