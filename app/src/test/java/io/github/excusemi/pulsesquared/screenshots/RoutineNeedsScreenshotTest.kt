package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.conditions.LocalWhenLinks
import io.github.excusemi.pulsesquared.conditions.WhenLinks
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Group
import io.github.excusemi.pulsesquared.routine.model.ParamSpec
import io.github.excusemi.pulsesquared.routine.model.ParamType
import io.github.excusemi.pulsesquared.routine.model.Part
import io.github.excusemi.pulsesquared.routine.model.RefResolver
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineCatalog
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import io.github.excusemi.pulsesquared.routine.model.Shape
import io.github.excusemi.pulsesquared.routine.model.StepCall
import io.github.excusemi.pulsesquared.routine.model.StepDef
import io.github.excusemi.pulsesquared.routine.model.TriggerDef
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.routine.ArgPath
import io.github.excusemi.pulsesquared.ui.routine.LocationAccess
import io.github.excusemi.pulsesquared.ui.routine.ROUTINE_START_OFF_TAG
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageContent
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageEnv
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageUi
import io.github.excusemi.pulsesquared.ui.routine.SetupFixtures
import io.github.excusemi.pulsesquared.ui.routine.StepNeed
import io.github.excusemi.pulsesquared.ui.routine.routineChipTag
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What a routine still needs, on its page: a start the phone does not tell yet, steps Android does not allow, a plugin's list with nothing in it. */
class RoutineNeedsScreenshotTest : ScreenshotTest() {
    private val f get() = SetupFixtures(RuntimeEnvironment.getApplication())

    private fun both(name: String, r: Routine, env: RoutinePageEnv, tap: String? = null) {
        var dark by mutableStateOf(false)
        val ui = RoutinePageUi(r, RoutineHealth.of(r, env.catalog, RefResolver.ANY))
        composeRule.setContent { PulseSquaredTheme(darkTheme = dark) { Surface(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalWhenLinks provides WhenLinks(turnOn = {})) { RoutinePageContent(ui, env) }
        } } }
        composeRule.waitForIdle()
        tap?.let { composeRule.onNodeWithTag(it, useUnmergedTree = true).performScrollTo().performClick() }
        for (d in listOf(false, true)) {
            dark = d
            composeRule.waitForIdle()
            com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/audit510_${name}_${if (d) "dark" else "light"}.png")
        }
    }

    private fun off(l: String, ask: Boolean) = f.let {
        both((if (ask) "start_ask_" else "start_off_") + l, it.on(B.ARRIVED), RoutinePageEnv(it.catalog, sourcesOff = setOf(PhoneSource.HOME)), if (ask) ROUTINE_START_OFF_TAG else null)
    }
    private fun steps(l: String) = f.let {
        both("steps_$l", Routine("r1", trigger = Call(B.BUTTON), steps = listOf(B.PHOTO, B.WAYPOINT, B.PHONE_NOTE).mapIndexed { i, k -> StepCall("s$i", Call(k)) }),
            RoutinePageEnv(it.catalog, location = LocationAccess.WHILE_OPEN, accessMissing = StepNeed.entries.map { n -> n.permission }.toSet()))
    }
    private fun plugin(l: String, open: Boolean) = f.let {
        val start = TriggerDef("js:tides/turn", "Tide turns", "the tide turns at {port}", Group.OTHER, Shape.EVENT, listOf(ParamSpec("port", "Port", ParamType.Enum(emptyList(), multi = true, dynamic = true))))
        val step = StepDef("plugin:home/scene", "Turn on a scene", listOf(ParamSpec("entity", "Scene", ParamType.Text())), about = "Turns a scene on in your home")
        val env = RoutinePageEnv(RoutineCatalog.of(listOf(start), emptyList(), listOf(step), emptyList()), providerName = { "Tides" })
        both((if (open) "plugin_empty_" else "plugin_step_") + l, Routine("r1", trigger = Call(start.key), steps = listOf(StepCall("s1", Call(step.key)))), env,
            if (open) routineChipTag(ArgPath(Part.Trigger, "port")) else null)
    }

    @Test fun startOffEn() = off("en", false)
    @Test @Config(qualifiers = "+de") fun startOffDe() = off("de", false)
    @Test @Config(qualifiers = "+nl") fun startOffNl() = off("nl", false)
    @Test fun startAskEn() = off("en", true)
    @Test @Config(qualifiers = "+de") fun startAskDe() = off("de", true)
    @Test fun stepsEn() = steps("en")
    @Test @Config(qualifiers = "+de") fun stepsDe() = steps("de")
    @Test fun pluginStep() = plugin("en", false)
    @Test fun pluginEmptyEn() = plugin("en", true)
    @Test @Config(qualifiers = "+de") fun pluginEmptyDe() = plugin("de", true)
}
