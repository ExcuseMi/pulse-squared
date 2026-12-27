package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import io.github.excusemi.pulsesquared.catalog.Capabilities
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.catalog.SaverState
import io.github.excusemi.pulsesquared.catalog.SettingsCatalog
import io.github.excusemi.pulsesquared.ui.catalog.CategoryContent
import io.github.excusemi.pulsesquared.ui.catalog.CategoryUi
import io.github.excusemi.pulsesquared.ui.design.SaveState
import org.junit.Assert.assertEquals
import androidx.compose.ui.test.onAllNodesWithTag
import org.junit.Test

/** The generic settings screen for catalog categories: no buttons, a saving indicator, reasons for what cannot change. */
class CategoryScreenshotTest : ScreenshotTest() {
    private val h5600 = TestCaps.GBX_H5600
    private val healthValues = mapOf(
        "profile_height_cm" to 178, "profile_weight_kg" to 74, "profile_sex" to "male",
        "max_heart_rate" to 186, "resting_heart_rate" to 52, "vo2max" to 48, "training_background" to "regular",
        // Highest heart rate set by hand; resting heart rate and VO2max measured by the watch (their rows read "Automatic, 52 bpm").
        "max_heart_rate_by_you" to true, "resting_heart_rate_by_you" to false, "vo2max_by_you" to false,
        "bedtime" to "23:00", "wake_time" to "07:00", "night_start" to "21:00", "night_end" to "09:00",
        "step_goal" to 8000, "step_reminder" to true,
    )

    private fun health(save: SaveState = SaveState.Idle) = CategoryUi(
        SettingsCatalog.HEALTH, SaverState(shown = healthValues, confirmed = healthValues, save = save),
        h5600, connected = true,
    )

    private val faces = CategoryUi(SettingsCatalog.FACES, SaverState(shown = mapOf("watch_face" to "steps", "custom_slot" to "heart_rate")), h5600, connected = true)
    private val watchAway = CategoryUi(SettingsCatalog.WATCH,
        SaverState(shown = mapOf("auto_light" to true, "light_duration" to "short", "length_unit" to "km"),
            errors = mapOf("light_duration" to "The watch did not answer. Nothing was changed.")),
        h5600, connected = false)

    private val watchOn = CategoryUi(SettingsCatalog.WATCH,
        SaverState(shown = mapOf("auto_light" to true, "light_duration" to "short", "length_unit" to "km", "hr_measurement" to "always", "phone_hr_sensor" to "always",
            "wear_detection" to true, "wrist_side" to "left")),
        h5600, connected = true)

    private val healthScreen = @Composable { CategoryContent(health(SaveState.Saving)) }
    // Profile and goals as the app gives it: the step reminder with the routine button, or set by its routine.
    private val stepRoutine = io.github.excusemi.pulsesquared.routines.SubjectRoutines.apply(
        io.github.excusemi.pulsesquared.routines.SubjectRoutines.Template.STEP_WORK_HOURS, emptyList(), emptyMap(), "Step reminder").routine
    private fun healthPage(rules: Boolean, opened: (String) -> Unit = {}) = @Composable {
        val setBy = if (rules) mapOf("step_reminder" to io.github.excusemi.pulsesquared.ui.catalog.SetBy(stepRoutine.name, stepRoutine.id)) else emptyMap()
        androidx.compose.runtime.CompositionLocalProvider(io.github.excusemi.pulsesquared.ui.catalog.LocalSetBy provides setBy) {
            WithRoutineButtons(mapOf(io.github.excusemi.pulsesquared.ui.routines.RoutineSubject.STEP to stepRoutine.takeIf { rules }), opened) {
                CategoryContent(health(SaveState.Saved), afterSection = { section ->
                    if (section == "heart") io.github.excusemi.pulsesquared.ui.device.HrSensorLink {}
                    if (section == "sleep") io.github.excusemi.pulsesquared.ui.sleep.SleepTimesLink {}
                })
            }
        }
    }
    private val facesScreen = @Composable { CategoryContent(faces) }
    private val awayScreen = @Composable { CategoryContent(watchAway) }

