package io.github.excusemi.pulsesquared.update

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import io.github.excusemi.pulsesquared.flavor.AppUpdates
import io.github.excusemi.pulsesquared.flavor.DevicesUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The built-in updater behind [AppUpdates] (the beta and github builds; each names its source in [UpdateSources]). */
object SelfUpdates : AppUpdates {
    override fun start(context: Context) = Updater.start(context)

    override fun onForeground(context: Context) = Updater.onForeground(context)

    override fun onUpdated(context: Context) = SelfInstaller.cancelNotification(context)

    @Composable
    override fun aboutRows(): List<@Composable () -> Unit> = aboutUpdateRows()

    @Composable
    override fun devicesUpdate(): DevicesUpdate {
        val context = LocalContext.current
        val status by Updater.status.collectAsState()
        val ready by Updater.ready.collectAsState()
        // The waiting file's version name and what's new line: read off the main thread.
        val waiting by produceState<Updater.Waiting?>(null, ready, status) {
            value = if (ready) withContext(Dispatchers.IO) { runCatching { Updater.waiting(context) }.getOrNull() } else null
        }
        // The Devices page shows the row: seen.
        LaunchedEffect(waiting?.code) { if (waiting != null) withContext(Dispatchers.IO) { Updater.markSeen(context) } }
        val step by InstallGate.step.collectAsState()
        return DevicesUpdate(waiting?.name, status, waiting?.whatsNew, installing = step?.let { installLine(it) })
    }

    @Composable
    override fun newUpdate(): Boolean = Updater.unseen.collectAsState().value

    override fun markSeen(context: Context) = Updater.markSeen(context)

    override fun checkNow(context: Context) = Updater.checkNow(context)

    override fun install(context: Context) { Updater.install(context) }
}
