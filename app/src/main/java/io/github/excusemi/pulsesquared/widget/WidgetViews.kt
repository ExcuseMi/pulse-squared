package io.github.excusemi.pulsesquared.widget

import android.app.PendingIntent
import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Build
import android.text.SpannableString
import android.text.style.TypefaceSpan
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.battery.BatteryScale
import io.github.excusemi.pulsesquared.battery.BatteryTone
import io.github.excusemi.pulsesquared.i18n.ClockText
import io.github.excusemi.pulsesquared.theme.AppTheme
import io.github.excusemi.pulsesquared.theme.SwPalette
import io.github.excusemi.pulsesquared.theme.SwTokens
import io.github.excusemi.pulsesquared.ui.battery.batteryGlyph
import io.github.excusemi.pulsesquared.ui.battery.batteryToneColor
import io.github.excusemi.pulsesquared.ui.sleep.RecoveryModel
import io.github.excusemi.pulsesquared.ui.sleep.RecoverySteps
import io.github.excusemi.pulsesquared.ui.sleep.recoveryRing
import io.github.excusemi.pulsesquared.ui.today.TodayModel
import java.util.Locale
import kotlin.math.roundToInt

/** The palettes the widget is drawn in: one for a light phone, one for a dark one; the same twice when the app's theme setting is fixed. */
data class WidgetLook(val light: SwPalette, val dark: SwPalette) {
    companion object {
        /** From Android 12 on the launcher picks the palette by the phone's theme itself; before, the phone's now is drawn. */
        fun of(choice: AppTheme.Choice, phoneDark: Boolean, sdk: Int = Build.VERSION.SDK_INT): WidgetLook =
            if (choice == AppTheme.Choice.AUTO && sdk >= 31) WidgetLook(SwTokens.Light, SwTokens.Dark)
            else (if (AppTheme.dark(choice, phoneDark)) SwTokens.Dark else SwTokens.Light).let { WidgetLook(it, it) }
    }
}

/**
 * How the widget is laid out from [width] by [height] dp on: a list, or cards in [lines] lines (0: the list). All in dp.
 * [edge]: around the content. [gap]: between the cards; in the list between icon and value. [pad]: beside and [padY] above
 * and below what is in a card.
 */
enum class WidgetSize(val width: Int, val height: Int, val lines: Int, val edge: Float, val gap: Float, val pad: Float, val padY: Float, val icon: Float) {
    /** Too low for four values: the heart rate gives way. */
    NARROW_LOW(56, 100, 0, 6f, 4f, 0f, 0f, 12f),
    /** Narrower than a usual cell: the least the widget can be. */
    NARROWEST(40, 100, 0, 4f, 2f, 0f, 0f, 10f),
    /** Too narrow for the names. */
    NARROW(56, 145, 0, 6f, 4f, 0f, 0f, 12f),
    NARROW_NAMES(70, 145, 0, 8f, 5f, 0f, 0f, 15f),
    NARROW_TALL(76, 190, 0, 9f, 6f, 0f, 0f, 17f),
    SQUARE(108, 108, 2, 5f, 3f, 4f, 4f, 10f),
    SQUARE_MIDDLE(125, 110, 2, 5f, 3f, 5f, 4f, 10f),
    SQUARE_LARGE(150, 140, 2, 8f, 5f, 7f, 6f, 16f),
    SQUARE_TALL(170, 200, 2, 10f, 6f, 8f, 7f, 18f),
    SQUARE_LARGEST(195, 200, 2, 10f, 6f, 9f, 7f, 18f),
    SQUARE_HIGH(170, 215, 2, 10f, 6f, 8f, 9f, 20f),
    SQUARE_HIGHEST(195, 215, 2, 10f, 6f, 9f, 9f, 20f),
    LINE(230, 100, 1, 8f, 5f, 5f, 7f, 10f),
    LINE_LONG(280, 100, 1, 8f, 5f, 7f, 7f, 16f),
    WIDE(260, 170, 2, 10f, 6f, 9f, 6f, 16f),
    WIDE_TALL(260, 200, 2, 10f, 6f, 9f, 8f, 20f);

    val list: Boolean get() = lines == 0
    val heart: Boolean get() = this != NARROW_LOW && this != NARROWEST
    val names: Boolean get() = width >= NARROW_NAMES.width

