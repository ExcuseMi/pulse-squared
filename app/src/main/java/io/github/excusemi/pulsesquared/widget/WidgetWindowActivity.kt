package io.github.excusemi.pulsesquared.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.excusemi.pulsesquared.i18n.AppLanguage
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.today.TodayOpen
import io.github.excusemi.pulsesquared.ui.today.WidgetWindowContent
import io.github.excusemi.pulsesquared.watch.WatchNames

/**
 * A value of a home screen widget in a small window over the home screen, opened by a tap on it: the value with what is behind it, and beside it
 * the other values that widget shows, from what is stored ([WidgetWindow]). In a task of its own: the app stays where it is. It ends as soon as it is out of sight.
 */
class WidgetWindowActivity : ComponentActivity() {
    /** The [value] tapped among the [values] of its widget, the watch that was set to ([asked]; null: the one open in the app) and the one that is now ([watch], its [name] where there are more). */
    private data class Shown(val value: WidgetValue, val values: List<WidgetValue>, val asked: String?, val watch: String, val name: String?, val anyWatch: Boolean)

    private var shown by mutableStateOf<Shown?>(null)

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLanguage.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        show(intent)
        setContent {
            PulseSquaredTheme {
                // The bars are over the dimmed home screen, dark in either theme.
                SideEffect { WindowCompat.getInsetsController(window, window.decorView).run { isAppearanceLightStatusBars = false; isAppearanceLightNavigationBars = false } }
                shown?.let { s ->
                    key(s) {
                        WidgetWindowContent(s.values, ui = { value ->
                            val ui by remember(value) { WidgetWindow.of(applicationContext, s.watch, value) }.collectAsStateWithLifecycle(null)
                            ui
                        }, start = s.value, watch = s.name, anyWatch = s.anyWatch, nightHeart = { WidgetWindow.nightHeart(applicationContext, s.watch, it) },
                            onShown = { title = getString(it.title) }, onClose = ::close, onOpen = { openApp(it, s.asked) })
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        show(intent)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) close()
    }

    private fun show(intent: Intent) {
        val value = WidgetValue.entries.firstOrNull { it.id == intent.getStringExtra(VALUE) } ?: return close()
        val asked = intent.getStringExtra(WATCH)
        val paired = WatchNames.paired(this)
        val watch = HomeWidget.watch(this, asked, paired)
        title = getString(value.title)
        // As on the widget: the watch is only named where there are more.
        shown = Shown(value, values(intent, value), asked, watch, paired.takeIf { it.size > 1 }?.firstOrNull { it.id == watch }?.name, paired.isNotEmpty())
    }

    /** The values of the widget the [intent] is of, as it was drawn, less what was taken out of it since; only [tapped] when that widget is gone. */
    private fun values(intent: Intent, tapped: WidgetValue): List<WidgetValue> {
        val widget = intent.getIntExtra(WIDGET, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (widget !in HomeWidget.placed(this)) return listOf(tapped)
        val now = HomeWidgetValues.spots(this, widget)
        return intent.getStringArrayExtra(VALUES).orEmpty().distinct().mapNotNull { id -> WidgetValue.entries.firstOrNull { it.id == id } }
            .filter { it == tapped || it in now }.takeIf { tapped in it } ?: listOf(tapped)
    }

    /** The [value]'s page in the app. */
    private fun openApp(value: WidgetValue, watch: String?) {
        startActivity(TodayOpen.intent(this, value.opens, watch))
        close()
    }

    private fun close() { if (!isFinishing) finishAndRemoveTask() }

    companion object {
        private const val VALUE = "widget_window_value"
        private const val WATCH = "widget_window_watch"
        private const val WIDGET = "widget_window_widget"
        private const val VALUES = "widget_window_values"
        private const val SCHEME = "pulsesquared-widget-window"

        /**
         * [value] of the widget with the launcher's id [widget], which shows [values]; [watch] as for [TodayOpen.intent]. The address has all of them: Android
         * tells intents apart by it and not by their extras, so those of two widgets, of two sizes of one and of a changed one stay apart.
         */
        fun intent(context: Context, value: WidgetValue, watch: String?, widget: Int = AppWidgetManager.INVALID_APPWIDGET_ID, values: List<WidgetValue> = listOf(value)): Intent = Intent(context, WidgetWindowActivity::class.java)
            .setData(Uri.fromParts(SCHEME, "${value.id}/${watch.orEmpty()}/$widget/${values.joinToString(",") { it.id }}", null))
            .putExtra(VALUE, value.id)
            .putExtra(WATCH, watch)
            .putExtra(WIDGET, widget)
            .putExtra(VALUES, values.map { it.id }.toTypedArray())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        fun pending(context: Context, value: WidgetValue, watch: String?, widget: Int, values: List<WidgetValue>): PendingIntent =
            PendingIntent.getActivity(context, 0, intent(context, value, watch, widget, values), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}
