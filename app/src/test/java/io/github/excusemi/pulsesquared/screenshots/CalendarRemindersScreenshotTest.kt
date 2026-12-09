package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CLASH_TAG
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarRemindersRunner
import io.github.excusemi.pulsesquared.providers.ui.SourcesContent
import io.github.excusemi.pulsesquared.providers.ui.SourcesUi
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarRemindersUi
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarSetup
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarSetupContent
import io.github.excusemi.pulsesquared.providers.builtin.calendar.ReminderStore
import io.github.excusemi.pulsesquared.providers.builtin.calendar.RemindOn
import io.github.excusemi.pulsesquared.conditions.Rule
import io.github.excusemi.pulsesquared.providers.builtin.calendar.ROW_TAG
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Evaluation
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.Reason
import io.github.excusemi.pulsesquared.conditions.ReasonKind
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenContent
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenUi
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.Place
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarSource
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsPluginPreview
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsPluginView
import io.github.excusemi.pulsesquared.plugin.jsruntime.JsRuntimePlugin
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestParser
import io.github.excusemi.pulsesquared.plugin.jsruntime.ManifestResult
import io.github.excusemi.pulsesquared.plugin.jsruntime.PluginFiles
import io.github.excusemi.pulsesquared.plugin.jsruntime.SettingOwner
import io.github.excusemi.pulsesquared.plugin.jsruntime.StoredPlugin
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onChildAt
import io.github.excusemi.pulsesquared.ui.design.MinutesTags
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Device > Notifications > Calendar reminders: the shared calendars, each with its reminders on this watch (their own
 * lead, one off, the bins calendar the evening before, the plugin doing the same); a calendar's page (a work calendar;
 * the bins calendar the evening before, waiting until the next morning, on the phone and the watch, with a custom rule
 * of every day at home), each with its own "When it goes out" rule; and no calendars.
 */
class CalendarRemindersScreenshotTest : ScreenshotTest() {
    private val places = listOf(Place(PhonePlaces.HOME_ID, "Home", 0.0, 0.0, 150))
    private val shared = listOf(
        CalendarInfo("phone:1", "Personal", CalendarSource.PHONE), CalendarInfo("phone:2", "Work", CalendarSource.PHONE, work = true),
        CalendarInfo("link:a", "Family", CalendarSource.LINK), CalendarInfo("link:bins", "Afval", CalendarSource.LINK),
    )
    private val ui = CalendarRemindersUi(shared, mapOf(
        "phone:1" to CalendarSetup(on = true, leads = listOf(10, 0)),
        "phone:2" to CalendarSetup(on = true, leads = listOf(60), skipTitles = "lunch, standup", allDay = false),
        "link:bins" to ReminderStore.BIN_DAY_SETUP.copy(eveningMinutes = 19 * 60 + 30, remindOn = RemindOn.BOTH),
    ), pluginOn = "Calendar reminders")
    private val asleep = Condition.Asleep(Mode.NOT_WHEN)
    private val calWhen = WhenUi(WhenFeature.CALENDAR_REMINDERS, WhenChoice(on = true, preset = "awake"), connected = true,
        now = Evaluation(true, Reason(ReasonKind.MET, listOf(asleep))), places = places)
    /** A custom rule: every day (no days condition), at home. */
    private val binWhen = WhenUi(WhenFeature.CALENDAR_REMINDERS, WhenChoice(on = true, preset = null, custom = Rule(listOf(Condition.InArea(PhonePlaces.HOME_ID)))),
        connected = true, now = Evaluation(false, Reason(ReasonKind.NOT_MET, listOf(Condition.InArea(PhonePlaces.HOME_ID)))), places = places)

    private fun list(u: CalendarRemindersUi) = @androidx.compose.runtime.Composable { SourcesContent(SourcesUi(u)) }
    private fun page(u: CalendarRemindersUi, id: String) = @androidx.compose.runtime.Composable {
        CalendarSetupContent(u, shared.first { it.id == id }) { _, note -> WhenContent(if (id == "link:bins") binWhen else calWhen, gateNote = note) }
    }

