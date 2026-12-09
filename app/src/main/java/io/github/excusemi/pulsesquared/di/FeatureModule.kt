package io.github.excusemi.pulsesquared.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.github.excusemi.pulsesquared.ui.common.IWatchFeatureManager
import io.github.excusemi.pulsesquared.ui.common.WatchFeatureManager
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class FeatureModule {

    @Binds
    @Singleton
    abstract fun bindWatchFeatureManager(
        watchFeatureManager: WatchFeatureManager
    ): IWatchFeatureManager
}
