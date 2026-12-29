package com.squid.orbit.feature.money.privacy

import org.junit.Assert.assertEquals
import org.junit.Test

class MoneyPrivacyTest {
    @Test
    fun `the fifth incorrect entry starts a full thirty second cooldown`() {
        var state = PinAttemptState(0, 0)
        repeat(4) {
            state = state.afterFailure(1_000)
            assertEquals(0L, state.cooldownUntil)
        }
        assertEquals(PinAttemptState(0, 31_000), state.afterFailure(1_000))
    }

    @Test
    fun `the mask has a constant width and preserves the currency symbol`() {
        assertEquals("RM ••••••", maskedAmount("MYR"))
        assertEquals("$ ••••••", maskedAmount("USD"))
    }
}
