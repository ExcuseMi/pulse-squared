package io.github.excusemi.pulsesquared.flavor

import android.app.Application
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.excusemi.pulsesquared.TabNav
import io.github.excusemi.pulsesquared.search.SearchContext
import io.github.excusemi.pulsesquared.search.SearchEntry

/**
 * What only the testing build has: log upload, watch data upload, the support ID, remote help and the move from the
 * old app. The app reaches them only through [Flavor.support]; the github build uses [NoSupport], so its
 * rows, cards and jobs are not there at all.
 */
interface SupportTools {
    /** At the app's start, after the App log and the crash check ([crashedBefore]: the run before crashed). */
    fun start(app: Application, crashedBefore: Boolean)

    /** A watch's link is ready. */
    fun onWatchReady(context: Context)

    /** The ntfy subscriptions run ([holding]) or not: a wake topic can run on the same terms. */
    fun onNtfyHolding(context: Context, holding: Boolean)

    /** The tabs' navigation, for tools that open pages; the returned function lets go of it. */
    fun attachTabs(nav: TabNav): () -> Unit

    /** Until when (epoch ms) a session runs that shows a bar over every screen; null: none. */
    @Composable
    fun sessionUntil(): Long?

    /** The bar over every screen while [sessionUntil] is set. */
    @Composable
    fun SessionBar(until: Long, modifier: Modifier)

    /** Settings > Troubleshooting, under the App log row. */
    @Composable
    fun TroubleshootingRows()

    /** Search rows of Troubleshooting ([path] and [route] are the page's). */
    fun searchEntries(c: SearchContext, path: List<String>, route: String): List<SearchEntry>

    /** The name of an actor these tools log changes under (Today's "changed by"); null: not theirs. */
    fun actorLabel(context: Context, actor: String): String?

    /** Values the shared App log masks besides the usual ones (a server address and token). */
    fun shareSecrets(context: Context): List<String>

    /** The Activity page's Technical log filter (the raw App log lines in English). */
    val technicalLog: Boolean

    /** A Timber tree planted next to the logcat one, at the start (the testing build keeps its own log); null: none. */
    fun logTree(app: Application): timber.log.Timber.Tree? = null
}

/** No support tools (the github build). */
object NoSupport : SupportTools {
    override fun start(app: Application, crashedBefore: Boolean) {}
    override fun onWatchReady(context: Context) {}
    override fun onNtfyHolding(context: Context, holding: Boolean) {}
    override fun attachTabs(nav: TabNav): () -> Unit = {}
    @Composable override fun sessionUntil(): Long? = null
    @Composable override fun SessionBar(until: Long, modifier: Modifier) {}
    @Composable override fun TroubleshootingRows() {}
    override fun searchEntries(c: SearchContext, path: List<String>, route: String): List<SearchEntry> = emptyList()
    override fun actorLabel(context: Context, actor: String): String? = null
    override fun shareSecrets(context: Context): List<String> = emptyList()
    override val technicalLog = false
}
