package io.github.excusemi.pulsesquared.screenshots

import io.github.excusemi.pulsesquared.session.SyncDay
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import org.junit.Test

/** The Device tab's "Syncs today" line: quiet while every sync got through, amber once one failed, absent before the first. */
class SyncsTodayScreenshotTest : ScreenshotTest() {
    private fun device(syncs: SyncDay?) = DeviceUi("CASIO GBX-H5600", 83, true, syncs = syncs)
    private val allOk = device(SyncDay("2026-11-27", ok = 4, failed = 0))
    private val someFailed = device(SyncDay("2026-11-27", ok = 3, failed = 1))

    @Test fun allOkLightAndDark() = snapBoth("syncs_today_ok") { DeviceContent(allOk, DeviceLinks()) }
    @Test fun someFailedLightAndDark() = snapBoth("syncs_today_failed") { DeviceContent(someFailed, DeviceLinks()) }
}
