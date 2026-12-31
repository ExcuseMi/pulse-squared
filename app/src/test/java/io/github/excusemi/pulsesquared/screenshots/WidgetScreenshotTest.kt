package io.github.excusemi.pulsesquared.screenshots

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.battery.BatteryScale
import io.github.excusemi.pulsesquared.theme.AppTheme
import io.github.excusemi.pulsesquared.widget.WidgetBattery
import io.github.excusemi.pulsesquared.widget.WidgetContent
import io.github.excusemi.pulsesquared.widget.WidgetHeart
import io.github.excusemi.pulsesquared.widget.WidgetLook
import io.github.excusemi.pulsesquared.widget.WidgetSize
import io.github.excusemi.pulsesquared.widget.WidgetStrain
import io.github.excusemi.pulsesquared.widget.WidgetValue
import io.github.excusemi.pulsesquared.widget.WidgetViews
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The home screen widget as a launcher inflates it, on a plain wallpaper, by size, theme, language and font size. The
 * pictures of widget_preview and widget_preview_square are the picker's (drawable-nodpi and drawable-night-nodpi): copy them there when the widget changes.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class WidgetScreenshotTest {
    private val all = WidgetContent(WidgetBattery(BatteryScale.percent(4), true), ring = 11, recovery = 5, sleepMin = 452,
        heart = WidgetHeart(71, LocalTime.of(17, 4)), steps = 12420)
    private val german = all.copy(recovery = 3, ring = 5)
    private val dutch = all.copy(recovery = 6, ring = 14)
    /** A new watch's first day: no night yet, no heart rate. */
    private val partly = all.copy(ring = null, recovery = null, sleepMin = null, heart = null, steps = 840)
    /** Read last at 10:36, now it is 23:15. */
    private val notMeasured = all.copy(heart = WidgetHeart(71, LocalTime.of(10, 36), old = true))

    private fun context(dark: Boolean, language: String, font: Float): Context {
        val base = ApplicationProvider.getApplicationContext<Context>()
        return base.createConfigurationContext(Configuration(base.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            setLocale(Locale.forLanguageTag(language))
            fontScale = font
        })
    }

    private fun view(content: WidgetContent, width: Int, height: Int, dark: Boolean, language: String = "en", font: Float = 1f, hour24: Boolean = true): View {
        val c = context(dark, language, font)
        val px = c.resources.displayMetrics.density
        val host = FrameLayout(c)
        val v = WidgetViews(c, content, WidgetLook.of(AppTheme.Choice.AUTO, dark, 31), null, hour24).of(WidgetSize.of(width, height)).apply(c, host)
        host.addView(v)
        fun spec(dp: Int) = View.MeasureSpec.makeMeasureSpec((dp * px).roundToInt(), View.MeasureSpec.EXACTLY)
        host.measure(spec(width), spec(height))
        host.layout(0, 0, host.measuredWidth, host.measuredHeight)
        // Autosize settles on the second pass.
        host.measure(spec(width), spec(height))
        host.layout(0, 0, host.measuredWidth, host.measuredHeight)
        return host
    }

    private fun save(v: View, name: String, margin: Int, wall: Int) {
        val image = Bitmap.createBitmap(v.width + 2 * margin, v.height + 2 * margin, Bitmap.Config.ARGB_8888)
        Canvas(image).apply { drawColor(wall); translate(margin.toFloat(), margin.toFloat()); v.draw(this) }
        File("build/outputs/roborazzi/$name.png").also { it.parentFile?.mkdirs() }.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun texts(v: View): List<TextView> = when (v) {
        is TextView -> listOf(v).filter { it.isShown || it.visibility == View.VISIBLE }
        is android.view.ViewGroup -> if (v.visibility != View.VISIBLE) emptyList() else (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun snap(name: String, content: WidgetContent, width: Int, height: Int, language: String = "en", font: Float = 1f, hour24: Boolean = true) {
        for (dark in listOf(false, true)) {
            val v = view(content, width, height, dark, language, font, hour24)
            save(v, "widget_${name}_${if (dark) "dark" else "light"}", 24, if (dark) 0xFF30404A.toInt() else 0xFF9DB4C0.toInt())
            fits(name, v)
        }
    }

    /** [least]: the smallest value, dp; the narrowest place has always had smaller ones. */
    private fun fits(name: String, v: View, least: Float = if (v.width / v.resources.displayMetrics.density < 50) 0f else 7.5f) {
        texts(v).forEach { t ->
            assertTrue("$name: ${t.text} is wider than its place", (0 until t.layout.lineCount).all { t.layout.getLineMax(it) <= t.width + 0.5f })
            assertTrue("$name: ${t.text} is broken over lines", t.layout.lineCount == t.text.count { it == '\n' } + 1)
            assertTrue("$name: ${t.text} is higher than its place", t.layout.height <= t.height + 1)
        }
        texts(v).filter { it.id == R.id.widget_cell_value }.forEach { t ->
            assertTrue("$name: ${t.text} is too small to read: ${t.textSize / t.resources.displayMetrics.density} dp", t.textSize / t.resources.displayMetrics.density >= least)
        }
        val parts = parts(v)
        for ((i, a) in parts.withIndex()) for (b in parts.drop(i + 1))
            assertFalse("$name: ${a.first} touches ${b.first}", Rect(a.second).apply { inset(-1, 0) }.let { Rect.intersects(it, b.second) })
        parts.forEach { (what, r) -> assertTrue("$name: $what leaves the widget at $r of ${v.width}x${v.height}", Rect(0, 0, v.width, v.height).contains(r)) }
        // The values of a line of cards: one baseline, and the numbers one size.
        val cards = cells(v).filter { it.findViewById<View>(R.id.widget_cell_card) != null }.map { it.findViewById<TextView>(R.id.widget_cell_value) }
        cards.groupBy { (generateSequence(it as View) { p -> p.parent as? View }.first { p -> p.id == R.id.widget_line1 || p.id == R.id.widget_line2 }).id }.values.forEach { line ->
            val ends = line.map { rect(it, v).bottom - it.height + it.layout.getLineBaseline(it.layout.lineCount - 1) }
            assertTrue("$name: baselines $ends", ends.max() - ends.min() <= 1)
            assertTrue("$name: sizes", line.filter { t -> t.text.any(Char::isDigit) }.map { it.textSize }.distinct().size <= 1)
        }
    }

    private fun rect(v: View, root: View) = Rect(0, 0, v.width, v.height).also { (root as android.view.ViewGroup).offsetDescendantRectToMyCoords(v, it) }

    /** Everything that is drawn on the ground and the cards, with its place. */
    private fun parts(root: View): List<Pair<String, Rect>> {
        fun walk(v: View): List<View> = when {
            v.visibility != View.VISIBLE || v.id == R.id.widget_background || v.id == R.id.widget_cell_card -> emptyList()
            v is android.view.ViewGroup -> (0 until v.childCount).flatMap { walk(v.getChildAt(it)) }
            else -> listOf(v)
        }
        // The watch's name and the battery keep clear of what is beside them by their padding.
        return walk(root).map { ((it as? TextView)?.text?.toString() ?: it.resources.getResourceEntryName(it.id)) to rect(it, root).apply { if (it.id == R.id.widget_watch || it.id == R.id.widget_battery) { left += it.paddingLeft; right -= it.paddingRight } } }
    }

    private fun cells(v: View): List<View> = when {
        v.id == R.id.widget_cell -> listOf(v)
        v is android.view.ViewGroup -> (0 until v.childCount).flatMap { cells(v.getChildAt(it)) }
        else -> emptyList()
    }

    /** Every recovery word, with and without the ring, in every language, clock and a large font, in every size: whole, and nothing touches. */
    @Test fun noWordIsCutOff() {
        val places = listOf(57 to 118, 57 to 150, 57 to 200, 72 to 160, 78 to 224, 84 to 212, 110 to 110, 127 to 117, 155 to 150, 172 to 205, 172 to 224, 200 to 220, 240 to 105, 290 to 110, 276 to 180, 276 to 220)
        // A long word gives way by itself: the numbers beside it are as large as beside any other word.
        val numbers = mutableMapOf<String, List<Float>>()
        for (language in listOf("en", "nl", "de")) for (status in 1..6) for (font in listOf(1f, 1.5f)) for (ring in listOf(null, 3)) for (h24 in listOf(true, false)) {
            val c = all.copy(ring = ring, recovery = status, steps = 28_888, heart = WidgetHeart(188, LocalTime.of(22, 58)))
            for ((w, h) in places) {
                val v = view(c, w, h, false, language, font, h24)
                fits("$language $status $font $h24 ${w}x$h", v)
                val sizes = texts(v).filter { it.id == R.id.widget_cell_value }.drop(1).map { it.textSize }
                assertEquals("$language $status $font $h24 ${w}x$h", numbers.getOrPut("$language $font $ring $h24 ${w}x$h") { sizes }, sizes)
            }
        }
    }

    /** Every value there is, at its longest. */
    private val seven = all.copy(recovery = 3, steps = 28_888, heart = WidgetHeart(188, LocalTime.of(22, 58)), score = 100, strain = WidgetStrain(188), readiness = 100, hrv = 188, resting = 188)
    /** The choice asked for in issue 5. */
    private val asked = listOf(WidgetValue.RECOVERY, WidgetValue.STRAIN, WidgetValue.SCORE)
    private val mixed = listOf(WidgetValue.STEPS, WidgetValue.READINESS, WidgetValue.STRAIN, WidgetValue.HEART)

    private fun values(v: View) = texts(v).filter { it.id == R.id.widget_cell_value }.map { it.text.toString() }

    /** One to four of any value, in every language and size and a large font: whole, readable, nothing touches. */
    @Test fun everyChoiceFits() {
        val places = listOf(57 to 118, 72 to 118, 57 to 150, 57 to 200, 72 to 160, 78 to 224, 84 to 212, 110 to 110, 127 to 117, 155 to 150, 172 to 205, 172 to 224, 200 to 220, 240 to 105, 290 to 110, 276 to 180, 276 to 220)
        val choices = WidgetValue.entries.map { listOf(it) } + listOf(listOf(WidgetValue.RESTING, WidgetValue.HRV, WidgetValue.SCORE), listOf(WidgetValue.HRV, WidgetValue.RESTING, WidgetValue.HEART, WidgetValue.STEPS), listOf(WidgetValue.RECOVERY, WidgetValue.SLEEP), listOf(WidgetValue.STRAIN, WidgetValue.READINESS), listOf(WidgetValue.STEPS, WidgetValue.RECOVERY),
            asked, listOf(WidgetValue.HEART, WidgetValue.STRAIN, WidgetValue.RECOVERY), listOf(WidgetValue.SCORE, WidgetValue.READINESS, WidgetValue.SLEEP),
            mixed, listOf(WidgetValue.RECOVERY, WidgetValue.STRAIN, WidgetValue.SCORE, WidgetValue.READINESS), listOf(WidgetValue.HEART, WidgetValue.STEPS, WidgetValue.SLEEP, WidgetValue.RECOVERY))
        for (language in listOf("en", "nl", "de")) for (font in listOf(1f, 1.5f)) for (old in listOf(false, true)) for (shown in choices) for ((w, h) in places) {
            val c = seven.copy(shown = shown, strain = WidgetStrain(188, LocalDate.of(2026, 3, 4).takeIf { old }))
            val what = "$language $font $old $shown ${w}x$h"
            val v = view(c, w, h, false, language, font)
            fits(what, v)
            assertEquals(what, minOf(shown.size, WidgetSize.of(w, h).most), values(v).size)
            if (old && WidgetValue.STRAIN in shown.take(3)) assertTrue("$what says its day", texts(v).any { it.text.toString().trimEnd('.') in setOf("Wed", "wo", "Mi") })
        }
    }

    /** The names stand under the values of an ordinary cell, whatever is chosen, also the long ones. */
    @Test fun theNamesHaveRoom() {
        for (language in listOf("en", "nl", "de")) for (shown in listOf(asked, listOf(WidgetValue.RECOVERY, WidgetValue.STRAIN, WidgetValue.SCORE, WidgetValue.READINESS))) for ((w, h) in listOf(78 to 224, 172 to 224)) {
            val names = texts(view(seven.copy(shown = shown), w, h, false, language)).filter { it.id == R.id.widget_cell_name }
            assertTrue("$language $shown ${w}x$h: ${names.map { it.text }}", names.size == shown.size || names.size == shown.size - 1 && w == 78)
        }
    }

    @Test fun whatIsChosen() {
        val made = all.copy(score = 82, strain = WidgetStrain(42), readiness = 74, hrv = 48, resting = 54)
        val choices = mapOf("heart" to listOf(WidgetValue.HEART, WidgetValue.RESTING, WidgetValue.HRV, WidgetValue.STRAIN), "asked" to asked, "mixed" to mixed, "night" to listOf(WidgetValue.RECOVERY, WidgetValue.STRAIN, WidgetValue.SCORE, WidgetValue.READINESS),
            "two" to listOf(WidgetValue.RECOVERY, WidgetValue.SCORE), "one" to listOf(WidgetValue.STEPS), "one_recovery" to listOf(WidgetValue.RECOVERY))
        for ((name, shown) in choices) for ((w, h) in listOf(57 to 118, 57 to 150, 78 to 224, 110 to 110, 172 to 224, 290 to 110, 276 to 220)) {
            snap("choice_${name}_${w}x$h", made.copy(shown = shown), w, h)
            snap("choice_de_${name}_${w}x$h", made.copy(shown = shown, recovery = 3, ring = 5), w, h, "de")
        }
        snap("choice_nl_night_78x224", made.copy(shown = choices.getValue("night"), recovery = 3), 78, 224, "nl")
        snap("choice_asked_none_78x224", WidgetContent(made.battery, shown = asked), 78, 224)
        snap("choice_asked_old_78x224", made.copy(shown = asked, strain = WidgetStrain(42, LocalDate.of(2026, 3, 4))), 78, 224)
        snap("choice_asked_old_172x224", made.copy(shown = asked, strain = WidgetStrain(42, LocalDate.of(2026, 3, 4))), 172, 224)
        snap("choice_named_asked_78x224", made.copy(shown = asked, name = "GBX-H5600-1"), 78, 224)
        assertEquals("the order of the spots", listOf("12,420", "74", "42", "71"), values(view(made.copy(shown = mixed), 172, 224, false)))
        assertEquals("the last one gives way", listOf("12,420", "74", "42"), values(view(made.copy(shown = mixed), 57, 118, false)))
        assertEquals("of the standard ones the heart rate", listOf("Good", "7 h 32", "12,420"), values(view(all, 57, 118, false)))
    }

    /** With the watch's name nothing is cut off or touches, and every number and name is as large as without it. */
    @Test fun theWatchNameTakesNothingFromTheValues() {
        val places = everyPlace
        for (language in listOf("en", "nl", "de")) for (status in listOf(1, 3, 5)) for (font in listOf(1f, 1.5f)) for (name in listOf("GBX-H5600-1", "Blue", "The orange one for running")) for ((w, h) in places) {
            val c = all.copy(recovery = status, steps = 28_888, heart = WidgetHeart(188, LocalTime.of(22, 58)))
            val what = "$name $language $status $font ${w}x$h"
            val v = view(c.copy(name = name), w, h, false, language, font)
            fits(what, v)
            fun sizes(root: View) = texts(root).filter { it.id == R.id.widget_cell_value || it.id == R.id.widget_cell_name || it.id == R.id.widget_cell_time }.map { it.textSize }
            val with = sizes(v)
            val without = sizes(view(c, w, h, false, language, font))
            // The recovery's word on two lines fills its row: it may give way a little.
            assertEquals(what, without.drop(1), with.drop(1))
            assertTrue("$what ${without.first()} ${with.first()}", without.first() - with.first() <= 0.7f * v.resources.displayMetrics.density)
            val shown = texts(v).single { it.id == R.id.widget_watch || it.id == R.id.widget_watch_line }
            assertTrue(what, shown.textSize / shown.resources.displayMetrics.density >= 8.9f)
            if (name == "Blue") assertEquals("$what is whole", 0, shown.layout.getEllipsisCount(0))
        }
    }

    /** The heart rate's time is there and never too small to read. */
    @Test fun theTimeIsReadable() {
        for (h24 in listOf(true, false)) for ((w, h) in listOf(57 to 150, 78 to 224, 110 to 110, 172 to 224, 240 to 105, 276 to 220)) {
            val time = texts(view(all, w, h, false, "en", 1f, h24)).single { ':' in it.text }
            val dp = time.textSize / time.resources.displayMetrics.density
            assertTrue("$h24 ${w}x$h $dp", dp >= if (h24) 9f else 8f)
        }
    }

    /** The oldest Android the app runs on takes every call of it. */
    @Test @Config(sdk = [26], application = android.app.Application::class) fun onAndroid8() {
        for ((w, h) in listOf(57 to 150, 110 to 110, 172 to 224, 290 to 110, 276 to 220)) for (c in listOf(all, notMeasured, WidgetContent())) fits("Android 8", view(c, w, h, true))
    }

    /** The pictures to look at, each in light and dark. */
    @Test fun oneCellWide() {
        snap("narrow", all, 78, 224)
        snap("narrow_84x212", all, 84, 212)
        snap("narrow_57x150", all, 57, 150)
        snap("narrow_57x150_12h", all, 57, 150, hour24 = false)
        snap("narrow_57x150_font15", all, 57, 150, font = 1.5f)
        snap("narrow_72x160", all, 72, 160)
        snap("narrow_12h", all, 78, 224, hour24 = false)
        snap("narrow_de", german, 78, 224, "de")
        snap("narrow_57x200_de", german, 57, 200, "de")
        snap("narrow_nl", dutch, 78, 224, "nl")
        snap("narrow_font15", all, 78, 224, font = 1.5f)
        snap("narrow_low", all, 57, 118)
        snap("narrow_old", notMeasured, 78, 224)
        snap("narrow_57x150_old", notMeasured, 57, 150)
        snap("narrow_empty", WidgetContent(), 78, 224)
        snap("narrow_partly", partly, 78, 224)
    }

    @Test fun twoByTwo() {
        snap("square", all, 172, 224)
        snap("square_12h", all, 172, 224, hour24 = false)
        snap("square_110x110", all, 110, 110)
        snap("square_110x110_12h", all, 110, 110, hour24 = false)
        snap("square_110x110_de", german, 110, 110, "de")
        snap("square_110x110_font15", all, 110, 110, font = 1.5f)
        snap("square_127x117", all, 127, 117)
        snap("square_155x150", all, 155, 150)
        snap("square_200x220", all, 200, 220)
        snap("square_de", german, 172, 224, "de")
        snap("square_nl", dutch, 172, 224, "nl")
        snap("square_nl_reduced", dutch.copy(recovery = 3, ring = 5), 172, 224, "nl")
        snap("square_nl_very_poor", dutch.copy(recovery = 1, ring = 1), 172, 224, "nl")
        snap("square_172x205_de", german, 172, 205, "de")
        snap("square_200x220_de", german, 200, 220, "de")
        snap("square_nl_font15", dutch, 172, 224, "nl", 1.5f)
        snap("square_old", notMeasured, 172, 224)
        snap("square_empty", WidgetContent(), 172, 224)
        snap("square_partly", partly, 172, 224)
    }

    @Test fun wide() {
        snap("wide", all, 276, 220)
        snap("wide_de", german, 276, 220, "de")
        snap("wide_nl_font15", dutch, 276, 220, "nl", 1.5f)
        snap("wide_276x180", all, 276, 180)
        snap("wide_290x110", all, 290, 110)
        snap("wide_240x105_de", german, 240, 105, "de")
        snap("wide_old", notMeasured, 276, 220)
        snap("wide_empty", WidgetContent(), 276, 220)
    }

    @Test fun withTheWatchsName() {
        val twin = all.copy(name = "GBX-H5600-1")
        val long = german.copy(name = "Die orange zum Laufen")
        for ((w, h) in listOf(42 to 110, 57 to 118, 57 to 150, 72 to 160, 78 to 224, 110 to 110, 127 to 117, 155 to 150, 172 to 205, 172 to 224, 200 to 220, 240 to 105, 290 to 110, 276 to 180, 276 to 220)) {
            snap("named_${w}x$h", twin, w, h)
            snap("named_long_de_${w}x$h", long, w, h, "de")
        }
        snap("named_short_57x150", all.copy(name = "Blue"), 57, 150)
        snap("named_short_172x224", all.copy(name = "Blue"), 172, 224)
        snap("named_empty_57x150", WidgetContent(name = "GBX-H5600-1"), 57, 150)
        snap("named_font15_57x150", twin, 57, 150, font = 1.5f)
        snap("named_font15_172x224", twin, 172, 224, font = 1.5f)
    }

    @Test fun thePickersPicture() {
        for (dark in listOf(false, true)) {
            val shown = all.copy(steps = 6420, link = true)
            save(view(shown, 73, 190, dark), "widget_preview_${if (dark) "dark" else "light"}", 0, 0)
            save(view(shown, 172, 200, dark), "widget_preview_square_${if (dark) "dark" else "light"}", 0, 0)
        }
    }

    /** On top the app, the watch and the battery; each value is a target of its own with its name and value, and nothing inside it is read apart. */
    @Test fun spokenByPart() {
        fun views(c: WidgetContent) = WidgetViews(context(false, "en", 1f), c, WidgetLook.of(AppTheme.Choice.LIGHT, false), null)
        fun spoken(c: WidgetContent) = c.shown.map { views(c).spoken(it) }
        val app = context(false, "en", 1f).getString(R.string.app_name)
        assertEquals("$app. Watch battery 3 bars", views(all).spoken())
        assertEquals("$app. Watch battery 3 bars. Connected", views(all.copy(link = true)).spoken())
        assertEquals("$app. Blue. Watch battery 3 bars. Not connected", views(all.copy(name = "Blue", link = false)).spoken())
        assertEquals("$app. Blue. Watch battery no value", views(WidgetContent(name = "Blue")).spoken())
        assertFalse("never a percentage", "%" in views(all.copy(battery = WidgetBattery(100, true))).spoken())
        assertEquals(listOf("Recovery: Good, Step 12 of 16", "Sleep: 7 h 32 min", "Heart rate: 71, measured at 17:04", "Steps: 12,420"), spoken(all))
        assertEquals(listOf("Recovery: no value", "Sleep: no value", "Heart rate: no value", "Steps: no value"), spoken(WidgetContent()))
        val chosen = all.copy(shown = WidgetValue.entries.toList(), strain = WidgetStrain(42, LocalDate.of(2026, 3, 8)), score = 82, readiness = 74, hrv = 48, resting = 54)
        assertEquals(listOf("Sleep score: 82 of 100", "Heart rate variability: 48 ms", "Morning readiness: 74 of 100"), spoken(chosen).subList(2, 5))
        assertEquals("Resting heart rate: 54", spoken(chosen)[6])
        assertTrue(spoken(chosen).last(), spoken(chosen).last().startsWith("Strain: 42, of Sunday"))
        assertEquals("Strain: 42", spoken(chosen.copy(strain = WidgetStrain(42))).last())
        for ((w, h) in listOf(57 to 200, 172 to 224)) {
            val root = view(all, w, h, false)
            assertEquals(views(all).spoken(), root.findViewById<View>(R.id.widget_root).contentDescription)
            val cells = cells(root)
            assertEquals(spoken(all), cells.map { it.contentDescription })
            cells.forEach { c -> assertTrue(parts(c).isNotEmpty() && texts(c).all { it.importantForAccessibility == View.IMPORTANT_FOR_ACCESSIBILITY_NO }) }
        }
    }

    /** One for every layout, and the least there is. */
    private val everyPlace = listOf(40 to 110, 42 to 110, 57 to 118, 57 to 150, 57 to 200, 72 to 160, 78 to 224, 84 to 212, 110 to 110, 127 to 117, 155 to 150, 172 to 205, 172 to 224, 200 to 220, 240 to 105, 290 to 110, 276 to 180, 276 to 220)

    /** The Bluetooth sign is on every size, whole and touching nothing; under it everything keeps its place and size, and no name of a watch gets smaller or loses letters. */
    @Test fun theBluetoothSignTakesNothing() {
        fun under(root: View) = cells(root).flatMap { c -> parts(c).map { it.first to rect(c, root).top } + texts(c).map { it.text.toString() to it.textSize.roundToInt() } }
        for (language in listOf("en", "nl", "de")) for (font in listOf(1f, 1.5f)) for (name in listOf(null, "Blue", "GBX-H5600-1", "The orange one for running")) for (battery in listOf(all.battery, null)) for ((w, h) in everyPlace) {
            val c = all.copy(name = name, battery = battery)
            val before = view(c, w, h, false, language, font)
            for (on in listOf(true, false)) {
                val what = "$on $name $battery $language $font ${w}x$h"
                val v = view(c.copy(link = on), w, h, false, language, font)
                fits(what, v)
                val sign = parts(v).single { it.first.startsWith("widget_link") }.second
                assertTrue("$what $sign", sign.height() >= 9 * v.resources.displayMetrics.density && sign.width() >= 7 * v.resources.displayMetrics.density)
                assertEquals(what, under(before), under(v))
                fun named(root: View) = texts(root).singleOrNull { it.id == R.id.widget_watch || it.id == R.id.widget_watch_line }
                named(before)?.let { old ->
                    val new = named(v)!!
                    // Or in the usual letters where it had only room for the narrow ones: lower, but wider.
                    assertTrue("$what the name is as large", new.textSize >= old.textSize - 0.1f || new.layout.getLineWidth(0) > old.layout.getLineWidth(0))
                    if (old.layout.getEllipsisCount(0) == 0) assertEquals("$what the name is whole", 0, new.layout.getEllipsisCount(0))
                }
            }
            if (w >= 70 && name == null) assertTrue("the app's sign stays ${w}x$h", parts(view(c.copy(link = true), w, h, false, language, font)).any { it.first == "widget_mark" })
        }
    }

    /** The pictures of both states, by size and theme (black is the dark one on a black wallpaper), and large print. */
    @Test fun connectedAndNot() {
        for ((state, on) in listOf("on" to true, "off" to false)) for ((w, h) in everyPlace) {
            snap("link_${state}_${w}x$h", all.copy(link = on), w, h)
            snap("link_${state}_named_${w}x$h", all.copy(link = on, name = "GBX-H5600-1"), w, h)
            snap("link_${state}_de_font15_${w}x$h", german.copy(link = on, name = "Die orange zum Laufen"), w, h, "de", 1.5f)
            save(view(all.copy(link = on), w, h, true), "widget_link_${state}_${w}x${h}_black", 24, 0xFF000000.toInt())
        }
    }
}
