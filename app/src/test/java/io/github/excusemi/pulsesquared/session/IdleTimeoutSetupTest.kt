package io.github.excusemi.pulsesquared.session

import io.github.excusemi.pulsesquared.utils.NightGuard
import java.time.LocalDate
import java.time.LocalTime
import org.avmedia.gshockapi.io.IdleTimeoutRule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a watch's own idle timeout may be put right: an always connected watch, outside the quiet night. */
class IdleTimeoutSetupTest {
    private val nameOf = WatchRoles.nameOf
    private val canKeep = WatchRoles.canKeep
    private val watch = "AD:00:00:00:00:01"

    @After fun tearDown() {
        WatchRoles.nameOf = nameOf
        WatchRoles.canKeep = canKeep
        NightGuard.reset()
        IdleTimeoutRule.allowed = { false }
    }

    private fun at(h: Int) {
        NightGuard.install { null }
        NightGuard.known = { mapOf("night_start" to "22:00", "night_end" to "07:00") }
        NightGuard.date = { LocalDate.of(2026, 3, 10) }
        NightGuard.clock = { LocalTime.of(h, 0) }
    }

    @Test fun anAlwaysConnectedWatchByDayAndNotInTheQuietNight() {
        WatchRoles.nameOf = { "CASIO GBX-H5600" }
        WatchRoles.canKeep = { true }
        IdleTimeoutSetup.install()
        at(15)
        assertTrue(IdleTimeoutRule.allowed(watch))
        at(2)
        assertFalse(IdleTimeoutRule.allowed(watch))
    }

    @Test fun aWatchThatOnlyVisitsIsLeftAlone() {
        WatchRoles.nameOf = { "CASIO GW-B5600" }
        WatchRoles.canKeep = { false }
        at(15)
        assertFalse(IdleTimeoutSetup.allowed(watch))
    }

    @Test fun theAppInstallsIt() {
        val app = java.io.File("src/main/java/io/github/excusemi/pulsesquared/GShockApplication.kt").readText()
        assertEquals(1, Regex("IdleTimeoutSetup\\.install\\(\\)").findAll(app).count())
    }
}
