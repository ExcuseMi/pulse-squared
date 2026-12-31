package io.github.excusemi.pulsesquared.screenshots

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.excusemi.pulsesquared.LinkBarLayout
import io.github.excusemi.pulsesquared.MainTabsHost
import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.mainTabs
import io.github.excusemi.pulsesquared.session.EntryReason
import io.github.excusemi.pulsesquared.session.LinkState
import io.github.excusemi.pulsesquared.session.SessionPhase
import io.github.excusemi.pulsesquared.session.SessionState
import io.github.excusemi.pulsesquared.session.WatchSnapshot
import io.github.excusemi.pulsesquared.ui.design.SwFrame
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.devices.DeviceItem
import io.github.excusemi.pulsesquared.ui.devices.DevicesActions
import io.github.excusemi.pulsesquared.ui.devices.DevicesContent
import io.github.excusemi.pulsesquared.ui.devices.DevicesUi
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The title of every screen starts below the status bar. The app draws edge to edge; a 48 dp status bar is given to
 * the screens (the grey strip in the pictures) and each title must start below it: the Devices page opened from a
 * connected watch (no link bar), the same with the link bar, a page inside the tabs, a plugin's screen.
 */
class ScreenInsetsTest : ScreenshotTest() {
    private val barDp = 48
    private val gbx = DeviceItem("GBX-H5600", "C5:93:00:00:00:24", isLastUsed = true, isAlwaysConnected = true, keepConnected = true)
    private val connected = SessionState(phase = SessionPhase.Ready(EntryReason.NORMAL), watch = WatchSnapshot(address = gbx.address))

    /** Shows [content] under a [barDp] status bar, records `<name>_<theme>.png` and checks that [title] starts below the bar. */
    private fun underStatusBar(name: String, dark: Boolean, title: String, content: @Composable () -> Unit) {
        var view: View? = null
        var barPx = 0
        snap(name, dark, before = {
            composeRule.runOnIdle {
                val insets = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, barPx, 0, 0))
                    .setVisible(WindowInsetsCompat.Type.statusBars(), true)
                    .build()
                ViewCompat.dispatchApplyWindowInsets(view!!, insets)
            }
            composeRule.waitForIdle()
            val top = composeRule.onAllNodesWithText(title).onFirst().fetchSemanticsNode().boundsInRoot.top
            assertTrue("$name: the title \"$title\" starts at $top px, the status bar ends at $barPx px", top >= barPx)
        }) {
            view = LocalView.current
            barPx = with(LocalDensity.current) { barDp.dp.roundToPx() }
            Box(Modifier.fillMaxSize()) {
                content()
                Box(Modifier.fillMaxWidth().height(barDp.dp).background(Color(0x80808080)))
            }
        }
    }

    @Composable private fun Devices(link: LinkState) =
        LinkBarLayout(link) { DevicesContent(DevicesUi(devices = listOf(gbx), session = connected), DevicesActions()) }

    @Test fun devicesWhileConnectedLight() = underStatusBar("insets_devices", false, str(io.github.excusemi.pulsesquared.R.string.device_devices)) { Devices(LinkState.UP) }
    @Test fun devicesWhileConnectedDark() = underStatusBar("insets_devices", true, str(io.github.excusemi.pulsesquared.R.string.device_devices)) { Devices(LinkState.UP) }
    @Test fun devicesWithTheLinkBar() = underStatusBar("insets_devices_link_bar", false, str(io.github.excusemi.pulsesquared.R.string.device_devices)) { Devices(LinkState.LOST) }

    @Composable private fun Tabs() = MainTabsHost(mainTabs()) { p, _ -> SwScreen(if (p.screen == Screens.Today) "Today" else p.screen.route) { Text("A card") } }

    @Test fun aTabPageLight() = underStatusBar("insets_tab_page", false, "Today") { Tabs() }
    @Test fun aTabPageDark() = underStatusBar("insets_tab_page", true, "Today") { Tabs() }

    /** While a phone GPS workout runs: its bar below the status bar, the page's title below the bar; with the link bar above it. */
    private fun withWorkout(name: String, dark: Boolean, title: String, link: LinkState = LinkState.UP) {
        io.github.excusemi.pulsesquared.runlocation.LiveWorkout.resetForTest()
        io.github.excusemi.pulsesquared.runlocation.LiveWorkout.onState(io.github.excusemi.pulsesquared.runlocation.PhoneDistance.State(
            io.github.excusemi.pulsesquared.runlocation.PhoneDistance.Phase.RUNNING, "w1", startedAtMs = System.currentTimeMillis()))
        try { underStatusBar(name, dark, title) { LinkBarLayout(link) { Tabs() } } }
        finally { io.github.excusemi.pulsesquared.runlocation.LiveWorkout.resetForTest() }
    }

    @Test fun aTabPageWithTheWorkoutBarLight() = withWorkout("insets_tab_page_workout", false, "Today")
    @Test fun aTabPageWithTheWorkoutBarDark() = withWorkout("insets_tab_page_workout", true, "Today")
    @Test fun theWorkoutBarIsBelowTheStatusBar() = withWorkout("insets_workout_bar", false, str(io.github.excusemi.pulsesquared.R.string.activities_live_title))
    @Test fun theWorkoutBarUnderTheLinkBar() = withWorkout("insets_workout_bar_link_bar", false, str(io.github.excusemi.pulsesquared.R.string.activities_live_title), LinkState.LOST)

    @Test fun aPluginScreen() = underStatusBar("insets_plugin", false, "Home Assistant") { SwFrame { Text("Home Assistant") } }

    /** The insets are applied in one place, the screen frame: no screen pads by the system bars itself. */
    @Test
    fun onlyTheFrameAppliesTheSystemBarInsets() {
        val main = File("src/main/java/io/github/excusemi/pulsesquared")
        val allowed = setOf(
            "ui/design/KitScreen.kt", // SwFrame and SwScreen
            "MainTabs.kt", // the tab scaffold: the bottom inset for the bar
            "AppNavigationHost.kt", // the link bar takes the status bar and consumes it for the screen below
            "ui/common/AppSnackbar.kt", // the snackbar overlay, not a screen
            // The home screen widget's small window: a see-through activity of its own, no screen. It floats over the home screen, so
            // it cannot have SwFrame (that fills the screen with the page's colour) and nothing around it takes the insets.
            "ui/today/WidgetWindowContent.kt",
        )
        val pad = Regex("""statusBarsPadding|safeDrawingPadding|systemBarsPadding|navigationBarsPadding|windowInsetsPadding|safeContentPadding""")
        val found = main.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .filter { it.relativeTo(main).path !in allowed }
            .flatMap { f -> f.readLines().mapIndexedNotNull { i, l -> if (pad.containsMatchIn(l.substringBefore("//"))) "${f.relativeTo(main)}:${i + 1}" else null } }
            .toList()
        assertTrue("screens that pad by the system bars themselves (use SwScreen / SwFrame): $found", found.isEmpty())
    }
}
