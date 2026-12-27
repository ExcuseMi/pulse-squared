package io.github.excusemi.pulsesquared.widget

import android.content.Context
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import io.github.excusemi.pulsesquared.watch.WatchNames

/**
 * Whose values the home screen widgets show (App settings > Home screen widget), one choice for all of them: the watch
 * open in the app, or one paired watch. Kept as the app's own id of the watch, which it keeps when it is renamed or
 * paired again. A chosen watch that is not paired now counts as no choice.
 */
object HomeWidgetWatch {
    const val KEY = "home_widget_watch"

    /** [id] null: the one open in the app. */
    fun set(context: Context, id: String?) {
        if (id == null) LocalDataStorage.delete(context, KEY) else LocalDataStorage.put(context, KEY, id)
        HomeWidget.poke(context)
    }

    private fun stored(context: Context): String? = LocalDataStorage.get(context, KEY)?.takeIf { it.isNotBlank() }

    /** The chosen one of the [paired] watches; null: the one open in the app. */
    fun chosen(context: Context, paired: List<WatchNames.Paired>): WatchNames.Paired? = of(stored(context), paired)

    /** [chosen], for a tap on the widget: the paired watches are only looked up when one was chosen. */
    fun chosen(context: Context): WatchNames.Paired? = stored(context)?.let { of(it, WatchNames.paired(context)) }

    /** Its data was deleted: the choice goes with it. */
    fun forget(context: Context, id: String) {
        if (stored(context) == id) set(context, null)
    }

    /** With one watch there is nothing to choose. Pure. */
    fun of(stored: String?, paired: List<WatchNames.Paired>): WatchNames.Paired? =
        if (paired.size < 2) null else paired.firstOrNull { it.id == stored }
}