    private val watchNight = watchOn.copy(saver = SaverState(shown = watchOn.saver.shown + ("hr_measurement" to "activities")),
        night = listOf(io.github.excusemi.pulsesquared.utils.NightGuard.Span(21 * 60, 9 * 60)))

    // A page with values of an earlier read: shown at once in the stale ink under a thin line while it reads, with their age while the watch is away;
    // the empty "Connect the watch" card only for a watch never read.
    private val keptAt = System.currentTimeMillis() - 2 * 3_600_000L
    private fun kept(connected: Boolean, loading: Boolean) = CategoryUi(SettingsCatalog.HEALTH, SaverState(shown = healthValues, confirmed = healthValues), h5600,
        connected = connected, loading = loading, read = !loading, cachedAt = keptAt, cachedIds = healthValues.keys)
    // The read gave some rows back: those are in the normal ink, the rest still in the stale ink while the read goes on.
    private val partlyRead = kept(connected = true, loading = true).copy(readIds = setOf("profile_height_cm", "profile_weight_kg", "step_goal"))
    @Test fun keptReadingDark() = snap("category_kept_reading", true) { CategoryContent(kept(connected = true, loading = true)) }
    @Test fun partlyReadLight() = snap("category_partly_read", false) { CategoryContent(partlyRead) }
    @Test fun partlyReadDark() = snap("category_partly_read", true) { CategoryContent(partlyRead) }
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun partlyReadDutch() = snap("category_partly_read_nl", false) { CategoryContent(partlyRead) }

    @Test fun staleRowsHaveTheClockReadRowsNone() {
        composeRule.setContent { CategoryContent(partlyRead) }
        val marks = composeRule.onAllNodesWithTag("stale-mark", useUnmergedTree = true).fetchSemanticsNodes().size
        org.junit.Assert.assertTrue("stale rows show the clock", marks > 0)
        composeRule.onAllNodesWithContentDescription(str(io.github.excusemi.pulsesquared.R.string.stale_mark)).fetchSemanticsNodes().size.let { org.junit.Assert.assertEquals(marks, it) }
    }

