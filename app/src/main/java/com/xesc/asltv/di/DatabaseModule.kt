package com.xesc.asltv.di

import android.content.Context
import com.xesc.asltv.data.local.AppDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Mòdul d'Hilt per proveir les instàncies de la base de dades i els DAOs.
 */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    /**
     * Proveeix la instància única de la base de dades Room.
     */
    @Provides 
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase =
        AppDatabase.create(context)

    /**
     * Proveeix el DAO per a les llistes de canals.
     */
    @Provides
    fun provideChannelListDao(db: AppDatabase) = db.channelListDao()

    /**
     * Proveeix el DAO per a la guia de programació (EPG).
     */
    @Provides
    fun provideEpgDao(db: AppDatabase) = db.epgDao()
}