    /** From the sign and the battery to the content. */
    val underTop: Float get() = if (list) 2f else edge / 2 + 1

    /** Beside the sign and the battery: in line with what is in the cards; in the list clear of the round corners. */
    val besideTop: Float get() = if (list) maxOf(8f, edge) else edge + pad

    /** The room for a value: its width, and the height of its row or of what is in its card. */
    val roomWidth: Float get() {
        val inARow = if (list) 1 else 4 / lines
        return if (list) width - edge - icon - gap - LIST_END else (width - 2 * edge - (inARow - 1) * gap) / inARow - 2 * pad
    }
    val roomHeight: Float get() {
        val left = height - edge - TOP - underTop - edge
        return if (list) left / (if (heart) 4 else 3) else (left - (lines - 1) * gap) / lines - 2 * padY
    }

    /** The room for the watch's name: between the sign and the battery, in the list on a line of its own, from the icons on. */
    val nameRoom: Float get() = if (list) width - edge - LIST_END else width - 2 * besideTop - BESIDE_NAME

    companion object {
        /** The height of the sign and the battery, as in widget_body. */
        const val TOP = 16f
        /** The same in the list with the watch's name under them. */
        const val TOP_SMALL = 11f
        /** What the sign and the battery take of the name's line, with the gaps, as in widget_body. */
        const val BESIDE_NAME = 46f
        /** Right of a value in the list. */
        const val LIST_END = 4f

        /** The layout for a place of [width] by [height] dp, as Android 12 picks it: the nearest of those that fit in it. */
        fun of(width: Int, height: Int): WidgetSize =
            entries.filter { it.width <= width && it.height <= height }
                .minByOrNull { (width - it.width) * (width - it.width) + (height - it.height) * (height - it.height) } ?: NARROWEST
    }
}