    /** 0.1.508 G4: a value the first read has not brought yet read as Off or "Not set". */
    @Test fun aValueNotHereYetInTheFirstReadIsNotOff() {
        val ui = CategoryUi(SettingsCatalog.HEALTH, SaverState(shown = healthValues - "step_goal" - "step_reminder" - "bedtime"), h5600, connected = true, loading = true)
        val now = androidx.compose.runtime.mutableStateOf(ui)
        composeRule.setContent { CategoryContent(now.value) }
        val words = str(io.github.excusemi.pulsesquared.R.string.stale_not_read_yet)
        org.junit.Assert.assertTrue(composeRule.onAllNodesWithText(words, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        composeRule.onAllNodesWithText(str(io.github.excusemi.pulsesquared.R.string.not_set), useUnmergedTree = true).assertCountEquals(0)
        // The read ended without it: as before.
        now.value = ui.copy(loading = false, read = true)
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText(words, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun allReadLight() = snap("category_all_read", false) { CategoryContent(kept(connected = true, loading = false).copy(readIds = healthValues.keys)) }

    @Test fun aRowIsStaleUntilTheWatchGaveItsValue() {
        val ui = kept(connected = true, loading = true)
        org.junit.Assert.assertTrue(ui.stale("step_goal"))
        org.junit.Assert.assertFalse(ui.copy(readIds = setOf("step_goal")).stale("step_goal"))
        // A change on its way shows its own mark, not the stale ink.
        org.junit.Assert.assertFalse(ui.copy(saver = ui.saver.copy(checking = setOf("step_goal"))).stale("step_goal"))
        // A value never kept (read now, or the phone's own) is never stale.
        org.junit.Assert.assertFalse(ui.copy(cachedIds = emptySet()).stale("step_goal"))
    }
    @Test fun keptReadingLight() = snap("category_kept_reading", false) { CategoryContent(kept(connected = true, loading = true)) }
    @Test fun keptNotConnectedLight() = snap("category_kept_not_connected", false) { CategoryContent(kept(connected = false, loading = false)) }
    @Test fun keptNotConnectedDark() = snap("category_kept_not_connected", true) { CategoryContent(kept(connected = false, loading = false)) }
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun keptNotConnectedDutch() = snap("category_kept_not_connected_nl", false) { CategoryContent(kept(connected = false, loading = false)) }
    @Test fun neverReadLight() = snap("category_never_read", false) { CategoryContent(CategoryUi(SettingsCatalog.HEALTH, SaverState(), h5600, connected = false, read = true)) }

    @Test fun keptValuesAreShownWithTheirAgeWhileTheWatchIsAway() {
        composeRule.setContent { CategoryContent(kept(connected = false, loading = false)) }
        composeRule.onNodeWithTag("load-last-read").assertExists()
        composeRule.onNodeWithTag("load-not-connected").assertDoesNotExist()
    }

    @Test fun keptValuesStayStaleWhileTheyAreRead() {
        composeRule.setContent { CategoryContent(kept(connected = false, loading = true)) }
        composeRule.onAllNodesWithTag("card-reading").fetchSemanticsNodes().isNotEmpty().let { org.junit.Assert.assertTrue(it) }
        composeRule.onAllNodesWithTag("stale", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty().let { org.junit.Assert.assertTrue(it) }
        // Never "not connected" while the header says it reads.
        composeRule.onNodeWithTag("load-not-connected").assertDoesNotExist()
        composeRule.onNodeWithTag("work").assertExists()
    }

    @Test fun watchNightLight() = snap("category_watch_night", false) { CategoryContent(watchNight) }
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun watchNightDutch() = snap("category_watch_night_nl", false) { CategoryContent(watchNight) }
    @Test fun healthLight() = snap("category_health", false, content = healthScreen)
    @Test fun healthDark() = snap("category_health", true, content = healthScreen)
    // Profile and goals as a whole (scrolled to its end): no Advanced, the heart rate values in their section, one Step reminder row.
    private val toEnd = { composeRule.onNodeWithTag("setting:" + settingTitle("step_reminder")).performScrollTo(); Unit }
    @Test fun healthByHandLight() = snap("category_health_step_none", false, before = toEnd, content = healthPage(rules = false))
    @Test fun healthByHandDark() = snap("category_health_step_none", true, before = toEnd, content = healthPage(rules = false))
    @Test fun healthByRulesLight() = snap("category_health_step_routine", false, before = toEnd, content = healthPage(rules = true))
    @Test fun healthByRulesDark() = snap("category_health_step_routine", true, before = toEnd, content = healthPage(rules = true))
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun healthByHandDutch() = snap("category_health_step_none_nl", false, before = toEnd, content = healthPage(rules = false))
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun healthByRulesDutch() = snap("category_health_step_routine_nl", false, before = toEnd, content = healthPage(rules = true))

    @Test fun profileAndGoalsHasNoAdvancedAndTheHeartValuesShow() {
        composeRule.setContent { healthPage(rules = false)() }
        composeRule.onNodeWithText("Advanced", ignoreCase = true).assertDoesNotExist()
        listOf("max_heart_rate", "resting_heart_rate", "vo2max", "training_background", "step_reminder").forEach {
            composeRule.onNodeWithTag("setting:" + settingTitle(it)).assertExists()
        }
        // No routine sets them: no routine button on their rows, no card.
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routines.routineButtonTag(io.github.excusemi.pulsesquared.ui.routines.RoutineSubject.STEP)).assertDoesNotExist()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.when_switch_step_reminder)).assertDoesNotExist()
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.when_title)).assertDoesNotExist()
    }

