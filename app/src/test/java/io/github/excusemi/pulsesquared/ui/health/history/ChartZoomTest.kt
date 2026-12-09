package io.github.excusemi.pulsesquared.ui.health.history

import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shared time zoom of the charts: the shown window, its limits, reset, and labels that follow the span. */
class ChartZoomTest {
    private val eps = 1e-4f

    @Test fun zoomKeepsTheFocusInPlace() {
        val w = ChartWindow.ALL.zoom(2f, 0.5f, 0.01f)
        assertEquals(0.25f, w.start, eps)
        assertEquals(0.75f, w.end, eps)
        assertTrue(w.zoomed)
        // Zoomed at the right edge: the right edge stays.
        val r = ChartWindow.ALL.zoom(4f, 1f, 0.01f)
        assertEquals(0.75f, r.start, eps)
        assertEquals(1f, r.end, eps)
    }

    @Test fun neverOutPastTheWhole() {
        val w = ChartWindow(0.4f, 0.6f).zoom(0.1f, 0.5f, 0.01f)
        assertEquals(ChartWindow.ALL, w)
        assertFalse(w.zoomed)
    }

    @Test fun neverInPastTheLeastSpan() {
        var w = ChartWindow.ALL
        repeat(20) { w = w.zoom(3f, 0.3f, 0.05f) }
        assertEquals(0.05f, w.span, eps)
        assertTrue(w.start >= 0f && w.end <= 1f)
    }

    @Test fun panStaysInsideTheWhole() {
        val w = ChartWindow(0.2f, 0.4f)
        // A drag to the right shows earlier times, at most the start.
        assertEquals(0f, w.pan(5f).start, eps)
        assertEquals(0.2f, w.pan(5f).end, eps)
        assertEquals(1f, w.pan(-100f).end, eps)
        assertEquals(0.2f, w.pan(-100f).span, eps)
        // Half the shown width to the left moves it by half its span.
        assertEquals(0.3f, w.pan(-0.5f).start, eps)
    }

    @Test fun resetShowsAll() {
        val s = ChartZoomState(0.05f)
        s.zoom(4f, 0.5f)
        assertTrue(s.zoomed)
        s.pan(0.3f)
        s.reset()
        assertFalse(s.zoomed)
        assertEquals(ChartWindow.ALL, s.window)
    }

    @Test fun leastSpanIsSlotsOrAnHour() {
        // A week in 240 slots: six slots are about four hours, more than an hour.
        assertEquals(6f / 240, ChartWindow.minSpan(240, 7 * 24 * HOUR_MS), eps)
        // A day in 1440 one-minute slots: the hour wins.
        assertEquals(1f / 24, ChartWindow.minSpan(1440, 24 * HOUR_MS), eps)
        // Too few slots to zoom at all.
        assertEquals(1f, ChartWindow.minSpan(4, 4 * HOUR_MS), eps)
    }

    @Test fun shownSlots() {
        assertEquals(0..239, ChartWindow.ALL.slots(240))
        assertEquals(60..119, ChartWindow(0.25f, 0.5f).slots(240))
        // Never fewer than two slots for a line.
        assertEquals(2, ChartWindow(0.999f, 1f).slots(10).count())
        assertEquals(2, ChartWindow(0f, 0.001f).slots(10).count())
    }

    @Test fun labelGranularityFollowsTheSpan() {
        assertEquals(ChartTimeUnit.DAY, ChartTimeAxis.step(7 * 24 * HOUR_MS).unit)
        assertEquals(2, ChartTimeAxis.step(7 * 24 * HOUR_MS).every)
        assertEquals(ChartTimeStep(ChartTimeUnit.HOUR, 12), ChartTimeAxis.step(48 * HOUR_MS))
        assertEquals(ChartTimeStep(ChartTimeUnit.HOUR, 6), ChartTimeAxis.step(24 * HOUR_MS))
        assertEquals(ChartTimeStep(ChartTimeUnit.HOUR, 3), ChartTimeAxis.step(8 * HOUR_MS))
        assertEquals(ChartTimeStep(ChartTimeUnit.HOUR, 2), ChartTimeAxis.step(4 * HOUR_MS))
        assertEquals(ChartTimeStep(ChartTimeUnit.HOUR, 1), ChartTimeAxis.step(3 * HOUR_MS))
        assertEquals(ChartTimeStep(ChartTimeUnit.MINUTE, 30), ChartTimeAxis.step(90 * 60_000L))
        assertEquals(ChartTimeStep(ChartTimeUnit.MINUTE, 15), ChartTimeAxis.step(HOUR_MS))
    }

    @Test fun ticksFallOnWholeHoursAndQuarters() {
        val utc = ZoneOffset.UTC
        // 2026-11-27 10:10 to 11:10 UTC: quarters from 10:15.
        val from = Instant.parse("2026-11-27T10:10:00Z").toEpochMilli()
        val ticks = ChartTimeAxis.ticks(from, from + HOUR_MS, utc)
        assertEquals(listOf("10:15", "10:30", "10:45", "11:00"), ticks.map { ChartTimeAxis.text(it, ChartTimeAxis.step(HOUR_MS), utc, Locale.UK, true) })
        // Eight hours: every three hours on the clock.
        val hours = ChartTimeAxis.ticks(from, from + 8 * HOUR_MS, utc).map { Instant.ofEpochMilli(it).atZone(utc).hour }
        assertEquals(listOf(12, 15, 18), hours)
    }

    @Test fun slotLabelsSitAtTheFirstSlotAtATick() {
        val start = Instant.parse("2026-11-27T10:00:00Z").toEpochMilli()
        // Ten-minute slots over three hours: whole hours, one label each.
        val labels = ChartTimeAxis.slotLabels({ start + it * 600_000L }, 0, 18, ZoneOffset.UTC, Locale.UK, true)
        assertEquals(19, labels.size)
        assertEquals(mapOf(0 to "10:00", 6 to "11:00", 12 to "12:00", 18 to "13:00"),
            labels.withIndex().filter { it.value != null }.associate { it.index to it.value })
    }

    @Test fun linkedChartsShareOneWindow() {
        val a = ChartZoomState(0.05f)
        val b = a.linked()
        a.zoom(4f, 0.5f)
        assertEquals(a.window, b.window)
        assertTrue(b.zoomed)
        b.reset()
        assertFalse(a.zoomed)
    }

    @Test fun workoutLabelsFollowTheZoom() {
        val elapsed = List(120) { it * 20 } // 40 minutes
        assertEquals(listOf("0 min", "13 min", "26 min", "39 min"), ChartLabels.elapsed(elapsed).filterNotNull())
        // Six slots shown (2 minutes): four labels over them, with seconds.
        val zoomed = ChartLabels.elapsed(elapsed, 60..65)
        assertEquals(6, zoomed.size)
        assertEquals(listOf("20:00 min", "20:40 min", "21:20 min", "21:40 min"), zoomed.filterNotNull())
        assertEquals("1:00:00", ChartLabels.elapsed(List(240) { it * 30 }, 120..125).first())
    }
}
