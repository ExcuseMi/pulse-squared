package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
import io.github.excusemi.pulsesquared.providers.builtin.automations.BindingWords
import io.github.excusemi.pulsesquared.providers.builtin.automations.TriggerChoices
import io.github.excusemi.pulsesquared.providers.builtin.automations.TriggerStep
import io.github.excusemi.pulsesquared.providers.core.ActionRef
import io.github.excusemi.pulsesquared.providers.core.ActionStep
import io.github.excusemi.pulsesquared.providers.core.Binding
import io.github.excusemi.pulsesquared.providers.core.Trigger
import io.github.excusemi.pulsesquared.providers.core.TriggerKind
import io.github.excusemi.pulsesquared.providers.ui.ActionChoice
import io.github.excusemi.pulsesquared.providers.ui.BindingContent
import io.github.excusemi.pulsesquared.providers.ui.BindingUi
import io.github.excusemi.pulsesquared.providers.ui.TriggerPickerList
import io.github.excusemi.pulsesquared.sleepleft.SleepLeftNow
import io.github.excusemi.pulsesquared.sleepleft.SleepLeftTrigger
import io.github.excusemi.pulsesquared.suggestions.Suggestion
import io.github.excusemi.pulsesquared.suggestions.SuggestionRow
import io.github.excusemi.pulsesquared.ui.routines.NewRoutineContent
import io.github.excusemi.pulsesquared.ui.routines.SuggestionsUi
import io.github.excusemi.pulsesquared.ui.routines.suggestionTag
import io.github.excusemi.pulsesquared.ui.sleep.SleepContent
import io.github.excusemi.pulsesquared.ui.today.TodayContent
import io.github.excusemi.pulsesquared.ui.today.TodayUi
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Test
import org.robolectric.annotation.Config

/** Sleep left if going to bed now: the line on Today and on Sleep, the idea Time for bed, and a routine on its trigger. */
class SleepLeftScreenshotTest : ScreenshotTest() {
    private val day = LocalDate.of(2026, 12, 5)
    private val zone = ZoneId.of("Europe/Brussels")
    private val now = day.atTime(23, 5)
    private val alarm = SleepLeftNow(7 * 60 + 40, day.plusDays(1).atTime(7, 0).atZone(zone), true, day.atTime(20, 0).atZone(zone))
    private val usual = SleepLeftNow(8 * 60 + 10, day.plusDays(1).atTime(7, 30).atZone(zone), false, day.atTime(20, 0).atZone(zone))
    private val ui = TodayUi(steps = 8420, goal = 10000, distanceKm = 6.2f, kcal = 351, activeMin = 58, hrNow = 64, hrRest = 54, hrMin = 51, hrMax = 131,
        lastNight = NightRow(day.toString(), score = 74, fellAsleep = "${day.minusDays(1)}T23:20:00", wokeUp = "${day}T07:02:00", totalMin = 452))
    private val nights = (0L until 5L).map { b ->
        val d = day.minusDays(b)
        NightRow(d.toString(), score = 70 + b.toInt(), fellAsleep = "${d.minusDays(1)}T23:1${b}:00", wokeUp = "${d}T07:0${b}:00", totalMin = 440 - b.toInt() * 10)
    }

    private val today = @Composable { TodayContent(ui, today = day, now = now, bedNow = alarm) }
    private val sleep = @Composable { SleepContent(nights, day, bedNow = usual) }
    private val ideas = @Composable {
        NewRoutineContent(SuggestionsUi(listOf(SuggestionRow(Suggestion.TIME_FOR_BED, emptyList()), SuggestionRow(Suggestion.BATTERY_LOW, emptyList()))))
    }

    private val res get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
    private val message: ActionChoice by lazy {
        val p = AutomationsProvider.provider(AutomationsProvider.ResWords(res))
        ActionChoice.of(ActionRef(p, p.actions.first { it.id == AutomationsProvider.MESSAGE }))
    }
    private val routine = @Composable {
        val t = Trigger(TriggerKind.SLEEP_LEFT, "420")
        BindingContent(BindingUi(
            Binding("b1", t, listOf(ActionStep(message.key, mapOf("title" to str(io.github.excusemi.pulsesquared.R.string.sg_bed_note_title),
                "text" to str(io.github.excusemi.pulsesquared.R.string.sg_bed_note_text))))),
            BindingWords.of(res, t), TriggerChoices.of(res), listOf(message), listOf(message), fields = SleepLeftTrigger.FIELDS,
        ), onBack = {})
    }
    private val hours = @Composable {
        TriggerPickerList(io.github.excusemi.pulsesquared.providers.ui.TriggerPickUi(TriggerChoices.of(res)), Trigger(TriggerKind.SLEEP_LEFT, "420"), {}, step = TriggerStep.SLEEP_LEFT)
    }

    @Test fun todayLight() = snap("sleep_left_today", false, content = today)
    @Test fun todayDark() = snap("sleep_left_today", true, content = today)
    @Test @Config(qualifiers = "+nl") fun todayDutch() = snap("sleep_left_today_nl", false, content = today)
    @Test fun sleepLight() = snap("sleep_left_sleep", false, content = sleep)
    @Test @Config(qualifiers = "+nl") fun sleepDutch() = snap("sleep_left_sleep_nl", false, content = sleep)
    @Test fun ideasLight() = snap("sleep_left_ideas", false, before = { composeRule.onNodeWithTag(suggestionTag(Suggestion.TIME_FOR_BED)).performScrollTo(); Unit }, content = ideas)
    @Test @Config(qualifiers = "+nl") fun ideasDutch() = snap("sleep_left_ideas_nl", false, content = ideas)
    @Test fun routineLight() = snap("sleep_left_routine", false, content = routine)
    @Test fun routineDark() = snap("sleep_left_routine", true, content = routine)
    @Test @Config(qualifiers = "+nl") fun routineDutch() = snap("sleep_left_routine_nl", false, content = routine)
    @Test fun hoursLight() = snap("sleep_left_trigger_hours", false, content = hours)
}
