package io.github.excusemi.pulsesquared.services

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.session.SessionManager
import io.github.excusemi.pulsesquared.utils.LocalDataStorage
import javax.inject.Inject
import javax.inject.Singleton

/** Persists the last connected device's name and address as the API reports them. */
@Singleton
class DeviceManager @Inject constructor(
    private val repository: GShockRepository,
    private val sessionManager: SessionManager,
    @param:ApplicationContext private val appContext: Context
) {
    // Serial, off-main scope: storage access may block, and events must be handled in order.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    init {
        // Collected serially on the storage scope, so updates are handled in order.
        scope.launch {
            sessionManager.sessionState
                .map { it.watch }
                .distinctUntilChanged()
                .collect { watch ->
                    // The last watch the screens showed (the focused session's): the fallback of the screens' watch.
                    persistName(watch.name)
                    persistAddress(watch.address)
                    if (watch.address.isNotEmpty() && watch.name.isNotEmpty()) {
                        LocalDataStorage.setDeviceName(appContext, watch.address, watch.name)
                    }
                }
        }
        // Several watches: each watch's own name, from its own session (a watch that connects beside the focused one is
        // known by name too; the paired list is the person's).
        scope.launch {
            sessionManager.everySession().collect { session ->
                launch {
                    // Until the session closes: a closed session (and its device) is not kept for the life of the process.
                    session.state.takeWhile { it.phase !is io.github.excusemi.pulsesquared.session.SessionPhase.Closed }
                        .map { it.watch }.distinctUntilChanged().collect { watch ->
                        if (watch.address.isEmpty()) return@collect
                        if (watch.name.isNotEmpty()) LocalDataStorage.setDeviceName(appContext, watch.address, watch.name)
                    }
                }
            }
        }
    }

    private suspend fun persistName(name: String) {
        if (name.isNotEmpty() && isNewCasioName(name)) {
            LocalDataStorage.put(appContext, "LastDeviceName", name)
        }
    }

    private suspend fun persistAddress(address: String) {
        if (address.isNotEmpty() && isNewValidAddress(address)) {
            LocalDataStorage.put(appContext, "LastDeviceAddress", address)
            LocalDataStorage.addDeviceAddress(appContext, address)
        }
    }

    private fun isNewCasioName(name: String): Boolean =
        name.contains("CASIO") && LocalDataStorage.get(appContext, "LastDeviceName", "") != name

    private fun isNewValidAddress(address: String): Boolean =
        LocalDataStorage.get(appContext, "LastDeviceAddress", "") != address &&
                repository.validateBluetoothAddress(address)
}