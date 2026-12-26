package io.github.excusemi.pulsesquared.ui.device

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.notifications.AppFilter
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.Companion as B
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.routine.model.RefKinds
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import io.github.excusemi.pulsesquared.screenshots.ScreenshotTest
import io.github.excusemi.pulsesquared.ui.routine.RoutineEdit
import io.github.excusemi.pulsesquared.ui.routine.RoutineFixtures
import io.github.excusemi.pulsesquared.ui.routine.RoutineRow
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** App notifications and Phone calls on the Watch tab: always there, what they say, and where a tap goes. */
class PhoneRowsTest : ScreenshotTest() {
    private val f = RoutineFixtures
    private fun row(r: Routine): RoutineRow = RoutineRow(r, r.id, RoutineEdit.group(r, f.catalog), RoutineHealth.of(r, f.catalog, io.github.excusemi.pulsesquared.routine.model.RefResolver.ANY))
    private fun ui(vararg r: Routine, access: Boolean = true, heard: Boolean = true) = PhoneRowsUi.of(r.map(::row), f.catalog, access, heard)
    private fun apps(vararg names: String) = f.phone.copy(trigger = f.phone.trigger.with(B.APPS, Arg.Refs(names.map { Ref(RefKinds.APP, it.lowercase(), it) })))

    private val went = mutableListOf<String>()
    private fun links(of: String) = StartLinks({ went += it }, { went += "$of idea" }, { went += "$of new" })
    private fun tab(ui: PhoneRowsUi) = @androidx.compose.runtime.Composable {
        DeviceContent(DeviceUi("CASIO GBX-H5600", 83, true), DeviceLinks(), button = WatchButtonUi(), phone = ui, appsLinks = links("apps"), callsLinks = links("calls"))
    }
    private fun says(tag: String, text: String) { composeRule.onNodeWithTag(tag).performScrollTo(); composeRule.onNodeWithText(text).assertIsDisplayed() }

    @Test fun withNoRoutineTheyAreThereAndOfferTheIdeaAndANewRoutine() {
        composeRule.setContent { tab(ui())() }
        composeRule.onNodeWithTag(PHONE_CALLS_TAG).performScrollTo().performClick()
        assertEquals("nothing is made by looking", emptyList<String>(), went)
        composeRule.onNodeWithTag("$PHONE_CALLS_TAG-find").performClick()
        composeRule.onNodeWithTag(PHONE_APPS_TAG).performScrollTo().performClick()
        composeRule.onNodeWithTag("$PHONE_APPS_TAG-new").performClick()
        assertEquals(listOf("calls idea", "apps new"), went)
    }

    @Test fun theySayWhatReachesTheWatchAndOpenTheOneRoutine() {
        composeRule.setContent { tab(ui(apps("Signal", "WhatsApp", "Chat", "Mail"), f.calls(AppFilter(people = listOf("Ann")))))() }
        says(PHONE_APPS_TAG, "Signal, WhatsApp and 2 more")
        says(PHONE_CALLS_TAG, str(R.string.device_calls_chosen))
        composeRule.onNodeWithTag(PHONE_CALLS_TAG).performClick()
        assertEquals(listOf("rcalls"), went)
    }

    @Test fun offIsSaidAndAccessMissingWarns() {
        composeRule.setContent { tab(ui(f.phone, f.calls().copy(on = false), access = false, heard = false))() }
        says(PHONE_APPS_TAG, str(R.string.rp_access_row))
        says(PHONE_CALLS_TAG, str(R.string.device_start_off))
    }

    @Test fun onlyWhatIsOnAndEndsOnTheWatchCounts() {
        val both = ui(apps("Signal"), apps("Mail").copy(id = "off", on = false), apps("Chat").copy(id = "none", steps = emptyList()), f.calls())
        assertEquals(listOf("Signal"), both.names)
        assertEquals("the ones off last", "off", both.apps.last().id)
        assertEquals(true, both.everyone)
    }

    private val toRows = { composeRule.onNodeWithTag(TEST_NOTIFICATION_ROW_TAG).performScrollTo(); Unit }
    private fun none() = tab(ui())
    private fun on() = tab(ui(apps("Signal", "WhatsApp", "Chat", "Mail"), f.calls()))
    private fun missing() = tab(ui(f.phone, f.calls(), access = false, heard = false))
    @Test @Config(qualifiers = Q) fun noneLight() = snap("device_phone_none", false, before = toRows, content = none())
    @Test @Config(qualifiers = Q) fun noneDark() = snap("device_phone_none", true, before = toRows, content = none())
    @Test @Config(qualifiers = "nl-$Q") fun noneNl() = snap("device_phone_none_nl", false, before = toRows, content = none())
    @Test @Config(qualifiers = "de-$Q") fun noneDe() = snap("device_phone_none_de", false, before = toRows, content = none())
    @Test @Config(qualifiers = Q) fun onLight() = snap("device_phone_on", false, before = toRows, content = on())
    @Test @Config(qualifiers = Q) fun onDark() = snap("device_phone_on", true, before = toRows, content = on())
    @Test @Config(qualifiers = "nl-$Q") fun onNl() = snap("device_phone_on_nl", false, before = toRows, content = on())
    @Test @Config(qualifiers = "nl-$Q") fun onNlDark() = snap("device_phone_on_nl", true, before = toRows, content = on())
    @Test @Config(qualifiers = "de-$Q") fun onDe() = snap("device_phone_on_de", false, before = toRows, content = on())
    @Test @Config(qualifiers = "de-$Q") fun onDeDark() = snap("device_phone_on_de", true, before = toRows, content = on())
    @Test @Config(qualifiers = Q) fun missingLight() = snap("device_phone_missing", false, before = toRows, content = missing())
    @Test @Config(qualifiers = Q) fun missingDark() = snap("device_phone_missing", true, before = toRows, content = missing())
    @Test @Config(qualifiers = "nl-$Q") fun missingNl() = snap("device_phone_missing_nl", false, before = toRows, content = missing())
    @Test @Config(qualifiers = "de-$Q") fun missingDe() = snap("device_phone_missing_de", false, before = toRows, content = missing())
    @Test fun choices() = snap("device_phone_choices", false) { StartChoices(PHONE_CALLS_START, emptyList(), StartLinks()) }

    private companion object { const val Q = "w360dp-h1300dp-xhdpi" }
}
