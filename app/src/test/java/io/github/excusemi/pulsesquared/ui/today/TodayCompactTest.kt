package io.github.excusemi.pulsesquared.ui.today

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.assertContentDescriptionEquals
import io.github.excusemi.pulsesquared.catalog.Hint
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import java.time.LocalDate
import java.time.LocalDateTime
import org.avmedia.gshockapi.model.HeartRateSlot
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Today shows health only and stays compact: no Recent section, empty values hint in one short line with the steps in
 * a sheet, and no heart rate chart before there are two readings.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class TodayCompactTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val today = LocalDate.of(2026, 11, 24)
    private val spo2Steps = "Measure on the watch: press C (lower left) in Watch mode until SpO2 shows"
    private val breathingSteps = "Measure on the watch: press C (lower left) twice and hold B"
    private val hints = { id: String ->
        when (id) {
            "blood_oxygen" -> Hint(spo2Steps)
            "breathing_exercise" -> Hint(breathingSteps)
            "steps" -> Hint("Shows with the next read")
            else -> null
        }
    }

    private fun show(ui: TodayUi) = rule.setContent { PulseSquaredTheme { TodayContent(ui, today = today, hints = hints) } }

    @Test
    fun todayHasNoRecentSection() {
        show(TodayUi(steps = 3120, battery = 83))
        rule.onNodeWithText("STEPS").assertExists()
        rule.onNodeWithText("RECENT").assertDoesNotExist()
        rule.onNodeWithText("Nothing yet", substring = true).assertDoesNotExist()
    }

    @Test
    fun thereIsNoOnTheWatchCard() {
        show(TodayUi(steps = 3120, battery = 83, spo2 = io.github.excusemi.pulsesquared.ui.today.Spo2Shown(97, java.time.LocalDateTime.of(2026, 1, 1, 8, 0))))
        rule.onNodeWithText("ON THE WATCH").assertDoesNotExist()
        rule.onNodeWithText(spo2Steps).assertDoesNotExist()
    }

    @Test
    fun anEmptyValueShowsHowNotItsInstructions() {
        show(TodayUi())
        rule.onNodeWithText("Steps: not measured yet").assertExists()
        rule.onNodeWithText("Shows with the next read").assertDoesNotExist()
        rule.onNodeWithText("How?").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Shows with the next read").assertExists()
    }

    @Test
    fun breathingHasItsOwnTitledCard() {
        // Made-up exercise of this morning: 3 min, zones 1:00, 1:30, 0:30.
        val b = io.github.excusemi.pulsesquared.history.BreathingShown(LocalDateTime.of(2026, 11, 24, 9, 15), 180, 60, 90, 30)
        show(TodayUi(steps = 3120, hrNow = 60, breathing = b))
        rule.onNode(androidx.compose.ui.test.hasText("BREATHING EXERCISE") and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("today-breathing-card")),
            useUnmergedTree = true).assertExists()
        rule.onNode(androidx.compose.ui.test.hasText("Optimal 1:00, very good 1:30, good 0:30") and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("today-breathing-card")),
            useUnmergedTree = true).assertExists()
        rule.onNode(androidx.compose.ui.test.hasTestTag("today-breathing") and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("today-heart")),
            useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun noBreathingNoCard() {
        show(TodayUi(steps = 3120, hrNow = 60))
        rule.onNodeWithTag("today-breathing-card", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun oneHeartRateReadingIsNoChart() {
        show(TodayUi(hrNow = 104, slots = listOf(HeartRateSlot(LocalDateTime.of(2026, 11, 24, 9, 0), 104))))
        rule.onNodeWithText("Heart rate history appears after the next sync").assertExists()
    }

    private val gapDay = listOf(8, 9, 22).flatMap { h -> listOf(0, 2, 4).map { m -> HeartRateSlot(LocalDateTime.of(2026, 11, 24, h, m), 60 + m) } }
    private val gapText = "Not measured during the day: heart rate only at night and in workouts"

    @Test
    fun aGapWithActivitiesExplainsItselfAndOpensTheSetting() {
        var opened: String? = null
        rule.setContent { PulseSquaredTheme { TodayContent(TodayUi(hrNow = 60, slots = gapDay), today = today, hints = hints, hrMeasurement = "activities",
            now = LocalDateTime.of(2026, 11, 24, 22, 10), onOpenSetting = { opened = it }) } }
        rule.onNodeWithText(gapText).assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertEquals("phone_hr_sensor", opened)
    }

    @Test
    fun aGapWithAlwaysOrNotReadShowsNothing() {
        var mode by mutableStateOf<String?>("always")
        rule.setContent { PulseSquaredTheme { TodayContent(TodayUi(hrNow = 60, slots = gapDay), today = today, hints = hints, hrMeasurement = mode,
            now = LocalDateTime.of(2026, 11, 24, 22, 10)) } }
        rule.onNodeWithTag("today-hr-gap").assertDoesNotExist()
        mode = null
        rule.waitForIdle()
        rule.onNodeWithTag("today-hr-gap").assertDoesNotExist()
    }

    private fun gapBy(by: SettingChangedBy?, mode: String = "activities") = rule.setContent { PulseSquaredTheme { TodayContent(TodayUi(hrNow = 60, slots = gapDay), today = today, hints = hints,
        hrMeasurement = mode, hrBy = by, now = LocalDateTime.of(2026, 11, 24, 22, 10)) } }

    private val fri27 = java.time.ZonedDateTime.of(2026, 11, 27, 18, 0, 0, 0, java.time.ZoneId.of("Europe/Brussels")).toInstant().toEpochMilli()

    @Test
    fun aGapSaysWhichPluginSetItAndThatItIsOffNow() {
        gapBy(SettingChangedBy(SettingChangedBy.Who.PLUGIN, "Heart rate when useful", fri27, "Europe/Brussels", pluginOff = true))
        rule.onNodeWithText("Heart rate only at night and in workouts · set by Heart rate when useful (now off), Fri, Nov 27").assertIsDisplayed()
        rule.onNodeWithText(gapText).assertDoesNotExist()
    }

    @Test
    fun aGapSaysItWasSetOnTheWatch() {
        gapBy(SettingChangedBy(SettingChangedBy.Who.WATCH, "Watch", fri27, "Europe/Brussels"), mode = "off")
        rule.onNodeWithText("Heart rate measurement is off · set on the watch, Fri, Nov 27").assertIsDisplayed()
    }

    @Test
    fun aGapNamesTheAppPartOrYou() {
        var by by mutableStateOf(SettingChangedBy(SettingChangedBy.Who.APP, "Wake-up", fri27, "Europe/Brussels"))
        rule.setContent { PulseSquaredTheme { TodayContent(TodayUi(hrNow = 60, slots = gapDay), today = today, hints = hints,
            hrMeasurement = "activities", hrBy = by, now = LocalDateTime.of(2026, 11, 24, 22, 10)) } }
        rule.onNodeWithText("Heart rate only at night and in workouts · set by Wake-up, Fri, Nov 27").assertIsDisplayed()
        by = SettingChangedBy(SettingChangedBy.Who.YOU, "You", fri27, "Europe/Brussels")
        rule.waitForIdle()
        rule.onNodeWithText("Heart rate only at night and in workouts · set by you, Fri, Nov 27").assertIsDisplayed()
    }

    @Test
    fun theGapRules() {
        val at = { h: Int, m: Int -> LocalDateTime.of(2026, 11, 24, h, m) }
        val close = listOf(HeartRateSlot(at(9, 0), 60), HeartRateSlot(at(9, 30), 61))
        assertEquals(null, TodayModel.hrGap("activities", close, at(10, 0)))
        assertEquals(HrGap.ACTIVITIES, TodayModel.hrGap("activities", close, at(10, 30)))
        assertEquals(HrGap.OFF, TodayModel.hrGap("off", gapDay, at(22, 10)))
        assertEquals(null, TodayModel.hrGap("always", gapDay, at(22, 10)))
        assertEquals(null, TodayModel.hrGap(null, gapDay, at(22, 10)))
        // Heart rate sensor on Automatic: the day's gaps are meant.
        assertEquals(HrGap.AUTO, TodayModel.hrGap("activities", gapDay, at(22, 10), "auto"))
        assertEquals(null, TodayModel.hrGap("always", gapDay, at(22, 10), "auto"))
    }

    @Test
    fun automaticSaysTheGapsAreMeantAndAMissedNight() {
        rule.setContent { PulseSquaredTheme { TodayContent(TodayUi(hrNow = 60, slots = gapDay), today = today, hints = hints, hrMeasurement = "activities",
            hrBy = SettingChangedBy(SettingChangedBy.Who.APP, "Heart rate sensor", fri27, "Europe/Brussels"),
            hrSensor = io.github.excusemi.pulsesquared.hrsensor.HrSensor.Mode.AUTO, hrMissed = true, now = LocalDateTime.of(2026, 11, 24, 22, 10)) } }
        rule.onNodeWithText("Automatic: heart rate at night and in workouts").assertIsDisplayed()
        rule.onNodeWithText("Tonight without heart rate: the watch was not reached in time").assertIsDisplayed()
    }

    @Test
    fun anOlderNightIsNotShownAsLastNightWhichIsNotReceived() {
        val older = io.github.excusemi.pulsesquared.history.NightRow(date = "2026-11-22", score = 52, totalMin = 224, fellAsleep = "2026-11-21T23:30")
        rule.setContent { PulseSquaredTheme { TodayContent(TodayUi(steps = 3120, lastNight = older), today = today, hints = hints,
            now = LocalDateTime.of(2026, 11, 24, 20, 0)) } }
        rule.onNodeWithText("Last night", ignoreCase = true).assertExists()
        rule.onNodeWithText("Not received from the watch").assertExists()
        rule.onNodeWithText("score 52", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Night of", substring = true, ignoreCase = true).assertDoesNotExist()
    }

    @Test
    fun inTheMorningAMissingNightSaysItIsStillOnTheWatch() {
        val older = io.github.excusemi.pulsesquared.history.NightRow(date = "2026-11-22", score = 52, totalMin = 224, fellAsleep = "2026-11-21T23:30")
        rule.setContent { PulseSquaredTheme { TodayContent(TodayUi(steps = 3120, lastNight = older), today = today, hints = hints,
            now = LocalDateTime.of(2026, 11, 24, 7, 45)) } }
        rule.onNodeWithText("Last night", ignoreCase = true).assertExists()
        rule.onNodeWithText("Still on the watch").assertExists()
        rule.onNodeWithText("Open Nightly Recharge on the watch to send it.").assertExists()
        rule.onNodeWithText("Not received from the watch").assertDoesNotExist()
    }

    @Test
    fun lastNightStaysLastNight() {
        val last = io.github.excusemi.pulsesquared.history.NightRow(date = "2026-11-24", score = 70, totalMin = 450, fellAsleep = "2026-11-23T23:30")
        show(TodayUi(steps = 3120, lastNight = last))
        rule.onNodeWithText("Last night", ignoreCase = true).assertExists()
        rule.onNodeWithText("score 70 of 100").assertExists()
    }

    @Test
    fun theWatchFaceIsAChipThatOpensItsPage() {
        var opened = false
        rule.setContent { PulseSquaredTheme { TodayContent(TodayUi(steps = 3120), today = today, hints = hints,
            face = TodayFace("custom", "steps"), onOpenFace = { opened = true }) } }
        rule.onNodeWithTag("today-face").assertContentDescriptionEquals("Watch face: Custom (Steps)").assertIsDisplayed().performClick()
        // The Custom face with what it shows, as everywhere a face is named; with its item the chip needs no "Face:".
        rule.onNodeWithText("Custom (Steps)", useUnmergedTree = true).assertExists()
        rule.waitForIdle()
        assertEquals(true, opened)
    }

    @Test
    fun anotherFaceHasNoItem() {
        rule.setContent { PulseSquaredTheme { TodayContent(TodayUi(steps = 3120), today = today, hints = hints, face = TodayFace("steps", "steps")) } }
        rule.onNodeWithTag("today-face").assertContentDescriptionEquals("Watch face: Steps")
        rule.onNodeWithText("Face: Steps", useUnmergedTree = true).assertExists()
    }

    @Test
    fun pinIsOfferedOnALongPressOnlyWhileAPluginChangesTheFace() {
        var face by mutableStateOf(TodayFace("custom", "steps"))
        var pinned: io.github.excusemi.pulsesquared.watchface.FacePin.For? = null
        rule.setContent { PulseSquaredTheme { TodayContent(TodayUi(steps = 3120), today = today, hints = hints, face = face, onPinFace = { pinned = it }) } }
        rule.onNodeWithTag("today-face").performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithTag("today-face-pin-THREE_HOURS").assertDoesNotExist()
        face = TodayFace("custom", "steps", writers = listOf("Watch face schedule"))
        rule.waitForIdle()
        rule.onNodeWithTag("today-face").performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText("Keep this face: Watch face schedule will not change it until the pin ends.").assertExists()
        rule.onNodeWithText("For 3 hours").performClick()
        rule.waitForIdle()
        assertEquals(io.github.excusemi.pulsesquared.watchface.FacePin.For.THREE_HOURS, pinned)
    }

    @Test
    fun theAutomaticFaceSaysSo() {
        rule.setContent { PulseSquaredTheme { TodayContent(TodayUi(steps = 3120), today = today, hints = hints,
            face = TodayFace("custom", "steps", writers = listOf("Automatic watch face"), automatic = true)) } }
        rule.onNodeWithTag("today-face").assertContentDescriptionEquals("Watch face: Custom (Steps), automatic")
    }

    @Test
    fun aPinnedFaceSaysSoAndOffersUnpin() {
        var unpinned = false
        rule.setContent { PulseSquaredTheme { TodayContent(TodayUi(steps = 3120), today = today, hints = hints,
            face = TodayFace("steps", writers = listOf("Watch face schedule"), pinnedUntil = io.github.excusemi.pulsesquared.watchface.FacePin.FOREVER),
            onUnpinFace = { unpinned = true }) } }
        rule.onNodeWithTag("today-face").assertContentDescriptionEquals("Watch face: Steps, pinned").performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithTag("today-face-unpin").performClick()
        rule.waitForIdle()
        assertEquals(true, unpinned)
    }

    @Test
    fun pinEnds() {
        val now = java.time.ZonedDateTime.of(2026, 11, 24, 21, 30, 0, 0, java.time.ZoneId.of("Europe/Brussels"))
        val p = io.github.excusemi.pulsesquared.watchface.FacePin
        assertEquals(now.plusHours(1).toInstant().toEpochMilli(), p.end(io.github.excusemi.pulsesquared.watchface.FacePin.For.HOUR, now))
        assertEquals(java.time.ZonedDateTime.of(2026, 11, 25, 0, 0, 0, 0, now.zone).toInstant().toEpochMilli(), p.end(io.github.excusemi.pulsesquared.watchface.FacePin.For.TODAY, now))
        assertEquals(p.FOREVER, p.end(io.github.excusemi.pulsesquared.watchface.FacePin.For.UNPINNED, now))
        assertEquals(false, p.holds(1000L, 2000L))
        assertEquals(true, p.holds(p.FOREVER, 2000L))
    }
}
