package chat.keryx.app

import chat.keryx.app.transport.direct.rateWhileBusy
import chat.keryx.core.model.LiveRate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A finished turn's last speed reading must not keep the top bar on "Working". */
class RateWhileBusyTest {
    private val reading = LiveRate(cps = 160f, lastAtMs = 1L)
    private val rate = MutableStateFlow<LiveRate?>(null)
    private val busy = MutableStateFlow(emptySet<String>())
    private suspend fun shown() = rateWhileBusy(rate, busy, "a").first()

    @Test fun aRunningTurnShowsItsRate() = runTest {
        busy.value = setOf("a"); rate.value = reading
        assertEquals(reading, shown())
    }

    @Test fun aTurnWhoseEndNeverArrivedLeavesNoRateBehind() = runTest {
        busy.value = setOf("a"); rate.value = reading
        busy.value = emptySet() // the socket dropped, and the busy marks with it
        assertNull(shown())
    }

    @Test fun aThoughtLandingAfterTheEndIsNotWork() = runTest {
        rate.value = reading
        assertNull(shown())
        busy.value = setOf("b")
        assertNull("another chat's turn is not this one's", shown())
    }
}
