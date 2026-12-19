package io.github.excusemi.pulsesquared.di

import android.content.Context
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import io.github.excusemi.pulsesquared.catalog.CatalogStore
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.plugins.PluginHub
import io.github.excusemi.pulsesquared.ui.common.IWatchFeatureManager
import io.github.excusemi.pulsesquared.ui.health.BackgroundHealthSync

/** The app's singletons for code that Hilt does not create: workers, receivers, objects and composables without a ViewModel. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface AppEntryPoint {
    fun pluginHub(): PluginHub
    fun repository(): GShockRepository
    fun features(): IWatchFeatureManager
    fun backgroundHealthSync(): BackgroundHealthSync
    fun catalog(): CatalogStore
    fun watchTimeUpdater(): io.github.excusemi.pulsesquared.ui.actions.WatchTimeUpdater
    fun tidePort(): io.github.excusemi.pulsesquared.ui.watchhealth.TidePortSender
    fun fixedPorts(): io.github.excusemi.pulsesquared.ui.watchhealth.FixedPortsWriter
    fun sessions(): io.github.excusemi.pulsesquared.session.SessionManager
}

/** The [AppEntryPoint] of the application. */
fun Context.appEntry(): AppEntryPoint = EntryPointAccessors.fromApplication(applicationContext, AppEntryPoint::class.java)
