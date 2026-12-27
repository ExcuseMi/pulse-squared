package io.github.excusemi.pulsesquared.ui.today

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.excusemi.pulsesquared.MainActivity
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.session.WatchList
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.widget.HomeWidgetWatch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A tap on the home screen widget: the app opens on Today of the watch the widget shows (the tabs follow [asked]). */
object TodayOpen {
    internal const val EXTRA = "open_today"
    private val _asked = MutableStateFlow(false)
    val asked: StateFlow<Boolean> = _asked

    fun intent(context: Context): Intent = Intent(context, MainActivity::class.java)
        .putExtra(EXTRA, true)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    fun pending(context: Context): PendingIntent =
        PendingIntent.getActivity(context, 0x57_01, intent(context), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** The activity's intent (its start or a new one): asks for Today once, over the watch list too. */
    fun onIntent(context: Context, intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA, false) != true) return
        intent.removeExtra(EXTRA)
        WatchList.hide()
        val chosen = HomeWidgetWatch.chosen(context)
        if (chosen == null) {
            // None opened: the one the widget shows, whether or not a watch is connected.
            OpenedWatch.openAtStart()
        } else if (OpenedWatch.address.value?.let(WatchIds::of) != chosen.id) {
            // As a tap on its card: it stays open when another watch connects.
            OpenedWatch.open(chosen.address, byPerson = true)
        }
        _asked.value = true
    }

    fun consumed() { _asked.value = false }
}
