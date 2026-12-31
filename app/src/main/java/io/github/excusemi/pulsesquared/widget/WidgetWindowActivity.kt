package io.github.excusemi.pulsesquared.widget

import android.app.PendingIntent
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
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.i18n.AppLanguage
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.today.TodayOpen
import io.github.excusemi.pulsesquared.ui.today.WidgetWindowContent
import io.github.excusemi.pulsesquared.watch.WatchNames

/**
 * One value of a home screen widget in a small window over the home screen, opened by a tap on it: the value with what is behind it,
 * from what is stored ([WidgetWindow]). In a task of its own: the app stays where it is. It ends as soon as it is out of sight.
 */
class WidgetWindowActivity : ComponentActivity() {
    /** The [value] tapped, the watch its widget was set to ([asked]; null: the one open in the app) and the one that is now ([watch]). */
    private data class Shown(val value: WidgetValue, val asked: String?, val watch: String, val title: String, val anyWatch: Boolean)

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
                        val ui by remember { WidgetWindow.of(applicationContext, s.watch, s.value) }.collectAsStateWithLifecycle(null)
                        WidgetWindowContent(s.value, ui, s.title, s.anyWatch, nightHeart = { WidgetWindow.nightHeart(applicationContext, s.watch, it) }, onClose = ::close, onOpen = { openApp(s) })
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
        shown = Shown(value, asked, watch, paired.takeIf { it.size > 1 }?.firstOrNull { it.id == watch }?.name ?: getString(R.string.app_name), paired.isNotEmpty())
    }

    /** The value's page in the app. */
    private fun openApp(s: Shown) {
        startActivity(TodayOpen.intent(this, s.value.opens, s.asked))
        close()
    }

    private fun close() { if (!isFinishing) finishAndRemoveTask() }

    companion object {
        private const val VALUE = "widget_window_value"
        private const val WATCH = "widget_window_watch"
        private const val SCHEME = "pulsesquared-widget-window"

        /** [value] of a widget; [watch] as for [TodayOpen.intent]. The address keeps the intents of each value and watch apart. */
        fun intent(context: Context, value: WidgetValue, watch: String?): Intent = Intent(context, WidgetWindowActivity::class.java)
            .setData(Uri.fromParts(SCHEME, "${value.id}/${watch.orEmpty()}", null))
            .putExtra(VALUE, value.id)
            .putExtra(WATCH, watch)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        fun pending(context: Context, value: WidgetValue, watch: String?): PendingIntent =
            PendingIntent.getActivity(context, 0, intent(context, value, watch), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}
