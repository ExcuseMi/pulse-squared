package io.github.excusemi.pulsesquared.ui.plugins

import io.github.excusemi.pulsesquared.plugin.api.PluginCard
import io.github.excusemi.pulsesquared.plugin.api.UiBlock
import io.github.excusemi.pulsesquared.ui.today.TodayModel
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.util.Locale

/** A plugin's blocks in the app: the order of the cards on Today, the grouping of buttons, the chart's x-axis. */
class PluginBlocksTest {
    private val text = listOf(UiBlock.Text("x"))

    @Test fun theCardsOnTodayAreSortedByNameAndAnEmptyOneIsLeftOut() {
        val cards = TodayModel.pluginCards(
            listOf(
                "jsruntime" to listOf(PluginCard("stress", "Stress", text), PluginCard("empty", "Aaa", emptyList()), PluginCard("game", "lap timer", text)),
                "other" to listOf(PluginCard("o", "Mood", text)),
            ),
        )
        assertEquals(listOf("jsruntime/game", "other/o", "jsruntime/stress"), cards.map { "${it.plugin}/${it.card.id}" })
    }

    @Test fun buttonsThatFollowEachOtherAreOneGroup() {
        val a = UiBlock.Button("a", "A"); val b = UiBlock.Button("b", "B"); val c = UiBlock.Button("c", "C")
        assertEquals(listOf(listOf(text[0]), listOf(a, b), listOf(text[0]), listOf(c)), blockGroups(listOf(text[0], a, b, text[0], c)))
    }

    @Test fun theChartsAxisNamesTimesDatesOrNumbers() {
        val utc = ZoneId.of("UTC")
        fun times(n: Int, stepMs: Long) = (0 until n).map { UiBlock.Chart.Point(1_763_942_400_000.0 + it * stepMs, true, 1.0) }
        // 2026-11-24 00:00 UTC, a point every 3 hours: five labels over the nine points, times.
        assertEquals(listOf("00:00", null, "06:00", null, "12:00", null, "18:00", null, "00:00"), PluginBlockText.xLabels(times(9, 3 * 3_600_000L), utc, Locale.ENGLISH, true))
        assertEquals("6:00 AM", PluginBlockText.xLabels(times(9, 3 * 3_600_000L), utc, Locale.ENGLISH, false)[2])
        // A point a day: dates, in the locale's words.
        assertEquals(listOf("24 Nov", "25 Nov", "26 Nov"), PluginBlockText.xLabels(times(3, 86_400_000L), utc, Locale.ENGLISH, true))
        assertEquals("24 nov", PluginBlockText.xLabels(times(3, 86_400_000L), utc, Locale.forLanguageTag("nl"), true)[0]!!.removeSuffix("."))
        // Points with x: the numbers.
        assertEquals(listOf("1", "2.5"), PluginBlockText.xLabels(listOf(UiBlock.Chart.Point(1.0, false, 1.0), UiBlock.Chart.Point(2.5, false, 1.0)), utc, Locale.ENGLISH, true))
        assertEquals("2,5", PluginBlockText.number(2.5, Locale.forLanguageTag("nl")))
    }
}
