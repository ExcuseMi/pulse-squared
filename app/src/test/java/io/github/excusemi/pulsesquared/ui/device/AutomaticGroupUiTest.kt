package io.github.excusemi.pulsesquared.ui.device

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.autoface.AutoFaceChoice
import io.github.excusemi.pulsesquared.autoface.Face
import io.github.excusemi.pulsesquared.autoface.Reason as FaceReason
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.Reason
import io.github.excusemi.pulsesquared.conditions.ReasonKind
import io.github.excusemi.pulsesquared.hrsensor.HrSensor
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Automatic group's rows: the value now and why, per state, and a tap that opens the feature. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class AutomaticGroupUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(vararg rows: AutoRow, onOpen: (AutoKind) -> Unit = {}) =
        rule.setContent { PulseSquaredTheme { androidx.compose.foundation.layout.Column { AutomaticGroup(rows.toList(), onOpen = onOpen) } } }

    private fun has(text: String, substring: Boolean = false) = rule.onNodeWithText(text, substring = substring, useUnmergedTree = true).assertExists()

    @Test fun theFaceSaysWhichAndWhy() {
        show(AutoRow(AutoKind.FACE, AutoStatus.Face(true, AutoFaceChoice(Face(Face.TIME_ONLY), FaceReason.ASLEEP))))
        has(", because asleep", substring = true)
        has("Face now: ", substring = true)
    }

    @Test fun theFaceOffPinnedWaitingAndNotYetChosen() {
        show(
            AutoRow(AutoKind.FACE, AutoStatus.Face(false)),
        )
        has("Face now: set by hand")
    }

    @Test fun aPinnedFaceAndOneThatWaitsForTheWatch() {
        show(AutoRow(AutoKind.FACE, AutoStatus.Face(true, AutoFaceChoice(Face(Face.TIME_ONLY), FaceReason.NIGHT), pinned = true)))
        has(", pinned", substring = true)
    }

    @Test fun aFaceThatWaitsForTheWatch() {
        show(AutoRow(AutoKind.FACE, AutoStatus.Face(true, pending = Face(Face.TIME_ONLY))))
        has(" at the next connection", substring = true)
    }

    @Test fun aFaceNotChosenYet() {
        show(AutoRow(AutoKind.FACE, AutoStatus.Face(true)))
        has("Face now: automatic, no face chosen yet")
    }

    @Test fun theHeartRateSensorSaysItsValueAndWhy() {
        show(
            AutoRow(AutoKind.HEART_RATE, AutoStatus.Heart(HrSensor.Mode.AUTO, "activities", HrSensor.Why.DAY)),
        )
        has("Heart rate now: workouts only, because daytime")
    }

    @Test fun theHeartRateSensorBeforeTheNightAndAFixedChoice() {
        show(AutoRow(AutoKind.HEART_RATE, AutoStatus.Heart(HrSensor.Mode.AUTO, "always", HrSensor.Why.BEFORE_NIGHT)))
        has("Heart rate now: always on, because the sleep recording hours start soon")
    }

    @Test fun aFixedHeartRateChoiceIsThePersonsOwn() {
        show(AutoRow(AutoKind.HEART_RATE, AutoStatus.Heart(HrSensor.Mode.OFF)))
        has("Heart rate now: off, set by you")
    }

    @Test fun aHeartRateNotReadYetAndNotCheckedYet() {
        show(AutoRow(AutoKind.HEART_RATE, AutoStatus.Heart(null)), AutoRow(AutoKind.STEP_REMINDER, AutoStatus.Rule(true)))
        has("Heart rate now: not read from the watch yet")
        has("Step reminder now: automatic, not checked yet")
    }

    @Test fun aRuleOffBecauseAFreeDayAndOneThatHolds() {
        show(
            AutoRow(AutoKind.STEP_REMINDER, AutoStatus.Rule(true, false, false, Reason(ReasonKind.NOT_MET, listOf(Condition.FreeDay(Mode.NOT_WHEN))))),
            AutoRow(AutoKind.HOURLY_SIGNAL, AutoStatus.Rule(true, true, true, Reason(ReasonKind.MET, listOf(Condition.Asleep(Mode.NOT_WHEN))))),
        )
        has("Step reminder now: off, because it is a day off")
        has("Hourly signal now: on, the conditions are met")
    }

    @Test fun aRuleOffYourChangeHoldsWaitingAndNotWorn() {
        show(
            AutoRow(AutoKind.STEP_REMINDER, AutoStatus.Rule(false)),
            AutoRow(AutoKind.HOURLY_SIGNAL, AutoStatus.Rule(true, false, true, Reason(ReasonKind.MET), held = true)),
        )
        has("Step reminder now: set by hand")
        has("Hourly signal now: off by your change, until the conditions change")
    }

    @Test fun aRuleWaitingForTheWatchOrTheWatchNotWorn() {
        show(
            AutoRow(AutoKind.STEP_REMINDER, AutoStatus.Rule(true, true, true, Reason(ReasonKind.MET), waiting = false)),
            AutoRow(AutoKind.HOURLY_SIGNAL, AutoStatus.Rule(true, true, true, Reason(ReasonKind.NOT_WORN))),
        )
        has("Step reminder now: off at the next connection")
        has("Hourly signal now: on, the watch is not worn")
    }

    @Test fun aTapOpensTheFeature() {
        var opened: AutoKind? = null
        show(AutoRow(AutoKind.HOURLY_SIGNAL, AutoStatus.Rule(false)), onOpen = { opened = it })
        rule.onNodeWithTag("$AUTOMATIC_ROW_TAG-hourly_signal").performClick()
        assertEquals(AutoKind.HOURLY_SIGNAL, opened)
    }

    @Test fun noRowsNoGroup() {
        show()
        rule.onNodeWithTag(AUTOMATIC_GROUP_TAG).assertDoesNotExist()
    }
}
