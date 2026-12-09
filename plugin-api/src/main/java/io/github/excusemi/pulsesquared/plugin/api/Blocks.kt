package io.github.excusemi.pulsesquared.plugin.api

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * What a plugin shows as data, drawn by the host in its own design (light, dark, any language): never a layout of the
 * plugin's own. Every text is the plugin's; the host adds nothing but layout (and its own "Save", range names and the
 * camera's one line). Since 0.4.14.
 */
sealed interface UiBlock {
    /** A big number: [value] with its [unit], [sub] a line under it. */
    data class Value(val label: String, val value: String, val unit: String? = null, val sub: String? = null, val tone: UiTone = UiTone.NORMAL) : UiBlock

    /** [value] of [max] as a bar. */
    data class Meter(val label: String, val value: Double, val max: Double, val sub: String? = null) : UiBlock

    /**
     * A chart in the host's chart look: [points] in their order, evenly spaced; or up to two [series] over the same
     * slots, named in a legend (since 0.4.27). [goal] a level across it with its label. [ranges] (time points only):
     * the host offers that much of the end of the points ([ChartRange]), [range] shown first. Since 0.4.27 also zoom
     * and a tapped slot's values, as the app's own charts.
     */
    data class Chart(
        val label: String,
        val bars: Boolean,
        val points: List<Point>,
        val yUnit: String? = null,
        val series: List<Series> = emptyList(),
        val goal: Goal? = null,
        val ranges: List<ChartRange> = emptyList(),
        val range: ChartRange? = null,
    ) : UiBlock {
        /** One point: [at] an epoch millisecond when [time], else a plain number; [y] null is a gap. */
        data class Point(val at: Double, val time: Boolean, val y: Double?)

        /** One named line or bar series. Since 0.4.27. */
        data class Series(val label: String, val points: List<Point>)

        /** A level across the chart: a goal or a limit, with its text. Since 0.4.27. */
        data class Goal(val y: Double, val label: String? = null)

        /** Every series to draw: [series], else [points] as one named by the chart's label. */
        val all: List<Series> get() = series.ifEmpty { listOf(Series(label, points)) }
    }

    /**
     * Rows: a title, a line under it and a value at the end. With an [id] (since 0.4.27) a row with its own id can be
     * tapped ([UiEvent.Item]); its [Item.actions] are that row's menu.
     */
    data class Rows(val label: String?, val items: List<Item>, val id: String? = null) : UiBlock {
        data class Item(val title: String, val sub: String? = null, val trailing: String? = null, val id: String? = null, val actions: List<UiOption> = emptyList())
    }

    data class Text(val text: String) : UiBlock

    /** A small remark; [tone] WARN or BAD marks it as a warning. */
    data class Note(val text: String, val tone: UiTone = UiTone.NORMAL) : UiBlock

    /** Something to tap: the host tells the plugin its [id]. */
    data class Button(val id: String, val label: String) : UiBlock

    /**
     * A field the person fills in and saves ([UiEvent.Input]): a [type] number (with [unit], [min], [max], [step]),
     * text, date ("YYYY-MM-DD") or time ("HH:MM"); [value] the current one, [button] the save button's text (null: the
     * host's own "Save"). The host checks [min] and [max] before it delivers. Since 0.4.27.
     */
    data class Input(
        val id: String,
        val label: String,
        val type: InputType,
        val value: String? = null,
        val unit: String? = null,
        val min: Double? = null,
        val max: Double? = null,
        val step: Double? = null,
        val placeholder: String? = null,
        val button: String? = null,
    ) : UiBlock

    /** One of [options]; [value] the picked id. Since 0.4.27. */
    data class Choice(val id: String, val label: String, val options: List<UiOption>, val value: String? = null) : UiBlock

    /** An on/off switch. Since 0.4.27. */
    data class Toggle(val id: String, val label: String, val value: Boolean) : UiBlock

    /**
     * A row that opens the host's camera to read one barcode or QR code of [formats] (empty: all) and delivers its text
     * ([UiEvent.Scan]); the plugin never gets the camera or a picture. Since 0.4.27.
     */
    data class Scan(val id: String, val label: String, val formats: Set<ScanFormat> = emptySet()) : UiBlock
}

/** An id with the plugin's text for it: a choice's option, a row's action. Since 0.4.27. */
data class UiOption(val id: String, val label: String)

/** What a [UiBlock.Input] holds. Since 0.4.27. */
enum class InputType { NUMBER, TEXT, DATE, TIME }

/** The codes a [UiBlock.Scan] reads. Since 0.4.27. */
enum class ScanFormat { EAN13, EAN8, UPCA, UPCE, CODE128, QR }

/** How much of a time chart the host shows: the last 7, 30 or 365 days of its points. Since 0.4.27. */
enum class ChartRange(val days: Int) { WEEK(7), MONTH(30), YEAR(365) }

/** What the person did with a plugin's blocks ([BlockRenderer.Blocks]). Since 0.4.27. */
sealed interface UiEvent {
    /** A tapped button. */
    data class Button(val id: String) : UiEvent

    /** A saved [UiBlock.Input]: a number as a Double, a text, a date "YYYY-MM-DD" or a time "HH:MM". */
    data class Input(val id: String, val value: Any) : UiEvent

    data class Choice(val id: String, val value: String) : UiEvent

    data class Toggle(val id: String, val value: Boolean) : UiEvent

    /** Row [item] of list [list] tapped, or its [action] picked from the row's menu. */
    data class Item(val list: String, val item: String, val action: String? = null) : UiEvent

    /** A code read by [UiBlock.Scan] [id]: its text and its format. */
    data class Scan(val id: String, val value: String, val format: ScanFormat) : UiEvent
}

/** How a [UiBlock.Value] or [UiBlock.Note] reads. Since 0.4.14. */
enum class UiTone { NORMAL, GOOD, WARN, BAD }

/**
 * One card a plugin adds to the Today screen ([PluginUi.todayCards]): its [title] (the host sorts the cards by it) and
 * [blocks]. A tap opens the page of the user plugin [userPlugin], else the plugin's own page. [beta]: the plugin is
 * still being tried out, marked by the title (since 0.4.27; the host marks a [WatchPlugin.beta] plugin's cards itself). Since 0.4.14.
 */
data class PluginCard(val id: String, val title: String, val blocks: List<UiBlock>, val userPlugin: String? = null, val beta: Boolean = false) {
    companion object {
        /** The blocks of a card the Today screen shows (a chart counts as one; fields, buttons and scans stay on the page). */
        const val MAX_TODAY_BLOCKS = 3
    }
}

/** Draws [UiBlock]s in the host's design. Since 0.4.14; [UiEvent] in place of a button's id since 0.4.27. */
fun interface BlockRenderer {
    /** [blocks] one under the other, in a column of the caller; [onEvent] gets what the person did (null: nothing can be tapped or filled in). */
    @Composable
    fun Blocks(blocks: List<UiBlock>, onEvent: ((UiEvent) -> Unit)?)
}

/** The host's [BlockRenderer], set around every screen of the app and of a plugin; null outside the app. Since 0.4.14. */
val LocalBlockRenderer = staticCompositionLocalOf<BlockRenderer?> { null }
