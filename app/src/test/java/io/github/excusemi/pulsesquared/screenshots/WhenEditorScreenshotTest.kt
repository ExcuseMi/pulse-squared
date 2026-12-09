package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionPicker
import io.github.excusemi.pulsesquared.conditions.ConditionSheet
import io.github.excusemi.pulsesquared.conditions.ConditionsSnapshot
import io.github.excusemi.pulsesquared.conditions.EDITOR_TAG
import io.github.excusemi.pulsesquared.conditions.Evaluation
import io.github.excusemi.pulsesquared.conditions.FactRow
import io.github.excusemi.pulsesquared.conditions.GROUP_TAG
import io.github.excusemi.pulsesquared.conditions.LocalWhenLinks
import io.github.excusemi.pulsesquared.conditions.MODE_TAG
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.NEED_TAG
import io.github.excusemi.pulsesquared.conditions.PICK_TAG
import io.github.excusemi.pulsesquared.conditions.REMOVE_TAG
import io.github.excusemi.pulsesquared.conditions.ROW_TAG
import io.github.excusemi.pulsesquared.conditions.Reason
import io.github.excusemi.pulsesquared.conditions.ReasonKind
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.STATUS_TAG
import io.github.excusemi.pulsesquared.conditions.SUMMARY_TAG
import io.github.excusemi.pulsesquared.conditions.WHEN_TAG
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenContent
import io.github.excusemi.pulsesquared.conditions.WhenEditor
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenLinks
import io.github.excusemi.pulsesquared.conditions.WhenPresets
import io.github.excusemi.pulsesquared.conditions.WhenUi
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.providers.builtin.health.HealthSupplier
import io.github.excusemi.pulsesquared.conditions.WEATHER_PLUGIN
import io.github.excusemi.pulsesquared.providers.core.SourceSetup
import io.github.excusemi.pulsesquared.providers.ui.SourcePage
import io.github.excusemi.pulsesquared.providers.ui.SourcePageUi
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The When editor: on a source page one row with the conditions as a sentence; the editor page with none, one and
 * three conditions; one condition's sheet; the "Add a condition" picker with its Common group, and its search.
 */
class WhenEditorScreenshotTest : ScreenshotTest() {
    private val now = 1_776_166_800_000L // 14 April 2026, 13:40 in Amsterdam
    private val res get() = RuntimeEnvironment.getApplication().resources
    private val places = listOf(Place(PhonePlaces.HOME_ID, "Home", 0.0, 0.0, 150), Place("area:o", "Office", 0.0, 0.0, 200))
    private val rain30 = "$WEATHER_PLUGIN/rain_within_30"
    /** The weather plugin's conditions, as it names them in English. */
    private val weatherConditions = listOf(15, 30, 60).map { "rain_within_$it" to "Rain within $it min" } +
        listOf(0 to 32, 5 to 41, 10 to 50).map { (c, f) -> "colder_than_$c" to "Colder than $c °C ($f °F)" } +
        listOf("windy" to "Windy (gusts from 50 km/h)", "air_poor" to "Air quality poor or worse", "pollen_high" to "Pollen high (any kind)") +
        listOf("alder", "birch", "grass", "mugwort", "olive", "ragweed").map { "pollen_high_$it" to "Pollen high: $it" }

    private fun facts(): List<FactRow> {
        val w = weatherConditions.map { (id, name) -> FactRow("$WEATHER_PLUGIN/$id", name, "Weather", id == "rain_within_30", now - 600_000L) }
        val cal = listOf("work" to "Work", "family" to "Family").map { (id, n) ->
            FactRow("app:calendar/in_event:$id", res.getString(R.string.calrem_fact_in_event, n), res.getString(R.string.src_group_calendars), id == "work", now)
        }
        val ha = listOf(FactRow("plugin:home_assistant_mqtt/f1", "Someone home", "Home Assistant", true, now),
            FactRow("plugin:home_assistant_mqtt/f2", "Front door open", "Home Assistant", false, now))
        return w + cal + ha
    }

    private val snapshot = ConditionsSnapshot(LocalDateTime.of(2026, 4, 14, 13, 40), asleep = false, driving = false, areas = emptySet(), dnd = false, worn = true)

    private val none = WhenUi(WhenFeature.SOURCE, WhenChoice(on = true, preset = WhenPresets.ALWAYS), connected = true, snapshot = snapshot,
        now = Evaluation(true, Reason(ReasonKind.NO_CONDITIONS)))
    private val one = WhenUi(WhenFeature.SOURCE, WhenChoice(on = true, preset = "awake"), connected = true, snapshot = snapshot,
        now = Evaluation(true, Reason(ReasonKind.MET, listOf(Condition.Asleep(Mode.NOT_WHEN)))))
    private val threeRule = Rule(listOf(Condition.InArea(PhonePlaces.HOME_ID), Condition.Asleep(Mode.NOT_WHEN), Condition.Fact(rain30, Mode.NOT_WHEN)))
    private fun three() = WhenUi(WhenFeature.SOURCE, WhenChoice(on = true, preset = null, custom = threeRule), connected = true, places = places,
        facts = facts(), snapshot = snapshot, now = Evaluation(false, Reason(ReasonKind.NOT_MET, listOf(threeRule.conditions[0], threeRule.conditions[2]))))
    private fun pickerUi() = WhenUi(WhenFeature.SOURCE, WhenChoice(on = true, preset = "awake"), connected = true, places = places, facts = facts(),
        sourcesOff = listOf(PhoneSource.DRIVING))