    @Test fun theStepReminderSaysItsRoutineAndTheRowOpensIt() {
        val opened = mutableListOf<String>()
        composeRule.setContent { healthPage(rules = true) { opened += it }() }
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.wr_set_by, "Step reminder")).assertExists()
        // The row keeps its switch (a change by hand asks once); the routine's button on it opens the routine.
        composeRule.onNodeWithTag("open-routine:" + stepRoutine.id).performScrollTo().performClick()
        assertEquals(listOf(stepRoutine.id), opened)
    }
    @Test fun facesLight() = snap("category_faces", false, content = facesScreen)
    @Test fun facesDark() = snap("category_faces", true, content = facesScreen)
    @Test fun watchLight() = snap("category_watch", false) { CategoryContent(watchOn) }
    @Test fun watchDark() = snap("category_watch", true) { CategoryContent(watchOn) }
    @Test fun watchAwayLight() = snap("category_watch_not_connected", false, content = awayScreen)
    @Test fun watchAwayDark() = snap("category_watch_not_connected", true, content = awayScreen)

    /** Heart rate sensor's choices, each with its line; Off among them (no Advanced to open first). */
    private fun sensorDialog(name: String) {
        val changes = mutableListOf<Pair<String, Any>>()
        composeRule.setContent { ThemedFrameForDialog { CategoryContent(watchOn, onChange = { id, v -> changes += id to v }) } }
        composeRule.onNodeWithTag("setting:" + settingTitle("phone_hr_sensor")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.hr_sensor_line_workouts)).assertExists()
        composeRule.onAllNodesWithText(str(io.github.excusemi.pulsesquared.R.string.hr_sensor_line_off)).assertCountEquals(1)
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/$name.png")
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.catalog_opt_phone_hr_sensor_workouts)).performClick()
        assertEquals(listOf("phone_hr_sensor" to "workouts"), changes)
    }

    @Test fun sensorChoicesLight() = sensorDialog("category_watch_sensor_choices_light")
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun sensorChoicesDutch() = sensorDialog("category_watch_sensor_choices_light_nl")

    /** Training background's list: the hours a week under each choice and how to pick above; the row and the value sent stay the short name. */
    private fun trainingChoices(name: String, dark: Boolean = false) {
        val changes = mutableListOf<Pair<String, Any>>()
        composeRule.setContent { ThemedFrameForDialog(dark) { CategoryContent(health(), onChange = { id, v -> changes += id to v }) } }
        val hours = listOf("occasional", "regular", "frequent", "heavy", "semi_pro", "pro").map { str("catalog_line_training_background_$it") }
        val hint = str("catalog_hint_training_background")
        (hours + hint).forEach { composeRule.onNodeWithText(it).assertDoesNotExist() }
        composeRule.onNodeWithText(str("catalog_opt_training_background_regular")).assertExists()
        composeRule.onNodeWithTag("setting:" + settingTitle("training_background")).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        composeRule.waitForIdle()
        (hours + hint).forEach { composeRule.onAllNodesWithText(it).assertCountEquals(1) }
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/$name.png")
        composeRule.onNodeWithText(hours[4]).performScrollTo().performClick()
        assertEquals(listOf("training_background" to "semi_pro"), changes)
    }

    @Test fun trainingChoicesLight() = trainingChoices("category_health_training_choices_light")
    @Test fun trainingChoicesDark() = trainingChoices("category_health_training_choices_dark", dark = true)
    @Test @org.robolectric.annotation.Config(qualifiers = "+nl") fun trainingChoicesDutch() = trainingChoices("category_health_training_choices_light_nl")
    @Test @org.robolectric.annotation.Config(qualifiers = "de-w360dp-h740dp-420dpi", fontScale = 1.3f)
    fun trainingChoicesGermanLargeText() = trainingChoices("category_health_training_choices_light_de_large")

    /** The dialog of a value the watch can measure; [pick] does the person's part; what it sent comes back. */
    private fun measured(id: String, picture: String? = null, pick: () -> Unit): List<Pair<String, Any>> {
        val changes = mutableListOf<Pair<String, Any>>()
        composeRule.setContent { ThemedFrameForDialog { CategoryContent(health(), onChange = { i, v -> changes += i to v }) } }
        // Below the fold: the row's own click, not a touch.
        composeRule.onNodeWithTag("setting:" + settingTitle(id)).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        pick()
        picture?.let { com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/$it.png") }
        return changes
    }

    private fun auto(value: String) = str(io.github.excusemi.pulsesquared.R.string.measured_auto_value, value)

    @Test fun aMeasuredValueReadsAutomatic() {
        composeRule.setContent { CategoryContent(health()) }
        composeRule.onNodeWithText(auto("52 bpm")).assertExists()
        composeRule.onNodeWithText("186 bpm").assertExists()
    }

    // A value the watch measures: its dialog opens on Automatic (no number field yet, which keeps the test clock from idling).
    @Test fun aMeasuredValuesDialogOpensOnAutomatic() {
        val changes = measured("resting_heart_rate", "category_health_measured_auto_light") {
            composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.measured_auto_choice)).assertExists()
            composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.measured_by_hand)).assertExists()
            composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.measured_by_hand_note)).assertDoesNotExist()
            // Automatic kept: nothing to write.
            composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.ok)).performClick()
        }
        assertEquals(emptyList<Pair<String, Any>>(), changes)
    }

    @Test fun farBelowIsMoreThanFifteenUnderTheMeasuredValue() {
        org.junit.Assert.assertTrue(io.github.excusemi.pulsesquared.ui.catalog.farBelow(36, 52))
        org.junit.Assert.assertFalse(io.github.excusemi.pulsesquared.ui.catalog.farBelow(37, 52))
        org.junit.Assert.assertFalse(io.github.excusemi.pulsesquared.ui.catalog.farBelow(36, null))
        org.junit.Assert.assertFalse(io.github.excusemi.pulsesquared.ui.catalog.farBelow(null, 52))
    }

    @Test
    fun aTapOnASwitchIsOneChangeAndThereIsNoSendButton() {
        val changes = mutableListOf<Pair<String, Any>>()
        composeRule.setContent { CategoryContent(watchOn, onChange = { id, v -> changes += id to v }) }
        composeRule.onNodeWithTag("setting:" + settingTitle("auto_light")).performClick()
        assertEquals(listOf("auto_light" to false), changes)
        listOf(str(io.github.excusemi.pulsesquared.R.string.send_to_watch), str(io.github.excusemi.pulsesquared.R.string.tidew_send), str(io.github.excusemi.pulsesquared.R.string.back)).forEach { composeRule.onNodeWithText(it).assertDoesNotExist() }
    }

    @Test
    fun theCustomItemWaitsForTheCustomFaceAndAwayDisablesAll() {
        composeRule.setContent { facesScreen() }
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.catalog_reason_shown_on_the_custom_face_pick_it_first)).assertExists()
    }

    @Test
    fun notConnectedShowsTheReasonAndTheFailure() {
        composeRule.setContent { awayScreen() }
        composeRule.onNodeWithText(str(io.github.excusemi.pulsesquared.R.string.catalog_reason_the_watch_did_not_answer_nothing_was_changed)).assertExists()
        // Watch settings can be changed while it is away (the change waits for the watch), the heart rate sensor not: only its row says "connect".
        val connect = str(io.github.excusemi.pulsesquared.R.string.catalog_reason_connect_the_watch_to_change_this)
        composeRule.onAllNodesWithText(connect, useUnmergedTree = true).assertCountEquals(1)
        composeRule.onNode(hasText(connect) and hasAnyAncestor(hasTestTag("setting:" + settingTitle("phone_hr_sensor"))), useUnmergedTree = true).assertExists()
    }
}

@Composable
private fun ThemedFrameForDialog(dark: Boolean = false, content: @Composable () -> Unit) =
    io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = dark) { androidx.compose.material3.Surface { content() } }
