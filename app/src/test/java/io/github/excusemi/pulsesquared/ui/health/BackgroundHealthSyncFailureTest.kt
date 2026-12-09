package io.github.excusemi.pulsesquared.ui.health

import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.events.EventKind
import io.github.excusemi.pulsesquared.events.Events
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A failing check of a watch is an App log failure, never an exception out of the minute tick's launch. */
@RunWith(RobolectricTestRunner::class)
class BackgroundHealthSyncFailureTest {
    @Test fun aThrowingCheckIsLoggedNotThrown() = runBlocking {
        val repo = mockk<GShockRepository>(relaxed = true)
        coEvery { repo.onWatch<Any?>(any(), any()) } throws IllegalStateException("boom")
        val sync = BackgroundHealthSync(ApplicationProvider.getApplicationContext(), repo, mockk(relaxed = true))
        sync.runIfDue("AA:BB:CC:DD:EE:FF")
        sync.startIfDue("AA:BB:CC:DD:EE:FF").join()
        assertTrue(Events.events.value.any { it.kind == EventKind.APP_ERROR_RECEIVED })
    }
}
