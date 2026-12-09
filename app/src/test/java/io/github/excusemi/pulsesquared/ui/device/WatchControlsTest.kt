package io.github.excusemi.pulsesquared.ui.device

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import io.github.excusemi.pulsesquared.MainTopActions
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.alarms.timerQuickTag
import io.github.excusemi.pulsesquared.ui.catalog.SetBy
import org.avmedia.gshockapi.model.Alarm
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.LocalTime

/**
 * Watch controls: the top bar's button opens the sheet; a switch tile switches on a tap, a tile with choices opens them
 * under its row (one at a time) and they write at once; nothing without the watch.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h1400dp-420dpi")
class WatchControlsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun ui(connected: Boolean = true) = WatchControlsUi(
        connected = connected, timer = 300, alarm = ControlAlarm("07:00", "Wake-up alarm", true),
        sound = ControlSwitch(true), light = ControlSwitch(false), face = ControlFace(listOf("classic", "custom"), "classic"),
    )

    private val writes = mutableListOf<Pair<String, Any>>()
    private val events = WatchControlsEvents(
        onTimer = { writes += "timer" to it }, onAlarm = { writes += "alarm" to it }, onSound = { writes += "sound" to it },
        onLight = { writes += "light" to it }, onFace = { writes += "face" to it }, openTimer = { writes += "open" to "timer" },
    )

    private fun tap(tag: String) = rule.onNodeWithTag(tag).performScrollTo().performClick()
    private fun panel(t: ControlTile) = rule.onNodeWithTag(watchControlsPanelTag(t))
    private fun noPanel() = ControlTile.entries.forEach { panel(it).assertDoesNotExist() }
    private fun expanded(word: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, word)

    @Test fun theTopBarButtonOpensTheSheet() {
        rule.setContent {
            PulseSquaredTheme {
                var open by remember { mutableStateOf(false) }
                Row { MainTopActions(onControls = { open = true }) {} }
                if (open) WatchControlsModal(ui(), events) { open = false }
            }
        }
        rule.onNodeWithTag(WATCH_CONTROLS_TAG).assertDoesNotExist()
        rule.onNodeWithTag(WATCH_CONTROLS_ACTION_TAG).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(WATCH_CONTROLS_TAG).assertExists()
    }

    /** The timer tile opens its choices; a chip writes at once, Other opens the timer page. */
    @Test fun aChipWritesTheTimerAtOnce() {
        rule.setContent { PulseSquaredTheme { WatchControlsContent(ui(), events) } }
        rule.onNodeWithTag(timerQuickTag(10)).assertDoesNotExist()
        tap(WATCH_CONTROLS_TIMER_TAG)
        rule.onNodeWithTag(timerQuickTag(5)).assertIsSelected()
        rule.onNodeWithTag(timerQuickTag(10)).performClick()
        assertEquals(listOf("timer" to 600), writes)
        rule.onNodeWithTag(WATCH_CONTROLS_TIMER_OTHER_TAG).performClick()
        assertEquals("open" to "timer", writes.last())
    }

    /** A switch tile switches on a tap and opens nothing; TalkBack hears its name and its state. */
    @Test fun aSwitchTileTogglesOnTap() {
        rule.setContent { PulseSquaredTheme { WatchControlsContent(ui(), events) } }
        rule.onNode(hasContentDescription("Sound") and isToggleable()).assertIsOn()
        rule.onNode(hasContentDescription("Auto light") and isToggleable()).assertIsOff()
        tap(WATCH_CONTROLS_LIGHT_TAG)
        tap(WATCH_CONTROLS_SOUND_TAG)
        assertEquals(listOf("light" to true, "sound" to false), writes)
        noPanel()
        // The alarm's switch and the faces are in their panels.
        tap(WATCH_CONTROLS_ALARM_TAG)
        rule.onNodeWithTag(WATCH_CONTROLS_ALARM_SWITCH_TAG).performClick()
        tap(WATCH_CONTROLS_FACE_TAG)
        rule.onNodeWithTag(watchControlsFaceTag("custom")).performScrollTo().performClick()
        assertEquals(listOf("light" to true, "sound" to false, "alarm" to false, "face" to "custom"), writes)
    }

    /** A tile with choices opens them under its row; a second tap closes them; one panel at a time; a switch tile closes it. */
    @Test fun onePanelAtATime() {
        rule.setContent { PulseSquaredTheme { WatchControlsContent(wakeUi(), more) } }
        val timer = rule.onNodeWithTag(WATCH_CONTROLS_TIMER_TAG)
        timer.assert(expanded("Collapsed"))
        tap(WATCH_CONTROLS_TIMER_TAG)
        panel(ControlTile.TIMER).assertExists()
        timer.assert(expanded("Expanded"))
        tap(WATCH_CONTROLS_PAUSE_TAG)
        panel(ControlTile.TIMER).assertDoesNotExist()
        panel(ControlTile.PAUSE).assertExists()
        tap(WATCH_CONTROLS_PAUSE_TAG)
        noPanel()
        tap(WATCH_CONTROLS_LIGHT_DURATION_TAG)
        panel(ControlTile.LIGHT_DURATION).assertExists()
        tap(WATCH_CONTROLS_SOUND_TAG)
        noPanel()
    }

    /** A long press opens the setting's own page, and no panel. */
    @Test fun aLongPressOpensThePage() {
        rule.setContent { PulseSquaredTheme { WatchControlsContent(ui(), events) } }
        rule.onNodeWithTag(WATCH_CONTROLS_TIMER_TAG).performTouchInput { longClick() }
        assertEquals(listOf("open" to "timer"), writes)
        noPanel()
    }

    /** A routine keeps the light and the face: TalkBack hears it on the tile; the face's panel has the routine's line and a way to it. */
    @Test fun aRoutineMark() {
        val by = SetBy("Night", "r1")
        val opened = mutableListOf<String>()
        rule.setContent {
            PulseSquaredTheme {
                WatchControlsContent(ui().copy(light = ControlSwitch(false, "By routine Night", by),
                    face = ControlFace(listOf("classic", "custom"), "classic", "By routine Night", by)), WatchControlsEvents(openRoutine = { opened += it }))
            }
        }
        rule.onNode(hasContentDescription("Auto light, By routine Night") and isToggleable()).assertExists()
        tap(WATCH_CONTROLS_FACE_TAG)
        rule.onNodeWithText("By routine Night").assertExists()
        rule.onNodeWithTag(WATCH_CONTROLS_ROUTINE_TAG).performClick()
        assertEquals(listOf("r1"), opened)
    }

    /** The Custom face says what it shows on the tile (TalkBack too) and on its choice; not read yet: "Custom" alone. */
    @Test fun theCustomFaceSaysItsItem() {
        val faces = listOf("time_only", "custom", "steps")
        var face by mutableStateOf(ControlFace(faces, "custom", item = "heart_rate"))
        rule.setContent { PulseSquaredTheme { WatchControlsContent(ui().copy(face = face), events) } }
        rule.onNodeWithTag(WATCH_CONTROLS_FACE_TAG).assert(hasContentDescription("Face, Custom (Heart rate)"))
        rule.onNodeWithText("Custom (Heart rate)", useUnmergedTree = true).assertExists()
        tap(WATCH_CONTROLS_FACE_TAG)
        rule.onNodeWithTag(watchControlsFaceTag("custom")).assert(hasText("Custom (Heart rate)")).assertIsSelected()
        rule.onNodeWithTag(watchControlsFaceTag("steps")).assert(hasText("Steps"))
        face = ControlFace(faces, "custom")
        rule.waitForIdle()
        rule.onNodeWithTag(WATCH_CONTROLS_FACE_TAG).assert(hasContentDescription("Face, Custom"))
        rule.onNodeWithTag(watchControlsFaceTag("custom")).assert(hasText("Custom"))
    }

    @Test fun withoutTheWatchEveryControlIsOffAndOneLineSaysWhy() {
        rule.setContent { PulseSquaredTheme { WatchControlsContent(ui(connected = false), events) } }
        rule.onNodeWithTag(WATCH_CONTROLS_WHY_TAG).assertExists()
        rule.onNodeWithTag(WATCH_CONTROLS_SOUND_TAG).assertIsNotEnabled()
        rule.onNodeWithTag(WATCH_CONTROLS_LIGHT_TAG).assertIsNotEnabled()
        tap(WATCH_CONTROLS_LIGHT_TAG)
        tap(WATCH_CONTROLS_TIMER_TAG)
        rule.onNodeWithTag(timerQuickTag(10)).assertIsNotEnabled().performClick()
        tap(WATCH_CONTROLS_ALARM_TAG)
        rule.onNodeWithTag(WATCH_CONTROLS_ALARM_SWITCH_TAG).assertIsNotEnabled()
        tap(WATCH_CONTROLS_FACE_TAG)
        rule.onNodeWithTag(watchControlsFaceTag("custom")).assertIsNotEnabled()
        assertEquals(emptyList<Pair<String, Any>>(), writes)
    }

    @Test fun theWatchsOwnNextAlarm() {
        val alarms = listOf(Alarm(6, 30, true), Alarm(9, 0, true), Alarm(12, 0, false))
        assertEquals(1, nextOwnAlarm(alarms, LocalTime.of(7, 0)))
        assertEquals(0, nextOwnAlarm(alarms, LocalTime.of(21, 0)))
        assertEquals(0, nextOwnAlarm(listOf(Alarm(6, 30, false)), LocalTime.of(7, 0)))
        assertEquals(null, nextOwnAlarm(emptyList(), LocalTime.of(7, 0)))
    }

    private val today = LocalDate.of(2026, 12, 8)
    private fun wakeUi(skipped: LocalDate? = null, paused: String? = null, connected: Boolean = true) = ui(connected).copy(
        alarm = ControlAlarm("07:00", "Wed · Opstaan", true, ControlWake(today.plusDays(1), skipped, today, LocalTime.of(7, 0), "Opstaan")),
        pausedUntil = paused, lightDuration = ControlChoice(listOf("Short" to "Short", "Long" to "Long"), "Short"),
    )
    private val more = WatchControlsEvents(
        onSkip = { writes += "skip" to it }, onUndoSkip = { writes += "undo" to it }, onOnce = { d, t -> writes += "once" to "$d $t" },
        onPauseHour = { writes += "pause" to "hour" }, onPauseMorning = { writes += "pause" to "morning" }, onResume = { writes += "resume" to true },
        onLightDuration = { writes += "duration" to it }, onTestBuzz = { writes += "test" to true }, onSync = { writes += "sync" to true },
        openAlarms = { writes += "open" to "alarms" }, onAlarm = { writes += "alarm" to it },
    )

    /** Skip tomorrow: one tap is one one-off day without the alarm; skipped, the panel and the tile say so and Undo takes it back. */
    @Test fun skipTomorrowAndUndo() {
        var skipped by mutableStateOf<LocalDate?>(null)
        rule.setContent { PulseSquaredTheme { WatchControlsContent(wakeUi(skipped), more) } }
        tap(WATCH_CONTROLS_ALARM_TAG)
        rule.onNodeWithText("Skip tomorrow").assertExists()
        rule.onNodeWithTag(WATCH_CONTROLS_SKIP_TAG).performScrollTo().performClick()
        assertEquals(listOf("skip" to today.plusDays(1)), writes)
        skipped = today.plusDays(1)
        rule.waitForIdle()
        rule.onNodeWithText("Skipped tomorrow").assertExists()
        rule.onNodeWithText("Skipped").assertExists()
        rule.onNodeWithTag(WATCH_CONTROLS_SKIP_TAG).assertDoesNotExist()
        rule.onNodeWithTag(WATCH_CONTROLS_UNDO_SKIP_TAG).performScrollTo().performClick()
        assertEquals(listOf("skip" to today.plusDays(1), "undo" to today.plusDays(1)), writes)
    }

    /** The alarm's panel: another time tomorrow only (the time dialog), or all alarms. */
    @Test fun theAlarmPanelOffersOneOffOrTheAlarms() {
        rule.setContent { PulseSquaredTheme { WatchControlsContent(wakeUi(), more) } }
        tap(WATCH_CONTROLS_ALARM_TAG)
        rule.onNodeWithText("Other time tomorrow").assertExists()
        rule.onNodeWithTag(WATCH_CONTROLS_OPEN_ALARMS_TAG).performClick()
        assertEquals(listOf("open" to "alarms"), writes)
        rule.onNodeWithTag(WATCH_CONTROLS_ONCE_TAG).performClick()
        rule.waitForIdle()
        // The time dialog: nothing changes until its OK.
        assertEquals(listOf("open" to "alarms"), writes)
    }

    /** Pause: 1 hour and until the morning, each one tap; paused, the tile says until when and Resume. Not a watch write: on without the watch too. */
    @Test fun pauseAndResume() {
        var paused by mutableStateOf<String?>(null)
        rule.setContent { PulseSquaredTheme { WatchControlsContent(wakeUi(paused = paused, connected = false), more) } }
        tap(WATCH_CONTROLS_PAUSE_TAG)
        rule.onNodeWithTag(WATCH_CONTROLS_PAUSE_HOUR_TAG).performScrollTo().assertIsEnabled().performClick()
        rule.onNodeWithTag(WATCH_CONTROLS_PAUSE_MORNING_TAG).performScrollTo().performClick()
        assertEquals(listOf("pause" to "hour", "pause" to "morning"), writes)
        paused = "23:15"
        rule.waitForIdle()
        rule.onNodeWithText("Paused until 23:15").assertExists()
        rule.onNodeWithText("Until 23:15").assertExists()
        rule.onNodeWithTag(WATCH_CONTROLS_PAUSE_HOUR_TAG).assertDoesNotExist()
        rule.onNodeWithTag(WATCH_CONTROLS_RESUME_TAG).performScrollTo().performClick()
        assertEquals("resume" to true, writes.last())
        assertEquals(3, writes.size)
    }

    /** Light duration, Test buzz and Sync now: each one tap, one write. */
    @Test fun lightDurationTestBuzzAndSync() {
        rule.setContent { PulseSquaredTheme { WatchControlsContent(wakeUi(), more) } }
        tap(WATCH_CONTROLS_LIGHT_DURATION_TAG)
        rule.onNodeWithTag(watchControlsLightDurationTag("Short")).performScrollTo().assertIsSelected().performClick()
        rule.onNodeWithTag(watchControlsLightDurationTag("Long")).performScrollTo().performClick()
        tap(WATCH_CONTROLS_TEST_TAG)
        tap(WATCH_CONTROLS_SYNC_TAG)
        assertEquals(listOf("duration" to "Long", "test" to true, "sync" to true), writes)
    }

    @Test fun withoutTheWatchTestAndSyncAreOff() {
        rule.setContent { PulseSquaredTheme { WatchControlsContent(wakeUi(connected = false), more) } }
        rule.onNodeWithTag(WATCH_CONTROLS_TEST_TAG).performScrollTo().assertIsNotEnabled().performClick()
        rule.onNodeWithTag(WATCH_CONTROLS_SYNC_TAG).assertIsNotEnabled().performClick()
        tap(WATCH_CONTROLS_LIGHT_DURATION_TAG)
        rule.onNodeWithTag(watchControlsLightDurationTag("Long")).assertIsNotEnabled()
        assertEquals(emptyList<Pair<String, Any>>(), writes)
    }

    @Test fun theSkippedDayBeforeTheNextWakeUp() {
        val id = "wake-1"
        val tomorrow = today.plusDays(1)
        val skip = io.github.excusemi.pulsesquared.wakeup.OneOff(tomorrow, id, null)
        assertEquals(tomorrow, skippedBefore(listOf(skip), id, today, today.plusDays(2)))
        // Another alarm's skip, a day with another time, or one after the next wake-up: none.
        assertEquals(null, skippedBefore(listOf(skip.copy(alarmId = "wake-2")), id, today, today.plusDays(2)))
        assertEquals(null, skippedBefore(listOf(skip.copy(time = LocalTime.of(8, 0))), id, today, tomorrow))
        assertEquals(null, skippedBefore(listOf(skip.copy(date = today.plusDays(5))), id, today, today.plusDays(2)))
        // Every alarm's skip counts.
        assertEquals(tomorrow, skippedBefore(listOf(skip.copy(alarmId = null)), id, today, today.plusDays(2)))
    }
}
