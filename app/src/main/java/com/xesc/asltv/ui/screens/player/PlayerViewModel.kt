package com.xesc.asltv.ui.screens.player

import android.app.Application
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.lifecycle.AndroidViewModel
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.lifecycle.viewModelScope
import com.xesc.asltv.data.model.AudioSourceType
import com.xesc.asltv.data.model.ChannelAudioProfile
import com.xesc.asltv.data.model.YouTubeAudioStream
import com.xesc.asltv.data.model.YouTubeLiveRadio
import com.xesc.asltv.data.model.YouTubeSource
import com.xesc.asltv.data.repository.ChannelRepository
import com.xesc.asltv.data.repository.PreferencesRepository
import com.xesc.asltv.data.repository.YouTubeRepository
import com.xesc.asltv.utils.DelayLimits
import com.xesc.asltv.utils.planDelayChange
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.cert.X509Certificate
import javax.inject.Inject
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class AudioTrackInfo(
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val isSelected: Boolean,
    val format: androidx.media3.common.Format?,
    val sourceId: String? = null,
    val sourceName: String? = null,
    val sourceUrl: String? = null,
    val sourceChannelUrl: String? = null,
    val isYouTube: Boolean = false
)

data class PlaylistChannel(
    val name: String,
    val url: String,
    val logo: String? = null
)

/**
 * Dades reals de reproducció per al petit indicador de la cantonada.
 * Un valor null significa que no hi ha informació i no s'ha de mostrar.
 */
data class PlaybackStats(
    val width: Int? = null,
    val height: Int? = null,
    /** Bitrate nominal del descriptor o del format del reproductor. */
    val nominalBitrateBps: Long? = null,
    /** Velocitat real de descàrrega mesurada pel motor Outpace. */
    val actualBitrateBps: Long? = null,
    val peers: Int? = null
)

