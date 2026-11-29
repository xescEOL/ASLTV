package com.xesc.asltv.data.repository

import android.util.Log
import com.xesc.asltv.data.local.dao.EpgDao
import com.xesc.asltv.data.local.entity.EpgProgramEntity
import com.xesc.asltv.data.remote.ApiService
import com.xesc.asltv.utils.EpgParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.zip.GZIPInputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Repositori encarregat de la gestió de la guia de programació (EPG).
 * S'encarrega de descarregar fitxers XMLTV, parsejar-los i emmagatzemar-los localment.
 */
@Singleton
class EpgRepository @Inject constructor(
    private val epgDao: EpgDao,
    private val api: ApiService
) {
    // Control de l'estat de sincronització global (utilitzat per mostrar el progrés a la UI)
    private val _isSyncing = MutableStateFlow(false)
    val isSyncing = _isSyncing.asStateFlow()

    private val _syncProgress = MutableStateFlow(0f) // 0.0 a 1.0
    val syncProgress = _syncProgress.asStateFlow()

    /**
     * Actualitza l'estat de sincronització des d'un procés extern.
     */
    fun updateSyncState(syncing: Boolean, progress: Float = 0f) {
        _isSyncing.value = syncing
        _syncProgress.value = progress
    }

    // Memòria cau de fitxers EPG ja carregats en aquesta sessió per evitar duplicats.
    private val loadedEpgFiles = mutableSetOf<String>()

    /**
     * Refresca la informació EPG descarregant el fitxer XMLTV.
     * 
     * @param baseUrl URL base on resideixen els fitxers EPG.
     * @param epgfile Nom del fitxer EPG a descarregar (ex: epg_ripper_ES1.xml.gz).
     * @return Resultat amb el nombre total de programes parsejats.
     */
    suspend fun refreshEpg(baseUrl: String, epgfile: String): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            if (epgfile.isBlank()) return@runCatching 0
            
            var actualEpgFile = epgfile
            // Redirecció automàtica: si el servidor ES2 falla o és inestable, provem ES1.
            if (epgfile.contains("epg_ripper_ES2.xml.gz")) {
                actualEpgFile = epgfile.replace("epg_ripper_ES2", "epg_ripper_ES1")
                Log.d("EpgRepository", "Redireccionant ES2 a ES1: $actualEpgFile")
            }

            val base = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
            val fullUrl = "$base$actualEpgFile"
            
            // Evita tornar a carregar el mateix fitxer si ja s'ha processat.
            if (loadedEpgFiles.contains(fullUrl)) {
                return@runCatching 0
            }
            
            try {
                val response = api.fetchEpg(fullUrl)
                val inputStream = response.byteStream()
                
                // Descompressió GZIP si el fitxer acaba en .gz
                val decompressedStream = if (fullUrl.endsWith(".gz")) {
                    GZIPInputStream(inputStream)
                } else {
                    inputStream
                }

                // Neteja la base de dades si és la primera càrrega.
                if (loadedEpgFiles.isEmpty()) {
                    epgDao.deleteAll()
                }

                var totalParsed = 0
                val batch = mutableListOf<EpgProgramEntity>()
                
                // Elimina programes antics abans d'inserir els nous.
                epgDao.deleteOldPrograms()

                // Parseja el XML de forma eficient (streaming) per no col·lapsar la memòria.
                EpgParser.parseStreaming(decompressedStream) { program ->
                    batch.add(program)
                    totalParsed++
                    
                    // Inserció per lots (batches) per millorar el rendiment de la base de dades.
                    if (batch.size >= 500) {
                        val toInsert = ArrayList(batch)
                        batch.clear()
                        epgDao.insertAllSync(toInsert)
                    }
                }
                
                // Insereix el darrer lot si ha quedat algun programa.
                if (batch.isNotEmpty()) {
                    epgDao.insertAllSync(batch)
                }

                loadedEpgFiles.add(fullUrl)
                totalParsed
            } catch (e: Exception) {
                Log.e("EpgRepository", "Error carregant EPG: ${e.message}")
                throw e
            }
        }
    }

    /**
     * Obté els programes per a una llista de canals en un interval de temps.
     */
    suspend fun getProgramsForChannels(channelIds: List<String>, now: Long, until: Long): List<EpgProgramEntity> {
        if (channelIds.isEmpty()) return emptyList()
        val padding = 24 * 3600000L
        return epgDao.getProgramsForChannels(channelIds, now - padding, until + padding)
    }

    /**
     * Obté els programes que s'estan emetent actualment per a una llista de canals.
     */
    suspend fun getCurrentPrograms(channelIds: List<String>): Map<String, EpgProgramEntity> {
        if (channelIds.isEmpty()) return emptyMap()
        val now = System.currentTimeMillis()
        return epgDao.getProgramsForChannels(channelIds, now, now + 1)
            .filter { it.startTime <= now && it.endTime > now }
            .associateBy { it.channelId }
    }

    /**
     * Neteja la memòria cau de fitxers carregats (per exemple, en canviar de llista).
     */
    fun clearLoadedCache() {
        loadedEpgFiles.clear()
    }

    /**
     * Obté el programa actual d'un canal específic.
     */
    suspend fun getCurrentProgram(epgId: String): EpgProgramEntity? =
        epgDao.getCurrentProgram(epgId)

    /**
     * Obté els propers programes d'un canal.
     */
    suspend fun getUpcomingPrograms(epgId: String, limit: Int = 2): List<EpgProgramEntity> =
        epgDao.getUpcomingPrograms(epgId, limit = limit)

    /**
     * Informació completa de la guia per a un canal, incloent-hi l'actual i els propers.
     */
    data class ChannelEpgInfo(
        val current: EpgProgramEntity?,
        val upcoming: List<EpgProgramEntity>
    )

    /**
     * Calcula la informació de la guia per a un canal aplicant el desplaçament horari necessari.
     */
    suspend fun getChannelEpgInfo(epgId: String?, offsetHours: Int = 0): ChannelEpgInfo {
        if (epgId.isNullOrBlank()) return ChannelEpgInfo(null, emptyList())
        val now = System.currentTimeMillis()
        
        // Busquem un rang ampli per assegurar-nos que tenim dades suficients per al desplaçament.
        val rangeStart = now - 24 * 3600000L
        val rangeEnd = now + 24 * 3600000L
        
        val programs = epgDao.getProgramsInRange(epgId, rangeStart, rangeEnd)
        
        // Apliquem l'offset indicat per l'usuari (si n'hi ha).
        val shifted = if (offsetHours != 0) {
            programs.map { it.withOffset(-offsetHours) }
        } else {
            programs
        }
        
        val current = shifted.firstOrNull { it.startTime <= now && it.endTime > now }
        val upcoming = shifted.filter { it.startTime >= (current?.endTime ?: now) }
            .filter { it != current }
            .take(20)
        
        return ChannelEpgInfo(current, upcoming)
    }
}
