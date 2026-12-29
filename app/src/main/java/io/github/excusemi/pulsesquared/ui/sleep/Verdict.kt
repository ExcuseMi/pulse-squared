package io.github.excusemi.pulsesquared.ui.sleep

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import io.github.excusemi.pulsesquared.history.NightRow
import io.github.excusemi.pulsesquared.insights.InsightsDb
import io.github.excusemi.pulsesquared.insights.InsightsSettings
import io.github.excusemi.pulsesquared.insights.ReadinessResult
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import kotlinx.coroutines.flow.map

/** The app's readiness of a morning as a screen gets it: still being read, or read (null: none, or switched off). */
sealed interface ReadinessLoad {
    data object Loading : ReadinessLoad
    data class Done(val result: ReadinessResult?) : ReadinessLoad
}

/** The readiness of the morning after the watch's [night] from the insights store, while its switch is on. Without a night there is none. */
@Composable
fun readinessOf(night: NightRow): ReadinessLoad {
    val context = LocalContext.current
    val changes by InsightsSettings.changes.collectAsState()
    val on = remember(changes) { runCatching { InsightsSettings(context).readiness }.getOrDefault(false) }
    if (!on) return ReadinessLoad.Done(null)
    val flow = remember(night) {
        runCatching { InsightsDb.get(context).dao().watchReadiness(night.date).map<_, ReadinessLoad> { ReadinessLoad.Done(it?.resultFor(night)) } }.getOrNull()
    } ?: return ReadinessLoad.Done(null)
    // Another night starts as being read, never with the readiness of the one before.
    val v by androidx.compose.runtime.key(night) { flow.collectAsState(ReadinessLoad.Loading) }
    return v
}

/** Where a night's one verdict comes from: the watch's recovery status, or the app's readiness score. */
enum class VerdictSource { WATCH, APP }

/**
 * A night's one verdict: [status] on the watch's scale (1 very poor to 6 very good), [score] the app's readiness (0 to
 * 100) only when that is the source, so no two scores compete. [disagree]: both had one and they differ by a level.
 */
data class Verdict(val status: Int, val source: VerdictSource, val score: Int? = null, val disagree: Boolean = false)

/** Merges the watch's recovery status and the app's readiness into one verdict. Pure. */
object VerdictModel {
    /** The app's readiness on the watch's six steps. */
    fun statusOf(score: Int): Int = when {
        score >= 85 -> 6
        score >= 70 -> 5
        score >= 55 -> 4
        score >= 40 -> 3
        score >= 25 -> 2
        else -> 1
    }

    /** Poor (1 to 2), middling (3 to 4) or good (5 to 6): two verdicts differ when their levels do. */
    fun level(status: Int): Int = (status - 1) / 2

    /**
     * One verdict, or null without either. Both there and agreeing: the watch's. Disagreeing: the one based on more
     * data, the watch's (its measurement of the night against its own usual values of weeks) unless it has no usual
     * value yet, then the app's (up to 14 nights).
     */
    fun of(r: Recovery?, readiness: ReadinessResult?): Verdict? {
        val watch = r?.status
        val app = (readiness as? ReadinessResult.Score)?.score
        if (watch == null) return app?.let { Verdict(statusOf(it), VerdictSource.APP, it) }
        if (app == null) return Verdict(watch, VerdictSource.WATCH)
        val disagree = level(watch) != level(statusOf(app))
        val watchLearning = r.hrvUsual == null && r.beatUsual == null && r.heartUsual == null && r.breathingUsual == null
        return if (disagree && watchLearning) Verdict(statusOf(app), VerdictSource.APP, app, disagree = true)
        else Verdict(watch, VerdictSource.WATCH, disagree = disagree)
    }

    private val logged = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Logs once per night which source was used when the two disagreed. */
    fun logChoice(date: String, v: Verdict, r: Recovery?, readiness: ReadinessResult?) {
        if (!v.disagree || !logged.add(date)) return
        val app = (readiness as? ReadinessResult.Score)?.score
        runCatching {
            AppLog.log(LogSource.App, "Recovery verdict of $date: watch status ${r?.status}, readiness $app disagree; used ${v.source.name.lowercase()}" +
                if (v.source == VerdictSource.APP) " (the watch has no usual values yet)" else " (the watch's usual values cover more nights)")
        }
    }
}
