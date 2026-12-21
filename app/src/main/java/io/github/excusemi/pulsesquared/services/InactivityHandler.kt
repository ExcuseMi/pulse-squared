/*
 * Created by Ivo Zivkov (izivkov@gmail.com) on 2022-03-30, 9:09 a.m.
 * Copyright (c) 2022 . All rights reserved.
 * Last modified 2022-03-30, 9:09 a.m.
 */

package io.github.excusemi.pulsesquared.services

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.time.Duration

/**
 * Calls [onInactivity] after [timeout] without an interaction. While [paused] (a sheet or dialog has the screen: its
 * touches do not reach the page) the time runs again instead, so an edit in a sheet is never left for Today.
 */
class InactivityHandler(
    private val timeout: Duration,
    private val paused: () -> Boolean = { false },
    private val onInactivity: () -> Unit
) {
    private data class InactivityState(
        val lastInteractionTime: Long = System.currentTimeMillis(),
        val monitoringJob: Job? = null
    )

    private val state = MutableStateFlow(InactivityState())

    fun registerInteraction() {
        state.value = state.value.copy(lastInteractionTime = System.currentTimeMillis())
    }

    /** The page window got the focus back (a sheet or dialog closed): the time starts again, so it does not run out at once. */
    fun pageFocusChanged(hasFocus: Boolean) {
        if (hasFocus) registerInteraction()
    }

    fun startMonitoring() {
        val newJob = createMonitoringJob()
        state.value = state.value.copy(monitoringJob = newJob)
    }

    fun stopMonitoring() {
        state.value.monitoringJob?.cancel()
        state.value = state.value.copy(monitoringJob = null)
    }

    private fun createMonitoringJob(): Job =
        CoroutineScope(Dispatchers.Main).launch {
            state.collectLatest { currentState ->
                delay(timeout.inWholeMilliseconds)
                checkInactivity(currentState.lastInteractionTime)
            }
        }

    private fun checkInactivity(lastInteraction: Long) {
        if (isInactive(lastInteraction)) {
            if (paused()) registerInteraction() else onInactivity()
        }
    }

    private fun isInactive(lastInteraction: Long): Boolean =
        System.currentTimeMillis() - lastInteraction >= timeout.inWholeMilliseconds
}
