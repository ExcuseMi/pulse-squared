package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.messages.MessageStep
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.routine.model.Part
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.routine.model.RefKinds
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.routine.ArgPath
import io.github.excusemi.pulsesquared.ui.routine.LocationAccess
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageContent
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageEnv
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageUi
import io.github.excusemi.pulsesquared.ui.routine.SEND_TEST_TAG
import io.github.excusemi.pulsesquared.ui.routine.SetupFixtures
import io.github.excusemi.pulsesquared.ui.routine.routineChipTag
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/** "Send a message" on the routine page: an SMS with its windows, the location not allowed, and what is missing. Made-up numbers. */
class SendStepScreenshotTest : ScreenshotTest() {
    private val f get() = SetupFixtures(RuntimeEnvironment.getApplication(), listOf(Ref(RefKinds.PLACE, PhonePlaces.HOME_ID, "Home"), Ref(RefKinds.PLACE, "p2", "Allotment")))
    private fun chip(p: String) = routineChipTag(ArgPath(Part.Step("s1"), p))
    private val whole = arrayOf(MessageStep.TO to "+32 470 00 00 01", MessageStep.TEXT to "I am at {near}, {distance} away", MessageStep.LOCATION to "true")

    /** The page light, then dark; [window]: the field whose window is open; [end]: scrolled to its last row. */
    private fun both(name: String, r: Routine, env: RoutinePageEnv, window: String? = null, end: Boolean = false) {
        var dark by mutableStateOf(false)
        val ui = RoutinePageUi(r, RoutineHealth.of(r, env.catalog, env.refs))
        composeRule.setContent { PulseSquaredTheme(darkTheme = dark) { Surface(Modifier.fillMaxSize()) { RoutinePageContent(ui, env) } } }
        composeRule.waitForIdle()
        if (end) composeRule.onNodeWithTag(SEND_TEST_TAG, useUnmergedTree = true).performScrollTo()
        window?.let {
            // A focused text field blinks for ever, never idle: the clock moves by hand.
            composeRule.mainClock.autoAdvance = false
            composeRule.onNodeWithTag(chip(it), useUnmergedTree = true).performScrollTo().performClick()
        }
        for (d in listOf(false, true)) {
            dark = d
            if (window == null) composeRule.waitForIdle() else repeat(10) { composeRule.mainClock.advanceTimeBy(100); Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() }
            com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/sms510_${name}_${if (d) "dark" else "light"}.png")
        }
    }

    private fun step(l: String) = f.let { both("step_$l", it.send("sms", *whole), it.ready(LocationAccess.WHILE_OPEN), end = true) }
    private fun to(l: String) = f.let { both("window_to_$l", it.send("sms", MessageStep.TO to "+32 470 00 00 01, home"), it.ready, MessageStep.TO) }
    private fun text(l: String) = f.let { both("window_text_$l", it.send("sms", *whole), it.ready, MessageStep.TEXT) }
    private fun one(l: String) = f.let { both("missing_one_$l", it.send("sms", MessageStep.TEXT to "Hello"), it.ready) }

    @Test fun stepEn() = step("en")
    @Test @Config(qualifiers = "+de") fun stepDe() = step("de")
    private fun none(l: String) = f.let { both("no_way_$l", it.send("sms").let { r -> r.copy(steps = r.steps.map { s -> s.copy(call = io.github.excusemi.pulsesquared.routine.model.Call(s.call.key)) }) }, it.env) }
    @Test fun noWayEn() = none("en")
    @Test @Config(qualifiers = "+de") fun noWayDe() = none("de")
    private fun noPlaces(l: String) = f.let { both("no_places_$l", it.send("sms", MessageStep.TO to "+32 470 00 00 01", MessageStep.TEXT to "{distance} away"), RoutinePageEnv(it.catalog, it.env.refs), end = true) }
    @Test fun noPlacesEn() = noPlaces("en")
    @Test @Config(qualifiers = "+de") fun noPlacesDe() = noPlaces("de")
    @Test fun toEn() = to("en")
    @Test @Config(qualifiers = "+de") fun toDe() = to("de")
    @Test fun textEn() = text("en")
    @Test @Config(qualifiers = "+de") fun textDe() = text("de")
    @Test fun oneMissingEn() = one("en")
    @Test @Config(qualifiers = "+de") fun oneMissingDe() = one("de")
    @Test fun locationNotAllowed() = f.let { both("location_none", it.send("sms", MessageStep.LOCATION to "true", MessageStep.TO to "+32 470 00 00 01"), it.ready(LocationAccess.NONE), end = true) }
    @Test fun twoMissing() = f.let { both("missing_two", it.send("sms").let { r -> r.copy(steps = r.steps + r.steps.single().copy(id = "s2")) }, it.ready) }
    @Test fun talk() = f.let { both("talk", it.send("nctalk", MessageStep.TO to "ab12cd", MessageStep.TO_NAME to "Bin night", MessageStep.TEXT to "Hello"), it.ready, end = true) }
}
