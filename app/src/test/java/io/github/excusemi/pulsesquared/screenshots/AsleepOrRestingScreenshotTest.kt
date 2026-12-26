package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.ConditionPicker
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenUi
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.activity.ActivityContent
import io.github.excusemi.pulsesquared.ui.activity.ActivityFeed
import io.github.excusemi.pulsesquared.ui.activity.ActivityFilter
import io.github.excusemi.pulsesquared.ui.activity.ActivityKind
import io.github.excusemi.pulsesquared.ui.routine.ROUTINE_ADD_CONDITION_TAG
import io.github.excusemi.pulsesquared.ui.routine.ROUTINE_CONDITION_ABOUT_TAG
import io.github.excusemi.pulsesquared.ui.routine.RoutineFixtures
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageContent
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageUi
import org.junit.Test
import org.robolectric.annotation.Config

/** "Asleep or resting" on a narrow phone (360 dp): picked in both editors, on a routine's page and in Activity's held row. */
@Config(qualifiers = "w360dp-h800dp-420dpi")
class AsleepOrRestingScreenshotTest : ScreenshotTest() {
    private val f = RoutineFixtures
    private val now = 1_776_166_800_000L

    private fun shot(name: String, content: @Composable () -> Unit, open: String? = null, scrollTo: String? = null) {
        composeRule.setContent { PulseSquaredTheme(darkTheme = false) { Surface(Modifier.fillMaxSize()) { content() } } }
        composeRule.waitForIdle()
        open?.let { composeRule.onNodeWithTag(it).performScrollTo().performClick(); composeRule.waitForIdle() }
        scrollTo?.let { composeRule.onNodeWithTag(it, useUnmergedTree = true).performScrollTo(); composeRule.waitForIdle() }
        captureScreenRoboImage("build/outputs/roborazzi/asleep_resting_$name.png")
    }

    private fun page(calendar: Boolean): @Composable () -> Unit = {
        val r = if (calendar) f.calendar else f.morning
        val env = f.env()
        RoutinePageContent(RoutinePageUi(r, RoutineHealth.of(r, env.catalog, env.refs), now = now), env)
    }

    private fun routine(l: String) = shot("routine_$l", page(true), scrollTo = ROUTINE_CONDITION_ABOUT_TAG + 0)
    private fun picker(l: String) = shot("picker_$l", page(false), ROUTINE_ADD_CONDITION_TAG, "routine-conditions-pick:" + BuiltinRoutines.ASLEEP + io.github.excusemi.pulsesquared.ui.routine.NOT_SUFFIX)
    private fun whilePicker(l: String) = shot("while_$l", {
        ConditionPicker(WhenUi(WhenFeature.ROUTINE, WhenChoice(on = true), connected = true), Rule(emptyList<Condition>()), initialQuery = if (l == "en") "asleep" else if (l == "nl") "slaapt" else "schlafend")
    })
    private fun held(l: String) = shot("held_$l", { ActivityContent(ActivityFeed.build(emptyList(), f.ran(now)), initial = ActivityFilter(ActivityKind.ROUTINES)) })

    @Test fun routineEn() = routine("en")
    @Test @Config(qualifiers = "+nl") fun routineNl() = routine("nl")
    @Test @Config(qualifiers = "+de") fun routineDe() = routine("de")
    @Test fun pickerEn() = picker("en")
    @Test @Config(qualifiers = "+nl") fun pickerNl() = picker("nl")
    @Test @Config(qualifiers = "+de") fun pickerDe() = picker("de")
    @Test fun whileEn() = whilePicker("en")
    @Test @Config(qualifiers = "+nl") fun whileNl() = whilePicker("nl")
    @Test @Config(qualifiers = "+de") fun whileDe() = whilePicker("de")
    @Test fun heldEn() = held("en")
    @Test @Config(qualifiers = "+nl") fun heldNl() = held("nl")
    @Test @Config(qualifiers = "+de") fun heldDe() = held("de")
}
