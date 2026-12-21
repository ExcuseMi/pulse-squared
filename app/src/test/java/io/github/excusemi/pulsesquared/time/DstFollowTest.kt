package io.github.excusemi.pulsesquared.time

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A zone with summer time but no Casio rule gets the time right after its change. */
class DstFollowTest {
    @Test fun anOffsetChangeInTheSameZoneWithoutARuleIsDue() {
        assertTrue(DstFollow.due("Africa/Cairo|7200", "Africa/Cairo|10800", casioRule = false))
        assertFalse("the watch changes by itself", DstFollow.due("Europe/Brussels|3600", "Europe/Brussels|7200", casioRule = true))
        assertFalse("no change", DstFollow.due("Africa/Cairo|10800", "Africa/Cairo|10800", casioRule = false))
        assertFalse("another zone: the clock broadcast's", DstFollow.due("Europe/Brussels|3600", "Africa/Cairo|10800", casioRule = false))
        assertFalse("never synced", DstFollow.due(null, "Africa/Cairo|10800", casioRule = false))
    }

    @Test fun casioRulesAreKnown() {
        assertTrue(DstFollow.casioRule("Europe/Brussels"))
        assertFalse("no summer time at all", DstFollow.casioRule("Asia/Tokyo"))
    }

    @Test fun aWatchIsTriedUntilItsSyncSucceededButNotAgainOnTheSameLinkAfterAFailure() {
        val last = "Africa/Cairo|7200"
        val now = "Africa/Cairo|10800"
        assertTrue(DstFollow.tryNow(last, now, false, done = null, failedOnThisLink = false))
        assertFalse("failed on this link: its next link-up", DstFollow.tryNow(last, now, false, done = null, failedOnThisLink = true))
        assertFalse("done for this change", DstFollow.tryNow(last, now, false, done = now, failedOnThisLink = false))
        assertTrue("done for an earlier change", DstFollow.tryNow(last, now, false, done = "Africa/Cairo|7200", failedOnThisLink = false))
    }
}
