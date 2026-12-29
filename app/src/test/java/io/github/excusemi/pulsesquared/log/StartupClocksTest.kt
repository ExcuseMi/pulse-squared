package io.github.excusemi.pulsesquared.log

import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowProcess

/** The first processor time line counts from the process's start, on both clocks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class, shadows = [StartupClocksTest.Started::class])
class StartupClocksTest {
    @Implements(android.os.Process::class)
    class Started : ShadowProcess() {
        companion object {
            @JvmStatic @Implementation fun getStartElapsedRealtime(): Long = 90_000
            @JvmStatic @Implementation fun getStartUptimeMillis(): Long = 40_000
        }
    }

    private val onLine = AppLog.onLine

    @After fun tearDown() { AppLog.onLine = onLine; unmockkAll() }

    @Test fun bothClocksOfTheProcessStartArePassedOn() {
        mockkObject(CpuLine)
        every { CpuLine.start(any(), any()) } returns Unit
        every { CpuLine.tick(any(), any()) } returns Unit
        StartupLine.log(RuntimeEnvironment.getApplication())
        verify(exactly = 1) { CpuLine.start(90_000, 40_000) }
    }
}
