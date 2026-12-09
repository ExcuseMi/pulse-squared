package io.github.excusemi.pulsesquared.utils

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * A screen's store writes off the main thread (the settings store waits for its disk write), one at a time in the
 * order they were made, and not cancelled when the screen goes.
 */
object StoreWrites {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    fun launch(what: String, block: suspend () -> Unit) {
        scope.launch { runCatching { block() }.onFailure { Timber.w(it, "Store write failed: %s", what) } }
    }
}
