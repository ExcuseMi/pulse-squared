package io.github.excusemi.pulsesquared.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import io.github.excusemi.pulsesquared.i18n.AppLanguage
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.settings.HomeWidgetChoiceScreen

/** What one placed widget shows, opened by the launcher when the widget is held; Back returns to the home screen. */
class HomeWidgetChoiceActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLanguage.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        // Any app can start it: only for a widget that is this app's.
        if (HomeWidget.all(this).none { it.id == id }) {
            finish()
            return
        }
        // A launcher that opens it at placing keeps the widget however the page is left: there is nothing that must be chosen.
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        enableEdgeToEdge()
        setContent {
            PulseSquaredTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { HomeWidgetChoiceScreen(id, onBack = ::finish) }
            }
        }
    }
}
