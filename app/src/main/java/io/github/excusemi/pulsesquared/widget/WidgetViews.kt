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
import io.github.excusemi.pulsesquared.i18n.DateText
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
    /** Too low for four values: one gives way ([HomeWidgetValues.givesWay]). */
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
    /** The most values it has room for. */
    val most: Int get() = if (this == NARROW_LOW || this == NARROWEST) 3 else HomeWidgetValues.SPOTS
    val names: Boolean get() = width >= NARROW_NAMES.width

    /** From the sign and the battery to the content. */
    val underTop: Float get() = if (list) 2f else edge / 2 + 1

    /** Beside the sign and the battery: in line with what is in the cards; in the list clear of the round corners. */
    val besideTop: Float get() = if (list) maxOf(8f, edge) else edge + pad

    /** Too narrow for the app's sign beside the Bluetooth sign and the battery. */
    val oneSign: Boolean get() = width < NARROW_NAMES.width

    /** The room for the watch's name: between the sign and the battery, in the list on a line of its own, from the icons on. */
    val nameRoom: Float get() = if (list) width - edge - LIST_END else width - 2 * besideTop - BESIDE_NAME

    companion object {
        /** The height of the sign and the battery, as in widget_body. */
        const val TOP = 16f
        /** The same in the list with the watch's name under them. */
        const val TOP_SMALL = 11f
        /** What the sign and the battery take of the name's line, with the gaps. */
        const val BESIDE_SIGN = 20f
        const val BESIDE_BATTERY = 26f
        const val BESIDE_NAME = BESIDE_SIGN + BESIDE_BATTERY
        /** What the Bluetooth sign takes of it, as in widget_body. */
        const val LINK = 12f
        /** Right of a value in the list. */
        const val LIST_END = 4f

        /** The layout for a place of [width] by [height] dp, as Android 12 picks it: the nearest of those that fit in it. */
        fun of(width: Int, height: Int): WidgetSize =
            entries.filter { it.width <= width && it.height <= height }
                .minByOrNull { (width - it.width) * (width - it.width) + (height - it.height) * (height - it.height) } ?: NARROWEST
    }
}

/**
 * The places of [count] values in a widget of [size]. The list and the one line share their room equally. Two lines of
 * cards: four stand two by two, three as one wide card above two, two as two wide ones, one alone, so that no card is
 * lower than with four and none stands beside an empty place.
 */
class WidgetGrid(val size: WidgetSize, val count: Int) {
    /** How many values stand in each line; the list is one of as many rows. */
    val lines: List<Int> = when {
        size.lines < 2 -> listOf(count)
        count == 4 -> listOf(2, 2)
        count == 3 -> listOf(1, 2)
        else -> List(count) { 1 }
    }

    /** What a value alone in the cards' place is drawn larger by. */
    private val grow: Float = when {
        size.list || size.lines == 1 -> 1f
        count == 1 -> ALONE
        count == 2 -> WIDE
        else -> 1f
    }

    /** The largest a value and its name are drawn, against their usual most: fewer rows leave each more height. */
    val valueGrows: Float get() = if (size.list) 1f + (HomeWidgetValues.SPOTS - count) * ROW_LESS else grow
    val icon: Float get() = size.icon * grow

    /** The room for a value beside [inARow] in its line: its width, and the height of its row or of what is in its card. */
    fun roomWidth(inARow: Int): Float =
        // The least width there is leaves nothing for the rounding of the distances to pixels: a number would break.
        if (size.list) size.width - size.edge - icon - size.gap - WidgetSize.LIST_END - if (size == WidgetSize.NARROWEST) 1f else 0f
        else (size.width - 2 * size.edge - (inARow - 1) * size.gap) / inARow - 2 * size.pad
    val roomHeight: Float get() {
        val left = size.height - size.edge - WidgetSize.TOP - size.underTop - size.edge
        return if (size.list) left / count else (left - (lines.size - 1) * size.gap) / lines.size - 2 * size.padY
    }

    private companion object {
        const val ALONE = 1.6f
        const val WIDE = 1.2f
        const val ROW_LESS = 0.15f
    }
}

/**
 * Draws [WidgetContent] as the launcher shows it. [context]: in the app's language. A tap on a value opens what
 * [window] gives for it, all around them [tap]. For a screen reader the widget itself says what is on top, each value what it is.
 */
