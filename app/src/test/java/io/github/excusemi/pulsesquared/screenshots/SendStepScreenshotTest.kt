package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.github.excusemi.pulsesquared.messages.MapLink
import io.github.excusemi.pulsesquared.messages.MessageStep
import io.github.excusemi.pulsesquared.messages.MessagesRunner
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.routine.model.RefKinds
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.routine.LocalSendTools
import io.github.excusemi.pulsesquared.ui.routine.LocationAccess
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageContent
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageEnv
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageUi
import io.github.excusemi.pulsesquared.ui.routine.SendTools
import io.github.excusemi.pulsesquared.ui.routine.SetupFixtures
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** "Send a message" on the routine page: all of it typed in the step, with its preview. The page is long enough to show it whole. Made-up people. */
class SendStepScreenshotTest : ScreenshotTest() {
    private val f get() = SetupFixtures(RuntimeEnvironment.getApplication(), listOf(Ref(RefKinds.PLACE, PhonePlaces.HOME_ID, "Home"), Ref(RefKinds.PLACE, "p2", "Allotment")), webLink = true)
    private val de get() = RuntimeEnvironment.getApplication().resources.configuration.locales[0].language == "de"
    private val here = MessagesRunner.Where({ mapOf("near" to "Oakvale", "distance" to if (de) "3,2 km" else "3.2 km") }, MapLink.of(50.5, 4.5))

    /** The page light, then dark, with the phone at [where]. */
    private fun both(name: String, r: Routine, env: RoutinePageEnv, where: MessagesRunner.Where? = here) {
        var dark by mutableStateOf(false)
        val ui = RoutinePageUi(r, RoutineHealth.of(r, env.catalog, env.refs))
        val tools = SendTools({ _, _ -> error("not here") }, { error("not here") }, { error("not here") }, { where })
        composeRule.setContent { PulseSquaredTheme(darkTheme = dark) { Surface(Modifier.fillMaxSize()) { CompositionLocalProvider(LocalSendTools provides tools) { RoutinePageContent(ui, env) } } } }
        for (d in listOf(false, true)) {
            dark = d
            composeRule.waitForIdle()
            com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/send511_${name}_${if (de) "de" else "en"}_${if (d) "dark" else "light"}.png")
        }
    }

    private val text get() = MessageStep.TEXT to if (de) "Bin unterwegs, gerade in {near}, noch {distance}." else "On my way, now in {near}, {distance} to go."
    private fun sms() = f.let { both("sms", it.send("sms", MessageStep.TO to "+32 470 00 00 01", text, MessageStep.LOCATION to "true"), it.ready) }
    private fun email() = f.let { both("email", it.send("email", MessageStep.TO to "ann@example.org, bob@example.org", MessageStep.SUBJECT to if (de) "Fast zu Hause" else "Nearly home", text), it.ready) }
    private fun web() = f.let { both("web", it.send("web", MessageStep.TO to "https://example.org/hook", text, MessageStep.BODY to """{"say": "{text}", "at": "{near}"}"""), it.ready) }
    private fun none() = f.let { both("not_allowed", it.send("sms", MessageStep.TO to "+32 470 00 00 01, home", text), it.ready(LocationAccess.NONE)) }
    private fun unknown() = f.let { both("not_known", it.send("nctalk", MessageStep.TO to "ab12cd", MessageStep.TO_NAME to "Bin night", text), it.ready, where = null) }

    @Test @Config(qualifiers = LONG) fun smsEn() = sms()
    @Test @Config(qualifiers = "+de-$LONG_") fun smsDe() = sms()
    @Test @Config(qualifiers = LONG) fun emailEn() = email()
    @Test @Config(qualifiers = "+de-$LONG_") fun emailDe() = email()
    @Test @Config(qualifiers = LONG) fun webEn() = web()
    @Test @Config(qualifiers = "+de-$LONG_") fun webDe() = web()
    @Test @Config(qualifiers = LONG) fun notAllowedEn() = none()
    @Test @Config(qualifiers = "+de-$LONG_") fun notAllowedDe() = none()
    @Test @Config(qualifiers = LONG) fun notKnownEn() = unknown()
    @Test @Config(qualifiers = "+de-$LONG_") fun notKnownDe() = unknown()

    // On a phone's own height, from the top: what is missing, no way picked, no place.
    @Test fun missing() = f.let { both("missing", it.send("sms", MessageStep.TEXT to "Hello"), it.ready) }
    @Test @Config(qualifiers = LONG) fun noPlaces() = f.let { both("no_places", it.send("sms", text), RoutinePageEnv(it.catalog, it.env.refs)) }

    private companion object {
        const val LONG_ = "h1900dp"
        const val LONG = "+$LONG_"
    }
}
