package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.routine.model.RoutineHealth
import io.github.excusemi.pulsesquared.ui.design.SwScreen
import io.github.excusemi.pulsesquared.ui.routine.RoutineFixtures
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageContent
import io.github.excusemi.pulsesquared.ui.routine.RoutinePageUi
import io.github.excusemi.pulsesquared.ui.routine.RoutineRunContent
import io.github.excusemi.pulsesquared.ui.routine.RoutineRunUi
import io.github.excusemi.pulsesquared.ui.routine.RoutineSay
import io.github.excusemi.pulsesquared.ui.routine.SuggestionsList
import io.github.excusemi.pulsesquared.ui.routines.RoutinesContent
import io.github.excusemi.pulsesquared.ui.routines.RoutinesUi
import org.junit.Test
import org.robolectric.annotation.Config

/** The routines: the Routines page, a routine with params, one that does not work, the why page, a plugin's ideas. In English and Dutch. */
class RoutinesV2ScreenshotTest : ScreenshotTest() {
    private val now = java.time.LocalDate.now().atTime(9, 5).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val f = RoutineFixtures

    private val nextAlarm = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).plusDays(3).withHour(7).withMinute(0)

    private fun list() = @androidx.compose.runtime.Composable {
        RoutinesContent(RoutinesUi(nextAlarm = nextAlarm), rows = f.rows(now), env = f.env)
    }

    /** A sheet or dialog opened by [tap] (tags, in turn): the whole screen, popups included. */
    private fun screen(name: String, vararg tap: String, dark: Boolean = false, content: @androidx.compose.runtime.Composable () -> Unit) {
        composeRule.setContent { io.github.excusemi.pulsesquared.theme.PulseSquaredTheme(darkTheme = dark) {
            androidx.compose.material3.Surface(androidx.compose.ui.Modifier.fillMaxSize()) { content() } } }
        composeRule.waitForIdle()
        tap.forEach { t ->
            val node = composeRule.onNodeWithTag(t, useUnmergedTree = true)
            // The When row at its start, on its words: its middle may be a chip.
            if (t == io.github.excusemi.pulsesquared.ui.routine.ROUTINE_WHEN_TAG) node.performTouchInput { click(androidx.compose.ui.geometry.Offset(4f, centerY)) }
            else { runCatching { node.performScrollTo() }; node.performClick() }
            // A focused text field blinks for ever, never idle: after its tap the clock moves by hand.
            if (t == textTag) {
                composeRule.mainClock.autoAdvance = false
                repeat(10) { composeRule.mainClock.advanceTimeBy(100); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() }
            } else composeRule.waitForIdle()
        }
        val locale = System.getProperty("shots.locale").orEmpty()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/${name}_${if (dark) "dark" else "light"}${if (locale.isEmpty()) "" else "_$locale"}.png")
    }

    private fun log() = @androidx.compose.runtime.Composable {
        val nl = androidx.compose.ui.platform.LocalContext.current.resources.configuration.locales[0].language == "nl"
        // The routine's name now, over its lines (the lines keep the ids).
        val names = io.github.excusemi.pulsesquared.ui.routine.routineNames(listOf(f.calendar.copy(id = "rcalendar23", name = if (nl) "Werkafspraken" else "Work events")))
        androidx.compose.runtime.CompositionLocalProvider(io.github.excusemi.pulsesquared.ui.activity.LocalRoutineLinks provides io.github.excusemi.pulsesquared.ui.activity.RoutineLinks(name = names)) {
        io.github.excusemi.pulsesquared.ui.settings.AppLogContent(listOf(
            io.github.excusemi.pulsesquared.log.LogLine("09:05:12", io.github.excusemi.pulsesquared.log.LogSource.App, "Routine rcalendar23 n2abcdef3: held (condition 0: app:sleep/asleep), occurrence o2"),
            io.github.excusemi.pulsesquared.log.LogLine("08:40:03", io.github.excusemi.pulsesquared.log.LogSource.App, "Routine rcalendar23 n3abcdef4 step s1 app:watch/message: done, sent"),
            io.github.excusemi.pulsesquared.log.LogLine("08:39:58", io.github.excusemi.pulsesquared.log.LogSource.Watch, "Connected, reading the watch"),
            io.github.excusemi.pulsesquared.log.LogLine("08:12:30", io.github.excusemi.pulsesquared.log.LogSource.App, "Routine rcalendar23: turned on on its page"),
        ), null, {}, {}, {}, {})
        }
    }

    private fun activity() = @androidx.compose.runtime.Composable {
        io.github.excusemi.pulsesquared.ui.activity.ActivityContent(io.github.excusemi.pulsesquared.ui.activity.ActivityFeed.build(emptyList(), f.ran(now)),
            initial = io.github.excusemi.pulsesquared.ui.activity.ActivityFilter(io.github.excusemi.pulsesquared.ui.activity.ActivityKind.ROUTINES))
    }

    private fun page(r: io.github.excusemi.pulsesquared.routine.model.Routine, runs: Boolean = true, access: Boolean = true, callsAsk: Boolean = false, asked: () -> Unit = {}) = @androidx.compose.runtime.Composable {
        val env = f.env(access, callsAsk)
        RoutinePageContent(RoutinePageUi(r, RoutineHealth.of(r, env.catalog, env.refs), if (r.id == "rcal") now + 42 * 60_000 else null, if (runs) listOf(f.run(now), f.held(now)) else emptyList(), now = now), env,
            io.github.excusemi.pulsesquared.ui.routine.RoutinePageLinks(askCalls = asked))
    }

    private fun why() = @androidx.compose.runtime.Composable {
        RoutineRunContent(RoutineRunUi(f.run(now), f.calendar, listOf(f.message(now)), now), f.env)
    }

    private fun ideas() = @androidx.compose.runtime.Composable {
        val env = f.env
        val res = androidx.compose.ui.platform.LocalContext.current.resources
        SwScreen("", scroll = false) {
            SuggestionsList(res.getString(io.github.excusemi.pulsesquared.R.string.rp_ideas_for, if (res.configuration.locales[0].language == "nl") "Weer" else "Weather"),
                env.catalog.suggestions().filter { it.key.startsWith("js:weather/") }, emptySet(), RoutineSay(res, true, f.patterns), {})
        }
    }

    // The app's ideas with the row to the plugins' ones under the search.
    private fun appIdeas() = @androidx.compose.runtime.Composable {
        val env = f.env
        val res = androidx.compose.ui.platform.LocalContext.current.resources
        SwScreen("", scroll = false) {
            SuggestionsList(res.getString(io.github.excusemi.pulsesquared.R.string.rp_ideas_title), env.catalog.suggestions().filter { it.key.startsWith("app:") }, emptySet(),
                RoutineSay(res, true, f.patterns), {}, plugins = { io.github.excusemi.pulsesquared.ui.routine.IdeasFromPlugins {} })
        }
    }
    @Test fun ideasWithPlugins() = snap("routines_v2_ideas_plugins", false, content = appIdeas())
    @Test @Config(qualifiers = "+nl") fun ideasWithPluginsNl() = snap("routines_v2_ideas_plugins_nl", false, content = appIdeas())

    private val textTag = io.github.excusemi.pulsesquared.ui.routine.routineChipTag(io.github.excusemi.pulsesquared.ui.routine.ArgPath(io.github.excusemi.pulsesquared.routine.model.Part.Step("s1"), "text"))

    private fun toEnd(tag: String) = { composeRule.onNodeWithTag(tag).performScrollTo(); Unit }

    @Test fun routinesPage() = snapBoth("routines_v2_list", content = list())
    @Test @Config(qualifiers = "+nl") fun routinesPageNl() = snap("routines_v2_list_nl", false, content = list())
    @Test fun routineWithParams() = snap("routines_v2_page", false, content = page(f.calendar))
    @Test @Config(qualifiers = "+nl") fun routineWithParamsNl() = snap("routines_v2_page_nl", false, content = page(f.calendar))
    @Test fun routineWithParamsEnd() = snap("routines_v2_page_end", false, before = toEnd(io.github.excusemi.pulsesquared.ui.routine.routineRunTag("n2")), content = page(f.calendar))
    @Test @Config(qualifiers = "+nl") fun routineWithParamsEndNl() = snap("routines_v2_page_end_nl", false, before = toEnd(io.github.excusemi.pulsesquared.ui.routine.routineRunTag("n2")), content = page(f.calendar))
    @Test fun brokenRoutine() = snap("routines_v2_broken", false, content = page(f.broken, runs = false))
    @Test @Config(qualifiers = "+nl") fun brokenRoutineNl() = snap("routines_v2_broken_nl", false, content = page(f.broken, runs = false))
    @Test fun whyPage() = snap("routines_v2_why", false, content = why())
    @Test @Config(qualifiers = "+nl") fun whyPageNl() = snap("routines_v2_why_nl", false, content = why())
    @Test fun pluginIdeas() = snap("routines_v2_ideas", false, content = ideas())
    @Test @Config(qualifiers = "+nl") fun pluginIdeasNl() = snap("routines_v2_ideas_nl", false, content = ideas())
    @Test fun phoneApps() = snapBoth("routines_v2_phone", content = page(f.phone, runs = false))
    @Test @Config(qualifiers = "+de") fun phoneAppsDe() = snap("routines_v2_phone_de", false, content = page(f.phone, runs = false))
    @Test @Config(qualifiers = "+nl") fun phoneAppsNl() = snap("routines_v2_phone_nl", false, content = page(f.phone, runs = false))
    @Test fun appFilter() = screen("routines_v2_app_filter", io.github.excusemi.pulsesquared.ui.routine.appChipTag("org.signal"), content = page(f.phone, runs = false))
    @Test @Config(qualifiers = "+nl") fun appFilterNl() = screen("routines_v2_app_filter_nl", io.github.excusemi.pulsesquared.ui.routine.appChipTag("org.signal"), content = page(f.phone, runs = false))
    // The start's button opens "What starts the routine?" at once, with the line that the old start's values go.
    @Test fun changeTrigger() = screen("routines_v2_change_trigger", io.github.excusemi.pulsesquared.ui.routine.ROUTINE_WHEN_MORE_TAG, content = page(f.calendar, runs = false))
    @Test @Config(qualifiers = "+nl") fun changeTriggerNl() = screen("routines_v2_change_trigger_nl", io.github.excusemi.pulsesquared.ui.routine.ROUTINE_WHEN_MORE_TAG, content = page(f.calendar, runs = false))
    @Test fun textEditor() = screen("routines_v2_text_editor", textTag, content = page(f.calendar, runs = false))
    @Test @Config(qualifiers = "+nl") fun textEditorNl() = screen("routines_v2_text_editor_nl", textTag, content = page(f.calendar, runs = false))
    @Test fun logLinks() = snap("routines_v2_log", false, content = log())
    @Test @Config(qualifiers = "+nl") fun logLinksNl() = snap("routines_v2_log_nl", false, content = log())
    @Test fun activityRuns() = snap("routines_v2_activity", false, content = activity())
    @Test @Config(qualifiers = "+nl") fun activityRunsNl() = snap("routines_v2_activity_nl", false, content = activity())
    @Test fun newRoutine() = screen("routines_v2_new", io.github.excusemi.pulsesquared.ui.routine.ROUTINES_NEW_TAG, content = list())
    @Test @Config(qualifiers = "+nl") fun newRoutineNl() = screen("routines_v2_new_nl", io.github.excusemi.pulsesquared.ui.routine.ROUTINES_NEW_TAG, content = list())
    // Android's notification access off: the phone routine says it is blocked, on its page and in its row, and asks when turned on.
    private fun listNoAccess() = @androidx.compose.runtime.Composable { RoutinesContent(RoutinesUi(nextAlarm = nextAlarm), rows = f.rows(now), env = f.env(false)) }
    private val offPhone get() = f.phone.copy(on = false)
    @Test fun phoneNoAccess() = snap("routines_v2_phone_no_access", false, content = page(f.phone, runs = false, access = false))
    @Test @Config(qualifiers = "+nl") fun phoneNoAccessNl() = snap("routines_v2_phone_no_access_nl", false, content = page(f.phone, runs = false, access = false))
    @Test fun phoneNoAccessTurnedOn() = screen("routines_v2_phone_no_access_ask", io.github.excusemi.pulsesquared.ui.routine.ROUTINE_ON_TAG, content = page(offPhone, runs = false, access = false))
    // A routine on an incoming call while Android does not allow the calls: the row that asks, and why it asks.
    private val calls get() = f.calls()
    private fun callsPage(on: Boolean = true, asked: () -> Unit = {}) = page(calls.copy(on = on), runs = false, callsAsk = true, asked = asked)
    @Test fun calls() = snapBoth("routines_v2_calls", content = callsPage())
    @Test @Config(qualifiers = "+nl") fun callsNl() = snap("routines_v2_calls_nl", false, content = callsPage())
    @Test @Config(qualifiers = "+de") fun callsDe() = snap("routines_v2_calls_de", false, content = callsPage())
    @Test fun callsAsk() = screen("routines_v2_calls_ask", io.github.excusemi.pulsesquared.ui.routine.ROUTINE_CALLS_TAG, content = callsPage())
    @Test @Config(qualifiers = "+nl") fun callsAskNl() = screen("routines_v2_calls_ask_nl", io.github.excusemi.pulsesquared.ui.routine.ROUTINE_ON_TAG, content = callsPage(on = false))
    @Test fun callsAreAskedOnlyAfterTheExplanation() {
        var asked = 0
        composeRule.setContent { androidx.compose.foundation.layout.Column { callsPage { asked++ }() } }
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routine.ROUTINE_CALLS_TAG).performClick()
        org.junit.Assert.assertEquals(0, asked)
        composeRule.onNodeWithText("Allow").performClick()
        org.junit.Assert.assertEquals(1, asked)
    }
    // Allowed, for chosen people; and whose calls.
    private val who get() = io.github.excusemi.pulsesquared.notifications.AppFilter(people = listOf("Ann", "Bob"), never = listOf("+32 400"))
    @Test fun callsAllowed() = snapBoth("routines_v2_calls_allowed", content = page(f.calls(who), runs = false))
    @Test @Config(qualifiers = "+nl") fun callsAllowedNl() = snap("routines_v2_calls_allowed_nl", false, content = page(f.calls(who), runs = false))
    @Test @Config(qualifiers = "+de") fun callsAllowedDe() = snap("routines_v2_calls_allowed_de", false, content = page(f.calls(who), runs = false))
    private fun callers() = @androidx.compose.runtime.Composable { io.github.excusemi.pulsesquared.ui.routine.CallersContent(who, {}) {} }
    @Test fun callsWho() = snap("routines_v2_calls_who", false, content = callers())
    @Test @Config(qualifiers = "+nl") fun callsWhoNl() = snap("routines_v2_calls_who_nl", false, content = callers())
    @Test @Config(qualifiers = "+de") fun callsWhoDe() = snap("routines_v2_calls_who_de", false, content = callers())
    // The phone app picked for its notifications: calls have their own start.
    private val phoneApp get() = f.phone.copy(trigger = f.phone.trigger.with(io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines.APPS,
        io.github.excusemi.pulsesquared.routine.model.Arg.Refs(listOf(f.dialer))))
    @Test fun phoneAppPicked() = snapBoth("routines_v2_phone_app", content = page(phoneApp, runs = false))
    @Test @Config(qualifiers = "+nl") fun phoneAppPickedNl() = snap("routines_v2_phone_app_nl", false, content = page(phoneApp, runs = false))
    @Test @Config(qualifiers = "+de") fun phoneAppPickedDe() = snap("routines_v2_phone_app_de", false, content = page(phoneApp, runs = false))
    @Test fun newRoutineDark() = screen("routines_v2_new", io.github.excusemi.pulsesquared.ui.routine.ROUTINES_NEW_TAG, dark = true, content = list())
    @Test @Config(qualifiers = "+de") fun newRoutineDe() = screen("routines_v2_new_de", io.github.excusemi.pulsesquared.ui.routine.ROUTINES_NEW_TAG, content = list())
    @Test fun noCallsRowOnNotifications() {
        composeRule.setContent { page(f.phone, runs = false, callsAsk = true)() }
        composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routine.ROUTINE_CALLS_TAG).assertDoesNotExist()
    }
    @Test fun routinesPageNoAccess() = snap("routines_v2_list_no_access", false, content = listNoAccess())
    // At night: what waits for the morning, in plain words.
    private fun listPaused() = @androidx.compose.runtime.Composable { RoutinesContent(RoutinesUi(nextAlarm = nextAlarm, pausedForNight = true), rows = f.rows(now), env = f.env) }
    @Test fun routinesPagePaused() = snap("routines_v2_list_paused", false, content = listPaused())
    @Test @Config(qualifiers = "+nl") fun routinesPagePausedNl() = snap("routines_v2_list_paused_nl", false, content = listPaused())
    @Test fun unfinishedRoutine() = snap("routines_v2_unfinished", false, content = page(f.newCalendar, runs = false))
    @Test @Config(qualifiers = "+nl") fun unfinishedRoutineNl() = snap("routines_v2_unfinished_nl", false, content = page(f.newCalendar, runs = false))
    // Sleep detection off under a "not while asleep" condition: what that means, and a button that turns it on.
    private fun sleepOff() = @androidx.compose.runtime.Composable {
        val env = f.env(sourcesOff = setOf(io.github.excusemi.pulsesquared.phoneevents.PhoneSource.SLEEP))
        androidx.compose.runtime.CompositionLocalProvider(io.github.excusemi.pulsesquared.conditions.LocalWhenLinks provides io.github.excusemi.pulsesquared.conditions.WhenLinks(phoneEvents = {})) {
            RoutinePageContent(RoutinePageUi(f.calendar, RoutineHealth.of(f.calendar, env.catalog, env.refs), now = now), env)
        }
    }
    // Every source the app does not follow yet, under a condition and under a start: said of the app, not of the phone.
    private fun notFollowed() = @androidx.compose.runtime.Composable {
        val env = f.env(sourcesOff = io.github.excusemi.pulsesquared.phoneevents.PhoneSource.entries.toSet())
        androidx.compose.runtime.CompositionLocalProvider(io.github.excusemi.pulsesquared.conditions.LocalWhenLinks provides io.github.excusemi.pulsesquared.conditions.WhenLinks(phoneEvents = {})) {
            androidx.compose.foundation.layout.Column {
                for (s in io.github.excusemi.pulsesquared.phoneevents.PhoneSource.entries.filter { it != io.github.excusemi.pulsesquared.phoneevents.PhoneSource.CHARGING })
                    io.github.excusemi.pulsesquared.ui.routine.SourceOffRow(s, env, start = s == io.github.excusemi.pulsesquared.phoneevents.PhoneSource.HOME, "off:$s")
            }
        }
    }
    @Test fun sourcesNotFollowed() = screen("routines_v2_not_followed", content = notFollowed())
    @Test @Config(qualifiers = "+nl") fun sourcesNotFollowedNl() = screen("routines_v2_not_followed_nl", dark = true, content = notFollowed())
    @Test @Config(qualifiers = "+de-w360dp", fontScale = 1.5f) fun sourcesNotFollowedDe() = screen("routines_v2_not_followed_de", content = notFollowed())
    private val toSleepRow = { composeRule.onNodeWithTag(io.github.excusemi.pulsesquared.ui.routine.ROUTINE_SOURCE_OFF_TAG + 0).performScrollTo(); Unit }
    @Test fun sleepOffRow() = snap("routines_v2_sleep_off", false, before = toSleepRow, content = sleepOff())
    @Test @Config(qualifiers = "+nl") fun sleepOffRowNl() = snap("routines_v2_sleep_off_nl", false, before = toSleepRow, content = sleepOff())
}
