package io.github.excusemi.pulsesquared.battery

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.ui.battery.drainText
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** "under 1%" read "under 1%%": the text was fetched without arguments, so its %% stayed. */
@RunWith(RobolectricTestRunner::class)
class BatteryDrainTextTest {
    private fun res(tag: String) = ApplicationProvider.getApplicationContext<Context>().let { base ->
        base.createConfigurationContext(Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }).resources
    }

    @Test fun underOnePointReadsWithOnePercentSign() {
        assertEquals("under 1%", drainText(res("en"), 0.4))
        assertEquals("minder dan 1%", drainText(res("nl"), 0.4))
        assertEquals("about 6%", drainText(res("en"), 6.2))
    }
}
