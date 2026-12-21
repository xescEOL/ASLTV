package com.xesc.asltv.desktop.data

import com.google.gson.reflect.TypeToken
import com.xesc.asltv.desktop.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File

/**
 * Gestiona les llistes de canals (descàrrega, persistència, actualització).
 * Mateixa lògica que ChannelRepository d'Android, sense Room ni appUpdate/APKs.
 */
class ChannelRepository {
    companion object {
        const val UPDATE_INTERVAL_MS = 6 * 60 * 60 * 1000L
        private const val TAG = "ChannelRepository"
    }

    private val listType = object : TypeToken<List<SavedListEntity>>() {}.type
    private val listsFile = File(AppPaths.dataDir, "lists.json")

    @Synchronized
    private fun readEntityList(): List<SavedListEntity> {
        if (!listsFile.exists()) return emptyList()
        return try {
            plainGson.fromJson<List<SavedListEntity>>(listsFile.readText(Charsets.UTF_8), listType) ?: emptyList()
        } catch (e: Exception) {
            Log.w(TAG, "No s'ha pogut llegir lists.json: ${e.message}")
            emptyList()
        }
    }

    @Synchronized
    private fun writeEntityList(list: List<SavedListEntity>) {
        listsFile.parentFile?.mkdirs()
        val tmp = File(listsFile.parentFile, "lists.json.tmp")
        tmp.writeText(plainGson.toJson(list, listType), Charsets.UTF_8)
        try {
            java.nio.file.Files.move(
                tmp.toPath(), listsFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: Exception) {
            listsFile.writeText(plainGson.toJson(list, listType), Charsets.UTF_8)
            tmp.delete()
        }
        publish(list)
    }

    private val _savedLists = MutableStateFlow(readEntityList())
    val savedLists: StateFlow<List<SavedListEntity>> = _savedLists.asStateFlow()

    private val _activeList = MutableStateFlow(parseActive(readEntityList()))
    val activeList: StateFlow<ChannelList?> = _activeList.asStateFlow()

    private fun publish(list: List<SavedListEntity>) {
        _savedLists.value = list
        _activeList.value = parseActive(list)
    }

    private fun parseActive(list: List<SavedListEntity>): ChannelList? =
        list.firstOrNull { it.isActive }?.let { parseJson(it.rawJson) }

    fun parseJson(json: String): ChannelList? = try {
        plainGson.fromJson(json, ChannelList::class.java)
    } catch (e: Exception) {
        Log.e(TAG, "Error parsejant JSON: ${e.message}")
        null
    }

    private suspend fun downloadJson(url: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("User-Agent", "ASLTV").build()
        Network.http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw Exception("HTTP ${response.code}")
            response.body?.string() ?: throw Exception("Resposta buida")
        }
    }

    private suspend fun tryDownload(primary: String, mirror: String?): String? {
        return try {
            downloadJson(primary)
        } catch (e: Exception) {
            if (!mirror.isNullOrBlank()) {
                try { downloadJson(mirror) } catch (_: Exception) { null }
            } else null
        }
    }

    suspend fun addList(userUrl: String): Result<Unit> = runCatching {
        val normalizedUrl = normalizeUrl(userUrl)
        val json = try {
            downloadJson(normalizedUrl)
        } catch (e: Exception) {
            Log.e(TAG, "Error descarregant: ${e.message}")
            throw Exception("Error de connexió: ${e.message}")
        }
        val channelList = parseJson(json) ?: throw Exception("JSON invàlid o mal formatat")
        val existing = _savedLists.value
        val isFirst = existing.isEmpty()
        val entity = SavedListEntity(
            userUrl = normalizedUrl,
            name = channelList.name.ifBlank { normalizedUrl },
            author = channelList.author,
            currentUrl = channelList.url.ifBlank { normalizedUrl },
            mirrorUrl = channelList.urlMirror,
            epgUrl = channelList.epgUrl,
            rawJson = json,
            lastUpdated = System.currentTimeMillis(),
            isActive = isFirst
        )
        writeEntityList(existing.filterNot { it.userUrl == normalizedUrl } + entity)
    }

    suspend fun refreshList(userUrl: String, force: Boolean = true): Result<Unit> = runCatching {
        val list = _savedLists.value
        val entity = list.firstOrNull { it.userUrl == userUrl } ?: return@runCatching
        val now = System.currentTimeMillis()
        if (!force && now - entity.lastUpdated < UPDATE_INTERVAL_MS) return@runCatching

        val json = tryDownload(entity.currentUrl.ifBlank { entity.userUrl }, entity.mirrorUrl)
            ?: throw Exception("No s'ha pogut descarregar la llista")
        val parsed = parseJson(json) ?: throw Exception("JSON invàlid")
        val updated = entity.copy(
            name = parsed.name.ifBlank { entity.name },
            author = parsed.author,
            currentUrl = parsed.url.ifBlank { entity.currentUrl },
            mirrorUrl = parsed.urlMirror,
            epgUrl = parsed.epgUrl,
            rawJson = json,
            lastUpdated = now
        )
        writeEntityList(list.map { if (it.userUrl == userUrl) updated else it })
    }

    suspend fun refreshIfStale() = refreshAll(force = false)

    /** Actualitza totes les llistes desades; si `force` és true no mira l'interval de 6 hores. */
    suspend fun refreshAll(force: Boolean = true) {
        _savedLists.value.forEach { entity ->
            if (force || System.currentTimeMillis() - entity.lastUpdated >= UPDATE_INTERVAL_MS) {
                runCatching { refreshList(entity.userUrl, force = true) }
                    .onFailure { Log.w(TAG, "Actualització automàtica fallida per ${entity.name}: ${it.message}") }
            }
        }
    }

    suspend fun refreshAllStale() = refreshIfStale()

    fun setActiveList(userUrl: String) {
        val list = readEntityList()
        if (list.none { it.userUrl == userUrl }) return
        writeEntityList(list.map { it.copy(isActive = it.userUrl == userUrl) })
    }

    fun deleteList(userUrl: String) {
        val list = readEntityList().filterNot { it.userUrl == userUrl }
        val fixed = if (list.isNotEmpty() && list.none { it.isActive }) {
            list.mapIndexed { i, e -> if (i == 0) e.copy(isActive = true) else e }
        } else list
        writeEntityList(fixed)
    }

    fun savedListInfos(): List<SavedListInfo> = _savedLists.value.map { e ->
        val parsed = parseJson(e.rawJson)
        SavedListInfo(
            userUrl = e.userUrl,
            name = e.name,
            author = e.author,
            isActive = e.isActive,
            lastUpdated = e.lastUpdated,
            groupCount = parsed?.groups?.size ?: 0,
            channelCount = parsed?.groups?.sumOf { it.stations.size } ?: 0,
            epgUrl = e.epgUrl
        )
    }

    fun getMsgInfo(): String? = _activeList.value?.msginfo?.takeIf { it.isNotBlank() }

    private fun normalizeUrl(url: String): String {
        val trimmed = url.trim()
        return if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) "https://$trimmed" else trimmed
    }
}
