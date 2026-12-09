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
    // "Let a routine set this": the New routine page for the subject, its ready-made ones and its settings.
    private fun templates(s: RoutineSubject) = @Composable {
        io.github.excusemi.pulsesquared.ui.routines.NewRoutineContent(io.github.excusemi.pulsesquared.ui.routines.SuggestionsUi(
            s.suggestions.map { io.github.excusemi.pulsesquared.suggestions.SuggestionRow(it, emptyList()) }), only = s.subject!!.sets)
    }

    @Test fun hrLight() = snap("subject_hr", false, content = hrPage)
    @Test fun hrDark() = snap("subject_hr", true, content = hrPage)
    @Test @Config(qualifiers = "+nl") fun hrDutch() = snap("subject_hr_nl", false, content = hrPage)

    @Test fun hourlyLight() = snap("subject_hourly_templates", false, content = templates(RoutineSubject.HOURLY))
    @Test fun hourlyDark() = snap("subject_hourly_templates", true, content = templates(RoutineSubject.HOURLY))
    @Test @Config(qualifiers = "+nl") fun hourlyDutch() = snap("subject_hourly_templates_nl", false, content = templates(RoutineSubject.HOURLY))
    @Test fun stepLight() = snap("subject_step_templates", false, content = templates(RoutineSubject.STEP))
    @Test @Config(qualifiers = "+nl") fun stepDutch() = snap("subject_step_templates_nl", false, content = templates(RoutineSubject.STEP))
    @Test fun soundLight() = snap("subject_sound_templates", false, content = templates(RoutineSubject.SOUND))
    @Test fun soundDark() = snap("subject_sound_templates", true, content = templates(RoutineSubject.SOUND))
    @Test @Config(qualifiers = "+nl") fun soundDutch() = snap("subject_sound_templates_nl", false, content = templates(RoutineSubject.SOUND))
    @Test fun hrTemplatesLight() = snap("subject_hr_templates", false, content = templates(RoutineSubject.HR))
    @Test @Config(qualifiers = "+nl") fun hrTemplatesDutch() = snap("subject_hr_templates_nl", false, content = templates(RoutineSubject.HR))

    /** The moved routine reads as its cases: Always on twice, otherwise only during workouts. */
    @Test fun theMovedHeartRateRoutineShowsItsCases() {
        composeRule.setContent { hrPage() }
        composeRule.onAllNodesWithText("Heart rate sensor", substring = true).assertCountEquals(2)
        composeRule.onAllNodesWithText(str(R.string.rules_otherwise), substring = true, ignoreCase = true).assertCountEquals(2)
    }

    /** Each subject's page offers its ready-made ones and its own setting to make one with. */
    @Test fun eachSubjectOffersItsTemplates() {
        composeRule.setContent { templates(RoutineSubject.HOURLY)() }
        composeRule.onNodeWithText(str(R.string.sg_hourly_asleep)).assertExists()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routines.newSettingTag(RoutineSubject.HOURLY.subject!!.sets.first())).assertExists()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routines.NEW_ACTION_TAG).assertDoesNotExist()
    }

}