@HiltViewModel
@OptIn(UnstableApi::class)
class PlayerViewModel @Inject constructor(
    application: Application,
    private val channelRepository: ChannelRepository,
    private val preferencesRepository: PreferencesRepository,
    private val youTubeRepository: YouTubeRepository
) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "PlayerViewModel"
        private const val MAX_AUX_RETRIES = 2
    }

    /**
     * Estat d'un pas de retard en curs. Serveix per poder cancel·lar-lo i
     * calcular quant de retard s'ha aplicat o recuperat realment.
     */
    private data class ActiveDelayStep(
        val isVideo: Boolean,
        val addsDelay: Boolean,
        val seconds: Int,
        val startApplied: Int,
        val startedAtMs: Long,
        val epoch: Int,
        val auxGeneration: Int
    )

    private enum class AuxType { NONE, EXTERNAL, YOUTUBE }

    private val _player = MutableStateFlow<ExoPlayer?>(null)
    val player: StateFlow<ExoPlayer?> = _player.asStateFlow()

    private val _audioTracks = MutableStateFlow<List<AudioTrackInfo>>(emptyList())
    val audioTracks: StateFlow<List<AudioTrackInfo>> = _audioTracks.asStateFlow()

    private val _playlistChannels = MutableStateFlow<List<PlaylistChannel>>(emptyList())
    val playlistChannels: StateFlow<List<PlaylistChannel>> = _playlistChannels.asStateFlow()

    private val _currentChannelIndex = MutableStateFlow(-1)
    val currentChannelIndex: StateFlow<Int> = _currentChannelIndex.asStateFlow()

    private val _isAudioOnly = MutableStateFlow(false)
    val isAudioOnly: StateFlow<Boolean> = _isAudioOnly.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _playbackError = MutableStateFlow<String?>(null)
    val playbackError: StateFlow<String?> = _playbackError.asStateFlow()

    private val _audioDelay = MutableStateFlow(0)
    val audioDelay: StateFlow<Int> = _audioDelay.asStateFlow()

    /** Nom de la ràdio o directe de YouTube que sona en aquest moment. */
    private val _activeRadioName = MutableStateFlow<String?>(null)
    val activeRadioName: StateFlow<String?> = _activeRadioName.asStateFlow()

    private val _delayCountdown = MutableStateFlow<Int?>(null)
    val delayCountdown: StateFlow<Int?> = _delayCountdown.asStateFlow()

    private val _showDelaySelector = MutableStateFlow(false)
    val showDelaySelector: StateFlow<Boolean> = _showDelaySelector.asStateFlow()

    private val _isAdjustingDelay = MutableStateFlow(false)
    val isAdjustingDelay: StateFlow<Boolean> = _isAdjustingDelay.asStateFlow()

    private val _youtubeRadios = MutableStateFlow<List<YouTubeLiveRadio>>(emptyList())
    val youtubeRadios: StateFlow<List<YouTubeLiveRadio>> = _youtubeRadios.asStateFlow()

    private val _isCheckingYouTube = MutableStateFlow(false)
    val isCheckingYouTube: StateFlow<Boolean> = _isCheckingYouTube.asStateFlow()

    private val _isAuxLoading = MutableStateFlow(false)
    val isAuxLoading: StateFlow<Boolean> = _isAuxLoading.asStateFlow()

    private val _auxError = MutableStateFlow<String?>(null)
    val auxError: StateFlow<String?> = _auxError.asStateFlow()

    private val _savedAudioPrompt = MutableStateFlow<ChannelAudioProfile?>(null)
    val savedAudioPrompt: StateFlow<ChannelAudioProfile?> = _savedAudioPrompt.asStateFlow()

    private val _playbackStats = MutableStateFlow(PlaybackStats())
    val playbackStats: StateFlow<PlaybackStats> = _playbackStats.asStateFlow()

    @Volatile private var videoWidth: Int? = null
    @Volatile private var videoHeight: Int? = null
    @Volatile private var formatBitrateBps: Long? = null
    @Volatile private var engineNominalBitrateBps: Long? = null
    @Volatile private var sourceBitrateBps: Long? = null
    @Volatile private var peerCount: Int? = null
    private var statsPollJob: Job? = null
    @Volatile private var statsGeneration = 0

    private var exoPlayer: ExoPlayer? = null
    private var auxPlayer: ExoPlayer? = null
    private var lastUrl: String? = null
    private var watchdogJob: Job? = null
    private var retryJob: Job? = null
    private var retryAttempt = 0
    private var delayJob: Job? = null
    private var pendingAuxStartJob: Job? = null
    private var auxStartPending = false
    private var youtubeCheckJob: Job? = null
    private var youtubeResolveJob: Job? = null
    private var audioTracksJob: Job? = null
    private var audioTracksGeneration = 0
    private var youtubeCheckGeneration = 0
    private var lastPosition = -1L
    private var stallCount = 0
    private var currentAuxUrl: String? = null
    private var currentAuxType = AuxType.NONE
    private var currentAuxYouTubeId: String? = null
    private var currentAuxVideoUrl: String? = null
    private var currentAuxChannelUrl: String? = null
    private var currentAuxMime: String? = null
    private var currentAuxIsLive = false
    private var currentAuxSourceName: String? = null
    private var currentChannelKey: String? = null
    private var currentChannelName: String? = null
    private var currentChannelUrl: String? = null
    private var audioSelectionGeneration = 0
    private var regularAudioDelay = 0
    private var auxRetryCount = 0

    /** Retard que hi ha aplicat de veritat en aquest moment (negatiu = vídeo). */
    private var appliedDelaySeconds = 0
    private var activeDelayStep: ActiveDelayStep? = null
    private var delayEpoch = 0
    private var auxGeneration = 0

    private val _isAuxActive = MutableStateFlow(false)

    private lateinit var mediaSourceFactory: DefaultMediaSourceFactory
    private lateinit var dataSourceFactory: androidx.media3.datasource.DataSource.Factory
    private lateinit var aceStreamDataSourceFactory: androidx.media3.datasource.DataSource.Factory
    private lateinit var extractorsFactory: DefaultExtractorsFactory
    private lateinit var okHttpClient: OkHttpClient
    private lateinit var statsHttpClient: OkHttpClient

    init {
        setupNetworkStack(application)
        setupPlayer(application)
    }

    private fun setupNetworkStack(application: Application) {
        val trustAllCerts = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        })

        val sslContext = SSLContext.getInstance("SSL")
        sslContext.init(null, trustAllCerts, java.security.SecureRandom())

        val cookieJar = object : CookieJar {
            private val cookieStore = HashMap<String, List<Cookie>>()
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                cookieStore[url.host] = cookies
            }
            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                return cookieStore[url.host] ?: listOf()
            }
        }

        this.okHttpClient = OkHttpClient.Builder()
            .sslSocketFactory(sslContext.socketFactory, trustAllCerts[0] as X509TrustManager)
            .hostnameVerifier { _, _ -> true }
            .cookieJar(cookieJar)
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("User-Agent", "Mozilla/5.0")
                    .header("Icy-MetaData", "0")
                    .apply {
                        val urlStr = chain.request().url.toString()
                        if (urlStr.contains("rac1") || urlStr.contains("radio.cat") ||
                            urlStr.contains("ccma") || urlStr.contains("3cat")) {
                            header("Referer", "https://www.rac1.cat/")
                        }
                    }
                    .build()
                chain.proceed(request)
            }
            .build()

        this.statsHttpClient = okHttpClient.newBuilder()
            .connectTimeout(3, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(3, java.util.concurrent.TimeUnit.SECONDS)
            .build()

        val httpDataSourceFactory = OkHttpDataSource.Factory(okHttpClient).setUserAgent("Mozilla/5.0")
        this.dataSourceFactory = androidx.media3.datasource.DefaultDataSource.Factory(application, httpDataSourceFactory)

        this.extractorsFactory = DefaultExtractorsFactory()
            .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES)
            .setMp3ExtractorFlags(Mp3Extractor.FLAG_DISABLE_ID3_METADATA)

        this.mediaSourceFactory = DefaultMediaSourceFactory(application, extractorsFactory)
            .setDataSourceFactory(dataSourceFactory)

        // Un motor AceStream pot trigar 20-60 s a trobar peers i començar a
        // enviar dades. La resta de canals conserven el timeout curt.
        val aceStreamClient = okHttpClient.newBuilder()
            .readTimeout(180, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val aceStreamHttpFactory = OkHttpDataSource.Factory(aceStreamClient)
            .setUserAgent("Mozilla/5.0")
        this.aceStreamDataSourceFactory =
            androidx.media3.datasource.DefaultDataSource.Factory(application, aceStreamHttpFactory)
    }

    private fun setupPlayer(application: Application) {
        val renderersFactory = DefaultRenderersFactory(application)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            .setEnableDecoderFallback(true)

        val loadControl = DefaultLoadControl.Builder()
            // El motor fa 12 s de prebuffer propi. Després de començar,
            // ExoPlayer continua fins als 60 s de buffer. Si ha de tornar a
            // omplir després d'un micro tall, espera 5 s en lloc de 2 s:
            // així no reprèn amb tan poc marge i no encadena talls.
            .setBufferDurationsMs(15000, 60000, 1000, 5000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        exoPlayer = ExoPlayer.Builder(application, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .build().apply {
                playWhenReady = true
                // Manté la CPU i el Wi-Fi desperts mentre el reproductor
                // està en marxa, també amb un motor extern. Sense això,
                // l'estalvi d'energia de la TV pot fer salts de xarxa.
                setWakeMode(C.WAKE_MODE_NETWORK)
                addListener(object : Player.Listener {
                    override fun onTracksChanged(tracks: Tracks) {
                        updateAudioTracks(tracks)
                        updateVideoStats(tracks)
                        _isAudioOnly.value = tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO } &&
                                !tracks.groups.any { it.type == C.TRACK_TYPE_VIDEO }
                    }

                    override fun onVideoSizeChanged(videoSize: VideoSize) {
                        if (videoSize.width > 0 && videoSize.height > 0) {
                            videoWidth = videoSize.width
                            videoHeight = videoSize.height
                            publishPlaybackStats()
                        }
                    }

                    override fun onPlaybackStateChanged(state: Int) {
                        _isLoading.value = state == Player.STATE_BUFFERING
                        if (state == Player.STATE_READY) {
                            _playbackError.value = null
                            retryAttempt = 0
                            retryJob?.cancel()
                            retryJob = null
                            startWatchdog()
                        } else if (state == Player.STATE_ENDED) {
                            retryPlayback("el directe ha acabat")
                        }
                    }

                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        _isLoading.value = false
                        val host = runCatching {
                            lastUrl?.let { android.net.Uri.parse(it).host }
                        }.getOrNull()
                        android.util.Log.e(
                            TAG,
                            "Error reproducció: ${error.errorCodeName} host=$host " +
                                    "cause=${error.cause?.message}"
                        )
                        _playbackError.value = "Error: ${error.errorCodeName}. Reconnectant..."
                        retryPlayback(error.errorCodeName)
                    }
                })
            }
        _player.value = exoPlayer
    }

    private fun startWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = viewModelScope.launch(Dispatchers.Main) {
            while (true) {
                delay(5000)
                val player = exoPlayer ?: break
                if (player.isPlaying) {
                    val pos = player.currentPosition
                    if (pos == lastPosition && pos != 0L) {
                        if (++stallCount >= 2) {
                            retryPlayback("watchdog: posició aturada")
                            break
                        }
                    } else {
                        stallCount = 0
                        lastPosition = pos
                    }
                }
            }
        }
    }

    private fun retryPlayback(reason: String) {
        val url = lastUrl ?: return
        // No reconnectem en bucle cada 2 s: si el motor està reconstruint el
        // pool, cada reconnexió torna a començar al directe i perd el marge.
        retryJob?.cancel()
        retryAttempt = (retryAttempt + 1).coerceAtMost(4)
        val delayMs = when (retryAttempt) {
            1 -> 2_000L
            2 -> 4_000L
            3 -> 8_000L
            else -> 12_000L
        }
        Log.w(TAG, "Reintent de reproducció #$retryAttempt d'aquí a ${delayMs}ms: $reason")
        retryJob = viewModelScope.launch(Dispatchers.Main) {
            delay(delayMs)
            playUrl(url, fromRetry = true)
        }
    }

    fun preparePlayer(url: String) {
        if (url == lastUrl && exoPlayer?.playbackState != Player.STATE_IDLE) return

        viewModelScope.launch(Dispatchers.IO) {
            _isLoading.value = true
            _playbackError.value = null

            val isKnownStream = url.contains("streamtheworld") || url.contains("icecast") ||
                    url.contains("acestream://") || url.contains("127.0.0.1") ||
                    url.contains("/ace/getstream") || url.contains("/streams/ace/")

            if (isKnownStream) {
                launch(Dispatchers.Main) {
                    _playlistChannels.value = emptyList()
                    playUrl(url)
                }
                return@launch
            }

            try {
                val response = okHttpClient.newCall(Request.Builder().url(url).build()).execute()
                val resolvedUrl = response.request.url.toString()

                if (!response.isSuccessful) {
                    launch(Dispatchers.Main) {
                        _playbackError.value = "Error HTTP: ${response.code}"
                        _isLoading.value = false
                    }
                    response.close()
                    return@launch
                }

                val contentType = response.header("Content-Type") ?: ""
                val isM3U = contentType.contains("mpegurl") || resolvedUrl.contains(".m3u")

                if (isM3U) {
                    val body = response.body?.string() ?: ""
                    response.close()
                    if (body.contains("#EXTINF") && !body.contains("#EXT-X-TARGETDURATION")) {
                        val channels = parseIptvPlaylist(body)
                        launch(Dispatchers.Main) {
                            _playlistChannels.value = channels
                            if (channels.isNotEmpty()) selectPlaylistChannel(0)
                        }
                    } else {
                        launch(Dispatchers.Main) { playUrl(resolvedUrl, contentType) }
                    }
                } else {
                    response.close()
                    launch(Dispatchers.Main) { playUrl(resolvedUrl, contentType) }
                }
            } catch (e: Exception) {
                launch(Dispatchers.Main) {
                    _playbackError.value = "Error: ${e.message}"
                    _isLoading.value = false
                }
            }
        }
    }

    private fun parseIptvPlaylist(content: String): List<PlaylistChannel> {
        val channels = mutableListOf<PlaylistChannel>()
        var currentName = ""
        var currentLogo: String? = null

        content.lines().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("#EXTINF:")) {
                currentName = trimmed.substringAfter(",").trim().ifEmpty { "Canal sense nom" }
                currentLogo = if (trimmed.contains("tvg-logo=\"")) {
                    trimmed.substringAfter("tvg-logo=\"").substringBefore("\"")
                } else null
            } else if (trimmed.startsWith("http")) {
                channels.add(PlaylistChannel(currentName, trimmed, currentLogo))
                currentName = ""
                currentLogo = null
            }
        }
        return channels.distinctBy { it.url }
    }

    fun selectPlaylistChannel(index: Int) {
        playlistChannels.value.getOrNull(index)?.let {
            _currentChannelIndex.value = index
            playUrl(it.url)
        }
    }

    private fun playUrl(
        url: String,
        contentType: String? = null,
        fromRetry: Boolean = false
    ) {
        if (!fromRetry) {
            retryJob?.cancel()
            retryJob = null
            retryAttempt = 0
        }
        audioSelectionGeneration++
        resetDelayState()
        resetPlaybackStats()
        lastUrl = url
        lastPosition = -1L
        stallCount = 0

        stopAuxAudio()
        _isAuxActive.value = false
        currentAuxUrl = null
        _auxError.value = null

        val urlLower = url.lowercase()
        val isHls = urlLower.contains(".m3u8") || contentType?.contains("mpegurl") == true
        val isAceStream = urlLower.contains("/ace/getstream") || urlLower.contains("/streams/ace/")
        val isRadio = !isHls && !isAceStream && (contentType?.startsWith("audio/") == true ||
                listOf(".mp3", ".aac", "stream", "audio", "radio").any { urlLower.contains(it) })

        val mimeType = when {
            isHls -> MimeTypes.APPLICATION_M3U8
            isAceStream -> MimeTypes.VIDEO_MP2T
            isRadio && urlLower.contains(".aac") -> MimeTypes.AUDIO_AAC
            isRadio -> MimeTypes.AUDIO_MPEG
            else -> null
        }

        if (isAceStream) {
            val host = runCatching { android.net.Uri.parse(url).host }.getOrNull()
            Log.i(TAG, "AceStream: reproduint URL local host=$host mime=$mimeType")
        }

        exoPlayer?.let { player ->
            player.stop()
            player.clearMediaItems()

            val mediaItem = MediaItem.Builder()
                .setUri(url)
                .setMimeType(mimeType)
                // El retard del vídeo es fa pausant el reproductor. Fixem la
                // velocitat de directe a 1x perquè ExoPlayer no intenti
                // recuperar sol el live edge i es mengi el retard.
                .setLiveConfiguration(
                    MediaItem.LiveConfiguration.Builder()
                        .setMinPlaybackSpeed(1f)
                        .setMaxPlaybackSpeed(1f)
                        .build()
                )
                .build()

            val mediaSource = when {
                isAceStream -> ProgressiveMediaSource.Factory(
                    aceStreamDataSourceFactory,
                    extractorsFactory
                ).createMediaSource(mediaItem)

                isRadio && !isHls -> ProgressiveMediaSource.Factory(
                    dataSourceFactory,
                    extractorsFactory
                ).createMediaSource(mediaItem)

                else -> mediaSourceFactory.createMediaSource(mediaItem)
            }

            player.setMediaSource(mediaSource)
            player.prepare()
            player.play()
        }
        startStatsPolling(url)
    }

    private fun updateAudioTracks(tracks: Tracks? = exoPlayer?.currentTracks) {
        val audioTracksList = mutableListOf<AudioTrackInfo>()
        val player = exoPlayer ?: return
        val isAuxActive = _isAuxActive.value
        val audioDisabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_AUDIO)

        audioTracksList.add(AudioTrackInfo(-1, -1, "Sense àudio", audioDisabled && !isAuxActive, null))

        tracks?.groups?.filter { it.type == C.TRACK_TYPE_AUDIO }?.forEachIndexed { groupIdx, group ->
            for (i in 0 until group.length) {
                val format = group.getTrackFormat(i)
                val label = format.label ?: format.language ?: "Àudio ${audioTracksList.size}"
                audioTracksList.add(
                    AudioTrackInfo(
                        groupIndex = groupIdx,
                        trackIndex = i,
                        label = label,
                        isSelected = !isAuxActive && !audioDisabled && group.isTrackSelected(i),
                        format = format
                    )
                )
            }
        }

        audioTracksJob?.cancel()
        val generation = ++audioTracksGeneration
        audioTracksJob = viewModelScope.launch {
            try {
                val list = channelRepository.getActiveChannelList().first()
                val external = list?.groups.orEmpty().flatMap { it.stations }.filter { it.audiovideo }
                external.forEachIndexed { idx, station ->
                    val isSelected = _isAuxActive.value &&
                            currentAuxType == AuxType.EXTERNAL &&
                            currentAuxUrl == station.url
                    audioTracksList.add(AudioTrackInfo(-2, idx, "${station.name} (Extern)", isSelected, null))
                }

                _youtubeRadios.value.forEachIndexed { idx, live ->
                    val isSelected = _isAuxActive.value &&
                            currentAuxType == AuxType.YOUTUBE &&
                            currentAuxYouTubeId == live.sourceId
                    audioTracksList.add(
                        AudioTrackInfo(
                            groupIndex = -3,
                            trackIndex = idx,
                            label = "${live.name} (YouTube)",
                            isSelected = isSelected,
                            format = null,
                            sourceId = live.sourceId,
                            sourceName = live.name,
                            sourceUrl = live.videoUrl,
                            sourceChannelUrl = live.channelUrl,
                            isYouTube = true
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Error carregant les pistes d'àudio externes", e)
            } finally {
                if (generation == audioTracksGeneration) {
                    _audioTracks.value = audioTracksList
                }
            }
        }
    }

    private fun updateVideoStats(tracks: Tracks) {
        val group = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO }
        if (group == null || group.length == 0) {
            videoWidth = null
            videoHeight = null
            formatBitrateBps = null
            publishPlaybackStats()
            return
        }

        val selectedFormat = (0 until group.length)
            .firstOrNull { group.isTrackSelected(it) }
            ?.let { group.getTrackFormat(it) }
            ?: group.getTrackFormat(0)

        if (selectedFormat.width > 0 && selectedFormat.height > 0) {
            videoWidth = selectedFormat.width
            videoHeight = selectedFormat.height
        }
        formatBitrateBps = selectedFormat.bitrate.takeIf { it > 0 }?.toLong()
        publishPlaybackStats()
    }

    private fun publishPlaybackStats() {
        _playbackStats.value = PlaybackStats(
            width = videoWidth,
            height = videoHeight,
            nominalBitrateBps = engineNominalBitrateBps ?: formatBitrateBps,
            actualBitrateBps = sourceBitrateBps,
            peers = peerCount
        )
    }

    private fun resetPlaybackStats() {
        statsGeneration++
        statsPollJob?.cancel()
        statsPollJob = null
        videoWidth = null
        videoHeight = null
        formatBitrateBps = null
        engineNominalBitrateBps = null
        sourceBitrateBps = null
        peerCount = null
        _playbackStats.value = PlaybackStats()
    }

    /**
     * Consulta el status del motor Outpace cada 15 s. Només s'activa per a
     * URLs /streams/ace/..., que són les que exposen peers i bitrate.
     */
    private fun startStatsPolling(url: String) {
        val statusUrl = outpaceStatusUrl(url) ?: return
        val generation = statsGeneration
        statsPollJob = viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                fetchOutpaceStats(statusUrl, generation)
                delay(15_000)
            }
        }
    }

    private fun outpaceStatusUrl(url: String): String? {
        val uri = runCatching { android.net.Uri.parse(url) }.getOrNull() ?: return null
        val segments = uri.pathSegments
        val streamsIndex = segments.indexOf("streams")
        if (streamsIndex < 0 || streamsIndex + 2 >= segments.size) return null
        if (segments[streamsIndex + 1] != "ace") return null

        val host = uri.host ?: return null
        val hostPart = if (host.contains(":")) "[$host]" else host
        val portPart = if (uri.port != -1) ":${uri.port}" else ""
        val id = segments[streamsIndex + 2]
        return "${uri.scheme ?: "http"}://$hostPart$portPart/streams/ace/$id/status"
    }

    private fun fetchOutpaceStats(statusUrl: String, generation: Int) {
        runCatching {
            statsHttpClient.newCall(Request.Builder().url(statusUrl).build()).execute().use { response ->
                if (!response.isSuccessful) return@use
                val body = response.body?.string() ?: return@use
                val json = JSONObject(body)
                if (generation != statsGeneration) return@use
                val metadata = json.optJSONObject("metadata")
                engineNominalBitrateBps = metadata
                    ?.optLong("bitrate", 0L)
                    ?.takeIf { it > 0 }
                sourceBitrateBps = json.optLong("bitrate", 0L).takeIf { it > 0 }
                peerCount = if (json.has("peers")) json.optInt("peers") else null
                publishPlaybackStats()
            }
        }
    }

    private fun ensureAuxPlayer(): ExoPlayer {
        auxPlayer?.let { return it }

        val auxLoadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(200000, 240000, 1000, 2000)
            .build()
        val created = ExoPlayer.Builder(getApplication()).setLoadControl(auxLoadControl).build()
        // També manté la xarxa desperta mentre només sona la ràdio auxiliar.
        created.setWakeMode(C.WAKE_MODE_NETWORK)
        created.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_READY -> {
                        _isAuxLoading.value = false
                        auxRetryCount = 0
                        if (currentAuxType == AuxType.YOUTUBE) {
                            logYouTubeLiveState("ready")
                        }
                    }
                    Player.STATE_ENDED -> {
                        if (currentAuxType == AuxType.YOUTUBE) {
                            Log.w(TAG, "El directe de YouTube ha finalitzat")
                            _isAuxLoading.value = false
                            _auxError.value = "El directe de YouTube ha finalitzat"
                            retryYouTubeAfterFailure()
                        }
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (currentAuxType == AuxType.YOUTUBE) {
                    handleYouTubeAuxError(error)
                } else {
                    Log.w(TAG, "Error al reproductor auxiliar: ${error.errorCodeName}", error)
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                if (currentAuxType == AuxType.YOUTUBE) {
                    Log.d(
                        TAG,
                        "Salt de posició a YouTube (reason=$reason, pos=${newPosition.positionMs}, " +
                                "liveOffset=${created.currentLiveOffset})"
                    )
                }
            }
        })
        auxPlayer = created
        return created
    }

    private fun playAuxAudio(
        url: String,
        isYouTube: Boolean = false,
        mimeType: String? = null,
        isLive: Boolean = false
    ) {
        val previousDelayJob = delayJob
        previousDelayJob?.cancel()
        delayJob = null
        auxGeneration++
        _delayCountdown.value = null
        _isAdjustingDelay.value = false
        currentAuxUrl = url

        val player = ensureAuxPlayer()
        player.stop()
        player.clearMediaItems()
        player.setPlaybackSpeed(1.0f)
        val targetDelay = DelayLimits.clamp(_audioDelay.value)
        // Si s'ha d'afegir retard a l'àudio, comença mut mentre es prepara.
        player.volume = if (targetDelay > 0) 0f else 1f

        if (isYouTube) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                .build()
        }

        val urlLower = url.lowercase()
        val isHls = mimeType == MimeTypes.APPLICATION_M3U8 || urlLower.contains(".m3u8")
        val isDash = mimeType == MimeTypes.APPLICATION_MPD
        val effectiveMime = when {
            isHls -> MimeTypes.APPLICATION_M3U8
            isDash -> MimeTypes.APPLICATION_MPD
            isYouTube -> mimeType ?: MimeTypes.AUDIO_MP4
            else -> MimeTypes.AUDIO_MPEG
        }

        val mediaItemBuilder = MediaItem.Builder()
            .setUri(url)
            .setMimeType(effectiveMime)

        if (isYouTube && isLive) {
            // El retard s'aplica amb el comptador/pausa, no amb el live offset.
            mediaItemBuilder.setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder()
                    .setTargetOffsetMs(0L)
                    .setMinOffsetMs(0L)
                    .setMaxOffsetMs(DelayLimits.MAX_AUDIO_DELAY_SECONDS * 1000L)
                    .setMinPlaybackSpeed(1f)
                    .setMaxPlaybackSpeed(1f)
                    .build()
            )
        }

        val mediaItem = mediaItemBuilder.build()
        val source = if (isHls || isDash) {
            mediaSourceFactory.createMediaSource(mediaItem)
        } else {
            ProgressiveMediaSource.Factory(dataSourceFactory, extractorsFactory)
                .createMediaSource(mediaItem)
        }

        player.setMediaSource(source)
        player.prepare()
        player.playWhenReady = true

        // El retard s'aplica després d'arrencar l'àudio, igual que a les
        // ràdios. Si veníem d'un retard de vídeo, es conserva i el pla de
        // transició decidirà si cal recuperar-lo.
        launchDelayTransition(
            target = targetDelay,
            previous = previousDelayJob,
            resetPositive = true
        )
    }

    private fun logYouTubeLiveState(reason: String) {
        val player = auxPlayer ?: return
        val liveOffset = player.currentLiveOffset
        val windowMs = player.duration
        Log.i(
            TAG,
            "YouTube live ($reason): offset=" +
                    "${if (liveOffset == C.TIME_UNSET) "?" else "$liveOffset ms"}, " +
                    "finestra=${if (windowMs == C.TIME_UNSET) "?" else "$windowMs ms"}, " +
                    "retard=${_audioDelay.value}s"
        )

        if (liveOffset != C.TIME_UNSET && liveOffset >= 0 && _audioDelay.value > 0) {
            val actualDelay = (liveOffset / 1000L).toInt()
            if (actualDelay + 2 < _audioDelay.value) {
                Log.w(
                    TAG,
                    "El directe no manté el retard sol·licitat (${_audioDelay.value}s); " +
                            "offset real=${actualDelay}s"
                )
            }
        }
    }

    private fun handleYouTubeAuxError(error: PlaybackException) {
        Log.e(TAG, "Error del directe de YouTube: ${error.errorCodeName}", error)
        _isAuxLoading.value = false

        if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            if (auxRetryCount >= MAX_AUX_RETRIES) {
                failYouTube("El directe no permet mantenir el retard configurat")
                return
            }
            auxRetryCount++

            val durationMs = auxPlayer?.duration ?: C.TIME_UNSET
            val maxDelay = if (durationMs > 0) {
                ((durationMs / 1000L).toInt() - 5)
                    .coerceIn(0, DelayLimits.MAX_AUDIO_DELAY_SECONDS)
            } else {
                0
            }
            Log.w(
                TAG,
                "Retard ${_audioDelay.value}s fora de la finestra DVR (${durationMs}ms); " +
                        "s'ajusta a ${maxDelay}s"
            )
            if (maxDelay < _audioDelay.value) {
                _audioDelay.value = maxDelay
                currentAuxYouTubeId?.let { id ->
                    viewModelScope.launch {
                        try {
                            preferencesRepository.setYouTubeDelay(id, maxDelay)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "No s'ha pogut guardar el retard ajustat de YouTube", e)
                        }
                    }
                }
                saveCurrentAudioProfile()
            }

            val url = currentAuxUrl
            if (url != null) {
                queueAuxStart(
                    url = url,
                    isYouTube = true,
                    mimeType = currentAuxMime,
                    isLive = currentAuxIsLive
                )
            } else {
                retryYouTubeAfterFailure()
            }
            return
        }

        retryYouTubeAfterFailure()
    }

    private fun retryYouTubeAfterFailure() {
        if (currentAuxType != AuxType.YOUTUBE) return

        val sourceId = currentAuxYouTubeId
        val channelUrl = currentAuxChannelUrl
        val videoUrl = currentAuxVideoUrl
        if (sourceId.isNullOrBlank() || channelUrl.isNullOrBlank()) {
            failYouTube("No s'ha pogut recuperar el directe de YouTube")
            return
        }

        if (auxRetryCount >= MAX_AUX_RETRIES) {
            failYouTube("No s'ha pogut recuperar el directe de YouTube")
            return
        }
        auxRetryCount++
        Log.i(TAG, "Reintent de YouTube ${auxRetryCount}/${MAX_AUX_RETRIES}")

        _isAuxLoading.value = true
        _auxError.value = null
        youtubeResolveJob?.cancel()
        youtubeResolveJob = viewModelScope.launch {
            try {
                val stream = withContext(Dispatchers.IO) {
                    youTubeRepository.resolveAudioForSource(channelUrl, videoUrl)
                }
                if (currentAuxType != AuxType.YOUTUBE ||
                    currentAuxYouTubeId != sourceId ||
                    !_isAuxActive.value
                ) {
                    return@launch
                }
                currentAuxUrl = stream.url
                currentAuxVideoUrl = stream.videoUrl ?: videoUrl
                currentAuxMime = stream.mimeType
                currentAuxIsLive = stream.isLive
                queueAuxStart(
                    url = stream.url,
                    isYouTube = true,
                    mimeType = stream.mimeType,
                    isLive = stream.isLive
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "No s'ha pogut recuperar el directe de YouTube: ${e.message}", e)
                if (currentAuxType == AuxType.YOUTUBE && currentAuxYouTubeId == sourceId) {
                    failYouTube("No s'ha pogut recuperar el directe de YouTube")
                }
            }
        }
    }

    private fun failYouTube(message: String) {
        Log.e(TAG, message)
        _auxError.value = message
        restoreMainAudio()
    }

    private fun restoreMainAudio() {
        cancelPendingAuxStart()
        cancelDelayForAuxStop()
        _isAuxLoading.value = false
        auxRetryCount = 0
        _isAuxActive.value = false
        _showDelaySelector.value = false
        currentAuxType = AuxType.NONE
        currentAuxYouTubeId = null
        currentAuxVideoUrl = null
        currentAuxChannelUrl = null
        currentAuxMime = null
        currentAuxIsLive = false
        currentAuxSourceName = null
        _activeRadioName.value = null
        currentAuxUrl = null
        auxPlayer?.setPlaybackSpeed(1.0f)
        auxPlayer?.volume = 1f
        auxPlayer?.stop()

        exoPlayer?.let { player ->
            player.volume = 1f
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                .build()
            updateAudioTracks(player.currentTracks)
        }
    }

    fun setAudioDelay(seconds: Int) {
        val clamped = DelayLimits.clamp(seconds)
        if (_audioDelay.value == clamped &&
            appliedDelaySeconds == clamped &&
            delayJob?.isActive != true
        ) {
            return
        }
        _audioDelay.value = clamped

        if (currentAuxType == AuxType.YOUTUBE) {
            currentAuxYouTubeId?.let { id ->
                viewModelScope.launch {
                    try {
                        preferencesRepository.setYouTubeDelay(id, clamped)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "No s'ha pogut guardar el retard de YouTube", e)
                    }
                }
            }
        }

        if (currentAuxType == AuxType.EXTERNAL) {
            regularAudioDelay = clamped
        }

        // Si l'àudio encara espera que el vídeo estigui reproduint-se, només
        // guardem el valor. S'aplicarà en arrencar l'àudio, no ara.
        if (auxStartPending) {
            if (currentAuxType == AuxType.YOUTUBE || currentAuxType == AuxType.EXTERNAL) {
                saveCurrentAudioProfile()
            }
            return
        }

        // Els valors negatius sempre es poden aplicar (pausant el vídeo).
        // Els positius només tenen efecte si hi ha àudio auxiliar.
        if (_isAuxActive.value || appliedDelaySeconds != 0 || clamped < 0) {
            startDelayTransition(clamped)
        }

        if (currentAuxType == AuxType.YOUTUBE || currentAuxType == AuxType.EXTERNAL) {
            saveCurrentAudioProfile()
        }
    }

    private fun startDelayTransition(target: Int) {
        val previous = delayJob
        previous?.cancel()
        launchDelayTransition(target, previous, resetPositive = false)
    }

    private fun launchDelayTransition(
        target: Int,
        previous: Job?,
        resetPositive: Boolean
    ) {
        // Main.immediate fa que, si no hi ha cap transició prèvia, la pausa
        // s'executi dins del mateix clic, com abans, sense perdre cap paraula.
        delayJob = viewModelScope.launch(Dispatchers.Main.immediate) {
            previous?.join()
            if (resetPositive && appliedDelaySeconds > 0) {
                // L'àudio auxiliar s'ha reiniciat al directe; el retard positiu
                // anterior ja no existeix.
                appliedDelaySeconds = 0
            }
            applyDelayTarget(DelayLimits.clamp(target))
        }
    }

    private suspend fun applyDelayTarget(target: Int) {
        val plan = planDelayChange(appliedDelaySeconds, target)
        if (plan.isEmpty) return

        Log.i(
            TAG,
            "Retard: aplicat=${appliedDelaySeconds}s objectiu=${target}s " +
                    "(àudio -${plan.audioCatchUpSeconds}s, vídeo -${plan.videoCatchUpSeconds}s, " +
                    "àudio +${plan.audioPauseSeconds}s, vídeo +${plan.videoPauseSeconds}s)"
        )

        if (plan.audioCatchUpSeconds > 0) {
            runDelayStep(isVideo = false, addDelay = false, seconds = plan.audioCatchUpSeconds)
        }
        if (plan.videoCatchUpSeconds > 0) {
            runDelayStep(isVideo = true, addDelay = false, seconds = plan.videoCatchUpSeconds)
        }
        if (plan.audioPauseSeconds > 0) {
            runDelayStep(isVideo = false, addDelay = true, seconds = plan.audioPauseSeconds)
        }
        if (plan.videoPauseSeconds > 0) {
            runDelayStep(isVideo = true, addDelay = true, seconds = plan.videoPauseSeconds)
        }

        Log.i(TAG, "Retard final: aplicat=${appliedDelaySeconds}s objectiu=${target}s")
    }

    /**
     * Aplica un pas de retard. Si [addDelay] és cert, pausa el reproductor
     * corresponent; si és fals, el posa a 2x per recuperar retard.
     */
    private suspend fun runDelayStep(isVideo: Boolean, addDelay: Boolean, seconds: Int) {
        if (seconds <= 0) return

        val epoch = delayEpoch
        val player = if (isVideo) exoPlayer else auxPlayer
        if (player == null || (!isVideo && !_isAuxActive.value)) {
            if (!addDelay) appliedDelaySeconds = 0
            return
        }

        if (isVideo) {
            var wait = 0
            while (player.playbackState != Player.STATE_READY &&
                wait++ < 100 && epoch == delayEpoch
            ) {
                delay(100)
            }
            if (epoch != delayEpoch || player.playbackState != Player.STATE_READY) {
                Log.w(TAG, "No s'ha pogut aplicar el retard de vídeo: el reproductor no està a punt")
                if (!addDelay) appliedDelaySeconds = 0
                return
            }
        }

        val startApplied = appliedDelaySeconds
        val startedAtMs = SystemClock.elapsedRealtime()
        val step = ActiveDelayStep(
            isVideo = isVideo,
            addsDelay = addDelay,
            seconds = seconds,
            startApplied = startApplied,
            startedAtMs = startedAtMs,
            epoch = epoch,
            auxGeneration = auxGeneration
        )
        activeDelayStep = step

        try {
            if (addDelay) {
                if (isVideo) {
                    player.pause()
                } else {
                    // Pausa exactament on és l'àudio, sense cap pre-roll que
                    // es mengi paraules. Si encara no ha arrencat (delay
                    // inicial), l'arrenquem mut i el pausem de seguida.
                    if (!player.isPlaying) {
                        player.volume = 0f
                        runCatching { player.play() }
                        var wait = 0
                        while (!player.isPlaying && wait++ < 100) {
                            delay(100)
                        }
                    }
                    player.pause()
                }

                for (i in seconds downTo 1) {
                    _delayCountdown.value = i
                    delay(1000)
                }
            } else {
                _isAdjustingDelay.value = true
                player.setPlaybackSpeed(2.0f)
                runCatching { player.play() }
                var wait = 0
                while (!player.isPlaying && wait++ < 100) {
                    delay(100)
                }
                repeat(seconds) { delay(1000) }
            }
        } finally {
            if (activeDelayStep === step) {
                activeDelayStep = null
            }
            _delayCountdown.value = null
            _isAdjustingDelay.value = false

            val sameEpoch = step.epoch == delayEpoch
            if (sameEpoch) {
                if (!isVideo) {
                    if (step.auxGeneration == auxGeneration && _isAuxActive.value) {
                        runCatching { player.setPlaybackSpeed(1.0f) }
                        player.volume = 1f
                        runCatching { player.play() }
                    }
                } else {
                    runCatching { player.setPlaybackSpeed(1.0f) }
                    runCatching { player.play() }
                }

                val elapsed = ((SystemClock.elapsedRealtime() - startedAtMs) / 1000L)
                    .toInt()
                    .coerceIn(0, seconds)
                appliedDelaySeconds = when {
                    isVideo && addDelay -> startApplied - elapsed
                    isVideo -> (startApplied + elapsed).coerceAtMost(0)
                    addDelay -> startApplied + elapsed
                    else -> (startApplied - elapsed).coerceAtLeast(0)
                }
            }
        }
    }

    /**
     * Cancel·la el retard en curs perquè l'àudio auxiliar s'atura o canvia.
     * Conserva el retard de vídeo (segueix sent real) i descarta el positiu.
     */
    private fun cancelDelayForAuxStop() {
        val oldEpoch = delayEpoch
        val step = activeDelayStep

        delayEpoch++
        delayJob?.cancel()
        delayJob = null
        activeDelayStep = null
        auxGeneration++
        _delayCountdown.value = null
        _isAdjustingDelay.value = false

        if (step != null && step.epoch == oldEpoch) {
            if (step.isVideo) {
                val elapsed = ((SystemClock.elapsedRealtime() - step.startedAtMs) / 1000L)
                    .toInt()
                    .coerceIn(0, step.seconds)
                appliedDelaySeconds = if (step.addsDelay) {
                    step.startApplied - elapsed
                } else {
                    (step.startApplied + elapsed).coerceAtMost(0)
                }
                exoPlayer?.let { player ->
                    runCatching { player.setPlaybackSpeed(1.0f) }
                    runCatching { player.play() }
                }
            } else {
                appliedDelaySeconds = appliedDelaySeconds.coerceAtMost(0)
            }
        } else if (appliedDelaySeconds > 0) {
            appliedDelaySeconds = 0
        }
    }

    private fun resetDelayState() {
        delayEpoch++
        delayJob?.cancel()
        delayJob = null
        activeDelayStep = null
        auxGeneration++
        appliedDelaySeconds = 0
        _delayCountdown.value = null
        _isAdjustingDelay.value = false
        _audioDelay.value = 0
        runCatching { exoPlayer?.setPlaybackSpeed(1.0f) }
        runCatching { auxPlayer?.setPlaybackSpeed(1.0f) }
    }

    fun setShowDelaySelector(show: Boolean) {
        _showDelaySelector.value = show
    }

    /**
     * Informa el ViewModel de quin canal s'està reproduint. El PlayerScreen ho crida
     * en entrar o canviar de canal per poder recuperar la ràdio guardada.
     */
    fun onChannelContextChanged(channelKey: String, channelName: String, channelUrl: String) {
        if (currentChannelKey == channelKey) return

        currentChannelKey = channelKey
        currentChannelName = channelName
        currentChannelUrl = channelUrl
        _savedAudioPrompt.value = null

        viewModelScope.launch {
            val saved = try {
                preferencesRepository.getAudioProfile(channelKey)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "No s'ha pogut llegir l'àudio guardat del canal", e)
                null
            }

            if (currentChannelKey == channelKey && saved != null && !_isAuxActive.value) {
                _savedAudioPrompt.value = saved
            }
        }
    }

    fun dismissSavedAudioPrompt() {
        _savedAudioPrompt.value = null
    }

    /**
     * Aplica la ràdio guardada d'un canal. Per a YouTube es comprova el directe
     * en aquest moment, ja que és una acció explícita de l'usuari.
     */
    fun applySavedAudioProfile(profile: ChannelAudioProfile) {
        _savedAudioPrompt.value = null
        val generation = ++audioSelectionGeneration

        when (profile.sourceType) {
            AudioSourceType.EXTERNAL -> viewModelScope.launch {
                val list = try {
                    channelRepository.getActiveChannelList().first()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "No s'ha pogut carregar la llista per recuperar l'àudio", e)
                    null
                }

                if (generation != audioSelectionGeneration ||
                    profile.channelKey != currentChannelKey
                ) {
                    return@launch
                }

                if (list == null) {
                    _auxError.value = "No s'ha pogut carregar la llista de canals"
                    return@launch
                }

                val external = list.groups.orEmpty()
                    .flatMap { it.stations }
                    .filter { it.audiovideo }
                val station = external.firstOrNull { it.url == profile.sourceId }
                    ?: external.firstOrNull {
                        it.name.trim().equals(profile.sourceName.trim(), ignoreCase = true)
                    }

                if (station == null) {
                    _auxError.value = "La ràdio guardada ja no està disponible"
                    return@launch
                }

                startExternalRadio(
                    stationUrl = station.url,
                    stationName = station.name,
                    delaySeconds = profile.delaySeconds,
                    showDelaySelector = false,
                    saveProfile = false
                )
            }

            AudioSourceType.YOUTUBE -> viewModelScope.launch {
                _isAuxLoading.value = true
                _auxError.value = null

                val source = YouTubeSource(
                    id = profile.sourceId,
                    name = profile.sourceName,
                    channelUrl = profile.sourceChannelUrl,
                    enabled = true,
                    type = "youtube_live",
                    audioOnly = true
                )
                val live = try {
                    youTubeRepository.findLive(source)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "No s'ha pogut comprovar el directe guardat de YouTube", e)
                    null
                }

                if (generation != audioSelectionGeneration ||
                    profile.channelKey != currentChannelKey
                ) {
                    _isAuxLoading.value = false
                    return@launch
                }

                if (live == null) {
                    _isAuxLoading.value = false
                    _auxError.value = "El directe guardat de YouTube ja no està actiu"
                    return@launch
                }

                _isAuxLoading.value = false
                startYouTubeRadio(
                    sourceId = live.sourceId,
                    sourceName = live.name,
                    channelUrl = live.channelUrl,
                    videoUrl = live.videoUrl,
                    delaySeconds = profile.delaySeconds,
                    showDelaySelector = false,
                    saveProfile = false
                )
            }
        }
    }

    /**
     * Espera que el vídeo principal estigui realment reproduint-se abans
     * d'arrencar l'àudio auxiliar. Així el delay es compta sempre des del
     * vídeo, no des del moment en què encara estava carregant.
     */
    private fun queueAuxStart(
        url: String,
        isYouTube: Boolean,
        mimeType: String?,
        isLive: Boolean
    ) {
        pendingAuxStartJob?.cancel()
        auxStartPending = true
        _isAuxLoading.value = true

        pendingAuxStartJob = viewModelScope.launch(Dispatchers.Main.immediate) {
            val videoReady = awaitMainVideoPlaying()
            if (!videoReady) {
                auxStartPending = false
                _isAuxLoading.value = false
                return@launch
            }
            if (!_isAuxActive.value ||
                currentAuxType == AuxType.NONE ||
                currentAuxUrl != url
            ) {
                auxStartPending = false
                return@launch
            }

            auxStartPending = false
            playAuxAudio(
                url = url,
                isYouTube = isYouTube,
                mimeType = mimeType,
                isLive = isLive
            )
        }
    }

    private fun cancelPendingAuxStart() {
        pendingAuxStartJob?.cancel()
        pendingAuxStartJob = null
        auxStartPending = false
    }

    private suspend fun awaitMainVideoPlaying(): Boolean {
        // Els canals sense vídeo no han d'esperar una imatge que no existeix.
        if (_isAudioOnly.value) return true

        while (true) {
            val player = exoPlayer ?: return false
            val state = runCatching { player.playbackState }.getOrElse { return false }
            val playing = runCatching { player.isPlaying }.getOrDefault(false)

            if (state == Player.STATE_ENDED) return false
            if (_isAudioOnly.value) return true
            if (state == Player.STATE_READY && playing) {
                // Deixa un marge curt perquè el primer fotograma arribi.
                delay(300)
                return true
            }
            delay(100)
        }
    }

    private fun startExternalRadio(
        stationUrl: String,
        stationName: String,
        delaySeconds: Int,
        showDelaySelector: Boolean,
        saveProfile: Boolean
    ) {
        val player = exoPlayer ?: return

        stopAuxAudio()
        _auxError.value = null
        currentAuxType = AuxType.EXTERNAL
        currentAuxYouTubeId = null
        currentAuxVideoUrl = null
        currentAuxChannelUrl = null
        currentAuxMime = null
        currentAuxIsLive = false
        currentAuxUrl = stationUrl
        currentAuxSourceName = stationName
        _activeRadioName.value = stationName

        val delay = DelayLimits.clamp(delaySeconds)
        regularAudioDelay = delay
        _audioDelay.value = delay
        _isAuxActive.value = true
        _showDelaySelector.value = showDelaySelector

        player.volume = 0f
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
            .build()
        queueAuxStart(
            url = stationUrl,
            isYouTube = false,
            mimeType = null,
            isLive = false
        )
        updateAudioTracks(player.currentTracks)

        if (saveProfile) saveCurrentAudioProfile()
    }

    private fun startYouTubeRadio(
        sourceId: String,
        sourceName: String,
        channelUrl: String,
        videoUrl: String?,
        delaySeconds: Int,
        showDelaySelector: Boolean,
        saveProfile: Boolean
    ) {
        val player = exoPlayer ?: return

        stopAuxAudio()
        _auxError.value = null
        currentAuxType = AuxType.YOUTUBE
        currentAuxYouTubeId = sourceId
        currentAuxVideoUrl = videoUrl
        currentAuxChannelUrl = channelUrl
        currentAuxUrl = null
        currentAuxMime = null
        currentAuxIsLive = true
        currentAuxSourceName = sourceName
        _activeRadioName.value = sourceName
        _isAuxActive.value = true
        _showDelaySelector.value = showDelaySelector
        _isAuxLoading.value = true

        val delay = DelayLimits.clamp(delaySeconds)
        _audioDelay.value = delay

        player.volume = 0f
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
            .build()
        updateAudioTracks(player.currentTracks)

        viewModelScope.launch {
            try {
                preferencesRepository.setYouTubeDelay(sourceId, delay)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "No s'ha pogut guardar el retard de YouTube", e)
            }
        }
        if (saveProfile) saveCurrentAudioProfile()

        youtubeResolveJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val stream = youTubeRepository.resolveAudioForSource(channelUrl, videoUrl)
                withContext(Dispatchers.Main) {
                    if (currentAuxType != AuxType.YOUTUBE ||
                        currentAuxYouTubeId != sourceId ||
                        !_isAuxActive.value
                    ) {
                        return@withContext
                    }
                    currentAuxUrl = stream.url
                    currentAuxVideoUrl = stream.videoUrl ?: videoUrl
                    currentAuxMime = stream.mimeType
                    currentAuxIsLive = stream.isLive
                    queueAuxStart(
                        url = stream.url,
                        isYouTube = true,
                        mimeType = stream.mimeType,
                        isLive = stream.isLive
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    if (currentAuxType != AuxType.YOUTUBE ||
                        currentAuxYouTubeId != sourceId
                    ) {
                        return@withContext
                    }
                    Log.e(TAG, "No s'ha pogut obrir el directe de YouTube: ${e.message}", e)
                    failYouTube("No s'ha pogut obrir el directe de YouTube")
                }
            }
        }
    }

    /**
     * Guarda la ràdio i el delay actuals per al canal que s'està reproduint.
     */
    private fun saveCurrentAudioProfile() {
        val channelKey = currentChannelKey ?: return
        val channelName = currentChannelName ?: return
        val type = when (currentAuxType) {
            AuxType.EXTERNAL -> AudioSourceType.EXTERNAL
            AuxType.YOUTUBE -> AudioSourceType.YOUTUBE
            AuxType.NONE -> return
        }
        val sourceId = when (type) {
            AudioSourceType.EXTERNAL -> currentAuxUrl
            AudioSourceType.YOUTUBE -> currentAuxYouTubeId
        }
        val sourceName = currentAuxSourceName ?: return
        if (sourceId.isNullOrBlank()) return

        val profile = ChannelAudioProfile(
            channelKey = channelKey,
            channelName = channelName,
            sourceType = type,
            sourceId = sourceId,
            sourceName = sourceName,
            sourceChannelUrl = if (type == AudioSourceType.YOUTUBE) {
                currentAuxChannelUrl
            } else {
                null
            },
            delaySeconds = DelayLimits.clamp(_audioDelay.value)
        )

        viewModelScope.launch {
            try {
                preferencesRepository.saveAudioProfile(profile)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "No s'ha pogut guardar l'àudio del canal", e)
            }
        }
    }

    private fun stopAuxAudio() {
        youtubeResolveJob?.cancel()
        youtubeResolveJob = null
        cancelPendingAuxStart()
        cancelDelayForAuxStop()
        _isAuxLoading.value = false
        auxRetryCount = 0
        currentAuxType = AuxType.NONE
        currentAuxYouTubeId = null
        currentAuxVideoUrl = null
        currentAuxChannelUrl = null
        currentAuxMime = null
        currentAuxIsLive = false
        currentAuxSourceName = null
        _activeRadioName.value = null
        currentAuxUrl = null
        auxPlayer?.setPlaybackSpeed(1.0f)
        auxPlayer?.volume = 1f
        auxPlayer?.stop()
    }

    fun selectAudioTrack(track: AudioTrackInfo) {
        val selectionGeneration = ++audioSelectionGeneration
        exoPlayer?.let { player ->
            when (track.groupIndex) {
                -3 -> {
                    val sourceId = track.sourceId
                    val videoUrl = track.sourceUrl
                    if (sourceId.isNullOrBlank() || videoUrl.isNullOrBlank()) {
                        _auxError.value = "No s'ha pogut identificar el directe de YouTube"
                        return@let
                    }

                    if (_isAuxActive.value &&
                        currentAuxType == AuxType.YOUTUBE &&
                        currentAuxYouTubeId == sourceId
                    ) {
                        _showDelaySelector.value = true
                        return@let
                    }

                    viewModelScope.launch {
                        val savedDelay = try {
                            preferencesRepository.getYouTubeDelay(sourceId)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "No s'ha pogut llegir el retard de YouTube", e)
                            0
                        }
                        if (selectionGeneration != audioSelectionGeneration) return@launch

                        startYouTubeRadio(
                            sourceId = sourceId,
                            sourceName = track.sourceName
                                ?: track.label.removeSuffix(" (YouTube)"),
                            channelUrl = track.sourceChannelUrl ?: "",
                            videoUrl = videoUrl,
                            delaySeconds = savedDelay,
                            showDelaySelector = true,
                            saveProfile = true
                        )
                    }
                    return@let
                }

                -2 -> {
                    viewModelScope.launch {
                        val list = try {
                            channelRepository.getActiveChannelList().first()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.e(TAG, "No s'ha pogut carregar la llista per a la ràdio externa", e)
                            null
                        }
                        if (selectionGeneration != audioSelectionGeneration) return@launch

                        val station = list?.groups?.flatMap { it.stations }
                            ?.filter { it.audiovideo }
                            ?.getOrNull(track.trackIndex)

                        if (station == null) {
                            _auxError.value = "No s'ha pogut carregar la ràdio externa"
                            return@launch
                        }

                        if (_isAuxActive.value &&
                            currentAuxType == AuxType.EXTERNAL &&
                            currentAuxUrl == station.url
                        ) {
                            _showDelaySelector.value = true
                            return@launch
                        }

                        startExternalRadio(
                            stationUrl = station.url,
                            stationName = station.name,
                            delaySeconds = regularAudioDelay,
                            showDelaySelector = true,
                            saveProfile = true
                        )
                    }
                    return@let
                }

                -1 -> {
                    stopAuxAudio()
                    _auxError.value = null
                    _isAuxActive.value = false
                    player.volume = 1f
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                        .build()
                    updateAudioTracks(player.currentTracks)
                }

                else -> {
                    stopAuxAudio()
                    _auxError.value = null
                    _isAuxActive.value = false
                    player.volume = 1f
                    val groups = player.currentTracks.groups
                    if (track.groupIndex < groups.size) {
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                            .setOverrideForType(
                                TrackSelectionOverride(
                                    groups[track.groupIndex].mediaTrackGroup,
                                    track.trackIndex
                                )
                            )
                            .build()
                    }
                    updateAudioTracks(player.currentTracks)
                }
            }
        }
    }

    /**
     * Comprova els directes de YouTube configurats. Només s'ha de cridar quan
     * l'usuari obre el selector d'àudio.
     */
    fun refreshYouTubeRadios() {
        youtubeCheckJob?.cancel()
        val generation = ++youtubeCheckGeneration

        youtubeCheckJob = viewModelScope.launch {
            val list = try {
                channelRepository.getActiveChannelList().first()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "No s'ha pogut carregar la llista per comprovar YouTube", e)
                null
            }
            val sources = list?.youtubeRadios.orEmpty().filter { it.isUsable }

            if (sources.isEmpty()) {
                if (generation == youtubeCheckGeneration) {
                    _youtubeRadios.value = emptyList()
                    _isCheckingYouTube.value = false
                    _auxError.value = null
                    updateAudioTracks()
                }
                return@launch
            }

            _isCheckingYouTube.value = true
            _auxError.value = null

            try {
                val results = youTubeRepository.findLiveSources(sources)
                if (generation != youtubeCheckGeneration) return@launch

                _youtubeRadios.value = results
                _isCheckingYouTube.value = false
                updateAudioTracks()
                Log.i(TAG, "YouTube: ${results.size}/${sources.size} canals en directe")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Error comprovant els directes de YouTube", e)
                if (generation == youtubeCheckGeneration) {
                    // Manté l'última llista coneguda; la propera obertura tornarà a provar.
                    _isCheckingYouTube.value = false
                    updateAudioTracks()
                }
            }
        }
    }

    /**
     * Cancel·la la comprovació si l'usuari tanca el selector abans que acabi.
     */
    fun cancelYouTubeCheck() {
        youtubeCheckGeneration++
        youtubeCheckJob?.cancel()
        youtubeCheckJob = null
        _isCheckingYouTube.value = false
    }

    fun clearAuxError() {
        _auxError.value = null
    }

    fun releasePlayer() {
        cancelPendingAuxStart()
        resetDelayState()
        resetPlaybackStats()
        watchdogJob?.cancel()
        retryJob?.cancel()
        retryJob = null
        retryAttempt = 0
        youtubeCheckJob?.cancel()
        youtubeResolveJob?.cancel()
        audioTracksJob?.cancel()
        auxPlayer?.setPlaybackSpeed(1.0f)
        exoPlayer?.release()
        exoPlayer = null
        auxPlayer?.release()
        auxPlayer = null
        _player.value = null
        audioSelectionGeneration++
        currentChannelKey = null
        currentChannelName = null
        currentChannelUrl = null
        _savedAudioPrompt.value = null
    }

    override fun onCleared() {
        super.onCleared()
        releasePlayer()
    }
}