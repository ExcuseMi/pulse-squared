package io.github.excusemi.pulsesquared.plugins

import io.github.excusemi.pulsesquared.plugins.ui.OwnRow
import io.github.excusemi.pulsesquared.plugins.ui.PluginRow
import io.github.excusemi.pulsesquared.plugins.ui.ownRows

import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import org.junit.Assert.assertEquals
import org.junit.Test

/** The runtime's rows under "My plugins": Add plugin while it runs; while it does not, its one row with the reason (the only way back). */
class OwnRowsTest {
    private val runtime = JsRuntimePlugin()

    @Test fun runningOffersAddAndNoSourcesYet() {
        assertEquals(listOf(OwnRow("jsruntime")), ownRows(listOf(PluginRow("jsruntime", runtime, "On, no Plugins folder", on = true))))
    }

    @Test fun stoppedStaysWithItsReason() {
        assertEquals(
            listOf(OwnRow("jsruntime", stopped = "Off: turned off after 5 failures in a row")),
            ownRows(listOf(PluginRow("jsruntime", runtime, "Off: turned off after 5 failures in a row", on = false))),
        )
    }
}
