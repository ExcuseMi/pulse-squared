package io.github.excusemi.pulsesquared.flavor

import android.app.Application
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.remotehelp.RemoteSessionBar
import io.github.excusemi.pulsesquared.TabNav
import io.github.excusemi.pulsesquared.logupload.LogUpload
import io.github.excusemi.pulsesquared.remotehelp.RemoteHelp
import io.github.excusemi.pulsesquared.remotehelp.RemoteSession
import io.github.excusemi.pulsesquared.remotehelp.RemoteUi
import io.github.excusemi.pulsesquared.remotehelp.RemoteWake
import io.github.excusemi.pulsesquared.search.SearchContext
import io.github.excusemi.pulsesquared.search.SearchEntry
import io.github.excusemi.pulsesquared.search.SearchIcon
import io.github.excusemi.pulsesquared.ui.settings.LogUploadSection
import java.lang.ref.WeakReference

/** The testing build's support tools: log upload, watch data, the support ID and remote help. */
object TestingSupport : SupportTools {
    override fun start(app: Application, crashedBefore: Boolean) {
        // The notification frames in the log, without their words.
        org.avmedia.gshockapi.casio.NotificationFrameLog.on = true
        // Automatic log upload (off by default): the 30 minute job, and an upload soon after errors and the crash before.
        LogUpload.start(app, crashedBefore)
        // What Remote help set for the settings reads' connection interval (off by default).
        io.github.excusemi.pulsesquared.remotehelp.RemoteReadSpeed.install(app)
        // Remote help (off by default): asks the upload's server for signed commands every 5 minutes.
        RemoteHelp.start(app)
    }

    // The app's own log for the upload: numbered lines in files, so none is lost when logcat wraps before an upload.
    override fun logTree(app: Application): timber.log.Timber.Tree = LogUpload.logTree(app)

    override fun onWatchReady(context: Context) = RemoteHelp.ask(context)

    // Remote help's wake topic runs on the same terms as the ntfy subscriptions (and its servers follow them).
    override fun onNtfyHolding(context: Context, holding: Boolean) = RemoteWake.sync(context, holding)

    // Remote help's testing session opens pages through it.
    override fun attachTabs(nav: TabNav): () -> Unit {
        RemoteUi.tabNav = WeakReference(nav)
        return { if (RemoteUi.tabNav?.get() === nav) RemoteUi.tabNav = null }
    }

    @Composable
    override fun sessionUntil(): Long? = RemoteSession.window.collectAsState().value?.until

    @Composable
    override fun SessionBar(until: Long, modifier: Modifier) = RemoteSessionBar(until, modifier)

    @Composable
    override fun TroubleshootingRows() = LogUploadSection()

    override fun searchEntries(c: SearchContext, path: List<String>, route: String): List<SearchEntry> {
        val p = path + c.s(R.string.share_title)
        return listOf(
            SearchEntry("troubleshooting/share_log", c.s(R.string.share_log_title), null, p, route, icon = SearchIcon.SETTING),
            SearchEntry("troubleshooting/share_data", c.s(R.string.share_data_title), null, p, route, icon = SearchIcon.SETTING),
            // With the update rows of About.
            SearchEntry(io.github.excusemi.pulsesquared.update.STABLE_ROW_KEY, c.s(R.string.stable_row), c.s(R.string.stable_row_sub),
                c.appSettings(c.s(R.string.settings2_about), c.s(R.string.settings2_version)), io.github.excusemi.pulsesquared.Screens.About.route,
                words = STABLE_WORDS, icon = SearchIcon.SETTING),
            SearchEntry("troubleshooting/remote", c.s(R.string.remote_help_title), null, p, route, icon = SearchIcon.SETTING),
        )
    }

    private val STABLE_WORDS = listOf("stable", "leave testing", "stop testing", "stabiel", "stabiele versie", "testversie verlaten", "stabil", "stabile Version", "Testversion verlassen")

    override fun actorLabel(context: Context, actor: String): String? =
        if (actor == "Remote help") context.getString(R.string.remote_help_title) else null

    override val technicalLog = true

    override fun shareSecrets(context: Context): List<String> = LogUpload.settings(context).let { listOf(it.token, it.address) }
}