    private fun sourcePage(ui: () -> WhenUi) = @Composable {
        val spec = HealthSupplier.specs(res).first { it.id == "still" }
        SourcePage(SourcePageUi(spec.name, SourceSetup.defaults(spec, true).copy(on = true)), onAbout = spec.description,
            whenCard = { note -> WhenContent(ui(), gateNote = note) })
    }
    private fun editor(ui: () -> WhenUi) = @Composable { SwScreen(str(R.string.when_only), onBack = {}) { WhenEditor(ui()) } }
    private val sheet = @Composable { ConditionSheet(three(), threeRule.conditions[2]) }
    private val hrSheet = @Composable {
        ConditionSheet(WhenUi(WhenFeature.ROUTINE_FACE, WhenChoice(on = true), connected = true), Condition.HeartRateHigh(120, 105, recentMin = 10))
    }
    private val picker = @Composable { ConditionPicker(pickerUi(), Rule(listOf(Condition.Asleep(Mode.NOT_WHEN)))) }
    private val search = @Composable { ConditionPicker(pickerUi(), Rule(emptyList()), initialQuery = str(R.string.when_e_rain).substringBefore(' ').lowercase()) }

    private val toWhen = { composeRule.onNodeWithTag(WHEN_TAG).performScrollTo(); Unit }

    @Test fun pageLight() = snap("when_v2_source_page", false, before = toWhen, content = sourcePage { three() })
    @Test fun pageDark() = snap("when_v2_source_page", true, before = toWhen, content = sourcePage { three() })
    @Test @Config(qualifiers = "+nl") fun pageDutch() = snap("when_v2_source_page_nl", false, before = toWhen, content = sourcePage { three() })
    @Test fun noneLight() = snap("when_v2_editor_none", false, content = editor { none })
    @Test fun noneDark() = snap("when_v2_editor_none", true, content = editor { none })
    @Test @Config(qualifiers = "+nl") fun noneDutch() = snap("when_v2_editor_none_nl", false, content = editor { none })
    @Test fun oneLight() = snap("when_v2_editor_one", false, content = editor { one })
    @Test fun oneDark() = snap("when_v2_editor_one", true, content = editor { one })
    @Test @Config(qualifiers = "+nl") fun oneDutch() = snap("when_v2_editor_one_nl", false, content = editor { one })
    @Test fun threeLight() = snap("when_v2_editor_three", false, content = editor { three() })
    @Test fun threeDark() = snap("when_v2_editor_three", true, content = editor { three() })
    @Test @Config(qualifiers = "+nl") fun threeDutch() = snap("when_v2_editor_three_nl", false, content = editor { three() })
    @Test fun sheetLight() = snap("when_v2_sheet", false, content = sheet)
    @Test fun sheetDark() = snap("when_v2_sheet", true, content = sheet)
    @Test @Config(qualifiers = "+nl") fun sheetDutch() = snap("when_v2_sheet_nl", false, content = sheet)
    @Test fun hrSheetLight() = snap("when_v2_sheet_hr", false, content = hrSheet)
    @Test @Config(qualifiers = "+nl") fun hrSheetDutch() = snap("when_v2_sheet_hr_nl", false, content = hrSheet)
    @Test fun pickerLight() = snap("when_v2_picker", false, content = picker)
    @Test fun pickerDark() = snap("when_v2_picker", true, content = picker)
    @Test @Config(qualifiers = "+nl") fun pickerDutch() = snap("when_v2_picker_nl", false, content = picker)
    @Test fun searchLight() = snap("when_v2_search", false, content = search)
    @Test fun searchDark() = snap("when_v2_search", true, content = search)
    @Test @Config(qualifiers = "+nl") fun searchDutch() = snap("when_v2_search_nl", false, content = search)

