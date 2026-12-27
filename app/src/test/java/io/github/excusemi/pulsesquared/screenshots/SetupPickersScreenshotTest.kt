package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.messages.MessagesContent
import io.github.excusemi.pulsesquared.messages.MessagesUi
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.model.Part
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.routine.model.RefKinds
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.routine.ArgPath
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageContent
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageUi
import io.github.excusemi.pulsesquared.ui.routine.SetupFixtures
import io.github.excusemi.pulsesquared.ui.routine.routineChipTag
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What a person who has set nothing up sees: the pickers of topics and accounts, empty and filled, a way to send not set up, and Messages. */
class SetupPickersScreenshotTest : ScreenshotTest() {
    private val bare get() = SetupFixtures(RuntimeEnvironment.getApplication())
    private val topics get() = SetupFixtures(RuntimeEnvironment.getApplication(), listOf(Ref(RefKinds.NTFY, "s1", "doorbell"), Ref(RefKinds.NTFY, "s2", "garden-pump")))

    /** [content] light, then dark, with its sheets; [tap] opens one. */
    private fun both(name: String, tap: String? = null, content: @Composable () -> Unit) {
        var dark by mutableStateOf(false)
        composeRule.setContent { PulseSquaredTheme(darkTheme = dark) { Surface(Modifier.fillMaxSize()) { content() } } }
        composeRule.waitForIdle()
        tap?.let { t -> composeRule.onNodeWithTag(t, useUnmergedTree = true).performScrollTo().performClick() }
        for (d in listOf(false, true)) {
            dark = d
            composeRule.waitForIdle()
            com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/setup508_${name}_${if (d) "dark" else "light"}.png")
        }
    }

    private fun page(f: SetupFixtures, r: Routine) = @Composable { RoutinePageContent(RoutinePageUi(r), f.env) }
    private val topicChip = routineChipTag(ArgPath(Part.Trigger, B.TOPICS))
    private val accountChip = routineChipTag(ArgPath(Part.Trigger, B.ACCOUNTS))

    private fun ntfyEmpty(l: String) = bare.let { both("ntfy_empty_$l", topicChip, content = page(it, it.on(B.NTFY))) }
    private fun ntfyFilled(l: String) = topics.let { both("ntfy_filled_$l", topicChip, content = page(it, it.on(B.NTFY))) }
    private fun emailEmpty(l: String) = bare.let { both("email_empty_$l", accountChip, content = page(it, it.on(B.EMAIL))) }
    private fun send(l: String) = bare.let { both("send_email_$l", content = page(it, it.send("email"))) }
    private fun messages(l: String) = both("messages_$l") {
        MessagesContent(MessagesUi(email = listOf("app:email/+acct:a1" to "Gmail"), ntfy = listOf("app:ntfy/s1" to "doorbell")))
    }

    @Test fun ntfyEmptyEn() = ntfyEmpty("en")
    @Test @Config(qualifiers = "+de") fun ntfyEmptyDe() = ntfyEmpty("de")
    @Test fun ntfyFilledEn() = ntfyFilled("en")
    @Test @Config(qualifiers = "+de") fun ntfyFilledDe() = ntfyFilled("de")
    @Test fun emailEmptyEn() = emailEmpty("en")
    @Test @Config(qualifiers = "+de") fun emailEmptyDe() = emailEmpty("de")
    @Test fun sendEn() = send("en")
    @Test @Config(qualifiers = "+de") fun sendDe() = send("de")
    @Test fun messagesEn() = messages("en")
    @Test @Config(qualifiers = "+de") fun messagesDe() = messages("de")
}
