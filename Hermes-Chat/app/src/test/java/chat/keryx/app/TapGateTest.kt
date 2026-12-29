package chat.keryx.app

import chat.keryx.app.presentation.TapGate
import org.junit.Assert.assertEquals
import org.junit.Test

/** One new chat per tap on New chat, however fast the second half of a double tap comes. */
class TapGateTest {
    @Test fun aDoubleTapIsOneTap() {
        val gate = TapGate(1_500L)
        // The gaps the emulator walk saw make two chats, then a real second tap.
        assertEquals(
            listOf(true, false, false, false, true),
            listOf(10_000L, 10_063L, 10_450L, 10_590L, 11_500L).map(gate::tap),
        )
    }
}