    @Test fun thePageShowsOneRowAndALineOnlyWhileItHoldsBack() {
        composeRule.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { WhenContent(three()) } }
        composeRule.onNodeWithTag(SUMMARY_TAG).assertExists()
        composeRule.onNodeWithTag(ROW_TAG + 0).assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.rules_only_when, io.github.excusemi.pulsesquared.conditions.lowerFirst(str(R.string.when_more, str(R.string.when_c_at_home) + ", " + str(R.string.when_c_not_asleep), 1)))).assertExists()
        composeRule.onNodeWithTag(STATUS_TAG).assertExists()
    }

    @Test fun nothingHeldBackNoLine() {
        composeRule.setContent { Column { WhenContent(one); WhenContent(none) } }
        composeRule.onNodeWithTag(STATUS_TAG).assertDoesNotExist()
        // No condition: an add row, never "Always".
        composeRule.onNodeWithText(str(R.string.when_add)).assertExists()
        composeRule.onNodeWithText(str(R.string.when_p_always)).assertDoesNotExist()
    }

    @Test fun theEditorReadsLikeASentence() {
        composeRule.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { WhenEditor(three()) } }
        composeRule.onNodeWithText(str(R.string.when_s_home)).assertExists()
        // Joined by "and".
        composeRule.onNodeWithText(str(R.string.when_and, io.github.excusemi.pulsesquared.conditions.lowerFirst(str(R.string.when_s_not_asleep)))).assertExists()
        composeRule.onNodeWithText(str(R.string.when_and, io.github.excusemi.pulsesquared.conditions.lowerFirst(
            str(R.string.when_s_not_fact, str(R.string.when_f_rain, str(R.string.when_v_minutes, 30)).replaceFirstChar { it.lowercase() })))).assertExists()
        composeRule.onNodeWithText(str(R.string.when_now_line, str(R.string.when_now_why, str(R.string.when_w_waits), str(R.string.when_c_not_at_home)))).assertExists()
        composeRule.onNodeWithTag(EDITOR_TAG).assertExists()
    }

    @Test fun aRowsSheetChangesTheModeAndRemoves() {
        var got: Condition? = null
        var removed = false
        composeRule.setContent { ConditionSheet(three(), threeRule.conditions[1], onSet = { got = it }, onRemove = { removed = true }) }
        // The two sentences to pick from ("While you are asleep", "While you are not asleep"), no "Not" switch.
        composeRule.onNodeWithTag(MODE_TAG + "sheet:" + Mode.ONLY_WHEN.name).performClick()
        assertEquals(Condition.Asleep(Mode.ONLY_WHEN), got)
        composeRule.onNodeWithTag(REMOVE_TAG).performClick()
        assertTrue(removed)
    }

    @Test fun editingInTheSheetMakesItCustom() {
        var got: WhenChoice? = null
        val ui = one.copy(choice = WhenChoice(on = true, preset = "not_asleep_driving"))
        // A condition without a value opens its sheet too: "is" or "is not" picked there.
        composeRule.setContent { WhenEditor(ui, onChange = { got = it }) }
        composeRule.onNodeWithTag(ROW_TAG + "1").performClick()
        composeRule.onNodeWithTag(MODE_TAG + "sheet:" + Mode.ONLY_WHEN.name).performClick()
        assertNull(got!!.preset)
        assertEquals(listOf(Condition.Asleep(Mode.NOT_WHEN), Condition.Driving(Mode.ONLY_WHEN)), got!!.custom.conditions)
    }

    @Test fun thePickerOffersTheCommonOnesFirst() {
        var preset: String? = null
        var got: Condition? = null
        composeRule.setContent { ConditionPicker(pickerUi(), Rule(emptyList()), onPreset = { preset = it }) { got = it } }
        composeRule.onNodeWithTag(PICK_TAG + "preset:home_awake").performClick()
        assertEquals("home_awake", preset)
        // Weather has five entries: closed, with its count.
        composeRule.onNodeWithTag(PICK_TAG + "family:RAIN").assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.when_show_count, 5)).performScrollTo().performClick()
        composeRule.onNodeWithTag(PICK_TAG + "family:RAIN").performScrollTo().performClick()
        assertEquals(Condition.Fact("$WEATHER_PLUGIN/rain_within_15"), got)
        composeRule.onNodeWithTag(GROUP_TAG + "other:Home Assistant").assertExists()
        composeRule.onNodeWithTag(NEED_TAG + "DRIVING").assertExists()
    }

    @Test fun searchShowsEveryMatchOpen() {
        composeRule.setContent { ConditionPicker(pickerUi(), Rule(emptyList()), initialQuery = str(R.string.when_g_weather)) }
        composeRule.onNodeWithTag(PICK_TAG + "family:RAIN").assertExists()
        composeRule.onNodeWithTag(PICK_TAG + "kind:ASLEEP").assertDoesNotExist()
    }

    @Test fun aConditionThatNeedsPhoneEventsLinksToIt() {
        var opened = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWhenLinks provides WhenLinks(phoneEvents = { opened = true })) {
                ConditionSheet(one.copy(sourcesOff = listOf(PhoneSource.SLEEP)), Condition.Asleep(Mode.NOT_WHEN))
            }
        }
        composeRule.onNodeWithTag(NEED_TAG + "SLEEP").performClick()
        assertTrue(opened)
    }

    @Test fun theHourlySignalOffersOnlyItsConditions() {
        val ui = WhenUi(WhenFeature.HOURLY_SIGNAL, WhenChoice(on = true, preset = "not_asleep"), facts = facts(), places = places)
        composeRule.setContent { Column(Modifier.padding(16.dp)) { ConditionPicker(ui, Rule(emptyList())) } }
        composeRule.onNodeWithTag(PICK_TAG + "kind:DND").assertExists()
        composeRule.onNodeWithTag(PICK_TAG + "kind:DRIVING").assertDoesNotExist()
        composeRule.onNodeWithTag(PICK_TAG + "place").assertDoesNotExist()
        composeRule.onNodeWithTag(GROUP_TAG + "WEATHER").assertDoesNotExist()
    }
}
