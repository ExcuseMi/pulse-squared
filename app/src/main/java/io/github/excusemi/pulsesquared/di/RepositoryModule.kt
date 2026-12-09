package io.github.excusemi.pulsesquared.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.github.excusemi.pulsesquared.data.repository.GShockRepository
import io.github.excusemi.pulsesquared.ui.watchhealth.WatchSettingsAccess
import org.avmedia.gshockapi.GShockAPI
import org.avmedia.gshockapi.IGShockAPI
import javax.inject.Named
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object RepositoryModule {

    @Provides
    @Singleton
    @Named("api")
    fun provideGShockRepository(api: GShockAPI, settings: WatchSettingsAccess): GShockRepository {
        return GShockRepository(api, settings)
    }

    @Provides
    @Singleton
    fun provideIGShockAPI(repository: GShockRepository): IGShockAPI {
        return repository
    }
}