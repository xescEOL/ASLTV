package com.xesc.asltv.data.local.dao

import androidx.room.*
import com.xesc.asltv.data.local.entity.EpgProgramEntity

/**
 * Interfície d'accés a dades (DAO) per a la guia de programació (EPG).
 * Gestiona la programació dels canals emmagatzemada localment.
 */
@Dao
interface EpgDao {

    /**
     * Obté els següents programes d'un canal específic.
     */
    @Query("""
        SELECT * FROM epg_programs 
        WHERE channelId = :channelId 
        AND startTime > :now 
        ORDER BY startTime ASC 
        LIMIT :limit
    """)
    suspend fun getUpcomingPrograms(channelId: String, limit: Int, now: Long = System.currentTimeMillis()): List<EpgProgramEntity>

    /**
     * Obté el programa que s'està emetent actualment en un canal.
     */
    @Query("SELECT * FROM epg_programs WHERE channelId = :channelId AND startTime <= :now AND endTime > :now LIMIT 1")
    suspend fun getCurrentProgram(channelId: String, now: Long = System.currentTimeMillis()): EpgProgramEntity?

    /**
     * Insereix una llista de programes a la base de dades.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(programs: List<EpgProgramEntity>)

    /**
     * Versió síncrona de la inserció de programes (per a processos de fons).
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertAllSync(programs: List<EpgProgramEntity>)

    /**
     * Elimina programes antics per estalviar espai (per defecte, més de 24 hores).
     */
    @Query("DELETE FROM epg_programs WHERE endTime < :before")
    suspend fun deleteOldPrograms(before: Long = System.currentTimeMillis() - 86400000L)

    /**
     * Obté els programes d'un canal dins d'un rang de temps.
     */
    @Query("SELECT * FROM epg_programs WHERE channelId = :channelId AND endTime > :from AND startTime < :to ORDER BY startTime ASC")
    suspend fun getProgramsInRange(channelId: String, from: Long, to: Long): List<EpgProgramEntity>

    /**
     * Neteja tota la programació d'un canal concret.
     */
    @Query("DELETE FROM epg_programs WHERE channelId = :channelId")
    suspend fun clearChannel(channelId: String)

    /**
     * Elimina tota la informació EPG de la base de dades.
     */
    @Query("DELETE FROM epg_programs")
    suspend fun deleteAll()

    /**
     * Obté els programes per a un conjunt de canals en un interval de temps.
     * Útil per carregar la programació de la pantalla principal de canals.
     */
    @Query("""
        SELECT * FROM epg_programs 
        WHERE channelId IN (:channelIds) 
        AND endTime > :now 
        AND startTime < :until 
        ORDER BY startTime ASC
    """)
    suspend fun getProgramsForChannels(channelIds: List<String>, now: Long, until: Long): List<EpgProgramEntity>
}
