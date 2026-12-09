package io.github.excusemi.pulsesquared.screenshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.excusemi.pulsesquared.insights.Drag
import io.github.excusemi.pulsesquared.insights.HrSource
import io.github.excusemi.pulsesquared.insights.ReadinessResult
import io.github.excusemi.pulsesquared.insights.WeekInsight
import io.github.excusemi.pulsesquared.ui.settings.InsightsSettingsContent
import io.github.excusemi.pulsesquared.ui.today.InsightCardsContent
import io.github.excusemi.pulsesquared.ui.today.ReadinessCard
import java.time.DayOfWeek
import org.junit.Test

/** The top of Today: readiness and the week's insights; readiness with too little history; and the two switches. */
class InsightCardsScreenshotTest : ScreenshotTest() {
    private val score = ReadinessResult.Score(78, 446, 450, 1, HrSource.NIGHT, 12)
    private val low = ReadinessResult.Score(52, 352, 450, 6, HrSource.NIGHT, 48, Drag.AWAKE)
    private val week = listOf(WeekInsight.Sleep(-40, listOf(DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY)), WeekInsight.Steps(1400, 6200))

    @Composable
    private fun Cards() = Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        InsightCardsContent(score, week)
        ReadinessCard(low)
        ReadinessCard(ReadinessResult.NotEnough(430, 3, 5))
        InsightCardsContent(null, emptyList())
        InsightsSettingsContent(readiness = io.github.excusemi.pulsesquared.notifications.BuzzPattern.NORMAL, weekly = io.github.excusemi.pulsesquared.notifications.BuzzPattern.NONE)
    }

    @Test fun cardsLight() = snap("insight_cards", false) { Cards() }
    @Test fun cardsDark() = snap("insight_cards", true) { Cards() }

    private val day = java.time.LocalDate.of(2026, 11, 30)
    private val todayUi = io.github.excusemi.pulsesquared.ui.today.TodayModel.of(io.github.excusemi.pulsesquared.ui.health.HealthState(), 83, emptyList(), null,
        (0 until 14).map { b -> io.github.excusemi.pulsesquared.history.DayRow(day.minusDays(b.toLong()).toString(), steps = 4000 + (b * 1373) % 7000, hrRest = 52 + b % 6) },
        day.atTime(7, 30))

    // Today: no readiness card (its verdict is in the last night tile); the week's insight under More, opened.
    @Composable private fun Today() = io.github.excusemi.pulsesquared.ui.today.TodayContent(todayUi, today = day,
        readiness = { io.github.excusemi.pulsesquared.ui.sleep.ReadinessLoad.Done(score) }, weekInsight = { io.github.excusemi.pulsesquared.ui.today.WeekCard(week) })
    private val toMore = {
        composeRule.onNodeWithTag("today-more").performScrollTo()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("today-week").performScrollTo()
        Unit
    }

    @Test fun todayLight() = snap("insight_today", false, before = toMore) { Today() }
    @Test fun todayDark() = snap("insight_today", true, before = toMore) { Today() }
}
