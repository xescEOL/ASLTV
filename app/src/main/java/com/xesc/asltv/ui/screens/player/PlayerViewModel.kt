package com.xesc.asltv.ui.screens.player

import android.app.Application
import androidx.annotation.OptIn
import androidx.lifecycle.AndroidViewModel
import androidx.media3.common.C
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import com.xesc.asltv.data.repository.ChannelRepository
import androidx.lifecycle.viewModelScope
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class AudioTrackInfo(
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val isSelected: Boolean,
    val format: androidx.media3.common.Format?
)

data class PlaylistChannel(
    val name: String,
    val url: String,
    val logo: String? = null
)

@HiltViewModel
@OptIn(UnstableApi::class)
class PlayerViewModel @Inject constructor(
    application: Application,
    private val channelRepository: ChannelRepository
) : AndroidViewModel(application) {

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

    private val _delayCountdown = MutableStateFlow<Int?>(null)
    val delayCountdown: StateFlow<Int?> = _delayCountdown.asStateFlow()

    private val _showDelaySelector = MutableStateFlow(false)
    val showDelaySelector: StateFlow<Boolean> = _showDelaySelector.asStateFlow()

    private val _isAdjustingDelay = MutableStateFlow(false)
    val isAdjustingDelay: StateFlow<Boolean> = _isAdjustingDelay.asStateFlow()

    private var exoPlayer: ExoPlayer? = null
    private var auxPlayer: ExoPlayer? = null
    private var lastUrl: String? = null
    private var watchdogJob: Job? = null
    private var delayJob: Job? = null
    private var lastPosition = -1L
    private var stallCount = 0
    private var currentAuxUrl: String? = null
    private val _isAuxActive = MutableStateFlow(false)

    private lateinit var mediaSourceFactory: DefaultMediaSourceFactory
    private lateinit var dataSourceFactory: androidx.media3.datasource.DataSource.Factory
    private lateinit var extractorsFactory: DefaultExtractorsFactory
    private lateinit var okHttpClient: OkHttpClient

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

        val httpDataSourceFactory = OkHttpDataSource.Factory(okHttpClient).setUserAgent("Mozilla/5.0")
        this.dataSourceFactory = androidx.media3.datasource.DefaultDataSource.Factory(application, httpDataSourceFactory)

        this.extractorsFactory = DefaultExtractorsFactory()
            .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES)
            .setMp3ExtractorFlags(Mp3Extractor.FLAG_DISABLE_ID3_METADATA)

        this.mediaSourceFactory = DefaultMediaSourceFactory(application, extractorsFactory)
            .setDataSourceFactory(dataSourceFactory)
    }

    private fun setupPlayer(application: Application) {
        val renderersFactory = DefaultRenderersFactory(application)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            .setEnableDecoderFallback(true)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(30000, 60000, 1000, 2000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        exoPlayer = ExoPlayer.Builder(application, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .build().apply {
                playWhenReady = true
                addListener(object : Player.Listener {
                    override fun onTracksChanged(tracks: Tracks) {
                        updateAudioTracks(tracks)
                        _isAudioOnly.value = tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO } &&
                                !tracks.groups.any { it.type == C.TRACK_TYPE_VIDEO }
                    }

                    override fun onPlaybackStateChanged(state: Int) {
                        _isLoading.value = state == Player.STATE_BUFFERING
                        if (state == Player.STATE_READY) {
                            _playbackError.value = null
                            startWatchdog()
                        } else if (state == Player.STATE_ENDED) {
                            retryPlayback()
                        }
                    }

                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        _isLoading.value = false
                        android.util.Log.e("PlayerViewModel", "Error reproducció: ${error.errorCodeName}")
                        _playbackError.value = "Error: ${error.errorCodeName}. Reconnectant..."
                        retryPlayback()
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
                            retryPlayback()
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

    private fun retryPlayback() {
        lastUrl?.let { url ->
            viewModelScope.launch(Dispatchers.Main) {
                delay(2000)
                playUrl(url)
            }
        }
    }

    fun preparePlayer(url: String) {
        if (url == lastUrl && exoPlayer?.playbackState != Player.STATE_IDLE) return

        viewModelScope.launch(Dispatchers.IO) {
            _isLoading.value = true
            _playbackError.value = null

            val isKnownStream = url.contains("streamtheworld") || url.contains("icecast") ||
                    url.contains("acestream://") || url.contains("127.0.0.1")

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

    private fun playUrl(url: String, contentType: String? = null) {
        lastUrl = url
        lastPosition = -1L
        stallCount = 0

        stopAuxAudio()
        _isAuxActive.value = false
        currentAuxUrl = null

        val urlLower = url.lowercase()
        val isHls = urlLower.contains(".m3u8") || contentType?.contains("mpegurl") == true
        val isRadio = !isHls && (contentType?.startsWith("audio/") == true ||
                listOf(".mp3", ".aac", "stream", "audio", "radio").any { urlLower.contains(it) })

        val mimeType = when {
            isHls -> MimeTypes.APPLICATION_M3U8
            isRadio && urlLower.contains(".aac") -> MimeTypes.AUDIO_AAC
            isRadio -> MimeTypes.AUDIO_MPEG
            else -> null
        }

        exoPlayer?.let { player ->
            player.stop()
            player.clearMediaItems()

            val mediaItem = MediaItem.Builder()
                .setUri(url)
                .setMimeType(mimeType)
                .build()

            val mediaSource = if (isRadio && !isHls) {
                ProgressiveMediaSource.Factory(dataSourceFactory, extractorsFactory).createMediaSource(mediaItem)
            } else {
                mediaSourceFactory.createMediaSource(mediaItem)
            }

            player.setMediaSource(mediaSource)
            player.prepare()
            player.play()
        }
    }

    private fun updateAudioTracks(tracks: Tracks) {
        val audioTracksList = mutableListOf<AudioTrackInfo>()
        val player = exoPlayer ?: return
        val isAuxActive = _isAuxActive.value
        val audioDisabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_AUDIO)

        audioTracksList.add(AudioTrackInfo(-1, -1, "Sense àudio", audioDisabled && !isAuxActive, null))

        tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.forEachIndexed { groupIdx, group ->
            for (i in 0 until group.length) {
                val format = group.getTrackFormat(i)
                val label = format.label ?: format.language ?: "Àudio ${audioTracksList.size}"
                audioTracksList.add(AudioTrackInfo(groupIdx, i, label, !isAuxActive && !audioDisabled && group.isTrackSelected(i), format))
            }
        }

        viewModelScope.launch {
            channelRepository.getActiveChannelList().first()?.let { list ->
                val external = list.groups.flatMap { it.stations }.filter { it.audiovideo }
                external.forEachIndexed { idx, station ->
                    val isSelected = isAuxActive && currentAuxUrl == station.url
                    audioTracksList.add(AudioTrackInfo(-2, idx, "${station.name} (Extern)", isSelected, null))
                }
            }
            _audioTracks.value = audioTracksList
        }
    }

    private fun playAuxAudio(url: String) {
        delayJob?.cancel()
        _delayCountdown.value = null

        if (auxPlayer == null) {
            val auxLoadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(200000, 240000, 1000, 2000)
                .build()
            auxPlayer = ExoPlayer.Builder(getApplication()).setLoadControl(auxLoadControl).build()
        }

        auxPlayer?.let { player ->
            player.stop()
            player.clearMediaItems()
            val isHls = url.lowercase().contains(".m3u8")
            val mediaItem = MediaItem.Builder()
                .setUri(url)
                .setMimeType(if (isHls) MimeTypes.APPLICATION_M3U8 else MimeTypes.AUDIO_MPEG)
                .build()

            val source = if (isHls) mediaSourceFactory.createMediaSource(mediaItem)
            else ProgressiveMediaSource.Factory(dataSourceFactory, extractorsFactory).createMediaSource(mediaItem)

            player.setMediaSource(source)
            player.prepare()

            val delaySecs = _audioDelay.value
            if (delaySecs > 0) {
                player.playWhenReady = false
                delayJob = viewModelScope.launch(Dispatchers.Main) {
                    var wait = 0
                    while ((player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_IDLE) && wait++ < 100) delay(100)
                    for (i in delaySecs downTo 1) {
                        _delayCountdown.value = i
                        delay(1000)
                    }
                    _delayCountdown.value = null
                    player.play()
                }
            } else {
                player.playWhenReady = true
            }
        }
    }

    fun setAudioDelay(seconds: Int) {
        val old = _audioDelay.value
        if (old == seconds) return
        _audioDelay.value = seconds

        if (_isAuxActive.value) {
            val player = auxPlayer
            if (player?.playbackState == Player.STATE_READY && _delayCountdown.value == null) {
                val diff = seconds - old
                delayJob?.cancel()

                if (diff > 0) {
                    // Més delay: pausar els segons addicionals
                    player.pause()
                    delayJob = viewModelScope.launch(Dispatchers.Main) {
                        for (i in diff downTo 1) {
                            _delayCountdown.value = i
                            delay(1000)
                        }
                        _delayCountdown.value = null
                        player.play()
                    }
                } else {
                    // Menys delay: accelerar temporalment per compensar
                    val diffMs = (-diff) * 1000L
                    player.setPlaybackSpeed(2.0f)
                    _isAdjustingDelay.value = true
                    delayJob = viewModelScope.launch(Dispatchers.Main) {
                        delay(diffMs)
                        player.setPlaybackSpeed(1.0f)
                        _isAdjustingDelay.value = false
                    }
                    player.play()
                }
            } else {
                currentAuxUrl?.let { playAuxAudio(it) }
            }
        }
    }

    fun setShowDelaySelector(show: Boolean) {
        _showDelaySelector.value = show
    }

    private fun stopAuxAudio() {
        delayJob?.cancel()
        _delayCountdown.value = null
        _isAdjustingDelay.value = false
        auxPlayer?.stop()
    }

    fun selectAudioTrack(track: AudioTrackInfo) {
        exoPlayer?.let { player ->
            val builder = player.trackSelectionParameters.buildUpon()

            when (track.groupIndex) {
                -2 -> {
                    viewModelScope.launch {
                        val list = channelRepository.getActiveChannelList().first()
                        val station = list?.groups?.flatMap { it.stations }?.filter { it.audiovideo }?.getOrNull(track.trackIndex)
                        station?.let {
                            if (!(_isAuxActive.value && currentAuxUrl == it.url)) {
                                _isAuxActive.value = true
                                currentAuxUrl = it.url
                                _showDelaySelector.value = true
                                player.volume = 0f
                                builder.setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                                player.trackSelectionParameters = builder.build()
                                playAuxAudio(it.url)
                                updateAudioTracks(player.currentTracks)
                            } else {
                                _showDelaySelector.value = true
                            }
                        }
                    }
                    return@let
                }
                -1 -> {
                    _isAuxActive.value = false
                    stopAuxAudio()
                    player.volume = 1f
                    builder.setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                }
                else -> {
                    _isAuxActive.value = false
                    stopAuxAudio()
                    player.volume = 1f
                    val groups = player.currentTracks.groups
                    if (track.groupIndex < groups.size) {
                        builder.setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                            .setOverrideForType(TrackSelectionOverride(groups[track.groupIndex].mediaTrackGroup, track.trackIndex))
                    }
                }
            }
            player.trackSelectionParameters = builder.build()
            updateAudioTracks(player.currentTracks)
        }
    }

    fun releasePlayer() {
        delayJob?.cancel()
        watchdogJob?.cancel()
        exoPlayer?.release()
        exoPlayer = null
        auxPlayer?.release()
        auxPlayer = null
        _player.value = null
    }

    override fun onCleared() {
        super.onCleared()
        releasePlayer()
    }
}