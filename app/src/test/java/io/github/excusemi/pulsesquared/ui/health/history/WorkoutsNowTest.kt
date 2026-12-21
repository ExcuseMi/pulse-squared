package io.github.excusemi.pulsesquared.ui.health.history

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The tab made on 30 Nov and the app kept alive: on 2 Dec "This month" and "last 30 days" count from 2 Dec. */
@RunWith(RobolectricTestRunner::class)
class WorkoutsNowTest {
    @Test fun nowMovesOnWhenTheTabShowsAgain() {
        val vm = WorkoutsViewModel(ApplicationProvider.getApplicationContext<Application>())
        try {
            val nov30 = java.time.Instant.parse("2026-11-30T10:00:00Z").toEpochMilli()
            val dec2 = java.time.Instant.parse("2026-12-02T10:00:00Z").toEpochMilli()
            vm.clock = { nov30 }
            vm.resumed()
            assertEquals(nov30, vm.ui.value.nowMs)
            vm.clock = { dec2 }
            vm.resumed()
            assertEquals(dec2, vm.ui.value.nowMs)
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}
