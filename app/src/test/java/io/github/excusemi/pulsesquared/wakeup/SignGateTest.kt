package io.github.excusemi.pulsesquared.wakeup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Review 12-18 slice 02 M1: the screen lighting up does not swallow the unlock right after it. */
class SignGateTest {
    @Test fun anUnlockAfterTheScreenOnGoesThrough() {
        val g = SignGate(20_000)
        assertTrue("screen on", g.pass(100_000, strong = false))
        assertTrue("the unlock 2 s later", g.pass(102_000, strong = true))
    }

    @Test fun signsAreStillThrottled() {
        val g = SignGate(20_000)
        assertTrue(g.pass(100_000, strong = true))
        assertFalse("a second strong sign within 20 s", g.pass(110_000, strong = true))
        assertFalse("a weak sign within 20 s of a strong one", g.pass(105_000, strong = false))
        assertTrue(g.pass(121_000, strong = true))
        assertTrue(g.pass(142_000, strong = false))
        assertFalse("a weak sign within 20 s of a weak one", g.pass(150_000, strong = false))
    }
}
