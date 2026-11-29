package com.xesc.asltv.data.repository

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.xesc.asltv.data.local.dao.ChannelListDao
import com.xesc.asltv.data.local.entity.ChannelListEntity
import com.xesc.asltv.data.model.AppUpdate
import com.xesc.asltv.data.model.ChannelList
import com.xesc.asltv.data.model.compareVersions
import com.xesc.asltv.data.remote.ApiService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Repositori encarregat de gestionar les llistes de canals (IPTV/JSON).
 * Gestiona la descàrrega, persistència local i actualitzacions de les llistes.
 */
@Singleton
class ChannelRepository @Inject constructor(
    private val dao: ChannelListDao,
    private val api: ApiService,
    private val gson: Gson,
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val UPDATE_INTERVAL_MS = 6 * 60 * 60 * 1000L // 6 hores
        private const val TAG = "ChannelRepository"
    }

    /**
     * Flow que emet la llista de canals activa actualment, ja parsejada.
     */
    fun getActiveChannelList(): Flow<ChannelList?> =
        dao.getActiveList().map { entity ->
            entity?.let { parseJson(it.rawJson) }
        }

    /**
     * Retorna totes les llistes guardades a la base de dades.
     */
    fun getAllSavedLists(): Flow<List<ChannelListEntity>> = dao.getAllLists()

    /**
     * Afegeix una nova llista a partir d'una URL.
     * @param userUrl URL de la llista (JSON).
     */
    suspend fun addList(userUrl: String): Result<Unit> = runCatching {
        val json = try {
            downloadJson(userUrl)
        } catch (e: Exception) {
            Log.e(TAG, "Error descarregant: ${e.message}")
            throw Exception("Error de conexió: ${e.message}")
        }
        
        val channelList = parseJson(json) ?: throw Exception("JSON invàlid o mal formatat")

        val existing = dao.getAllLists().first()
        val isFirst = existing.isEmpty()

        val entity = ChannelListEntity(
            userUrl = userUrl,
            name = channelList.name,
            author = channelList.author,
            currentUrl = channelList.url,
            mirrorUrl = channelList.urlMirror,
            epgUrl = channelList.epgUrl,
            rawJson = json,
            lastUpdated = System.currentTimeMillis(),
            isActive = isFirst
        )
        dao.insert(entity)
    }

    /**
     * Refresca el contingut d'una llista guardada.
     * @param force Si es true, ignora l'interval de 6 hores.
     */
    suspend fun refreshList(userUrl: String, force: Boolean = true): Result<Unit> = runCatching {
        val entity = dao.getByUserUrl(userUrl) ?: return@runCatching
        val now = System.currentTimeMillis()

        if (!force && (now - entity.lastUpdated) < UPDATE_INTERVAL_MS) return@runCatching

        // Intenta descarregar de la URL principal o del mirror si falla
        val (json, _) = tryDownload(entity.currentUrl, entity.mirrorUrl)
            ?: throw Exception("No s'ha pogut descarregar la llista")

        val channelList = parseJson(json) ?: throw Exception("JSON invàlid")

        dao.updateListData(
            userUrl = userUrl,
            json = json,
            currentUrl = channelList.url,
            mirrorUrl = channelList.urlMirror,
            epgUrl = channelList.epgUrl,
            timestamp = now
        )
    }

    /**
     * Estableix una llista com a activa.
     */
    suspend fun setActiveList(userUrl: String) {
        dao.deactivateAll()
        dao.setActive(userUrl)
    }

    /**
     * Elimina una llista per la seva URL d'usuari.
     */
    suspend fun deleteList(userUrl: String) = dao.delete(userUrl)

    /**
     * Obté el missatge d'informació (pop-up) de la llista activa si existeix.
     */
    suspend fun getMsgInfo(): String? {
        return getActiveChannelList().first()?.msginfo?.takeIf { it.isNotBlank() }
    }

    /**
     * Comprova si hi ha una versió més nova de l'aplicació configurada al JSON de la llista activa.
     */
    suspend fun checkForAppUpdate(): AppUpdate? {
        return try {
            val channelList = getActiveChannelList().first() ?: return null
            val appUpdate = channelList.appUpdate ?: return null
            
            val currentVersion = getAppVersion()
            if (compareVersions(currentVersion, appUpdate.version) < 0) {
                appUpdate
            } else null
        } catch (e: Exception) {
            Log.e(TAG, "Error comprovant actualització: ${e.message}")
            null
        }
    }

    // --- MÈTODES PRIVATS ---

    private suspend fun downloadJson(url: String): String =
        api.fetchList(url).string()

    private suspend fun tryDownload(primary: String, mirror: String?): Pair<String, String>? {
        return try {
            val json = downloadJson(primary)
            Pair(json, primary)
        } catch (e: Exception) {
            if (mirror != null) {
                try {
                    val json = downloadJson(mirror)
                    Pair(json, mirror)
                } catch (e2: Exception) { null }
            } else null
        }
    }

    private fun parseJson(json: String): ChannelList? =
        try {
            gson.fromJson(json, ChannelList::class.java)
        } catch (e: Exception) {
            Log.e(TAG, "Error parsejant JSON: ${e.message}")
            null
        }

    private fun getAppVersion(): String {
        return try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0"
        } catch (e: Exception) {
            "1.0.0"
        }
    }
}