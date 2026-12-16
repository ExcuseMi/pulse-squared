package io.github.excusemi.pulsesquared.ui.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.MainTopActions
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.battery.BatteryNow
import io.github.excusemi.pulsesquared.catalog.FamilyBattery
import io.github.excusemi.pulsesquared.session.WatchStatus
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.activities.ActivitiesContent
import io.github.excusemi.pulsesquared.ui.device.DeviceContent
import io.github.excusemi.pulsesquared.ui.device.DeviceLinks
import io.github.excusemi.pulsesquared.ui.device.DeviceUi
import io.github.excusemi.pulsesquared.ui.devices.WatchChip
import io.github.excusemi.pulsesquared.ui.health.HealthState
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutEvents
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsUi
import io.github.excusemi.pulsesquared.ui.sleep.SleepContent
import io.github.excusemi.pulsesquared.ui.tide.TidePageActions
import io.github.excusemi.pulsesquared.ui.tide.TidePageContent
import io.github.excusemi.pulsesquared.ui.tide.TidePageUi
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.TodayModel
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The watch battery in the top bar of every main tab (Today, Activities, Sleep, Tide, Device), English and Dutch, on a
 * small phone at a large font size: the glyph and the percentage show, the title, the percentage and the connection
 * word are whole, the indicator sits before the actions without touching them, and a tap reaches it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h740dp-420dpi", fontScale = 1.3f)
class BatteryTopBarTest {
    @get:Rule
    val rule = createComposeRule()

    private val today = LocalDate.of(2026, 11, 24)
    private val zone = ZoneId.systemDefault()
    private fun daysAgo(d: Long) = today.minusDays(d).atTime(18, 45).atZone(zone).toInstant().toEpochMilli()

    private class Case(val status: WatchStatus, val battery: BatteryNow?, val seenAtMs: Long?)
    private val cases = listOf(
        Case(WatchStatus.CONNECTED, BatteryNow("w", 83, 0, io.github.excusemi.pulsesquared.battery.BatteryLife.Days(21)), null),
        Case(WatchStatus.WAITING, BatteryNow("w", 25, 0), null),
        Case(WatchStatus.NOT_CONNECTED, BatteryNow("w", 12, 0, io.github.excusemi.pulsesquared.battery.BatteryLife.Days(3)), daysAgo(0)),
        Case(WatchStatus.NOT_CONNECTED, BatteryNow("w", 17, 0, null, FamilyBattery(listOf("solar"), 17)), daysAgo(1)),
        Case(WatchStatus.NOT_CONNECTED, BatteryNow("w", 100, 0), daysAgo(20)),
        // The H5600 family on its own scale: the glyph alone, no words.
        Case(WatchStatus.NOT_CONNECTED, BatteryNow("w", 83, 0, steps = true), daysAgo(1)),
        Case(WatchStatus.NOT_CONNECTED, null, null),
    )
    private val tabs: List<Pair<String, @Composable () -> Unit>> = listOf(
        "Today" to { TodayContent(TodayModel.of(HealthState(), 83, emptyList(), null, emptyList(), today.atTime(15, 0)), today = today, actions = { MainTopActions {} }) },
        "Activities" to { ActivitiesContent(WorkoutsUi(), WorkoutEvents(), actions = { MainTopActions {} }) },
        "Sleep" to { SleepContent(emptyList(), today, actions = { MainTopActions {} }) },
        "Tide" to { TidePageContent(TidePageUi(), 0L, TidePageActions(), actions = { MainTopActions {} }) },
        "Device" to { DeviceContent(DeviceUi("CASIO GBX-H5600", 83, false), DeviceLinks(), actions = { MainTopActions {} }) },
    )

    private var tab by mutableStateOf(0)
    private var case by mutableStateOf(0)
    private var taps = 0

    private fun SemanticsNodeInteraction.layout(): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(out)
        return out.single()
    }

    /** Every character shown: none left out or ellipsized, no line wider than the text's box, none below it. */
    private fun whole(t: TextLayoutResult): Boolean {
        val last = t.lineCount - 1
        return t.getLineEnd(last, visibleEnd = true) == t.layoutInput.text.length &&
            (0..last).none { t.isLineEllipsized(it) || t.getLineRight(it) > t.size.width + 0.5f } &&
            !t.didOverflowHeight
    }

    private fun check() {
        rule.setContent {
            PulseSquaredTheme(darkTheme = false) {
                val c = cases[case]
                CompositionLocalProvider(LocalHostedBack provides true, LocalTopStatus provides {
                    WatchChip(c.status, onClick = { taps++ }, battery = c.battery, seenAtMs = c.seenAtMs, today = today)
                }) { tabs[tab].second() }
            }
        }
        val res = ApplicationProvider.getApplicationContext<android.content.Context>().resources
        val activity = res.getString(R.string.sr_title)
        for (t in tabs.indices) for (k in cases.indices) {
            tab = t
            case = k
            rule.waitForIdle()
            val at = "${tabs[t].first}, case $k"
            val width: Dp = rule.onRoot().getBoundsInRoot().right
            if (cases[k].battery != null) {
                rule.onNodeWithTag("watch_battery", useUnmergedTree = true).assertExists("$at: no battery glyph")
                if (cases[k].battery!!.steps) rule.onNodeWithTag("watch_battery_text", useUnmergedTree = true).assertDoesNotExist()
                else assertTrue("$at: the percentage is cut", whole(rule.onNodeWithTag("watch_battery_text", useUnmergedTree = true).layout()))
            }
            assertTrue("$at: the connection word is cut", whole(rule.onNodeWithTag("watch_status_text", useUnmergedTree = true).layout()))
            assertTrue("$at: the title is cut", whole(rule.onNodeWithTag("top_bar_title").layout()))
            val chip = rule.onNodeWithTag("watch_chip", useUnmergedTree = true).getBoundsInRoot()
            val next = rule.onNodeWithContentDescription(activity).getBoundsInRoot()
            assertTrue("$at: the indicator is off screen: $chip in $width", chip.left >= Dp(0f) && chip.right <= width)
            assertTrue("$at: the indicator runs into the actions: $chip, $next", chip.right <= next.left)
            val before = taps
            rule.onNodeWithTag("watch_chip", useUnmergedTree = true).performClick()
            assertEquals("$at: a tap opens the Device tab", before + 1, taps)
        }
    }

    @Test fun onEveryTabInEnglish() = check()

    @Test @Config(qualifiers = "+nl") fun onEveryTabInDutch() = check()
}
