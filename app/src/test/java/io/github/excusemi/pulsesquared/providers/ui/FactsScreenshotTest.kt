package io.github.excusemi.pulsesquared.providers.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.GROUP_TAG
import io.github.excusemi.pulsesquared.conditions.ROW_TAG
import io.github.excusemi.pulsesquared.conditions.FactRow
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenContent
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenUi
import io.github.excusemi.pulsesquared.conditions.WEATHER_PLUGIN
import io.github.excusemi.pulsesquared.screenshots.ScreenshotTest
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The When editor with facts (a custom rule of a source, a stale fact "not known since", plugin facts, the weather
 * plugin's grouped under Weather), and a rule on a condition the app no longer has.
 */
class FactsScreenshotTest : ScreenshotTest() {
    private val now = 1_776_166_800_000L // 14 April 2026, 13:40 in Amsterdam
    private val res get() = RuntimeEnvironment.getApplication().resources
    private val weatherName = "Weather"
    private val names = mapOf("rain_within_15" to "Rain within 15 min", "rain_within_30" to "Rain within 30 min", "rain_within_60" to "Rain within 60 min",
        "colder_than_5" to "Colder than 5 °C (41 °F)", "windy" to "Windy (gusts from 50 km/h)", "pollen_high_birch" to "Pollen high: birch")

    private fun facts(): List<FactRow> {
        fun w(id: String, v: Boolean?, ageMin: Int, staleSince: Long? = null) =
            FactRow("$WEATHER_PLUGIN/$id", names.getValue(id), weatherName, v, now - ageMin * 60_000L, staleSince)
        return listOf(
            w("rain_within_15", false, 10), w("rain_within_30", true, 10), w("rain_within_60", true, 10),
            w("colder_than_5", null, 70, staleSince = now - 40 * 60_000L), w("windy", false, 10), w("pollen_high_birch", true, 10),
            FactRow("app:calendar/in_event:work", res.getString(io.github.excusemi.pulsesquared.R.string.calrem_fact_in_event, "Work"),
                res.getString(io.github.excusemi.pulsesquared.R.string.src_group_calendars), true, now - 5 * 60_000L),
        )
    }

    private val picker = @Composable {
        val rule = Rule(listOf(Condition.Asleep(Mode.NOT_WHEN), Condition.Fact("$WEATHER_PLUGIN/rain_within_30", Mode.ONLY_WHEN),
            Condition.Fact("app:calendar/in_event:work", Mode.NOT_WHEN)))
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
            io.github.excusemi.pulsesquared.conditions.WhenEditor(WhenUi(WhenFeature.ROUTINE, WhenChoice(on = true, preset = null, custom = rule), connected = true, facts = facts()))
        }
    }

    /** A rule kept from the built-in weather, which the app no longer has: it says so, nothing breaks. */
    private val gone = @Composable {
        val rule = Rule(listOf(Condition.Fact("app:weather/rain_within_30", Mode.NOT_WHEN), Condition.Asleep(Mode.NOT_WHEN)))
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
            io.github.excusemi.pulsesquared.conditions.WhenEditor(WhenUi(WhenFeature.ROUTINE, WhenChoice(on = true, preset = null, custom = rule), connected = true, facts = facts()))
        }
    }

    private val toFacts = { composeRule.onNodeWithTag(ROW_TAG + 1).performScrollTo(); Unit }

    // Plugin facts (plugin interface 0.4.19): each under its plugin's name, next to the built-in ones.
    private fun pluginFacts(): List<FactRow> = listOf(
        FactRow("plugin:home_assistant_mqtt/f1", "Someone home", "Home Assistant", true, now - 2 * 60_000L),
        FactRow("plugin:home_assistant_mqtt/f2", "Front door open", "Home Assistant", false, now - 30 * 60_000L),
        FactRow("js:rota/on_call", "On call", "Rota", null),
    ) + facts().take(2)

    private val pluginPicker = @Composable {
        val rule = Rule(listOf(Condition.Fact("plugin:home_assistant_mqtt/f1", Mode.ONLY_WHEN), Condition.Fact("js:rota/on_call", Mode.NOT_WHEN)))
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
            io.github.excusemi.pulsesquared.conditions.WhenEditor(WhenUi(WhenFeature.ROUTINE, WhenChoice(on = true, preset = null, custom = rule), connected = true, facts = pluginFacts()))
        }
    }

    @Test fun pluginFactsLight() = snap("when_facts_plugins", false, before = toFacts, content = pluginPicker)
    @Test fun pluginFactsDark() = snap("when_facts_plugins", true, before = toFacts, content = pluginPicker)
    @Test @Config(qualifiers = "+nl") fun pluginFactsDutch() = snap("when_facts_plugins_nl", false, before = toFacts, content = pluginPicker)

    @Test fun pickerLight() = snap("when_facts", false, before = toFacts, content = picker)
    @Test fun pickerDark() = snap("when_facts", true, before = toFacts, content = picker)
    @Test @Config(qualifiers = "+nl") fun pickerDutch() = snap("when_facts_nl", false, before = toFacts, content = picker)
    @Test fun goneLight() = snap("when_facts_gone", false, content = gone)
    @Test @Config(qualifiers = "+nl") fun goneDutch() = snap("when_facts_gone_nl", false, content = gone)

    @Test fun aConditionTheAppNoLongerHasSaysSo() {
        composeRule.setContent { gone() }
        composeRule.onNodeWithText("Condition no longer available: pick a new one").assertExists()
        composeRule.onNodeWithText("app:weather", substring = true).assertDoesNotExist()
    }

    @Test fun theWeatherGroupIsHiddenWithoutFacts() {
        composeRule.setContent { io.github.excusemi.pulsesquared.conditions.ConditionPicker(WhenUi(WhenFeature.ROUTINE, WhenChoice(on = true, preset = null), connected = true), Rule(emptyList())) }
        composeRule.onNodeWithTag(GROUP_TAG + "WEATHER").assertDoesNotExist()
    }

    @Test fun theWeatherGroupIsHiddenForAutoLight() {
        composeRule.setContent { io.github.excusemi.pulsesquared.conditions.ConditionPicker(WhenUi(WhenFeature.AUTO_LIGHT, WhenChoice(on = true, preset = null), connected = true, facts = facts()), Rule(emptyList())) }
        composeRule.onNodeWithTag(GROUP_TAG + "WEATHER").assertDoesNotExist()
    }
}
