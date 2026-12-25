package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Pick
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.ValueRule
import io.github.excusemi.pulsesquared.conditions.ValueRules
import io.github.excusemi.pulsesquared.routines.SettingChoices
import io.github.excusemi.pulsesquared.routines.WhileRoutine
import io.github.excusemi.pulsesquared.ui.routines.RoutineSectionUi
import io.github.excusemi.pulsesquared.ui.routines.RoutineSubject
import io.github.excusemi.pulsesquared.ui.routines.WhileRoutineContent
import io.github.excusemi.pulsesquared.ui.routines.WhileRoutineUi
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The hourly signal, the step reminder, the watch sound and the heart rate sensor as routines: a person's own
 * heart rate routine, and each subject's "Let a routine set this" sheet.
 */
class SubjectRoutinesScreenshotTest : ScreenshotTest() {
    private val choices = SettingChoices.of(TestCaps.H5600_PLAIN)
    private val hr = WhileRoutine("hr", "Heart rate sensor", listOf("hr_measurement"), ValueRules(listOf(
        ValueRule(mapOf("hr_measurement" to "always"), Rule(listOf(Condition.NightWindow(beforeMin = 90)))),
        ValueRule(mapOf("hr_measurement" to "off"), Rule(listOf(Condition.Driving()))),
    ), mapOf("hr_measurement" to "activities")), on = true, onlyWorn = false)
    private val hrPage = @Composable {
        WhileRoutineContent(WhileRoutineUi(hr, "w1", now = Pick(hr.cases.otherwise, -1), choices = choices, tellsWorn = false))
    }
    @Test fun hrLight() = snap("subject_hr", false, content = hrPage)
    @Test fun hrDark() = snap("subject_hr", true, content = hrPage)
    @Test @Config(qualifiers = "+nl") fun hrDutch() = snap("subject_hr_nl", false, content = hrPage)


    /** The routine reads as its cases, otherwise Activity & night time. */
    @Test fun aHeartRateRoutineShowsItsCases() {
        composeRule.setContent { hrPage() }
        composeRule.onAllNodesWithText("Heart rate sensor", substring = true).assertCountEquals(2)
        // The Otherwise row; the Now line says that no rule holds.
        composeRule.onAllNodesWithText(str(R.string.rules_otherwise), substring = true, ignoreCase = true).assertCountEquals(1)
        composeRule.onAllNodesWithText("(${str(R.string.wr_now_no_rule)})", substring = true).assertCountEquals(1)
    }

    /** Each subject's page offers its ready-made ones and its own setting to make one with. */
}
