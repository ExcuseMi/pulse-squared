package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.catalog.TestCaps
import io.github.excusemi.pulsesquared.conditions.Pick
import io.github.excusemi.pulsesquared.hrsensor.HrSensor
import io.github.excusemi.pulsesquared.routines.SettingChoices
import io.github.excusemi.pulsesquared.routines.SubjectRoutines
import io.github.excusemi.pulsesquared.ui.routines.RoutineSectionUi
import io.github.excusemi.pulsesquared.ui.routines.RoutineSubject
import io.github.excusemi.pulsesquared.ui.routines.WhileRoutineContent
import io.github.excusemi.pulsesquared.ui.routines.WhileRoutineUi
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The hourly signal, the step reminder, the watch sound and the heart rate sensor as routines: the heart rate
 * sensor's routine, and each subject's "Let a routine set this" sheet.
 */
class SubjectRoutinesScreenshotTest : ScreenshotTest() {
    private val choices = SettingChoices.of(TestCaps.H5600_PLAIN)
    private val hr = SubjectRoutines.apply(SubjectRoutines.Template.HR_NIGHT, emptyList(), emptyMap(), "Heart rate sensor").routine
    private val hrPage = @Composable {
        WhileRoutineContent(WhileRoutineUi(hr, "w1", now = Pick(hr.cases.otherwise, -1), choices = choices, tellsWorn = false))
    }
    @Test fun hrLight() = snap("subject_hr", false, content = hrPage)
    @Test fun hrDark() = snap("subject_hr", true, content = hrPage)
    @Test @Config(qualifiers = "+nl") fun hrDutch() = snap("subject_hr_nl", false, content = hrPage)


    /** The moved routine reads as its cases: Always on twice, otherwise only during workouts. */
    @Test fun theMovedHeartRateRoutineShowsItsCases() {
        composeRule.setContent { hrPage() }
        composeRule.onAllNodesWithText("Heart rate sensor", substring = true).assertCountEquals(2)
        // The Otherwise row; the Now line says that no rule holds.
        composeRule.onAllNodesWithText(str(R.string.rules_otherwise), substring = true, ignoreCase = true).assertCountEquals(1)
        composeRule.onAllNodesWithText("(${str(R.string.wr_now_no_rule)})", substring = true).assertCountEquals(1)
    }

    /** Each subject's page offers its ready-made ones and its own setting to make one with. */
}
