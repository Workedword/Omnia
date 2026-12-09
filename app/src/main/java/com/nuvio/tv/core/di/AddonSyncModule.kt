package com.nuvio.tv.core.di

import com.nuvio.tv.core.sync.addon.AddonSyncRemoteDataSource
import com.nuvio.tv.data.remote.supabase.SupabaseAddonSyncRemoteDataSource
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class AddonSyncModule {
    @Binds
    @Singleton
    abstract fun bindAddonSyncRemoteDataSource(
        implementation: SupabaseAddonSyncRemoteDataSource
    ): AddonSyncRemoteDataSource
}