    @Test fun listLight() = snap("calrem_list", false, content = list(ui))
    @Test fun listDark() = snap("calrem_list", true, content = list(ui))
    @Test @Config(qualifiers = "+nl") fun listDutchLight() = snap("calrem_list_nl", false, content = list(ui))
    @Test @Config(qualifiers = "+nl") fun listDutchDark() = snap("calrem_list_nl", true, content = list(ui))
    @Test fun remindersLight() = snap("calrem_reminders", false, content = page(ui, "phone:2"))
    @Test fun remindersDark() = snap("calrem_reminders", true, content = page(ui, "phone:2"))
    @Test @Config(qualifiers = "+nl") fun remindersDutchLight() = snap("calrem_reminders_nl", false, content = page(ui, "phone:2"))
    @Test @Config(qualifiers = "+nl") fun remindersDutchDark() = snap("calrem_reminders_nl", true, content = page(ui, "phone:2"))
    @Test fun binsLight() = snap("calrem_bins", false, content = page(ui, "link:bins"))
    @Test fun binsDark() = snap("calrem_bins", true, content = page(ui, "link:bins"))
    @Test @Config(qualifiers = "+nl") fun binsDutchLight() = snap("calrem_bins_nl", false, content = page(ui, "link:bins"))
    @Test @Config(qualifiers = "+nl") fun binsDutchDark() = snap("calrem_bins_nl", true, content = page(ui, "link:bins"))
    @Test fun offLight() = snap("calrem_off", false, content = page(ui, "link:a"))
    @Test fun noneSharedLight() = snap("calrem_none", false, content = list(CalendarRemindersUi()))

    /** The bins calendar's rule card on its own: every day shown as all days, "At home", the note with its wait limit. */
    private val rule = @androidx.compose.runtime.Composable {
        WhenContent(binWhen, gateNote = androidx.compose.ui.res.stringResource(R.string.calrem_gate_note,
            androidx.compose.ui.res.stringResource(R.string.calrem_gate_morning,
                io.github.excusemi.pulsesquared.i18n.ClockText.time(7, 0, io.github.excusemi.pulsesquared.i18n.hour24()))))
    }
    @Test fun ruleLight() = snap("calrem_rule", false, content = rule)
    @Test fun ruleDark() = snap("calrem_rule", true, content = rule)
    @Test @Config(qualifiers = "+nl") fun ruleDutchLight() = snap("calrem_rule_nl", false, content = rule)

    /** The bins feed as to-dos: at the put-out time, earlier when arriving home up to 2 h before, until 07:00; only when at home. */
    private val homeRule = Rule(listOf(Condition.InArea(PhonePlaces.HOME_ID)))
    private val todoUi = ui.copy(setups = ui.setups + ("link:bins" to ReminderStore.BINS_TODOS), todos = setOf("link:bins"), rules = mapOf("link:bins" to homeRule))
    @Test fun binsToDosLight() = snap("calrem_bins_todo", false, content = page(todoUi, "link:bins"))
    @Test fun binsToDosDark() = snap("calrem_bins_todo", true, content = page(todoUi, "link:bins"))
    @Test @Config(qualifiers = "+nl") fun binsToDosDutchLight() = snap("calrem_bins_todo_nl", false, content = page(todoUi, "link:bins"))
    @Test @Config(qualifiers = "+nl") fun binsToDosDutchDark() = snap("calrem_bins_todo_nl", true, content = page(todoUi, "link:bins"))

