package com.xesc.asltv.data.local

import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import android.content.Context
import com.xesc.asltv.data.local.dao.*
import com.xesc.asltv.data.local.entity.*

/**
 * Base de dades principal de l'aplicació utilitzant Room.
 * Emmagatzema les llistes de canals i la informació de la guia de programació (EPG).
 */
@Database(
    entities = [ChannelListEntity::class, EpgProgramEntity::class],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    
    /** Accés a les operacions de les llistes de canals. */
    abstract fun channelListDao(): ChannelListDao
    
    /** Accés a les operacions de la guia de programació (EPG). */
    abstract fun epgDao(): EpgDao

    companion object {
        /**
         * Crea una instància de la base de dades.
         */
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "acestreamtv.db")
                .fallbackToDestructiveMigration()
                .build()
    }
}
