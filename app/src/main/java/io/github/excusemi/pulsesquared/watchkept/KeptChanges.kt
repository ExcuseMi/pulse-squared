package io.github.excusemi.pulsesquared.watchkept

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * A count that moves each time a watch's kept values are stored (its alarms, cities, the values read from it): a
 * drawing that shows them (the LCD's alarm mark, its weekday language) reads them again at once. Memory only.
 */
object KeptChanges {
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version

    fun changed() { _version.update { it + 1 } }
}