/** Draws [WidgetContent] as the launcher shows it. [context]: in the app's language. */
class WidgetViews(private val context: Context, private val content: WidgetContent, private val look: WidgetLook, private val tap: PendingIntent?,
    private val hour24: Boolean = true) {
    private val res: Resources = context.resources
    private val locale: Locale = res.configuration.locales[0]
    private val density = res.displayMetrics.density

    private val sleep = content.sleepMin?.let { res.getString(R.string.widget_hours_minutes, it / 60, "%02d".format(Locale.US, it % 60)) } ?: NONE
    private val steps = TodayModel.steps(content.steps, locale)
    private val time = content.heart?.let { ClockText.time(it.at.hour, it.at.minute, hour24, locale) }
    private val recovery = RecoveryModel.status(content.recovery)?.let(res::getString) ?: NONE

    /** The two pictures the app draws, once for every size. */
    private val glyph = content.battery?.let { b ->
        picture(GLYPH_DP, GLYPH_DP / 2) { p -> batteryGlyph(b.percent, b.steps, p.muted, batteryToneColor(BatteryTone.of(b.percent, b.steps, b.watchLow), p)) }
    }
    private val ring = content.ring?.let { step ->
        picture(RING_DP, RING_DP) { p -> recoveryRing(step, p.sleep, lerp(p.surface, p.sleep, 0.25f), this.size.width * 0.18f) }
    }

    /** Every size in one, the launcher picks (Android 12 and newer). */
    @androidx.annotation.RequiresApi(31)
    fun everySize(): RemoteViews = RemoteViews(WidgetSize.entries.associate { SizeF(it.width.toFloat(), it.height.toFloat()) to of(it) })

    fun of(size: WidgetSize): RemoteViews = RemoteViews(context.packageName, R.layout.widget_body).apply {
        tint(R.id.widget_background) { it.surface }
        val watch = content.name?.let { watchName(size, it) }
        val nameLine = size.list && watch != null
        tint(R.id.widget_mark) { it.accent }
        tint(R.id.widget_mark_small) { it.accent }
        show(R.id.widget_mark, !nameLine)
        // The narrowest has no room for a sign beside the battery.
        show(R.id.widget_mark_small, nameLine && size != WidgetSize.NARROWEST)
        show(R.id.widget_watch, watch != null && !nameLine)
        show(R.id.widget_watch_line, nameLine)
        watch?.let { text(if (nameLine) R.id.widget_watch_line else R.id.widget_watch, content.name.orEmpty(), it, REGULAR) { p -> p.muted } }
        show(R.id.widget_battery, content.battery != null)
        show(R.id.widget_battery_none, content.battery == null)
        ink(R.id.widget_battery_none) { it.fg }
        setTextViewTextSize(R.id.widget_battery_none, TypedValue.COMPLEX_UNIT_PX, ((if (nameLine) NAME_LEAST_DP else NO_BATTERY_DP) * density).roundToInt().toFloat())
        glyph?.let { put(R.id.widget_battery, it) }

        // Each card keeps half the gap around itself, so that all are the same size.
        val half = if (size.list) 0f else size.gap / 2
        pad(R.id.widget_content, size.edge - half, size.edge, if (size.list) WidgetSize.LIST_END else size.edge - half,
            size.edge - half - if (nameLine) NAME_LINE_TAKES else 0f)
        val beside = size.besideTop - size.edge + half
        pad(R.id.widget_top, beside, 0f, if (size.list) size.besideTop - WidgetSize.LIST_END else beside, if (nameLine) 0f else size.underTop - half)
        // The name's line comes off the rows. Only a recovery word on two lines stands that high; the numbers keep their size.
        val rowHeight = size.roomHeight - if (nameLine) (WidgetSize.TOP_SMALL + watch.dp * lineHeight - WidgetSize.TOP - size.underTop - NAME_LINE_TAKES) / (if (size.heart) 4 else 3) else 0f

        val cells = listOfNotNull(
            Cell(R.drawable.ic_widget_recovery, R.drawable.ic_widget_recovery_edge, recovery, R.string.recovery_title, ring) { it.sleep },
            Cell(R.drawable.ic_widget_sleep, R.drawable.ic_widget_sleep_edge, sleep, R.string.sleep_title) { it.sleep },
            Cell(R.drawable.ic_widget_heart, R.drawable.ic_widget_heart_edge, content.heart?.bpm?.toString() ?: NONE, R.string.today_small_heart,
                time = time, old = content.heart?.old == true) { it.heart }.takeIf { size.heart },
            Cell(R.drawable.ic_widget_steps, R.drawable.ic_widget_steps_edge, steps, R.string.steps) { it.steps },
        )
        val places = when (size.lines) {
            0 -> mapOf(R.id.widget_list to cells)
            1 -> mapOf(R.id.widget_line1 to cells)
            else -> mapOf(R.id.widget_line1 to cells.take(2), R.id.widget_line2 to cells.drop(2))
        }
        val names = names(size, cells)
        for (id in listOf(R.id.widget_list, R.id.widget_line1, R.id.widget_line2)) {
            // A launcher may lay this over the picture before it.
            removeAllViews(id)
            show(id, id in places)
            places[id]?.let { line ->
                val values = values(size, line, names)
                line.forEach { cell -> addView(id, if (size.list) row(size, cell, values, names, rowHeight) else card(size, cell, values, names)) }
            }
        }
        setContentDescription(R.id.widget_root, spoken())
        tap?.let { setOnClickPendingIntent(R.id.widget_root, it) }
    }

    /**
     * One value with its [icon] ([edgeIcon]: the same at the left edge of its box, for the cards) or the [ring] in its place,
     * its [name] and the [time] it is of. [old]: in grey.
     */
    private class Cell(val icon: Int, val edgeIcon: Int, val value: String, val name: Int, val ring: Picture? = null, val time: String? = null,
        val old: Boolean = false, val colour: (SwPalette) -> Color)

    /** A size, dp, and whether in the narrow letters. */
    private class Type(val dp: Float, val narrow: Boolean = false)

    private fun card(size: WidgetSize, cell: Cell, values: Type, names: Type?) = RemoteViews(context.packageName, R.layout.widget_card).apply {
        val half = size.gap / 2
        pad(R.id.widget_cell, half, half, half, half)
        tint(R.id.widget_cell_card) { it.card }
        pad(R.id.widget_cell_inside, size.pad, size.padY, size.pad, size.padY)
        mark(size, cell, cell.edgeIcon)
        value(size, cell, values, size.roomHeight - size.icon - (names?.dp ?: 0f) * LINE_HEIGHT)
        show(R.id.widget_cell_name, names != null)
        names?.let { text(R.id.widget_cell_name, res.getString(cell.name), it, REGULAR) { p -> p.muted } }
        show(R.id.widget_cell_time, cell.time != null)
        cell.time?.let { text(R.id.widget_cell_time, it, fit(listOf(it), size.roomWidth - size.icon - TIME_GAP_DP, REGULAR, names?.dp ?: NAME_SP, NAME_MIN_DP), REGULAR) { p -> p.muted } }
    }

    private fun row(size: WidgetSize, cell: Cell, values: Type, names: Type?, high: Float) = RemoteViews(context.packageName, R.layout.widget_row).apply {
        mark(size, cell, cell.icon)
        pad(R.id.widget_cell_inside, size.gap, 0f, 0f, 0f)
        val twoLines = value(size, cell, values, high)
        // The heart rate never goes without its time: also where the names have no room.
        val under = under(cell, names != null).takeIf { !twoLines }
        show(R.id.widget_cell_name, under != null)
        under?.let { text(R.id.widget_cell_name, it, names ?: timeAlone(size, it), REGULAR) { p -> p.muted } }
    }

    /** The size of the watch's name: as large as its line allows, never too small to read; what does not fit then goes from its middle. */
    private fun watchName(size: WidgetSize, name: String): Type {
        val most = if (size.list) NAME_MIN_DP else minOf(NAME_SP * res.configuration.fontScale, WATCH_MOST_DP)
        return fit(listOf(name), size.nameRoom, REGULAR, most, NAME_MIN_DP).let { Type(maxOf(it.dp, NAME_LEAST_DP), it.narrow) }
    }

    /** What stands under a value in the list: its name, or the time of a heart rate; null: nothing. */
    private fun under(cell: Cell, names: Boolean): String? =
        cell.time?.let { if (names) res.getString(R.string.widget_heart_at, it) else it } ?: if (names) res.getString(cell.name) else null

    private fun timeAlone(size: WidgetSize, time: String) = fit(listOf(time), size.roomWidth, REGULAR, NAME_SP, NAME_MIN_DP)

    private fun RemoteViews.mark(size: WidgetSize, cell: Cell, icon: Int) {
        val ring = cell.ring
        show(R.id.widget_cell_ring, ring != null)
        show(R.id.widget_cell_icon, ring == null)
        val id = if (ring != null) R.id.widget_cell_ring else R.id.widget_cell_icon
        val px = (size.icon * density).roundToInt()
        setInt(id, "setMaxWidth", px)
        setInt(id, "setMaxHeight", px)
        if (ring != null) put(id, ring)
        else {
            setImageViewResource(id, icon)
            tint(id) { if (cell.old) it.muted else cell.colour(it) }
        }
    }

    /**
     * The value at the size of its line, at most [high] dp high. A recovery word that does not fit so gives way by itself:
     * smaller, on two lines where that is clearly larger than on one, or where one line would be very small. True: on two lines.
     */
    private fun RemoteViews.value(size: WidgetSize, cell: Cell, values: Type, high: Float): Boolean {
        val ink = { p: SwPalette -> if (cell.old) p.muted else p.fg }
        val word = word(cell)
        val same = if (word == null) values else listOf(values, Type(values.dp, true)).firstOrNull { share(word, MEDIUM, it.narrow) * it.dp <= size.roomWidth }
        if (same != null) {
            text(R.id.widget_cell_value, cell.value, same, MEDIUM, ink)
            return false
        }
        val one = fit(listOf(cell.value), size.roomWidth, MEDIUM, values.dp, VALUE_MIN_DP)
        val lines = if (content.recovery == 3) res.getString(R.string.widget_recovery_3_lines) else cell.value.replaceFirst(' ', '\n')
        // In a card the smaller word stands on the baseline of the value beside it: that takes some of the height.
        val most = if (size.list) high / (2 * lineHeight) else (high - values.dp * descent) / (2 * lineHeight - descent)
        val two = fit(lines.split('\n'), size.roomWidth, MEDIUM, minOf(values.dp, most), VALUE_MIN_DP)
        val onTwo = '\n' in lines && two.dp >= one.dp * (if (one.dp < VALUE_MIN_DP) 1f else CLEARLY_LARGER)
        val type = if (onTwo) two else one
        text(R.id.widget_cell_value, if (onTwo) lines else cell.value, type, MEDIUM, ink)
        if (!size.list) pad(R.id.widget_cell_value, 0f, 0f, 0f, (values.dp - type.dp) * descent)
        return onTwo
    }

    private val valueMetrics = Paint().apply { typeface = Typeface.create(MEDIUM, Typeface.NORMAL); textSize = 100f }.fontMetrics
    /** How far a value reaches under its baseline, and how high its line is, for every dp of its size. */
    private val descent = valueMetrics.descent / 100f
    private val lineHeight = (valueMetrics.descent - valueMetrics.ascent) / 100f

    /** The recovery's word: it never makes the numbers beside it smaller. */
    private fun word(cell: Cell): String? = cell.value.takeIf { cell.name == R.string.recovery_title && it != NONE }

    /** The one size of the values of a line of cards, or of the whole list. */
    private fun values(size: WidgetSize, line: List<Cell>, names: Type?): Type {
        val under = (names?.dp ?: if (size.list && size.heart) NAME_SP else 0f) * LINE_HEIGHT
        val high = (size.roomHeight - under - if (size.list) 0f else size.icon + 2) / LINE_HEIGHT
        // Room for five digits of steps, whatever the day has brought: the sizes stay the same all day.
        val texts = line.filter { word(it) == null }.map { it.value } + TodayModel.steps(88_888, locale)
        return fit(texts, size.roomWidth, MEDIUM, minOf(VALUE_SP * res.configuration.fontScale, high), VALUE_MIN_DP)
    }

    /** The one size of all names; null where they do not all fit, or leave the values too little height. */
    private fun names(size: WidgetSize, cells: List<Cell>): Type? {
        if (!size.names) return null
        val texts = cells.mapNotNull { if (size.list) under(it, true) else res.getString(it.name) }
        val most = minOf(NAME_SP * res.configuration.fontScale, maxOf(NAME_SP, size.roomHeight * NAME_SHARE))
        val type = fit(texts, size.roomWidth, REGULAR, most, NAME_MIN_DP)
        val left = (size.roomHeight - type.dp * LINE_HEIGHT - if (size.list) 0f else size.icon + 2) / LINE_HEIGHT
        return type.takeIf { it.dp >= NAME_LEAST_DP && left >= VALUE_MIN_DP }
    }

    /** The largest size up to [most] at which each of [texts] fits [room]; in the narrow letters where the usual ones would be under [least]. */
    private fun fit(texts: List<String>, room: Float, face: String, most: Float, least: Float): Type {
        fun at(narrow: Boolean) = minOf(most, room / texts.maxOf { share(it, face, narrow) })
        val usual = at(false)
        return if (usual >= minOf(least, most)) Type(usual) else Type(at(true), true)
    }

    /** The width of [text] for every dp of its size; a little more, for the launcher's rounding. */
    private fun share(text: String, face: String, narrow: Boolean): Float =
        Paint().apply { typeface = Typeface.create(if (narrow) NARROW[face] else face, Typeface.NORMAL); textSize = 100f }.measureText(text) / 99f

    private fun RemoteViews.text(id: Int, text: String, type: Type, face: String, pick: (SwPalette) -> Color) {
        setTextViewText(id, if (!type.narrow) text else SpannableString(text).apply { setSpan(TypefaceSpan(NARROW[face]), 0, length, 0) })
        setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_DIP, type.dp)
        ink(id, pick)
    }

    private fun RemoteViews.pad(id: Int, left: Float, top: Float, right: Float, bottom: Float) {
        fun px(dp: Float) = (dp * density).roundToInt()
        setViewPadding(id, px(left), px(top), px(right), px(bottom))
    }

    /** The cards on [SwPalette.surface]: as far from it as Today's cards are from the screen behind them. */
    private val SwPalette.card: Color get() = if (this == SwTokens.Dark) DARK_CARD else bg

    /** The whole widget in one description for a screen reader. */
    fun spoken(): String {
        val none = res.getString(R.string.recent_why_no_value_given)
        fun line(name: Int, value: String?) = "${res.getString(name)}: ${value ?: none}"
        return listOfNotNull(
            res.getString(R.string.app_name),
            content.name,
            res.getString(R.string.battery_watch_line, content.battery?.let { BatteryScale.text(res, it.percent, it.steps) } ?: none),
            line(R.string.recovery_title, content.recovery?.let { _ ->
                listOfNotNull(recovery, content.ring?.let { res.getString(R.string.recovery_step, it + 1, RecoverySteps.COUNT) }).joinToString(", ")
            }),
            line(R.string.sleep_title, content.sleepMin?.let { res.getString(R.string.today_hours_minutes, it / 60, it % 60) }),
            line(R.string.today_heart_rate, content.heart?.let { res.getString(R.string.widget_heart_spoken, it.bpm, time) }),
            line(R.string.steps, content.steps?.let { steps }),
        ).joinToString(". ")
    }

    private fun RemoteViews.show(id: Int, shown: Boolean) = setViewVisibility(id, if (shown) View.VISIBLE else View.GONE)

    private fun RemoteViews.ink(id: Int, pick: (SwPalette) -> Color) = colour(id, "setTextColor", pick)
    private fun RemoteViews.tint(id: Int, pick: (SwPalette) -> Color) = colour(id, "setColorFilter", pick)

    private fun RemoteViews.colour(id: Int, method: String, pick: (SwPalette) -> Color) {
        if (look.light == look.dark || Build.VERSION.SDK_INT < 31) setInt(id, method, pick(look.light).toArgb())
        else setColorInt(id, method, pick(look.light).toArgb(), pick(look.dark).toArgb())
    }

    /** A drawn picture, for a light and a dark phone. */
    private class Picture(val light: Bitmap, val dark: Bitmap)

    private fun picture(width: Int, height: Int, draw: DrawScope.(SwPalette) -> Unit): Picture {
        fun of(p: SwPalette) = bitmap((width * density).roundToInt(), (height * density).roundToInt()) { draw(p) }
        val light = of(look.light)
        return Picture(light, if (look.light == look.dark || Build.VERSION.SDK_INT < 31) light else of(look.dark))
    }

    private fun RemoteViews.put(id: Int, p: Picture) {
        if (p.light === p.dark || Build.VERSION.SDK_INT < 31) setImageViewBitmap(id, p.light)
        else setIcon(id, "setImageIcon", Icon.createWithBitmap(p.light), Icon.createWithBitmap(p.dark))
    }

    private fun bitmap(width: Int, height: Int, draw: DrawScope.() -> Unit): Bitmap {
        val image = ImageBitmap(width, height)
        CanvasDrawScope().draw(Density(density), LayoutDirection.Ltr, Canvas(image), Size(width.toFloat(), height.toFloat()), draw)
        return image.asAndroidBitmap()
    }

    private companion object {
        const val NONE = "--"
        /** What the pictures are drawn at. Not smaller: Android sends a small picture inside the message to the launcher, once for every size, and that message has a limit. */
        const val GLYPH_DP = 48
        const val RING_DP = 48
        val DARK_CARD = Color(0xFF292929)

        /** The letters of the values and of the names, as in widget_card and widget_row, and the narrow ones of each. */
        const val MEDIUM = "sans-serif-medium"
        const val REGULAR = "sans-serif"
        val NARROW = mapOf(MEDIUM to "sans-serif-condensed-medium", REGULAR to "sans-serif-condensed")
        const val LINE_HEIGHT = 1.2f

        /** The largest size of a value, and the one under which it goes to the narrow letters. */
        const val VALUE_SP = 23f
        const val VALUE_MIN_DP = 12f
        /** How much larger a recovery word must be on two lines to stand on two, where it is readable on one. */
        const val CLEARLY_LARGER = 1.15f
        /** The names and times: the usual size, the one under which they go to the narrow letters, and the least they are worth. */
        const val NAME_SP = 10.5f
        const val NAME_MIN_DP = 9.5f
        const val NAME_LEAST_DP = 9f
        /** The most of a card's or row's height for a name in a large font. */
        const val NAME_SHARE = 0.19f
        const val TIME_GAP_DP = 3f
        /** The watch's name beside the sign: at most as high as it. */
        const val WATCH_MOST_DP = 13f
        /** What the name's line in the list takes of the edge at the bottom. */
        const val NAME_LINE_TAKES = 2f
        /** "--" in the battery's place, as in widget_body. */
        const val NO_BATTERY_DP = 12f
    }
}
