package io.github.excusemi.pulsesquared.ui.today

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import io.github.excusemi.pulsesquared.MainActivity
import io.github.excusemi.pulsesquared.session.OpenedWatch
import io.github.excusemi.pulsesquared.session.WatchList
import io.github.excusemi.pulsesquared.ui.detail.Measure
import io.github.excusemi.pulsesquared.watch.WatchIds
import io.github.excusemi.pulsesquared.watch.WatchNames
import io.github.excusemi.pulsesquared.widget.HomeWidgetWatch
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A tap on the home screen widget: the app opens on Today, or on a value's own page over it, of the watch the widget shows (the tabs follow [asked]). */
object TodayOpen {
    /** What a tap opens: Today, the Sleep tab, or a [measure]'s page. */
    enum class Page(val measure: Measure? = null) { TODAY, SLEEP, STEPS(Measure.STEPS), HEART(Measure.HEART), CARDIO(Measure.CARDIO) }

    internal const val EXTRA = "open_today"
    private const val WATCH = "open_today_watch"
    private const val SCHEME = "pulsesquared-widget"
    private val _asked = MutableStateFlow<Page?>(null)
    val asked: StateFlow<Page?> = _asked

    /** [watch]: the id of the one the widget was set to; null: the one open in the app. The address keeps the intents of one page and watch apart from the others'. */
    fun intent(context: Context, page: Page = Page.TODAY, watch: String? = null): Intent = Intent(context, MainActivity::class.java)
        .setData(Uri.fromParts(SCHEME, page.name.lowercase(Locale.ROOT) + "/" + watch.orEmpty(), null))
        .putExtra(EXTRA, page.name)
        .putExtra(WATCH, watch)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    fun pending(context: Context, page: Page = Page.TODAY, watch: String? = null): PendingIntent =
        PendingIntent.getActivity(context, 0x57_01 + page.ordinal, intent(context, page, watch), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /**
     * The [intent] the activity was first made with; null when it is a used one. Made again (the app was ended, another font size or language) it has the
     * [saved] state and that same intent, used by then; from the recent apps it is a used one too. Then the app goes on where
     * it was. A tap now, also the one it is made again for, never comes here: Android gives it to [onIntent] right after.
     * The same holds for the taps on the app's notifications ([io.github.excusemi.pulsesquared.wakeup.WakeUpOpen] and the live workout's).
     */
    fun unused(intent: Intent?, saved: Bundle?): Intent? =
        intent?.takeIf { saved == null && it.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0 }

    fun onCreate(context: Context, intent: Intent?, saved: Bundle?) = onIntent(context, unused(intent, saved))

    /** The activity's intent (its start or a new one): asks for its page once, over the watch list too. */
    fun onIntent(context: Context, intent: Intent?) {
        val name = intent?.getStringExtra(EXTRA) ?: return
        val watch = intent.getStringExtra(WATCH)
        intent.removeExtra(EXTRA)
        WatchList.hide()
        val chosen = watch?.let { id -> WatchNames.paired(context).firstOrNull { it.id == id } } ?: HomeWidgetWatch.chosen(context)
        if (chosen == null) {
            // None opened: the one the widget shows, whether or not a watch is connected.
            OpenedWatch.openAtStart()
        } else if (OpenedWatch.address.value?.let(WatchIds::of) != chosen.id) {
            // As a tap on its card: it stays open when another watch connects.
            OpenedWatch.open(chosen.address, byPerson = true)
        }
        _asked.value = Page.entries.firstOrNull { it.name == name } ?: Page.TODAY
    }

    fun consumed() { _asked.value = null }
}
