package com.xesc.asltv.desktop.data

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.xesc.asltv.desktop.util.DelayLimits
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/** Rutes de l'aplicació a Windows. */
object AppPaths {
    val dataDir: File by lazy {
        val prop = System.getProperty("asltv.data.dir")?.takeIf { it.isNotBlank() }
        val env = System.getenv("ASLTV_DATA_DIR")?.takeIf { it.isNotBlank() }
        val override = prop ?: env
        val base = if (override != null) File(override) else {
            val local = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
            if (local != null) File(local, "ASLTV") else File(System.getProperty("user.home"), ".asltv")
        }
        base.apply { mkdirs() }
    }

    val engineDataDir: File get() = File(dataDir, "engine/data").apply { mkdirs() }
    val engineCacheDir: File get() = File(dataDir, "engine/cache").apply { mkdirs() }
    val warpDir: File get() = File(dataDir, "warp").apply { mkdirs() }
    val binDir: File get() = File(dataDir, "bin").apply { mkdirs() }
    val logsDir: File get() = File(dataDir, "logs").apply { mkdirs() }
}

val gson: Gson = GsonBuilder().setPrettyPrinting().create()
val plainGson: Gson = Gson()

/** Emmagatzematge JSON senzill amb escriptura atòmica. */
class JsonFile<T>(private val file: File, private val type: Class<T>, private val default: () -> T) {
    @Synchronized
    fun read(): T = try {
        if (file.exists()) plainGson.fromJson(file.readText(Charsets.UTF_8), type) ?: default() else default()
    } catch (_: Exception) {
        default()
    }

    @Synchronized
    fun write(value: T) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(plainGson.toJson(value), Charsets.UTF_8)
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) {
            file.writeText(plainGson.toJson(value), Charsets.UTF_8)
            tmp.delete()
        }
    }
}

/** Preferències persistents (equivalent a DataStore d'Android). */
data class PersistedSettings(
    val liteMode: Boolean = false,
    val audioProfiles: List<ChannelAudioProfile> = emptyList(),
    val youtubeDelays: Map<String, Int> = emptyMap()
)

class SettingsRepository {
    private val store = JsonFile(File(AppPaths.dataDir, "settings.json"), PersistedSettings::class.java) { PersistedSettings() }
    private val mutex = Mutex()

    private val _liteMode = MutableStateFlow(store.read().liteMode)
    val isLiteMode: StateFlow<Boolean> = _liteMode.asStateFlow()

    private val _audioProfiles = MutableStateFlow(store.read().audioProfiles.associateBy { it.channelKey })
    val audioProfiles: StateFlow<Map<String, ChannelAudioProfile>> = _audioProfiles.asStateFlow()

    private fun mutate(transform: (PersistedSettings) -> PersistedSettings) {
        val updated = transform(store.read())
        store.write(updated)
        _liteMode.value = updated.liteMode
        _audioProfiles.value = updated.audioProfiles.associateBy { it.channelKey }
    }

    suspend fun setLiteMode(enabled: Boolean) = mutex.withLock {
        mutate { it.copy(liteMode = enabled) }
    }

    fun getYouTubeDelay(sourceId: String): Int =
        DelayLimits.clamp(store.read().youtubeDelays[sourceId] ?: 0)

    suspend fun setYouTubeDelay(sourceId: String, seconds: Int) = mutex.withLock {
        mutate { it.copy(youtubeDelays = it.youtubeDelays + (sourceId to DelayLimits.clamp(seconds))) }
    }

    fun getAudioProfile(channelKey: String): ChannelAudioProfile? = store.read().audioProfiles.firstOrNull { it.channelKey == channelKey }

    suspend fun saveAudioProfile(profile: ChannelAudioProfile) = mutex.withLock {
        mutate { current ->
            val list = current.audioProfiles.filterNot { it.channelKey == profile.channelKey } + profile
            current.copy(audioProfiles = list)
        }
    }
}

/** Client HTTP equivalent al NetworkModule d'Android (accepta certificats de servidors IPTV). */
object Network {
    val http: OkHttpClient by lazy {
        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        })
        val sslContext = SSLContext.getInstance("SSL")
        sslContext.init(null, trustAll, SecureRandom())
        OkHttpClient.Builder()
            .sslSocketFactory(sslContext.socketFactory, trustAll[0] as X509TrustManager)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}
