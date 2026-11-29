package com.xesc.asltv.data.local.dao

import androidx.room.*
import com.xesc.asltv.data.local.entity.ChannelListEntity
import kotlinx.coroutines.flow.Flow

/**
 * Interfície d'accés a dades (DAO) per a les llistes de canals.
 * Gestiona la persistència de les URLs de les llistes i el seu contingut JSON.
 */
@Dao
interface ChannelListDao {

    /**
     * Retorna totes les llistes guardades, prioritzant l'activa.
     */
    @Query("SELECT * FROM channel_lists ORDER BY isActive DESC, name ASC")
    fun getAllLists(): Flow<List<ChannelListEntity>>

    /**
     * Retorna totes les llistes guardades (operació única suspendida).
     */
    @Query("SELECT * FROM channel_lists ORDER BY isActive DESC, name ASC")
    suspend fun getAllListsOnce(): List<ChannelListEntity>

    /**
     * Retorna la llista que està marcada com a activa en aquest moment.
     */
    @Query("SELECT * FROM channel_lists WHERE isActive = 1 LIMIT 1")
    fun getActiveList(): Flow<ChannelListEntity?>

    /**
     * Busca una llista per la seva URL original.
     */
    @Query("SELECT * FROM channel_lists WHERE userUrl = :url LIMIT 1")
    suspend fun getByUserUrl(url: String): ChannelListEntity?

    /**
     * Insereix o actualitza una llista completa.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(list: ChannelListEntity)

    /**
     * Desactiva totes les llistes de la base de dades.
     */
    @Query("UPDATE channel_lists SET isActive = 0")
    suspend fun deactivateAll()

    /**
     * Marca una llista específica com a activa.
     */
    @Query("UPDATE channel_lists SET isActive = 1 WHERE userUrl = :url")
    suspend fun setActive(url: String)

    /**
     * Elimina una llista per la seva URL.
     */
    @Query("DELETE FROM channel_lists WHERE userUrl = :url")
    suspend fun delete(url: String)

    /**
     * Actualitza només les dades de contingut i sincronització d'una llista existent.
     */
    @Query("UPDATE channel_lists SET rawJson = :json, currentUrl = :currentUrl, mirrorUrl = :mirrorUrl, epgUrl = :epgUrl, lastUpdated = :timestamp WHERE userUrl = :userUrl")
    suspend fun updateListData(userUrl: String, json: String, currentUrl: String, mirrorUrl: String?, epgUrl: String?, timestamp: Long)
}
