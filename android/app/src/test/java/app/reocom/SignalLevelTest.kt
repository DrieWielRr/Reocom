package app.reocom

import org.junit.Assert.assertEquals
import org.junit.Test

class SignalLevelTest {
    @Test fun barsFollowTheRoundTrip() {
        assertEquals(5, SignalLevel.forRoundTrip(12))
        assertEquals(4, SignalLevel.forRoundTrip(60))
        assertEquals(3, SignalLevel.forRoundTrip(120))
        assertEquals(2, SignalLevel.forRoundTrip(200))
        assertEquals(1, SignalLevel.forRoundTrip(600))
        assertEquals(0, SignalLevel.forRoundTrip(3000))  // a ping that was never answered
    }

    @Test fun whiteWhileGoodOrangeAtTwoRedAtOne() {
        for (level in 3..5) assertEquals(SignalLevel.WHITE, SignalLevel.litColor(level))
        assertEquals(SignalLevel.ORANGE, SignalLevel.litColor(2))
        assertEquals(SignalLevel.RED, SignalLevel.litColor(1))
    }

    @Test fun unlitBarsGoRedWhenNothingAnswers() {
        assertEquals(SignalLevel.DIM, SignalLevel.unlitColor(null))
        assertEquals(SignalLevel.DIM, SignalLevel.unlitColor(3))
        assertEquals(SignalLevel.DIM_RED, SignalLevel.unlitColor(0))
    }
}
