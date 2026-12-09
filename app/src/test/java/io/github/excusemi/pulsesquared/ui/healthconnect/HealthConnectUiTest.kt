package io.github.excusemi.pulsesquared.ui.healthconnect

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.history.SampleNight
import io.github.excusemi.pulsesquared.history.WorkoutRow
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.activities.ActivitiesContent
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutDetail
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutEvents
import io.github.excusemi.pulsesquared.ui.health.history.WorkoutsUi
import io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature.Kind
import io.github.excusemi.pulsesquared.ui.healthconnect.HealthConnectFeature.State
import io.github.excusemi.pulsesquared.ui.settings.SettingsContent
import io.github.excusemi.pulsesquared.ui.settings.SettingsUi
import io.github.excusemi.pulsesquared.ui.sleep.SleepContent
import io.github.excusemi.pulsesquared.ui.today.FirstRunContent
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Health Connect in the app: its Settings row (status line, one action, a tap opens its page), the first-run step, the "sent" note. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class HealthConnectUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(content: @Composable () -> Unit) = rule.setContent { PulseSquaredTheme(darkTheme = false) { content() } }

    private fun row(state: State?, actions: MutableList<HcAction> = mutableListOf(), opened: MutableList<String> = mutableListOf()) =
        show { HealthConnectRowContent(state, onOpen = { opened += "page" }, onAction = { actions += it }) }

    /** On and off is in one place, App settings > Your data: the Connections row says Off and offers no Turn on. */
    @Test fun offSaysOffWithoutASecondSwitch() {
        row(State.Off)
        rule.onNodeWithText("Health Connect").assertExists()
        rule.onNodeWithText("Off").assertExists()
        rule.onNodeWithTag("health-connect-action").assertDoesNotExist()
    }

    @Test fun onSaysWhatWasSentAndWhen() {
        row(State.On(listOf(Kind.STEPS, Kind.SLEEP, Kind.HEART_RATE, Kind.WORKOUTS), LocalDateTime.now().withHour(14).withMinute(20)))
        rule.onNodeWithText("Steps, sleep, heart rate, workouts · last sent ", substring = true).assertExists()
        rule.onNodeWithTag("health-connect-action").assertDoesNotExist()
    }

    @Test fun onWithNothingSentYetSaysSo() {
        row(State.On(emptyList(), null))
        rule.onNodeWithText("On, nothing sent yet").assertExists()
    }

    @Test fun removedPermissionsSayItAndAllow() {
        val actions = mutableListOf<HcAction>()
        row(State.NoPermission(removed = true), actions)
        rule.onNodeWithText("Permissions were removed").assertExists()
        rule.onNodeWithText("Allow").performClick()
        assertEquals(listOf(HcAction.ALLOW), actions)
    }

    @Test fun oneStillNeededSaysSoAndAllows() {
        val actions = mutableListOf<HcAction>()
        row(State.NoPermission(removed = true, stillNeeded = 1), actions)
        rule.onNodeWithText("1 permission still needed").assertExists()
        rule.onNodeWithText("Allow").performClick()
        assertEquals(listOf(HcAction.ALLOW), actions)
    }

    @Test fun withoutHealthConnectItOffersTheInstall() {
        val actions = mutableListOf<HcAction>()
        row(State.Unavailable(update = false), actions)
        rule.onNodeWithText("Health Connect is not installed").assertExists()
        rule.onNodeWithText("Install").performClick()
        assertEquals(listOf(HcAction.INSTALL), actions)
    }

    @Test fun aTapOnTheRowOpensThePluginsPage() {
        val opened = mutableListOf<String>()
        row(State.Off, opened = opened)
        rule.onNodeWithText("Health Connect").performClick()
        assertEquals(listOf("page"), opened)
    }

    private fun switchRow(state: State?, switched: MutableList<Boolean> = mutableListOf(), actions: MutableList<HcAction> = mutableListOf()) =
        show { HealthConnectSwitchContent(state, onSwitch = { switched += it }, onAction = { actions += it }) }

    @Test fun settingsSwitchOffSaysWhatItDoesAndTurnsOn() {
        val switched = mutableListOf<Boolean>()
        switchRow(State.Off, switched)
        rule.onNodeWithText("Shares steps, heart rate and sleep with other health apps").assertExists()
        rule.onNodeWithTag("health-connect-fix").assertDoesNotExist()
        rule.onNodeWithTag("health-connect-switch").performClick()
        assertEquals(listOf(true), switched)
    }

    @Test fun settingsSwitchOnTurnsOffAndSaysWhatWasSent() {
        val switched = mutableListOf<Boolean>()
        switchRow(State.On(emptyList(), null), switched)
        rule.onNodeWithText("On, nothing sent yet").assertExists()
        rule.onNodeWithTag("health-connect-switch").performClick()
        assertEquals(listOf(false), switched)
    }

    @Test fun settingsSwitchWithoutPermissionOffersFix() {
        val actions = mutableListOf<HcAction>()
        switchRow(State.NoPermission(removed = false), actions = actions)
        rule.onNodeWithText("Needs permission to write").assertExists()
        rule.onNodeWithText("Fix").performClick()
        assertEquals(listOf(HcAction.ALLOW), actions)
    }

    @Test fun settingsSwitchWithoutHealthConnectOffersInstallAndCannotTurnOn() {
        val switched = mutableListOf<Boolean>()
        val actions = mutableListOf<HcAction>()
        switchRow(State.Unavailable(update = false), switched, actions)
        rule.onNodeWithText("Health Connect is not installed").assertExists()
        rule.onNodeWithTag("health-connect-switch").performClick()
        assertEquals(emptyList<Boolean>(), switched)
        rule.onNodeWithText("Install").performClick()
        assertEquals(listOf(HcAction.INSTALL), actions)
    }

    @Test fun connectionsHasTheRowAtTheTop() {
        show { io.github.excusemi.pulsesquared.plugins.ui.ConnectionsContent(emptyList(), healthConnect = { HealthConnectRowContent(State.Off) }) }
        rule.onNodeWithTag("settings-health-connect").performScrollTo().assertExists()
    }

    @Test fun theFirstRunStepIsShownOnlyWithHealthConnect() {
        show { FirstRunContent(profileDone = true, appsDone = true) }
        rule.onNodeWithTag("first-run-health-connect").assertDoesNotExist()
        rule.onNodeWithText("Done").assertExists()
    }

    @Test fun theFirstRunStepTurnsItOnAndIsOptional() {
        var taps = 0
        show { FirstRunContent(profileDone = true, appsDone = true, healthConnectDone = false, onHealthConnect = { taps++ }) }
        rule.onNodeWithText("Send your data to Health Connect").performClick()
        assertEquals(1, taps)
        rule.onNodeWithText("Skip").assertExists()
    }

    @Test fun theFirstRunStepIsDoneWhenOn() {
        show { FirstRunContent(profileDone = true, appsDone = true, healthConnectDone = true) }
        rule.onNodeWithText("On: new data goes to Health Connect").assertExists()
        rule.onNodeWithText("Done").assertExists()
    }

    private fun night(sent: Boolean, n: NightRow = SampleNight.night) = show { SleepContent(listOf(n), LocalDate.parse(n.date), sentToHealthConnect = { sent }) }

    @Test fun aSentNightSaysSo() {
        night(sent = true)
        rule.waitForIdle()
        rule.onNodeWithTag("hc-sent").assertExists()
        rule.onNodeWithText("Sent to Health Connect").assertExists()
    }

    @Test fun aNightNotSentSaysNothing() {
        night(sent = false)
        rule.waitForIdle()
        rule.onNodeWithTag("hc-sent").assertDoesNotExist()
    }

    private fun workout(sent: Boolean) {
        val w = WorkoutRow(1_764_500_000_000L, 1, "Running", totalSec = 1800, hrAvg = 140)
        show { ActivitiesContent(WorkoutsUi(workouts = listOf(w), selected = WorkoutDetail(w, emptyList(), emptyList()), zone = ZoneOffset.UTC), WorkoutEvents(), sentToHealthConnect = { sent }) }
        rule.waitForIdle()
    }

    @Test fun aSentWorkoutSaysSo() {
        workout(sent = true)
        rule.onNodeWithText("Sent to Health Connect").assertExists()
    }

    @Test fun aWorkoutNotSentSaysNothing() {
        workout(sent = false)
        rule.onNodeWithTag("hc-sent").assertDoesNotExist()
    }
}
