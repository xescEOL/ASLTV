package com.xesc.asltv.warp

import android.content.Context
import androidx.annotation.Keep
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Feed de bloquejos extern. La URL va escrita al codi: si canvia, es publica una
 * versió nova de l'app. La cache local evita que una caiguda del feed deixi el
 * túnel sense llista.
 */
object WarpFeedDefaults {
    val URLS = listOf("https://hayahora.futbol/estado/blocked-any.txt")
}

data class WarpFeedStatus(
    val rules: Int = 0,
    val lastUpdated: Long? = null,
    val fromCache: Boolean = false,
    val message: String? = null
)

@Keep
private data class FeedSourceCache(
    val etag: String? = null,
    val lastModified: String? = null,
    val lines: List<String> = emptyList(),
    val lastSuccess: Long = 0,
    val empty: Boolean = false
)

@Keep
private data class FeedCache(
    val urls: List<String> = emptyList(),
    val sources: Map<String, FeedSourceCache> = emptyMap(),
    val lastUpdated: Long = 0
)

class WarpFeedRepository(context: Context) {

    private val appContext = context.applicationContext
    private val gson = Gson()
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private val cacheFile = File(appContext.filesDir, "warp/feed-cache.json")
    private val routesFile = File(appContext.filesDir, "warp/control-routes.txt")
    private val refreshMutex = Mutex()
    @Volatile private var routesAllowed = true

    fun controlRoutesFile(): File = routesFile

    suspend fun writeCachedRoutes() = refreshMutex.withLock {
        withContext(Dispatchers.IO) {
            routesAllowed = true
            val base = WarpRoutes.bundled(appContext)
            val cached = runCatching { cachedRoutes(loadCache()) }
                .getOrDefault(WarpRouteSet())
            WarpRoutes.writeControlRoutes(routesFile, base.mergedWith(cached))
        }
    }

    /**
     * Deixa el fitxer sense cap destí permès. Un motor que ja tingui el proxy
     * instal·lat deixa d'enviar-hi control immediatament, sense reiniciar-se.
     */
    suspend fun clearControlRoutes() {
        routesAllowed = false
        refreshMutex.withLock {
            withContext(Dispatchers.IO) {
                WarpRoutes.writeControlRoutes(routesFile, WarpRouteSet())
            }
        }
    }

    suspend fun refresh(force: Boolean): WarpFeedStatus = refreshMutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                refreshLocked(force)
            } catch (_: Exception) {
                // Una cache escrita per una versió anterior (o corrupta) no ha
                // d'impedir l'arrencada: es descarta i es torna a la plantilla.
                runCatching { cacheFile.delete() }
                refreshLocked(force = true)
            }
        }
    }

    private fun refreshLocked(force: Boolean): WarpFeedStatus {
        val base = WarpRoutes.bundled(appContext)
        val oldCache = loadCache()
        val urls = WarpFeedDefaults.URLS
        val oldSources = if (oldCache.urls == urls) oldCache.sources else emptyMap()
        val newSources = oldSources.toMutableMap()
        val messages = mutableListOf<String>()
        var usedCache = false
        var anySuccess = false
        var newestSuccess = if (oldCache.urls == urls) oldCache.lastUpdated else 0L

        for (url in urls) {
            val previous = oldSources[url] ?: FeedSourceCache()
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "ASLTV-WARP/1.0")
                .apply {
                    if (!force && !previous.etag.isNullOrBlank()) {
                        header("If-None-Match", previous.etag)
                    }
                    if (!force && !previous.lastModified.isNullOrBlank()) {
                        header("If-Modified-Since", previous.lastModified)
                    }
                }
                .build()

            val result = runCatching {
                client.newCall(request).execute().use { response ->
                    when {
                        response.code == 304 -> {
                            anySuccess = true
                            previous
                        }

                        response.isSuccessful -> {
                            val body = response.body?.string().orEmpty()
                            anySuccess = true
                            val now = System.currentTimeMillis()
                            if (body.isBlank()) {
                                messages.add("Feed buit; es manté la cache de $url.")
                                usedCache = true
                                previous.copy(empty = true, lastSuccess = now)
                            } else {
                                val parsed = WarpRoutes.parseFeed(body)
                                if (parsed.size == 0) {
                                    messages.add("Feed sense regles vàlides; es manté la cache de $url.")
                                    usedCache = true
                                    previous
                                } else {
                                    messages.add("Feed actualitzat: ${parsed.size} regles de $url.")
                                    FeedSourceCache(
                                        etag = response.header("ETag") ?: previous.etag,
                                        lastModified = response.header("Last-Modified") ?: previous.lastModified,
                                        lines = parsed.entries(),
                                        lastSuccess = now,
                                        empty = false
                                    )
                                }
                            }
                        }

                        else -> {
                            usedCache = true
                            messages.add("Feed HTTP ${response.code}; s'usa la cache de $url.")
                            previous
                        }
                    }
                }
            }.getOrElse { error ->
                usedCache = true
                messages.add("Feed no disponible (${error.message}); s'usa la cache de $url.")
                previous
            }

            newSources[url] = result
            if (result.lastSuccess > newestSuccess) newestSuccess = result.lastSuccess
        }

        val cache = FeedCache(
            urls = urls,
            sources = newSources.filterKeys { it in urls },
            lastUpdated = newestSuccess
        )
        saveCache(cache)

        val cached = cachedRoutes(cache)
        val merged = base.mergedWith(cached)
        WarpRoutes.writeControlRoutes(
            routesFile,
            if (routesAllowed) merged else WarpRouteSet()
        )

        return WarpFeedStatus(
            rules = merged.size,
            lastUpdated = newestSuccess.takeIf { it > 0 },
            fromCache = usedCache || !anySuccess,
            message = messages.joinToString(" ").ifBlank { null }
        )
    }

    private fun cachedRoutes(cache: FeedCache): WarpRouteSet {
        var routes = WarpRouteSet()
        cache.sources.values.forEach { source ->
            if (source.lines.isNotEmpty()) {
                routes = routes.mergedWith(WarpRoutes.parseFeed(source.lines.joinToString("\n")))
            }
        }
        return routes
    }

    private fun loadCache(): FeedCache = runCatching {
        if (!cacheFile.isFile) return@runCatching FeedCache()
        gson.fromJson(cacheFile.readText(), FeedCache::class.java) ?: FeedCache()
    }.getOrDefault(FeedCache())

    private fun saveCache(cache: FeedCache) {
        runCatching {
            cacheFile.parentFile?.mkdirs()
            val json = gson.toJson(cache)
            val temp = File(cacheFile.parentFile, cacheFile.name + ".tmp")
            temp.writeText(json)
            if (!temp.renameTo(cacheFile)) {
                cacheFile.writeText(json)
                temp.delete()
            }
        }
    }
}
