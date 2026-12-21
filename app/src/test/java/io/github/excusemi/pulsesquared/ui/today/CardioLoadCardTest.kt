package io.github.excusemi.pulsesquared.ui.today

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import io.github.excusemi.pulsesquared.history.DayRow
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.stats.CardioLoadRow
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The cardio load row of Today's heart card: its status (one decimal, at most 9.9) and the watch's word, only with every value valid. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class CardioLoadCardTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val today = LocalDate.of(2026, 11, 29)
    private val full = DayRow(today.toString(), cardioRatio = 1.26f, cardioFeedback = 3, cardioStrain = 320, cardioTolerance = 290)

    private fun show(vararg days: DayRow) = rule.setContent { PulseSquaredTheme { androidx.compose.foundation.layout.Column { CardioLoadRow(days.toList(), today) } } }

    @Test fun aCompleteLoadShowsItsStatusAndWord() {
        show(full)
        rule.onNodeWithText("1.3").assertExists()
        rule.onNodeWithText("Productive").assertExists()
        rule.onNodeWithText("You are building up; your fitness should improve.").assertExists()
    }

    @Test fun noLoadAtAllIsOneLine() {
        show(full.copy(cardioRatio = 0f, cardioFeedback = 1, cardioStrain = 0, cardioTolerance = 0))
        rule.onNodeWithText("No cardio load: the watch counts only workouts recorded with heart rate, and there were too few lately.").assertExists()
        rule.onNodeWithText("Detraining").assertDoesNotExist()
        rule.onNodeWithText("0.0").assertDoesNotExist()
        rule.onNodeWithTag("today-cardio-loads").assertDoesNotExist()
        rule.onNodeWithText("You train less than usual; your fitness will start to drop.").assertDoesNotExist()
    }

    @Test fun noLoadOfAnEarlierDaySaysItsDate() {
        show(full.copy(date = today.minusDays(2).toString(), cardioRatio = 0f, cardioFeedback = 1, cardioStrain = 0, cardioTolerance = 0))
        rule.onNodeWithTag("today-cardio-date").assertExists()
        rule.onNodeWithText("Cardio load of", substring = true).assertExists()
        rule.onNodeWithText("No cardio load", substring = true).assertExists()
    }

    @Test fun noLoadOfTodayHasNoDate() {
        show(full.copy(cardioRatio = 0f, cardioFeedback = 1, cardioStrain = 0, cardioTolerance = 0))
        rule.onNodeWithTag("today-cardio-date").assertDoesNotExist()
    }

    @Test fun aZeroStrainWithToleranceKeepsTheWord() {
        show(full.copy(cardioRatio = 0f, cardioFeedback = 1, cardioStrain = 0, cardioTolerance = 3))
        rule.onNodeWithText("Detraining").assertExists()
        rule.onNodeWithTag("today-cardio-loads").assertExists()
    }

    @Test fun theChartsCarryNoWordWithoutLoad() {
        val none = full.copy(cardioRatio = 0f, cardioFeedback = 1, cardioStrain = 0, cardioTolerance = 0)
        assertEquals(null, io.github.excusemi.pulsesquared.ui.stats.cardioShownFeedback(none))
        assertEquals(3, io.github.excusemi.pulsesquared.ui.stats.cardioShownFeedback(full))
        assertEquals(null, io.github.excusemi.pulsesquared.ui.stats.cardioShownFeedback(null))
    }

    @Test fun theStatusStopsAt9Point9() {
        show(full.copy(cardioRatio = 9.99f, cardioFeedback = 4))
        rule.onNodeWithText("9.9").assertExists()
        rule.onNodeWithText("Overreaching").assertExists()
    }

    @Test fun aLoadWithAValueMissingIsNoRow() {
        show(full.copy(cardioFeedback = null), full.copy(date = today.minusDays(1).toString(), cardioStrain = null))
        rule.onNodeWithTag("today-cardio").assertDoesNotExist()
    }

    @Test fun theWordGoesOnTheNewestPointThatHasOne() {
        assertEquals(2, newestCardioPoint(listOf(1.1f, 1.2f, 1.3f, 1.4f, null), listOf(2, 3, 3, null, 4)))
        assertEquals(null, newestCardioPoint(listOf(1.1f, null), listOf(0, 3)))
        assertEquals(io.github.excusemi.pulsesquared.R.string.cardio_feedback_1, io.github.excusemi.pulsesquared.ui.stats.cardioWord(1))
        assertEquals(null, io.github.excusemi.pulsesquared.ui.stats.cardioWord(5))
    }

    @Test fun theTrendAndDetailShowTheWord() {
        val days = (0..6).map { b -> DayRow(today.minusDays(b.toLong()).toString(), cardioRatio = 1f + b * 0.1f, cardioFeedback = if (b == 0) 4 else 2) }
        rule.setContent { PulseSquaredTheme { HeartTrendCard(days, today, 7, initial = HeartTrend.CARDIO_LOAD) } }
        rule.onNodeWithTag("today-trend-cardio-chart").assertExists()
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Overreaching")).assertExists()
    }

    @Test fun theDetailDaysCarryTheWord() {
        val days = (0..6).map { b -> DayRow(today.minusDays(b.toLong()).toString(), cardioRatio = 1f + b * 0.1f, cardioFeedback = if (b == 0) 4 else 2) }
        rule.setContent { PulseSquaredTheme { io.github.excusemi.pulsesquared.ui.detail.MeasureDetailContent(io.github.excusemi.pulsesquared.ui.detail.Measure.CARDIO, days, emptyList(), today,
            initial = io.github.excusemi.pulsesquared.ui.detail.DetailPeriod.of(io.github.excusemi.pulsesquared.ui.detail.DetailRange.WEEK, today)) } }
        rule.onNodeWithTag("detail-word-$today", useUnmergedTree = true).assertExists()
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Overreaching")).assertExists()
    }
}
