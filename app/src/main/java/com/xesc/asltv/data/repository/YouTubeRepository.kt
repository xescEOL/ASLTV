package com.xesc.asltv.data.repository

import android.util.Log
import androidx.media3.common.MimeTypes
import com.xesc.asltv.data.model.YouTubeAudioStream
import com.xesc.asltv.data.model.YouTubeLiveRadio
import com.xesc.asltv.data.model.YouTubeSource
import com.xesc.asltv.utils.AndroidExtractorLogger
import com.xesc.asltv.utils.HlsAudioSelector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request as NewPipeRequest
import org.schabi.newpipe.extractor.downloader.Response as NewPipeResponse
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeChannelLinkHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.ContentAvailability
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.utils.ExtractorLogger
import java.io.IOException
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Resol els directes de YouTube configurats al JSON.
 *
 * La detecció només s'executa quan l'usuari obre el selector d'àudio.
 * Les URL temporals dels directes es mantenen en memòria i no es guarden mai.
 */
@Singleton
class YouTubeRepository @Inject constructor(
    okHttpClient: OkHttpClient
) {
    companion object {
        private const val TAG = "YouTubeRepository"
        private const val MAX_CONCURRENT_CHECKS = 3
        private const val CHECK_TIMEOUT_MS = 20_000L
        private const val RESOLVE_TIMEOUT_MS = 30_000L
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Android TV) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/124.0 Safari/537.36"
    }

    private val client: OkHttpClient = okHttpClient.newBuilder()
        .cookieJar(InMemoryCookieJar())
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    init {
        ExtractorLogger.setLogger(AndroidExtractorLogger)
        NewPipe.init(NewPipeDownloader(client))
    }

    /**
     * Comprova en paral·lel (màxim 3 alhora) quins dels canals configurats estan en directe.
     * Un error en un canal no atura la resta.
     */
    suspend fun findLiveSources(sources: List<YouTubeSource>): List<YouTubeLiveRadio> =
        coroutineScope {
            val candidates = sources.filter { it.isUsable }
            if (candidates.isEmpty()) return@coroutineScope emptyList()

            val semaphore = Semaphore(MAX_CONCURRENT_CHECKS)
            candidates.map { source ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        try {
                            withTimeout(CHECK_TIMEOUT_MS) { findLive(source) }
                        } catch (e: TimeoutCancellationException) {
                            Log.w(TAG, "Temps d'espera exhaurit comprovant '${source.displayName}'")
                            null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "Comprovació fallida per '${source.displayName}': ${e.message}", e)
                            null
                        }
                    }
                }
            }.awaitAll().filterNotNull()
        }

    /**
     * Retorna el directe actiu d'un canal, o null si no n'hi ha cap.
     */
    suspend fun findLive(source: YouTubeSource): YouTubeLiveRadio? = withContext(Dispatchers.IO) {
        if (!source.isUsable) return@withContext null

        try {
            val item = findLiveItem(source.channelUrlTrimmed) ?: return@withContext null
            val videoId = item.url.substringAfter("v=", "").substringBefore("&").trim()
            Log.i(TAG, "Directe detectat a '${source.displayName}': ${item.name}")
            YouTubeLiveRadio(
                sourceId = source.stableId,
                name = source.displayName,
                channelUrl = source.channelUrlTrimmed,
                videoId = videoId,
                videoUrl = item.url,
                streamTitle = item.name,
                image = source.image
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "No s'ha pogut comprovar '${source.displayName}': ${e.message}", e)
            null
        }
    }

    /**
     * Resol el flux d'àudio actual. Es crida en seleccionar una ràdio de YouTube.
     */
    suspend fun resolveAudio(videoUrl: String): YouTubeAudioStream = withContext(Dispatchers.IO) {
        try {
            withTimeout(RESOLVE_TIMEOUT_MS) {
            val info = StreamInfo.getInfo(ServiceList.YouTube, videoUrl)
            if (info.streamType != StreamType.LIVE_STREAM) {
                throw IllegalStateException("El contingut ja no és un directe")
            }

            val hlsUrl = info.hlsUrl
            if (hlsUrl.isNotBlank()) {
                val master = fetchText(hlsUrl)
                val audioPlaylist = HlsAudioSelector.selectAudioPlaylist(master, hlsUrl)
                if (audioPlaylist != null) {
                    logExpiry(audioPlaylist)
                    Log.i(TAG, "HLS: playlist d'àudio seleccionada")
                    return@withTimeout YouTubeAudioStream(
                        url = audioPlaylist,
                        mimeType = MimeTypes.APPLICATION_M3U8,
                        isLive = true,
                        kind = YouTubeAudioStream.Kind.HLS_AUDIO,
                        videoUrl = videoUrl
                    )
                }

                Log.w(TAG, "HLS: no s'ha trobat una pista d'àudio separada; s'usa el manifest mestres")
                return@withTimeout YouTubeAudioStream(
                    url = hlsUrl,
                    mimeType = MimeTypes.APPLICATION_M3U8,
                    isLive = true,
                    kind = YouTubeAudioStream.Kind.HLS_MASTER,
                    videoUrl = videoUrl
                )
            }

            val dashUrl = info.dashMpdUrl
            if (dashUrl.isNotBlank()) {
                Log.i(TAG, "DASH: s'usa el manifest del directe")
                return@withTimeout YouTubeAudioStream(
                    url = dashUrl,
                    mimeType = MimeTypes.APPLICATION_MPD,
                    isLive = true,
                    kind = YouTubeAudioStream.Kind.DASH,
                    videoUrl = videoUrl
                )
            }

            val audio = info.audioStreams.firstOrNull {
                it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
            }
            if (audio != null) {
                Log.i(TAG, "Àudio progressiu: itag ${audio.itag}")
                return@withTimeout YouTubeAudioStream(
                    url = audio.content,
                    mimeType = mimeTypeFor(audio),
                    isLive = false,
                    kind = YouTubeAudioStream.Kind.PROGRESSIVE,
                    videoUrl = videoUrl
                )
            }

            throw IllegalStateException("No s'ha trobat cap flux d'àudio per al directe")
            }
        } catch (e: TimeoutCancellationException) {
            throw IOException("Temps d'espera exhaurit resolent el directe", e)
        }
    }

    /**
     * Resol el directe actual a partir del vídeo detectat i, si ha caducat o ha canviat,
     * torna a detectar el directe del canal.
     */
    suspend fun resolveAudioForSource(
        channelUrl: String,
        videoUrl: String?
    ): YouTubeAudioStream = withContext(Dispatchers.IO) {
        if (!videoUrl.isNullOrBlank()) {
            try {
                return@withContext resolveAudio(videoUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(
                    TAG,
                    "El vídeo directe ja no és vàlid; es torna a detectar el canal: ${e.message}"
                )
            }
        }

        val item = try {
            withTimeout(RESOLVE_TIMEOUT_MS) { findLiveItem(channelUrl) }
        } catch (e: TimeoutCancellationException) {
            throw IOException("Temps d'espera exhaurit tornant a detectar el directe", e)
        } ?: throw IllegalStateException("El canal no està en directe")
        resolveAudio(item.url)
    }

    // ── NewPipe ──────────────────────────────────────────────────────────────

    private fun findLiveItem(channelUrl: String): StreamInfoItem? {
        val channelId = YoutubeChannelLinkHandlerFactory.getInstance().getId(channelUrl)
        val extractor = ServiceList.YouTube.getChannelTabExtractorFromId(
            channelId,
            ChannelTabs.LIVESTREAMS
        )
        extractor.fetchPage()

        return extractor.getInitialPage().items
            .filterIsInstance<StreamInfoItem>()
            .firstOrNull {
                it.streamType == StreamType.LIVE_STREAM &&
                        it.contentAvailability == ContentAvailability.AVAILABLE
            }
    }

    private fun fetchText(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", "https://www.youtube.com/")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Error HTTP ${response.code} obtenint el manifest HLS")
            }
            return response.body?.string().orEmpty()
        }
    }

    private fun mimeTypeFor(audio: AudioStream): String = when (audio.format) {
        MediaFormat.M4A -> MimeTypes.AUDIO_MP4
        MediaFormat.WEBMA_OPUS, MediaFormat.OPUS -> MimeTypes.AUDIO_OPUS
        MediaFormat.MP3, MediaFormat.MP2 -> MimeTypes.AUDIO_MPEG
        MediaFormat.OGG -> MimeTypes.AUDIO_OGG
        else -> audio.format?.mimeType ?: MimeTypes.AUDIO_MP4
    }

    private fun logExpiry(url: String) {
        val expire = Regex("/expire/(\\d+)/").find(url)?.groupValues?.get(1)?.toLongOrNull()
        if (expire != null) {
            Log.d(TAG, "La playlist d'àudio expira a ${Date(expire * 1000)}")
        }
    }

    // ── Implementació del Downloader de NewPipe ─────────────────────────────

    private class NewPipeDownloader(
        private val client: OkHttpClient
    ) : Downloader() {
        override fun execute(request: NewPipeRequest): NewPipeResponse {
            val httpMethod = request.httpMethod()
            val dataToSend = request.dataToSend()
            val body = when {
                dataToSend != null -> dataToSend.toRequestBody(null)
                httpMethod.equals("POST", ignoreCase = true) ->
                    ByteArray(0).toRequestBody(null)
                else -> null
            }

            val builder = Request.Builder()
                .url(request.url())
                .method(httpMethod, body)
                .header("User-Agent", USER_AGENT)

            for ((name, values) in request.headers()) {
                builder.removeHeader(name)
                for (value in values) builder.addHeader(name, value)
            }

            client.newCall(builder.build()).execute().use { response ->
                if (response.code == 429) {
                    throw ReCaptchaException("reCaptcha challenge requested", request.url())
                }
                return NewPipeResponse(
                    response.code,
                    response.message,
                    response.headers.toMultimap(),
                    response.body?.string().orEmpty(),
                    response.request.url.toString()
                )
            }
        }
    }

    private class InMemoryCookieJar : CookieJar {
        private val cookies = ConcurrentHashMap<String, List<Cookie>>()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (cookies.isNotEmpty()) this.cookies[url.host] = cookies
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            cookies[url.host] ?: emptyList()
    }
}