class WidgetViews(private val context: Context, private val content: WidgetContent, private val look: WidgetLook, private val tap: PendingIntent?,
    private val hour24: Boolean = true, private val window: ((WidgetValue) -> PendingIntent)? = null) {
    private val res: Resources = context.resources
    private val locale: Locale = res.configuration.locales[0]
    private val density = res.displayMetrics.density

    private val sleep = content.sleepMin?.let { res.getString(R.string.widget_hours_minutes, it / 60, "%02d".format(Locale.US, it % 60)) } ?: NONE
    private val steps = TodayModel.steps(content.steps, locale)
    private val time = content.heart?.let { ClockText.time(it.at.hour, it.at.minute, hour24, locale) }
    private val strainDay = content.strain?.of?.let { it.format(DateText.pattern(locale, DateText.WEEKDAY)) }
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
        val cells = HomeWidgetValues.fitting(content.shown, size.most).map(::cell)
        val grid = WidgetGrid(size, cells.size)
        tint(R.id.widget_background) { it.surface }
        val name = content.name
        val nameLine = size.list && name != null
        val linked = content.link != null
        val small = size == WidgetSize.NARROWEST
        val full = name?.let { watchName(size.nameRoom, size, it) }
        var watch = full
        var signGoes = linked && size.oneSign
        // Beside the name the app's sign gives way where the name would be smaller or cut off for the Bluetooth sign.
        if (linked && !size.list && name != null && full != null) {
            val room = size.nameRoom - WidgetSize.LINK
            val less = watchName(room, size, name)
            signGoes = less.dp < full.dp || less.narrow != full.narrow || share(name, REGULAR, less.narrow) * less.dp > room
            watch = if (signGoes) watchName(room + WidgetSize.BESIDE_SIGN, size, name) else less
        }
        tint(R.id.widget_mark) { it.accent }
        tint(R.id.widget_mark_small) { it.accent }
        // A sign that gives way keeps its height: nothing under it moves.
        setViewVisibility(R.id.widget_mark, if (nameLine) View.GONE else if (signGoes) View.INVISIBLE else View.VISIBLE)
        // The narrowest has no room for a sign beside the battery.
        show(R.id.widget_mark_small, nameLine && !signGoes && size != WidgetSize.NARROWEST)
        show(R.id.widget_link, linked && !small)
        show(R.id.widget_link_small, linked && small)
        // There the battery is drawn smaller, so that the crossed out sign can still be read beside it.
        val less = if (linked && small) 1f else 0f
        pad(R.id.widget_battery, 4 * less, less, 0f, less)
        content.link?.let { on ->
            val id = if (small) R.id.widget_link_small else R.id.widget_link
            setImageViewResource(id, if (on) R.drawable.ic_widget_link else R.drawable.ic_widget_link_off)
            tint(id) { if (on) it.accent else it.muted }
        }
        pad(R.id.widget_watch, if (signGoes) 0f else WidgetSize.BESIDE_SIGN, 0f, WidgetSize.BESIDE_BATTERY + if (linked) WidgetSize.LINK else 0f, 0f)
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
        // The small Bluetooth sign stands in the room beside it, both in the middle: clear of the round corners.
        pad(R.id.widget_top, if (linked && small) 0f else beside, 0f, if (size.list) size.besideTop - WidgetSize.LIST_END - 2 * less else beside, if (nameLine) 0f else size.underTop - half)
        // The name's line comes off the rows. Only a recovery word on two lines stands that high; the numbers keep their size.
        val rowHeight = grid.roomHeight - if (nameLine) (WidgetSize.TOP_SMALL + (watch?.dp ?: 0f) * lineHeight - WidgetSize.TOP - size.underTop - NAME_LINE_TAKES) / cells.size else 0f

        val places = if (size.list) mapOf(R.id.widget_list to cells)
        else mapOf(R.id.widget_line1 to cells.take(grid.lines[0]), R.id.widget_line2 to cells.drop(grid.lines[0])).filterValues { it.isNotEmpty() }
        val names = names(grid, cells)
        for (id in listOf(R.id.widget_list, R.id.widget_line1, R.id.widget_line2)) {
            // A launcher may lay this over the picture before it.
            removeAllViews(id)
            show(id, id in places)
            places[id]?.let { line ->
                val room = grid.roomWidth(line.size)
                val values = values(grid, line, cells, room, names)
                val lines = if (names == null) 1 else line.maxOf { linesOf(name(it, room, names)) }
                line.forEach { cell -> addView(id, (if (size.list) row(grid, cell, values, room, names, rowHeight) else card(grid, cell, values, room, names, lines)).apply {
                    setContentDescription(R.id.widget_cell, spoken(cell.kind))
                    window?.invoke(cell.kind)?.let { setOnClickPendingIntent(R.id.widget_cell, it) }
                }) }
            }
        }
        setContentDescription(R.id.widget_root, spoken())
        tap?.let { setOnClickPendingIntent(R.id.widget_root, it) }
    }

    /**
     * One value with its [icon] ([edgeIcon]: the same at the left edge of its box, for the cards) or the [ring] in its place,
     * its [names], the full one first and then what may stand for it where that has no room, and the [time] or day it is of,
     * [under] it in the list in place of the name. [old]: in grey.
     */
    private class Cell(val kind: WidgetValue, val icon: Int, val edgeIcon: Int, val value: String, val names: List<String>, val ring: Picture? = null,
        val time: String? = null, val under: String? = null, val old: Boolean = false, val colour: (SwPalette) -> Color)

    private fun cell(value: WidgetValue): Cell = when (value) {
        WidgetValue.RECOVERY -> Cell(value, R.drawable.ic_widget_recovery, R.drawable.ic_widget_recovery_edge, recovery, names(R.string.recovery_title), ring) { it.sleep }
        WidgetValue.SLEEP -> Cell(value, R.drawable.ic_widget_sleep, R.drawable.ic_widget_sleep_edge, sleep, names(R.string.sleep_title)) { it.sleep }
        WidgetValue.SCORE -> Cell(value, R.drawable.ic_widget_score, R.drawable.ic_widget_score_edge, content.score?.toString() ?: NONE,
            names(R.string.today_card_score, R.string.today_small_score)) { it.sleep }
        WidgetValue.HEART -> Cell(value, R.drawable.ic_widget_heart, R.drawable.ic_widget_heart_edge, content.heart?.bpm?.toString() ?: NONE, names(R.string.today_small_heart),
            time = time, under = time?.let { res.getString(R.string.widget_heart_at, it) }, old = content.heart?.old == true) { it.heart }
        WidgetValue.STEPS -> Cell(value, R.drawable.ic_widget_steps, R.drawable.ic_widget_steps_edge, steps, names(R.string.steps)) { it.steps }
        WidgetValue.STRAIN -> Cell(value, R.drawable.ic_widget_strain, R.drawable.ic_widget_strain_edge, content.strain?.value?.toString() ?: NONE, names(R.string.cardio_strain),
            time = strainDay, under = strainDay, old = strainDay != null) { it.heart }
        WidgetValue.READINESS -> Cell(value, R.drawable.ic_widget_readiness, R.drawable.ic_widget_readiness_edge, content.readiness?.toString() ?: NONE,
            names(R.string.today_small_readiness, R.string.widget_readiness_lines)) { it.sleep }
        WidgetValue.HRV -> Cell(value, R.drawable.ic_widget_hrv, R.drawable.ic_widget_hrv_edge, content.hrv?.toString() ?: NONE, names(R.string.today_hrv)) { it.sleep }
        // An outline: the full heart is the heart rate now.
        WidgetValue.RESTING -> Cell(value, R.drawable.ic_widget_resting, R.drawable.ic_widget_resting_edge, content.resting?.toString() ?: NONE,
            names(R.string.resting_heart_rate, R.string.today_small_resting)) { it.heart }
    }

    private fun names(vararg ids: Int): List<String> = ids.map(res::getString)

    /** A size, dp, and whether in the narrow letters. */
    private class Type(val dp: Float, val narrow: Boolean = false)

    /** [lines]: of the longest name in its line of cards; a shorter one takes them too, so that the values stand on one baseline. */
    private fun card(grid: WidgetGrid, cell: Cell, values: Type, room: Float, names: Type?, lines: Int) = RemoteViews(context.packageName, R.layout.widget_card).apply {
        val size = grid.size
        val name = names?.let { name(cell, room, it) }?.let { it + "\n".repeat(lines - linesOf(it)) }
        val half = size.gap / 2
        pad(R.id.widget_cell, half, half, half, half)
        tint(R.id.widget_cell_card) { it.card }
        pad(R.id.widget_cell_inside, size.pad, size.padY, size.pad, size.padY)
        mark(grid, cell, cell.edgeIcon)
        value(size, cell, values, room, grid.roomHeight - grid.icon - (names?.dp ?: 0f) * linesOf(name) * LINE_HEIGHT)
        show(R.id.widget_cell_name, names != null)
        names?.let { text(R.id.widget_cell_name, name.orEmpty(), it, REGULAR) { p -> p.muted } }
        show(R.id.widget_cell_time, cell.time != null)
        cell.time?.let { text(R.id.widget_cell_time, it, fit(listOf(it), room - grid.icon - TIME_GAP_DP, REGULAR, names?.dp ?: NAME_SP, NAME_MIN_DP), REGULAR) { p -> p.muted } }
    }

    private fun row(grid: WidgetGrid, cell: Cell, values: Type, room: Float, names: Type?, high: Float) = RemoteViews(context.packageName, R.layout.widget_row).apply {
        val size = grid.size
        mark(grid, cell, cell.icon)
        pad(R.id.widget_cell_inside, size.gap, 0f, 0f, 0f)
        val twoLines = value(size, cell, values, room, high)
        // The heart rate never goes without its time, nor an earlier day's strain without its day: also where the names have no room.
        val under = (if (names == null) cell.time else cell.under ?: name(cell, room, names)).takeIf { !twoLines }
        show(R.id.widget_cell_name, under != null)
        under?.let { text(R.id.widget_cell_name, it, names ?: fit(listOf(it), room, REGULAR, timeAlone(size), NAME_MIN_DP), REGULAR) { p -> p.muted } }
    }

    /** The size of the watch's name: as large as its line allows, never too small to read; what does not fit then goes from its middle. */
    private fun watchName(room: Float, size: WidgetSize, name: String): Type {
        val most = if (size.list) NAME_MIN_DP else minOf(NAME_SP * res.configuration.fontScale, WATCH_MOST_DP)
        return fit(listOf(name), room, REGULAR, most, NAME_MIN_DP).let { Type(maxOf(it.dp, NAME_LEAST_DP), it.narrow) }
    }

    /** The longest name of [cell] that stands in [room] at the size of [names], which the last one always does. */
    private fun name(cell: Cell, room: Float, names: Type): String =
        cell.names.firstOrNull { n -> n.split('\n').all { share(it, REGULAR, names.narrow) * names.dp <= room } } ?: cell.names.last()

    /** What the size of the names is measured by: what stands under a value in the list, or its first name that is not too small to read in [room]. */
    private fun measured(size: WidgetSize, cell: Cell, room: Float): String = cell.under?.takeIf { size.list }
        ?: cell.names.firstOrNull { n -> n.split('\n').all { share(it, REGULAR, true) * NAME_LEAST_DP <= room } } ?: cell.names.last()

    private fun linesOf(text: String?): Int = (text?.count { it == '\n' } ?: 0) + 1

    /** The most of a time under a value where there are no names: the lowest sizes have less height for it. */
    private fun timeAlone(size: WidgetSize): Float = if (size.most < HomeWidgetValues.SPOTS) NAME_LEAST_DP else NAME_SP

    private fun RemoteViews.mark(grid: WidgetGrid, cell: Cell, icon: Int) {
        val ring = cell.ring
        show(R.id.widget_cell_ring, ring != null)
        show(R.id.widget_cell_icon, ring == null)
        val id = if (ring != null) R.id.widget_cell_ring else R.id.widget_cell_icon
        val px = (grid.icon * density).roundToInt()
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
    private fun RemoteViews.value(size: WidgetSize, cell: Cell, values: Type, room: Float, high: Float): Boolean {
        val ink = { p: SwPalette -> if (cell.old) p.muted else p.fg }
        val word = word(cell)
        val same = if (word == null) values else listOf(values, Type(values.dp, true)).firstOrNull { share(word, MEDIUM, it.narrow) * it.dp <= room }
        if (same != null) {
            text(R.id.widget_cell_value, cell.value, same, MEDIUM, ink)
            return false
        }
        val one = fit(listOf(cell.value), room, MEDIUM, values.dp, VALUE_MIN_DP)
        val lines = if (content.recovery == 3) res.getString(R.string.widget_recovery_3_lines) else cell.value.replaceFirst(' ', '\n')
        // In a card the smaller word stands on the baseline of the value beside it: that takes some of the height.
        val most = if (size.list) high / (2 * lineHeight) else (high - values.dp * descent) / (2 * lineHeight - descent)
        val two = fit(lines.split('\n'), room, MEDIUM, minOf(values.dp, most), VALUE_MIN_DP)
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
    private fun word(cell: Cell): String? = cell.value.takeIf { cell.kind == WidgetValue.RECOVERY && it != NONE }

    /** The one size of the values of a [line] of cards, or of the whole list. */
    private fun values(grid: WidgetGrid, line: List<Cell>, cells: List<Cell>, room: Float, names: Type?): Type {
        val size = grid.size
        val timed = size.list && cells.any { it.kind == WidgetValue.HEART || it.time != null }
        val under = if (names != null) names.dp * nameLines(size, cells, grid.roomWidth(grid.lines.max())) else if (timed) timeAlone(size) else 0f
        val high = (grid.roomHeight - under * LINE_HEIGHT - if (size.list) 0f else grid.icon + 2) / LINE_HEIGHT
        // Room for the longest a value can be, whatever the day has brought: the sizes stay the same all day.
        val texts = line.filter { word(it) == null }.map { it.value } + if (cells.any { it.kind == WidgetValue.STEPS }) TodayModel.steps(88_888, locale) else "888"
        return fit(texts, room, MEDIUM, minOf(VALUE_SP * grid.valueGrows * res.configuration.fontScale, high), VALUE_MIN_DP)
    }

    /** The most lines a name of [cells] takes. */
    private fun nameLines(size: WidgetSize, cells: List<Cell>, room: Float): Int = cells.maxOf { linesOf(measured(size, it, room)) }

    /** The one size of all names; null where they do not all fit, or leave the values too little height. */
    private fun names(grid: WidgetGrid, cells: List<Cell>): Type? {
        val size = grid.size
        if (!size.names) return null
        // A wide card has the room of the narrowest: one size for all.
        val room = grid.roomWidth(grid.lines.max())
        val texts = cells.map { measured(size, it, room) }.flatMap { it.split('\n') }
        val lines = nameLines(size, cells, room)
        // A name on two lines takes the height of the value: as small as it reads.
        val most = if (lines > 1) NAME_LEAST_DP else minOf(NAME_SP * res.configuration.fontScale, maxOf(NAME_SP, grid.roomHeight * NAME_SHARE))
        val type = fit(texts, room, REGULAR, most, NAME_MIN_DP)
        val left = (grid.roomHeight - type.dp * lines * LINE_HEIGHT - if (size.list) 0f else grid.icon + 2) / LINE_HEIGHT
        // Beside a name on two lines in the cards the recovery's word may need two of its own.
        val least = if (lines > 1 && !size.list && cells.any { it.kind == WidgetValue.RECOVERY }) 2 * VALUE_MIN_DP else VALUE_MIN_DP
        return type.takeIf { it.dp >= NAME_LEAST_DP && left >= least }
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

    /** What is on top, for a screen reader: the app, the watch where there are more, its battery, whether it is connected. */
    fun spoken(): String = listOfNotNull(
        res.getString(R.string.app_name),
        content.name,
        res.getString(R.string.battery_watch_line, content.battery?.let { BatteryScale.text(res, it.percent, it.steps) } ?: res.getString(R.string.recent_why_no_value_given)),
        content.link?.let { res.getString(if (it) R.string.device_connected else R.string.device_not_connected) },
    ).joinToString(". ")

    /** A value for a screen reader, with its full name. */
    fun spoken(value: WidgetValue): String = "${res.getString(value.title)}: ${said(value) ?: res.getString(R.string.recent_why_no_value_given)}"

    private fun said(value: WidgetValue): String? = when (value) {
        WidgetValue.RECOVERY -> content.recovery?.let { _ ->
            listOfNotNull(recovery, content.ring?.let { res.getString(R.string.recovery_step, it + 1, RecoverySteps.COUNT) }).joinToString(", ")
        }
        WidgetValue.SLEEP -> content.sleepMin?.let { res.getString(R.string.today_hours_minutes, it / 60, it % 60) }
        WidgetValue.SCORE -> content.score?.let { res.getString(R.string.widget_of_100_spoken, it) }
        WidgetValue.HEART -> content.heart?.let { res.getString(R.string.widget_heart_spoken, it.bpm, time) }
        WidgetValue.STEPS -> content.steps?.let { steps }
        WidgetValue.STRAIN -> content.strain?.let { s ->
            s.of?.let { res.getString(R.string.widget_strain_spoken, s.value, it.format(DateText.pattern(locale, DateText.LONG_WEEKDAY_DAY_MONTH))) } ?: s.value.toString()
        }
        WidgetValue.READINESS -> content.readiness?.let { res.getString(R.string.widget_of_100_spoken, it) }
        WidgetValue.HRV -> content.hrv?.let { "$it ms" }
        WidgetValue.RESTING -> content.resting?.toString()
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
