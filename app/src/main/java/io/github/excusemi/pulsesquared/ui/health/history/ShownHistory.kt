package io.github.excusemi.pulsesquared.ui.health.history

import android.content.Context
import io.github.excusemi.pulsesquared.history.HistoryDao
import io.github.excusemi.pulsesquared.history.HistoryDb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn

/**
 * The watch whose history the Today, Sleep and Workouts screens show, as it changes: the connected (or opened) watch,
 * else the last one ([io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast]). Asked again when another watch
 * is opened, a link comes up or goes, and after each stored read: a screen made before any watch was known (first run)
 * moves to the watch's history once it is known, and opening another watch shows that watch's days.
 */
object ShownHistory {
    /** Each change of the shown watch's key; the first value at once. */
    fun keys(context: Context): Flow<String> {
        val app = context.applicationContext
        return combine(
            io.github.excusemi.pulsesquared.session.OpenedWatch.address,
            io.github.excusemi.pulsesquared.watch.PerWatch.liveFlow,
            io.github.excusemi.pulsesquared.ui.health.H5600Session.storedCount,
            io.github.excusemi.pulsesquared.history.WorkoutStore.storedCount,
        ) { _, _, _, _ -> io.github.excusemi.pulsesquared.watch.CurrentWatch.keyOrLast(app) }
            .distinctUntilChanged().flowOn(Dispatchers.IO)
    }

    /** The history of the watch with key [key]. */
    fun dao(context: Context, key: String): HistoryDao = HistoryDb.forWatch(context, key).dao()
}
