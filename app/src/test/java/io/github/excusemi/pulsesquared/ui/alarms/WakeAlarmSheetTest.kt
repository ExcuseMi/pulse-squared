package io.github.excusemi.pulsesquared.ui.alarms

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.wakeup.OneOff
import io.github.excusemi.pulsesquared.wakeup.WakeAlarm
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The alarm sheet keeps each change by itself (no Done), once after a pause; Delete alarm closes it with an Undo. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class WakeAlarmSheetTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val work = WakeAlarm("wake-1", "Work", time = LocalTime.of(7, 0), days = WakeAlarm.WORK_DAYS)
    private val other = WakeAlarm("wake-2", time = LocalTime.of(8, 0))
    private val day = OneOff(LocalDate.of(2026, 12, 8), "wake-1", LocalTime.of(6, 0))
    private val ui = AlarmsUi(listOf(other, work), oneOffs = listOf(day), today = LocalDate.of(2026, 12, 5))
    private fun str(id: Int) = rule.activity.getString(id)

    private val saved = mutableListOf<WakeAlarm>()
    private var deleted: String? = null
    private var restored: Triple<WakeAlarm, Int, List<OneOff>>? = null
    private val added = mutableListOf<WakeAlarm>()
    private var first: java.time.ZonedDateTime? = null

    private fun open(alarm: WakeAlarm = work, list: AlarmsUi = ui) {
        rule.setContent {
            PulseSquaredTheme(darkTheme = false) {
                AlarmsContent(list, AlarmsEvents(onSave = { saved += it }, onAdd = { added += it; first }, onDelete = { deleted = it },
                    onRestore = { a, i, d -> restored = Triple(a, i, d) }), editing = alarm)
            }
        }
        rule.waitForIdle()
    }

    @Test fun eachChangeIsKeptAfterAPauseWithoutDone() {
        open()
        rule.onNodeWithText("Done").assertDoesNotExist()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText(str(R.string.wakeup_awake_check)).performScrollTo().performClick()
        rule.mainClock.advanceTimeBy(SAVE_PAUSE_MS / 2)
        assertEquals(0, saved.size)
        rule.mainClock.autoAdvance = true
        rule.waitUntil(5_000) { saved.isNotEmpty() }
        assertEquals(listOf(work.copy(awakeCheck = !work.awakeCheck)), saved)
    }

    /** "Also when you're already up" waits in a named group, closed until tapped; inside it works as before. The name is open. */
    @Test fun rarelyChangedRowsWaitInAClosedGroup() {
        open()
        rule.onNodeWithText(str(R.string.wakeup_also_when_up)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.wakealarm_name)).assertExists()
        rule.onNodeWithTag(WAKEALARM_GROUP_UP_TAG).performScrollTo().performClick()
        rule.onNodeWithText(str(R.string.wakeup_also_when_up)).performScrollTo().performClick()
        rule.waitUntil(5_000) { saved.isNotEmpty() }
        assertEquals(listOf(work.copy(alsoWhenUp = true)), saved)
    }

    /** Calendars and Never before only for an appointment alarm, in their own closed group. */
    @Test fun appointmentDetailsWaitInAClosedGroup() {
        val appt = work.copy(appointment = io.github.excusemi.pulsesquared.wakeup.FirstAppointment(45))
        open(appt, ui.copy(alarms = listOf(other, appt)))
        rule.onNodeWithText(str(R.string.wakealarm_earliest)).assertDoesNotExist()
        rule.onNodeWithTag(WAKEALARM_GROUP_CALENDARS_TAG).performScrollTo().performClick()
        rule.onNodeWithText(str(R.string.wakealarm_earliest)).assertExists()
        rule.onNodeWithText(str(R.string.wakealarm_calendars)).assertExists()
    }

    /** The first line says what the alarm does, from its settings. */
    @Test fun theSummarySaysWhatItDoes() {
        val appt = work.copy(time = LocalTime.of(8, 0), appointment = io.github.excusemi.pulsesquared.wakeup.FirstAppointment(45),
            free = io.github.excusemi.pulsesquared.smartalarm.FreeRule(io.github.excusemi.pulsesquared.smartalarm.Mode.OTHER, 9 * 60))
        open(appt, ui.copy(alarms = listOf(other, appt)))
        rule.onNodeWithTag(WAKEALARM_SUMMARY_TAG).assertTextEquals(
            "Wakes you 45 min before your first appointment on workdays, but never before 6:00 AM (8:00 AM on a day without one), at 9:00 AM on days off.")
    }

    /** "One-off" under Days opens the one-off days over the sheet. */
    @Test fun onceOpensTheOneOffDays() {
        open()
        rule.onNodeWithTag(WAKEALARM_ONCE_TAG).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.wakeup_once_add)).assertExists()
    }

    @Test fun deleteClosesTheSheetAndUndoPutsItBack() {
        open()
        rule.onNodeWithTag(WAKEALARM_DELETE_TAG).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("wake-1", deleted)
        rule.onNodeWithTag(WAKEALARM_DELETE_TAG).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.sg_undo)).performClick()
        rule.waitForIdle()
        assertEquals(Triple(work, 1, listOf(day)), restored)
        assertEquals(0, saved.size)
    }

    /** A new alarm is kept only by Save: changes and a wait keep nothing, Cancel leaves without an alarm. */
    @Test fun leavingTheNewFormCreatesNothing() {
        open(WakeAlarm("wake-9"))
        rule.onNodeWithTag(WAKEALARM_DELETE_TAG).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.wakeup_awake_check)).performScrollTo().performClick()
        rule.mainClock.advanceTimeBy(SAVE_PAUSE_MS * 3)
        rule.onNodeWithTag(WAKEALARM_CANCEL_TAG).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(WAKEALARM_SAVE_TAG).assertDoesNotExist()
        assertEquals(0, saved.size)
        assertEquals(0, added.size)
    }

    @Test fun saveKeepsTheNewAlarmOnce() {
        val fresh = WakeAlarm("wake-9", "Opstaan")
        open(fresh)
        rule.onNodeWithText(str(R.string.wakeup_awake_check)).performScrollTo().performClick()
        rule.onNodeWithTag(WAKEALARM_SAVE_TAG).performClick()
        rule.waitForIdle()
        assertEquals(listOf(fresh.copy(awakeCheck = true)), added)
        assertEquals(0, saved.size)
    }

    /** A new alarm rings every day, days off too, until the person picks otherwise. */
    @Test fun aNewAlarmRingsEveryDay() {
        rule.setContent { PulseSquaredTheme(darkTheme = false) { AlarmsContent(ui, AlarmsEvents(onAdd = { added += it; null })) } }
        rule.onNodeWithTag("wakealarm-add").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(WAKEALARM_SAVE_TAG).performClick()
        rule.waitForIdle()
        assertEquals(listOf(WakeAlarm.EVERY_DAY to io.github.excusemi.pulsesquared.smartalarm.Mode.SAME), added.map { it.days to it.free.mode })
    }

    /** A new alarm that now wakes you first says so in one line. */
    @Test fun theSaveSaysWhichAlarmWakesYouFirst() {
        first = java.time.ZonedDateTime.of(2026, 12, 6, 6, 30, 0, 0, java.time.ZoneId.of("Europe/Brussels"))
        open(WakeAlarm("wake-9", "Opstaan", time = LocalTime.of(6, 30)))
        rule.onNodeWithTag(WAKEALARM_SAVE_TAG).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Tomorrow you wake at 6:30 AM by Opstaan").assertExists()
    }

    @Test fun wakesFirstOnlyWhenEarlierThanTheOthers() {
        val z = java.time.ZoneId.of("Europe/Brussels")
        fun at(h: Int) = java.time.ZonedDateTime.of(2026, 12, 9, h, 0, 0, 0, z)
        val before = mapOf("wake-1" to at(8))
        assertEquals(at(7), wakesFirst(before, before + ("wake-2" to at(7)), "wake-2"))
        assertNull(wakesFirst(before, before + ("wake-2" to at(9)), "wake-2"))
        assertNull(wakesFirst(emptyMap(), mapOf("wake-2" to at(7)), "wake-2"))
        assertNull(wakesFirst(before, before, "wake-2"))
    }

    /** The next wake-up in the open sheet follows the page: a one-off day, a holiday, a calendar read again. */
    @Test fun theNextWakeUpFollowsThePage() {
        val zone = java.time.ZoneId.of("Europe/Brussels")
        val now = LocalDate.of(2026, 12, 7).atTime(12, 0).atZone(zone)
        val appt = work.copy(appointment = io.github.excusemi.pulsesquared.wakeup.FirstAppointment(60),
            free = io.github.excusemi.pulsesquared.smartalarm.FreeRule(io.github.excusemi.pulsesquared.smartalarm.Mode.OFF))
        var page by androidx.compose.runtime.mutableStateOf(ui.copy(alarms = listOf(appt), oneOffs = emptyList(), now = now.toLocalDateTime()))
        var meetings = emptyList<io.github.excusemi.pulsesquared.wakeup.Appointment>()
        rule.setContent {
            PulseSquaredTheme(darkTheme = false) {
                AlarmsContent(page, AlarmsEvents(nextOf = { a ->
                    io.github.excusemi.pulsesquared.wakeup.WakePlanner.nextOf(now, listOf(a), page.oneOffs, page.free, meetings)[a.id]?.at
                }), editing = appt)
            }
        }
        fun says(day: String, time: String) {
            rule.waitForIdle()
            val text = rule.onNodeWithTag("wakealarm-says").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString()
            org.junit.Assert.assertTrue(text, day in text && time in text)
        }
        says("Tue", "7:00")
        page = page.copy(oneOffs = listOf(OneOff(LocalDate.of(2026, 12, 8), appt.id, null)))
        says("Wed", "7:00")
        page = page.copy(free = io.github.excusemi.pulsesquared.smartalarm.FreeDays(holiday =
            io.github.excusemi.pulsesquared.notifications.Holiday(LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 9))))
        says("Thu", "7:00")
        // The page reads again each minute; the calendar has a new appointment by then.
        meetings = listOf(io.github.excusemi.pulsesquared.wakeup.Appointment("phone:1", LocalDate.of(2026, 12, 10).atTime(9, 30).atZone(zone).toInstant()))
        page = page.copy(now = page.now.plusMinutes(1))
        says("Thu", "8:30")
    }

    /** The page's line names no one-off day of an alarm that is off, and does not count it. */
    @Test fun theOneOffLineLeavesOutAnAlarmThatIsOff() {
        val later = OneOff(LocalDate.of(2026, 12, 10), "wake-2", LocalTime.of(9, 0))
        var page by androidx.compose.runtime.mutableStateOf(ui.copy(oneOffs = listOf(day, later), shownOneOffs = listOf(day, later)))
        rule.setContent { PulseSquaredTheme(darkTheme = false) { AlarmsContent(page) } }
        rule.onNodeWithText("Tue, Dec 8: 6:00 AM", substring = true).assertExists()
        page = page.copy(alarms = listOf(other, work.copy(on = false)))
        rule.onNodeWithText("Thu, Dec 10: 9:00 AM").assertExists()
        page = page.copy(alarms = listOf(other.copy(on = false), work.copy(on = false)))
        rule.onNodeWithText(str(R.string.wakealarm_oneoffs_none)).assertExists()
        // A day for all alarms stays.
        page = page.copy(shownOneOffs = listOf(day.copy(alarmId = null)))
        rule.onNodeWithText("Tue, Dec 8: 6:00 AM").assertExists()
    }
}