    /** With an Only when rule at a place: How early says it is when it may come from; Earlier when you arrive shows, naming the place. */
    @Test fun aRuleAtAPlaceOffersEarlierWhenHome() {
        composeRule.setContent { page(todoUi, "link:bins")() }
        composeRule.onNodeWithText(str(R.string.calrem_lead_gated_sub)).assertExists()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.providers.builtin.calendar.EARLY_HOME_TAG).assertExists()
        // The place of the rule is named under it.
        composeRule.onNodeWithText(str(R.string.calrem_early_arrive_at, str(R.string.when_v_home))).assertExists()
        composeRule.onNodeWithText(str(R.string.calrem_early_hours, 2)).assertExists()
    }

    /** No place in the rule (or no rule): no Earlier when you get home, How early without the note. */
    @Test fun noPlaceNoEarlierWhenHome() {
        val u = ui.copy(rules = mapOf("phone:2" to Rule(listOf(Condition.Asleep(Mode.NOT_WHEN)))))
        composeRule.setContent { CalendarSetupContent(u, shared[1]) }
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.providers.builtin.calendar.EARLY_HOME_TAG).assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.calrem_lead_gated_sub)).assertExists()
    }

    @Test fun noRuleNoFromWhenNote() {
        composeRule.setContent { CalendarSetupContent(ui, shared[1]) }
        composeRule.onNodeWithText(str(R.string.calrem_lead_gated_sub)).assertDoesNotExist()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.providers.builtin.calendar.EARLY_HOME_TAG).assertDoesNotExist()
    }

    /** A to-do calendar: "the event starts" is shown as Don't wait (the saved choice kept); a new one waits until 07:00. */
    @Test fun aToDoCalendarSaysDontWaitAndDefaultsToTheMorning() {
        val start = todoUi.copy(setups = todoUi.setups + ("link:bins" to ReminderStore.BINS_TODOS.copy(waitUntil = io.github.excusemi.pulsesquared.providers.builtin.calendar.WaitUntil.START)))
        composeRule.setContent { CalendarSetupContent(start, shared[3]) }
        composeRule.onNodeWithText(str(R.string.calrem_wait_none)).performScrollTo().assertExists()
        composeRule.onNodeWithText(str(R.string.calrem_wait_start)).assertDoesNotExist()
        assertTrue(start.neverWaits("link:bins"))
        // Nothing chosen yet: 07:00 the next morning for to-dos, the event's start for events.
        val fresh = todoUi.copy(setups = todoUi.setups - "link:bins")
        org.junit.Assert.assertEquals(io.github.excusemi.pulsesquared.providers.builtin.calendar.WaitUntil.NEXT_MORNING, fresh.setup("link:bins").waitUntil)
        org.junit.Assert.assertEquals(io.github.excusemi.pulsesquared.providers.builtin.calendar.WaitUntil.START, fresh.setup("link:a").waitUntil)
    }

    /** Each row says what its calendar gives and opens its page. */
    @Test fun eachRowSaysWhatItGivesAndOpensItsPage() {
        var opened: String? = null
        composeRule.setContent { SourcesContent(SourcesUi(ui), onOpen = { opened = it }) }
        composeRule.onNodeWithText(str(R.string.calrem_sum_list, str(R.string.calrem_lead_value, 10) + ", " + str(R.string.calrem_lead_now).lowercase())).assertExists()
        composeRule.onNodeWithText(str(R.string.calrem_sum_list, str(R.string.calrem_lead_hours, 1))).assertExists()
        composeRule.onNodeWithText(str(R.string.calrem_sum_evening, "7:30 PM")).assertExists()
        composeRule.onNodeWithTag(ROW_TAG + "link:bins").assertExists()
        // "Off": the phone apps of this watch and a calendar that is off.
        org.junit.Assert.assertEquals(2, composeRule.onAllNodesWithText(str(R.string.calrem_use_off)).fetchSemanticsNodes().size)
        composeRule.onNodeWithTag(ROW_TAG + "link:bins").performClick()
        assertTrue(opened, opened == "app:calendar/link:bins")
    }

    /**
     * How early: several reminders in one line; its editor removes one and adds a quick pick. The minutes field (behind
     * Other) is not opened here: a text field keeps the Robolectric clock from idling. [MinutesSpecTest] covers what it takes.
     */
    private fun leadsDialog(name: String) {
        var saved: CalendarSetup? = null
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = false) { androidx.compose.material3.Surface { CalendarSetupContent(ui, shared[0], onSetup = { saved = it }) } } }
        val line = str(R.string.calrem_lead_value, 10) + ", " + str(R.string.calrem_lead_now).lowercase()
        composeRule.onNodeWithText(line).assertExists()
        composeRule.onNodeWithTag("setting:" + str(R.string.calrem_lead)).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        composeRule.onNodeWithTag(MinutesTags.DIALOG).assertExists()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/$name.png")
        composeRule.onNodeWithTag(MinutesTags.REMOVE + 0).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        composeRule.onNodeWithTag(MinutesTags.QUICK + 30, useUnmergedTree = true).onChildAt(0).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        composeRule.onNodeWithTag(MinutesTags.FIELD).assertDoesNotExist()
        composeRule.onNodeWithTag(MinutesTags.OTHER, useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(str(R.string.ok)).performClick()
        assertEquals(listOf(30, 10), saved!!.leads)
        assertEquals(false, saved!!.eveningBefore)
    }

    @Test fun leadsDialogLight() = leadsDialog("calrem_leads_dialog_light")
    @Test @Config(qualifiers = "+nl") fun leadsDialogDutch() = leadsDialog("calrem_leads_dialog_light_nl")

    @Test fun theEveningBeforeIsTheOtherChoice() {
        var saved: CalendarSetup? = null
        composeRule.setContent { CalendarSetupContent(ui, shared[0], onSetup = { saved = it }) }
        composeRule.onNodeWithTag("setting:" + str(R.string.calrem_lead)).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        composeRule.onNodeWithTag(MinutesTags.ALT).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        composeRule.onNodeWithTag(MinutesTags.FIELD).assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.ok)).performClick()
        assertTrue(saved!!.eveningBefore)
        assertEquals(listOf(10, 0), saved!!.leads)
    }

    /** The duplicate warning: on a Reminders calendar's page, with a button that turns the plugin off. */
    @Test fun theClashOffersToTurnThePluginOff() {
        var off = 0
        composeRule.setContent { CalendarSetupContent(ui, shared[1], onPluginOff = { off++ }) }
        composeRule.onNodeWithTag(CLASH_TAG).assertExists()
        composeRule.onNodeWithText(str(R.string.calrem_clash_who, str(R.string.calrem_clash), "Calendar reminders")).assertExists()
        composeRule.onNodeWithText(str(R.string.calrem_turn_plugin_off)).performClick()
        assertTrue(off == 1)
    }

    @Test fun noClashWithoutThePlugin() {
        composeRule.setContent { CalendarSetupContent(ui.copy(pluginOn = null), shared[1]) }
        composeRule.onNodeWithTag(CLASH_TAG).assertDoesNotExist()
    }

    @Test fun noClashOnAnOffPage() {
        composeRule.setContent { CalendarSetupContent(ui, shared[2]) }
        composeRule.onNodeWithTag(CLASH_TAG).assertDoesNotExist()
    }

    /** The rule card's note follows the calendar's wait limit. */
    @Test fun theRuleNoteSaysHowLongItWaits() {
        composeRule.setContent { page(ui, "link:bins")() }
        // Behind the editor page's info icon.
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.conditions.SUMMARY_TAG).performScrollTo().performClick()
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.conditions.INFO_TAG).performClick()
        composeRule.onNodeWithText(str(R.string.calrem_gate_note, str(R.string.calrem_gate_morning, "7:00 AM")), substring = true).assertExists()
    }

    /** The plugin's own page warns while the built-in is on (the same mechanism as auto light and a light plugin). */
    @Test fun thePluginsPageSaysTheClash() {
        val manifest = """
            id: ${CalendarRemindersRunner.PLUGIN_ID}
            name: Calendar reminders
            version: 0.2.2
            spi: ${io.github.excusemi.pulsesquared.plugin.api.PluginApi.VERSION}
            calendarLeadMinutes: [10]
            permissions:
              events: [CALENDAR_EVENT_SOON]
              actions: [watch.notify]
              reads: [CALENDAR]
        """.trimIndent()
        val m = (ManifestParser.parse(manifest) as ManifestResult.Ok).manifest
        val view = JsPluginView(StoredPlugin(m.id, PluginFiles(mapOf("manifest.yaml" to manifest, "index.js" to "")), on = true, approved = m.permissions.toSet()), m, "On", "")
        val text = str(R.string.calrem_plugin_clash)
        JsRuntimePlugin.settingOwner = SettingOwner { keys -> if (JsRuntimePlugin.PLUGIN_KEY + CalendarRemindersRunner.PLUGIN_ID in keys) text else null }
        composeRule.setContent { JsPluginPreview(view) }
        composeRule.onNodeWithTag("js-setting-clash").assertExists()
        composeRule.onNodeWithText(text).assertExists()
    }

    @After fun noOwner() { JsRuntimePlugin.settingOwner = null }
}
