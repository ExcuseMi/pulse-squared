package io.github.excusemi.pulsesquared.multiwatch

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertTextEquals
import io.github.excusemi.pulsesquared.MainBottomBar
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.TabCaps
import io.github.excusemi.pulsesquared.battery.WatchBattery
import io.github.excusemi.pulsesquared.mainTabs
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.G1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H1
import io.github.excusemi.pulsesquared.multiwatch.harness.TwoWatches.Companion.H2
import io.github.excusemi.pulsesquared.screenshots.ScreenshotTest
import io.github.excusemi.pulsesquared.session.OpenOnConnect
import io.github.excusemi.pulsesquared.session.ScreenWatch
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.session.SessionState
import io.github.excusemi.pulsesquared.session.WatchSnapshot
import io.github.excusemi.pulsesquared.session.WatchStatus
import io.github.excusemi.pulsesquared.session.EntryReason
import io.github.excusemi.pulsesquared.watchkept.KeptAlarm
import io.github.excusemi.pulsesquared.watchkept.WatchKeptStore
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import io.github.excusemi.pulsesquared.ui.devices.DeviceItem
import io.github.excusemi.pulsesquared.ui.devices.DevicesActions
import io.github.excusemi.pulsesquared.ui.devices.DevicesContent
import io.github.excusemi.pulsesquared.ui.devices.DevicesUi
import io.github.excusemi.pulsesquared.ui.devices.WatchChip
import io.github.excusemi.pulsesquared.ui.devices.WatchSummary
import io.github.excusemi.pulsesquared.ui.time.TimeState
import io.github.excusemi.pulsesquared.watch.AppStores
import io.github.excusemi.pulsesquared.watch.PerWatch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Section 9 of the matrix, rendered: with the GBX-H5600 connected and the GMW-B5000 paired (not supported: its screens
 * never open, the H5600's open instead) each tab and page shows the opened watch only: its tabs, its kept values, its battery, its name; the header counts
 * the other connected watches; the Devices cards show each watch's own role and status. A picture of each is kept
 * (build/outputs/roborazzi/multi_*), the checks are on the semantics.
 */
class S09UiScreensTest : ScreenshotTest() {
    private lateinit var w: TwoWatches
    private val context get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before fun setUp() {
        w = TwoWatches(H1, H2, G1)
        val kept = WatchKeptStore(AppStores.LocalKeyValueStore(context))
        // The H5600's and the GMW's own kept values: nothing of one may show on the other's pages.
        kept.alarms(H1.address, listOf(KeptAlarm(6, 11, true)))
        kept.cities(H1.address, listOf("LONDON"))
        kept.alarms(G1.address, listOf(KeptAlarm(7, 22, true)))
        kept.cities(G1.address, listOf("TOKYO"))
        // Each paired watch's stored name, as the pairing keeps it (the tabs and the Watch tab go by it).
        kotlinx.coroutines.runBlocking { listOf(H1, H2, G1).forEach { io.github.excusemi.pulsesquared.utils.LocalDataStorage.setDeviceName(context, it.address, it.name) } }
        WatchBattery.record(context, H1.address, 83, H1.name)
        WatchBattery.record(context, G1.address, 61, G1.name)
        w.connect(H1.address)
    }

    @After fun tearDown() = w.close()

    private fun texts(): String = io.github.excusemi.pulsesquared.screenshots.TextAudit.lines(composeRule).joinToString(" | ") { it.text }

    /** The opened watch's name as the tabs take it (BottomNavigationBarWithPermissions: its stored name). */
    private fun shownName(): String = io.github.excusemi.pulsesquared.session.OpenedWatch.address.value
        ?.let { io.github.excusemi.pulsesquared.utils.LocalDataStorage.getDeviceName(context, it) }.orEmpty()

    private fun page(opened: String) {
        w.focus(opened)
    }

    /** Another model's screens never open: the supported watch opens instead, with its own tabs. */
    @Test fun u1_anotherModelOpensTheSupportedWatchInstead() {
        page(G1.address)
        assertTrue("the GMW never opens", io.github.excusemi.pulsesquared.session.OpenedWatch.address.value != G1.address)
        val t = mainTabs(TabCaps.of(shownName())).map { it.label }
        assertTrue("the H5600's health tabs: $t", R.string.misc_tab_sleep in t && R.string.misc_tab_activities in t)
        assertTrue("the GMW's name is not shown: ${shownName()}", "GMW" !in shownName())
    }

    @Test fun u1_theTabsOfTheOpenedConnectedH5600() {
        page(H1.address)
        snap("multi_tabs_h5600_opened", false) { Column { MainBottomBar(mainTabs(TabCaps.of(shownName())), Screens.Today.route) {} } }
        val t = texts()
        assertTrue(t, str(R.string.misc_tab_sleep) in t && str(R.string.misc_tab_activities) in t)
        assertTrue(t, str(R.string.misc_tab_today) in t)
    }

    @Test fun u2_theHeaderCountsTheOtherConnectedWatchesOnly() {
        for ((connected, expected) in listOf(listOf(H1) to 0, listOf(H1, H2) to 1, listOf(H1, H2, G1) to 2)) {
            connected.forEach { if (!w.isConnectedTo(it.address)) w.connect(it.address) }
            if (G1 in connected) PerWatch.visitStarted(G1.address)
            page(H1.address)
            val others = (PerWatch.liveFlow.value + PerWatch.visitingFlow.value).count { !OpenOnConnect.sameAddress(it, H1.address) }
            assertEquals(expected, others)
        }
        // An opened watch that is away is not counted among the others, a dropped one is not counted either.
        w.drop(H2.address)
        page(G1.address)
        val others = (PerWatch.liveFlow.value + PerWatch.visitingFlow.value).count { !OpenOnConnect.sameAddress(it, G1.address) }
        assertEquals(1, others)
        snap("multi_chip_plus_one", false) { WatchChip(WatchStatus.NOT_CONNECTED, onClick = {}, others = others) }
        composeRule.onNodeWithTag("watch_chip_others", useUnmergedTree = true).assertTextEquals(str(R.string.multi_more_connected, 1))
        PerWatch.visitEnded(G1.address)
    }

    @Test fun u3_eachCardItsOwnRoleStatusAndBatteryAlsoForTheSameModelTwice() {
        w.connect(H2.address)
        val ready = SessionState(phase = SessionPhase.Ready(EntryReason.BACKGROUND))
        val ui = DevicesUi(
            devices = listOf(
                DeviceItem("GBX-H5600", H1.address, isLastUsed = true, isAlwaysConnected = true, keepConnected = true, modelName = H1.name),
                DeviceItem("GBX-H5600", H2.address, isLastUsed = false, isAlwaysConnected = true, keepConnected = true, modelName = H2.name),
                DeviceItem("GMW-B5000", G1.address, isLastUsed = false, isAlwaysConnected = false, keepConnected = false, modelName = G1.name),
            ),
            summaries = mapOf(H1.address to WatchSummary(battery = 83), H2.address to WatchSummary(battery = 47), G1.address to WatchSummary(battery = 61)),
            session = ready.copy(watch = WatchSnapshot(address = H1.address)),
            kept = setOf(H1.address, H2.address),
            nowMs = w.clock.now(),
            sessions = w.sessions.sessions.value.mapValues { it.value.state.value },
            roles = mapOf(H1.address to R.string.multi_role_always, H2.address to R.string.multi_role_always, G1.address to R.string.multi_role_when_asked),
        )
        snap("multi_cards_same_model", false) { DevicesContent(ui, DevicesActions()) }
        val t = texts()
        // Each card its own battery: the H5600 pair as the watch's bars, a glyph that says them (83 = 4 bars, 47 = 2 bars),
        // the GMW-B5000 in percent.
        assertTrue(t, "61%" in t && "bars" !in t)
        listOf("Watch battery 4 bars", "Watch battery 2 bars").forEach {
            composeRule.onNodeWithContentDescription(it, useUnmergedTree = true).assertExists()
        }
        assertEquals(t, 2, Regex(Regex.escape(str(R.string.multi_role_always))).findAll(t).count())
        assertEquals(t, 1, Regex(Regex.escape(str(R.string.multi_role_when_asked))).findAll(t).count())
    }

    @Test fun pages_theReverseH5600OpenedShowsItsOwnKeptValues() {
        page(H1.address)
        assertTrue(ScreenWatch.linkIsShown())
        val kept = WatchKeptStore(io.github.excusemi.pulsesquared.watch.AppStores.LocalKeyValueStore(context.applicationContext)).load(ScreenWatch.address { "" })
        assertEquals(listOf("LONDON"), kept?.cities)
        val battery = WatchBattery.shown(WatchBattery.byWatch.value, WatchBattery.now.value)
        assertEquals(83, battery?.percent)
        val ui = DeviceUi(name = ScreenWatch.name(), battery = battery?.percent)
        snap("multi_watch_tab_h5600_opened", false) { DeviceContent(ui, DeviceLinks()) }
        val t = texts()
        assertTrue(t, "GBX-H5600" in t)
        assertTrue("nothing of the GMW: $t", "GMW" !in t && "61" !in t)
    }

    @Test fun u6_aTapOnACardOpensItAndLetsNothingGo() {
        page(G1.address)
        assertTrue(w.sessions.sessions.value.getValue(H1.address).isActive)
        assertTrue(w.recorder.of(TwoWatches.Kind.LET_GO).isEmpty())
    }
}
