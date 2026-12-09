package io.github.excusemi.pulsesquared.providers.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import io.github.excusemi.pulsesquared.conditions.Condition
import io.github.excusemi.pulsesquared.conditions.Evaluation
import io.github.excusemi.pulsesquared.conditions.Mode
import io.github.excusemi.pulsesquared.conditions.Reason
import io.github.excusemi.pulsesquared.conditions.ReasonKind
import io.github.excusemi.pulsesquared.conditions.WhenChoice
import io.github.excusemi.pulsesquared.conditions.WhenContent
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.conditions.WhenUi
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarInfo
import io.github.excusemi.pulsesquared.plugin.jsruntime.CalendarSource
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarRemindersUi
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarSetup
import io.github.excusemi.pulsesquared.providers.builtin.calendar.CalendarSetupContent
import io.github.excusemi.pulsesquared.providers.builtin.calendar.RemindOn
import io.github.excusemi.pulsesquared.providers.builtin.calendar.ReminderStore
import io.github.excusemi.pulsesquared.providers.core.FieldSpec
import io.github.excusemi.pulsesquared.providers.core.FieldType
import io.github.excusemi.pulsesquared.providers.core.Layer
import io.github.excusemi.pulsesquared.providers.core.Outcome
import io.github.excusemi.pulsesquared.providers.core.SourceSetup
import io.github.excusemi.pulsesquared.screenshots.ScreenshotTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Watch tab > Notifications > Sources: the phone, the calendars with their state and last outcome; only the phone
 * (what else can send); a calendar's source page with Same on all watches (two watches) and its recent outcomes; a
 * plugin-like urgent source drawn from its declared fields.
 */
class SourcesScreenshotTest : ScreenshotTest() {
    private val t0 = 1_764_684_000_000L
    private val shared = listOf(
        CalendarInfo("phone:1", "Personal", CalendarSource.PHONE), CalendarInfo("phone:2", "Work", CalendarSource.PHONE, work = true),
        CalendarInfo("link:a", "Family", CalendarSource.LINK), CalendarInfo("link:bins", "Afval", CalendarSource.LINK),
        // A plugin's calendar (data role), marked with the plugin's name.
        CalendarInfo("js:rota.shifts", "Shifts", CalendarSource.PLUGIN, plugin = "Rota"),
    )
    private val workOutcomes = listOf(
        Outcome(t0, "W1", Layer.SKIP_WORD, "skip word"), Outcome(t0 + 60_000, "W1", Layer.WAITING, "off: driving"),
        Outcome(t0 + 600_000, "W1", Layer.SENT_WATCH, "on: not asleep"), Outcome(t0 + 3_600_000, "W1", Layer.WATCH_AWAY, "the watch is not connected"),
        Outcome(t0 + 3_900_000, "W1", Layer.SENT_PHONE, "on"), Outcome(t0 + 4_000_000, "W1", Layer.SENT_WATCH, "on"),
    )
    private val cal = CalendarRemindersUi(shared, mapOf(
        "phone:1" to CalendarSetup(on = true, leads = listOf(10)),
        "phone:2" to CalendarSetup(on = true, leads = listOf(60), skipTitles = "lunch, standup", allDay = false, remindOn = RemindOn.BOTH),
        "link:bins" to ReminderStore.BIN_DAY_SETUP.copy(eveningMinutes = 19 * 60 + 30),
    ), watchCount = 2, perWatch = setOf("link:bins"), outcomes = mapOf("phone:2" to workOutcomes, "phone:1" to listOf(Outcome(t0, "W1", Layer.SENT_WATCH, "on"))))

    private val calWhen = WhenUi(WhenFeature.CALENDAR_REMINDERS, WhenChoice(on = true, preset = "awake"), connected = true,
        now = Evaluation(true, Reason(ReasonKind.MET, listOf(Condition.Asleep(Mode.NOT_WHEN)))))

    private val list = @Composable { SourcesContent(SourcesUi(cal)) }
    private val page = @Composable { CalendarSetupContent(cal, shared[1]) { _, note -> WhenContent(calWhen, gateNote = note) } }

    private val urgentSpec = io.github.excusemi.pulsesquared.providers.core.SourceSpec("ci", "CI failed", "A build of yours failed", urgent = true,
        fields = listOf(FieldSpec("repos", "Repositories", description = "Comma separated"), FieldSpec("drafts", "Include drafts", FieldType.SWITCH, "false"),
            FieldSpec("level", "Level", FieldType.CHOICE, "all", choices = listOf("all" to "All", "mine" to "Mine only"))))
    private val urgent = @Composable {
        val s = SourceSetup.defaults(urgentSpec, true)
        SourcePage(SourcePageUi(urgentSpec.name, s, urgent = true), onAbout = urgentSpec.description,
            whenCard = { note -> WhenContent(WhenUi(WhenFeature.SOURCE, WhenChoice(on = true, preset = "always"), connected = true), gateNote = note) },
            providerRows = FieldRows(urgentSpec.fields, s.fields) { _, _ -> })
    }

    @Test fun sourcesLight() = snap("sources", false, content = list)
    @Test fun sourcesDark() = snap("sources", true, content = list)
    @Test @Config(qualifiers = "+nl") fun sourcesDutchLight() = snap("sources_nl", false, content = list)
    @Test fun sourcesOnlyPhoneLight() = snap("sources_only_phone", false) { SourcesContent(SourcesUi()) }
    @Test fun sourceLight() = snap("source_calendar", false, content = page)
    @Test fun sourceDark() = snap("source_calendar", true, content = page)
    @Test @Config(qualifiers = "+nl") fun sourceDutchLight() = snap("source_calendar_nl", false, content = page)
    @Test @Config(qualifiers = "+nl") fun sourceDutchDark() = snap("source_calendar_nl", true, content = page)
    @Test fun urgentLight() = snap("source_urgent", false, content = urgent)
    @Test fun urgentDark() = snap("source_urgent", true, content = urgent)

    @Test fun onlyThePhoneSaysWhatElseCanSend() {
        composeRule.setContent { SourcesContent(SourcesUi()) }
        composeRule.onNodeWithTag(EMPTY_TAG).assertExists()
        composeRule.onNodeWithTag(PHONE_TAG).assertExists()
    }

    @Test fun calendarsHideTheEmptyNote() {
        composeRule.setContent { SourcesContent(SourcesUi(cal)) }
        composeRule.onNodeWithTag(EMPTY_TAG).assertDoesNotExist()
    }

    @Test fun sameOnAllWatchesOnlyWithSeveralWatchesAndOneLastLine() {
        composeRule.setContent { CalendarSetupContent(cal, shared[1]) }
        composeRule.onNodeWithTag(SAME_TAG).assertExists()
        assertEquals(1, composeRule.onAllNodesWithTag(RECENT_TAG, useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun oneWatchHasNoSameOnAllWatches() {
        composeRule.setContent { CalendarSetupContent(cal.copy(watchCount = 1), shared[1]) }
        composeRule.onNodeWithTag(SAME_TAG).assertDoesNotExist()
    }

    @Test fun anUrgentSourceSaysSo() {
        composeRule.setContent { urgent() }
        composeRule.onNodeWithTag(URGENT_TAG).assertExists()
    }
}
