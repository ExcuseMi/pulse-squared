package io.github.excusemi.pulsesquared

import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.ui.common.WatchFeatureManager
import io.github.excusemi.pulsesquared.testutil.TestWatchLink
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WatchFeatureManagerTest {

    private lateinit var manager: WatchFeatureManager

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        manager = WatchFeatureManager(mockk<SessionManager>(relaxed = true))
    }

    @After
    fun tearDown() {
        TestWatchLink.release()
        Dispatchers.resetMain()
    }

    @Test
    fun ocwS400ShowsOnlyTimeSyncFeatures() {
        TestWatchLink.install(name = "CASIO OCW-S400")

        listOf(
            "alarms",
            "time.timer",
            "actions.configurable",
            "actions.reminders",
            "actions.find_phone",
            "time.world_cities",
            "time.home_time",
            "time.step_counter",
            "time_adjustment.minutes",
            "settings.watch_settings",
            "locale_card",
            "light_card",
            "operation_tone_card",
            "power_saving_card",
            "font_card",
        ).forEach { assertFalse(it, manager.isFeatureSupported(it)) }

        listOf(
            "time.battery",
            "time.temperature",
            "time_adjustment_card",
            "time_adjustment.supported",
        ).forEach { assertTrue(it, manager.isFeatureSupported(it)) }
    }

    @Test
    fun otherWatchesKeepTheirFeatures() {
        TestWatchLink.install(name = "CASIO GW-B5600")

        listOf(
            "alarms",
            "time.timer",
            "actions.configurable",
            "settings.watch_settings",
            "time_adjustment.minutes",
            "light_card",
            "operation_tone_card",
        ).forEach { assertTrue(it, manager.isFeatureSupported(it)) }
    }
}
