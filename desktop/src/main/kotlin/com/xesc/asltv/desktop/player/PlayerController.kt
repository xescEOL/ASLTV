package com.xesc.asltv.desktop.player

import com.xesc.asltv.desktop.data.AudioSourceType
import com.xesc.asltv.desktop.data.ChannelAudioProfile
import com.xesc.asltv.desktop.data.ChannelRepository
import com.xesc.asltv.desktop.data.EpgChannelInfo
import com.xesc.asltv.desktop.data.EpgRepository
import com.xesc.asltv.desktop.data.Network
import com.xesc.asltv.desktop.data.SettingsRepository
import com.xesc.asltv.desktop.data.Station
import com.xesc.asltv.desktop.data.YouTubeLiveRadio
import com.xesc.asltv.desktop.data.YouTubeSource
import com.xesc.asltv.desktop.engine.EngineManager
import com.xesc.asltv.desktop.util.AceStreamContent
import com.xesc.asltv.desktop.util.DelayLimits
import com.xesc.asltv.desktop.util.Log
import com.xesc.asltv.desktop.util.ManualContent
import com.xesc.asltv.desktop.util.ManualContentParser
import com.xesc.asltv.desktop.util.planDelayChange
import com.xesc.asltv.desktop.youtube.YouTubeRepository
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request

data class PlayTarget(
    val url: String,
    val name: String,
    val logo: String? = null,
    val signalNumber: Int? = null,
    val channelKey: String,
    val epgId: String? = null,
    val epgHora: Int = 0
)

data class PlaylistChannel(val name: String, val url: String, val logo: String? = null)

/** Dades reals de reproducció per al petit indicador de la cantonada (igual que Android). */
data class PlaybackStats(
    val width: Int? = null,
    val height: Int? = null,
    val nominalBitrateBps: Long? = null,
    val actualBitrateBps: Long? = null,
    val peers: Int? = null
)

sealed interface AudioOption {
    val label: String
    data class StopAux(override val label: String = "So del vídeo") : AudioOption
    data class VideoTrack(val trackId: Int, override val label: String) : AudioOption
    data class ExternalRadio(val station: Station) : AudioOption {
        override val label: String get() = station.name
    }
    data class YouTubeLive(val radio: YouTubeLiveRadio) : AudioOption {
        override val label: String get() = radio.name
    }
}

data class PlayerUiState(
    val title: String? = null,
    val logo: String? = null,
    val signalNumber: Int? = null,
    val url: String? = null,
    val isAudioOnly: Boolean = false,
    val isLoading: Boolean = false,
    val isPlaying: Boolean = false,
    val playbackError: String? = null,
    val engineLabel: String? = null,
    val isAuxActive: Boolean = false,
    val isAuxLoading: Boolean = false,
    val auxError: String? = null,
    val activeRadioName: String? = null,
    val audioDelay: Int = 0,
    val appliedDelaySeconds: Int = 0,
    val delayCountdown: Int? = null,
    val isAdjustingDelay: Boolean = false,
    val showDelaySelector: Boolean = false,
    val savedAudioPrompt: ChannelAudioProfile? = null,
    val youtubeRadios: List<YouTubeLiveRadio> = emptyList(),
    val isCheckingYouTube: Boolean = false,
    val showAudioSelector: Boolean = false,
    val audioOptions: List<AudioOption> = emptyList(),
    val videoTracks: List<Pair<Int, String>> = emptyList(),
    val selectedTrackId: Int? = null,
    val epgInfo: EpgChannelInfo? = null,
    val playlistChannels: List<PlaylistChannel> = emptyList(),
    val currentPlaylistIndex: Int = -1,
    val playbackStats: PlaybackStats = PlaybackStats()
)

/**
 * Controlador de reproducció equivalent a PlayerViewModel d'Android.
 * Gestiona el reproductor de vídeo (libVLC incrustat), l'àudio auxiliar
 * (ràdios i YouTube), els retards -40..180 s i la memòria per canal.
 */
class PlayerController(
    private val scope: CoroutineScope,
    private val channelRepository: ChannelRepository,
    private val epgRepository: EpgRepository,
    private val settingsRepository: SettingsRepository,
    private val youtubeRepository: YouTubeRepository,
    private val engineManager: EngineManager
) {
    companion object {
        private const val TAG = "Player"
        private const val MAX_AUX_RETRIES = 2
    }

    private enum class AuxType { NONE, EXTERNAL, YOUTUBE }

    private data class ActiveDelayStep(
        val isVideo: Boolean,
        val addsDelay: Boolean,
        val seconds: Int,
        val startApplied: Int,
        val startedAtMs: Long,
        val epoch: Int,
        val auxGeneration: Int
    )

    // Els callbacks es connecten un cop creats els motors (vegeu init).
    val video: VideoEngine = VideoEngine(
        onPlaybackError = { message -> handleVideoError(message) },
        onEnded = { _state.update { it.copy(isPlaying = false) } }
    )
    val aux: AuxEngine = AuxEngine(onPlaybackError = { handleAuxPlaybackError() })

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private var currentChannelKey: String? = null
    private var currentChannelName: String? = null
    private var currentChannelUrl: String? = null
    private var currentEpgId: String? = null
    private var currentEpgHora: Int = 0
    private var epgJob: Job? = null

    private var lastUrl: String? = null
    private var currentContentUrl: String? = null
    private var openGeneration = 0
    private var videoErrorRetries = 0
    private var videoRetryJob: Job? = null
    private var watchdogJob: Job? = null
    private var playbackPollerJob: Job? = null
    private var audioTracksJob: Job? = null
    private var delayJob: Job? = null
    private var pendingAuxStartJob: Job? = null
    private var auxStartPending = false
    private var youtubeCheckJob: Job? = null
    private var youtubeResolveJob: Job? = null
    private var youtubeCheckGeneration = 0
    private var audioSelectionGeneration = 0

    private var currentAuxType = AuxType.NONE
    private var currentAuxUrl: String? = null
    private var currentAuxYouTubeId: String? = null
    private var currentAuxVideoUrl: String? = null
    private var currentAuxChannelUrl: String? = null
    private var currentAuxSourceName: String? = null
    private var regularAudioDelay = 0
    private var auxRetryCount = 0
    private var hlsProxy: HlsTimeShiftProxy? = null
    private var auxPlaylistNonce = 0L

    private var appliedDelaySeconds = 0
    private var activeDelayStep: ActiveDelayStep? = null
    private var delayEpoch = 0
    private var auxGeneration = 0
    private var defaultTrackId: Int? = null
    private var statsPollJob: Job? = null
    private var statsGeneration = 0
    private val statsHttp by lazy {
        Network.http.newBuilder()
            .connectTimeout(3, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(3, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    private fun now() = System.currentTimeMillis()
    private fun update(transform: (PlayerUiState) -> PlayerUiState) = _state.update(transform)

    // ── Obertura de contingut ────────────────────────────────────────────────

    fun open(target: PlayTarget) {
        val generation = ++openGeneration
        videoErrorRetries = 0
        videoRetryJob?.cancel()
        // Cada entrada al canal comença neta: sense àudio auxiliar ni retard heretats.
        // El retard guardat només s'aplica si l'usuari prem expressament "Aplicar" al avís.
        stopAuxAudio(restoreVideo = true)
        resetDelayState()
        resetPlaybackStats()
        auxRetryCount = 0
        Log.i(TAG, "Obrint canal '${target.name}': ${target.url}")
        currentChannelKey = target.channelKey
        currentChannelName = target.name
        currentChannelUrl = target.url
        currentEpgId = target.epgId
        currentEpgHora = target.epgHora
        update {
            it.copy(
                title = target.name,
                logo = target.logo,
                signalNumber = target.signalNumber,
                savedAudioPrompt = null,
                epgInfo = null,
                isAuxActive = false,
                isAuxLoading = false,
                auxError = null,
                activeRadioName = null,
                audioDelay = 0,
                appliedDelaySeconds = 0,
                showAudioSelector = false,
                showDelaySelector = false,
                playlistChannels = emptyList(),
                currentPlaylistIndex = -1
            )
        }
        startEpgTicker(generation)
        // El panell lateral del reproductor mostra sempre el selector d'àudio i el retard.
        rebuildAudioOptions()
        refreshYouTubeRadios()
        scope.launch {
            val saved = runCatching { settingsRepository.getAudioProfile(target.channelKey) }.getOrNull()
            if (generation == openGeneration && currentChannelKey == target.channelKey &&
                saved != null && !_state.value.isAuxActive
            ) {
                update { it.copy(savedAudioPrompt = saved) }
            }
        }
        playContent(target.url)
    }

    fun openManual(raw: String): ManualContent {
        val parsed = ManualContentParser.parse(raw)
        when (parsed) {
            is ManualContent.AceStream -> open(
                PlayTarget(
                    url = "acestream://${parsed.id}",
                    name = "AceStream ${parsed.id.take(8)}",
                    channelKey = "manual:ace:${parsed.id}",
                    signalNumber = null
                )
            )
            is ManualContent.Iptv -> open(
                PlayTarget(
                    url = parsed.url,
                    name = "Contingut manual",
                    channelKey = "manual:url:${parsed.url}"
                )
            )
            is ManualContent.Invalid -> Unit
        }
        return parsed
    }

    fun close() {
        openGeneration++
        videoRetryJob?.cancel(); videoRetryJob = null
        Log.i(TAG, "Tancant el reproductor")
        epgJob?.cancel(); epgJob = null
        stopAuxAudio()
        resetDelayState()
        resetPlaybackStats()
        update {
            it.copy(
                isAuxActive = false, isPlaying = false, isLoading = false, showAudioSelector = false,
                showDelaySelector = false, savedAudioPrompt = null, playbackError = null, auxError = null,
                activeRadioName = null, epgInfo = null, playlistChannels = emptyList()
            )
        }
        video.stop()
        currentChannelKey = null
        currentChannelName = null
        currentChannelUrl = null
        lastUrl = null
    }

    private fun startEpgTicker(generation: Int) {
        epgJob?.cancel()
        val epgId = currentEpgId
        if (epgId.isNullOrBlank()) return
        epgJob = scope.launch {
            while (isActive && generation == openGeneration) {
                val offset = currentEpgHora
                val info = withContext(Dispatchers.IO) {
                    runCatching { epgRepository.getChannelEpgInfo(epgId, offset) }.getOrNull()
                }
                if (generation == openGeneration) update { it.copy(epgInfo = info) }
                delay(30_000)
            }
        }
    }

    private fun playContent(url: String) {
        val generation = openGeneration
        currentContentUrl = url
        Log.i(TAG, "Reproduint contingut: $url")
        scope.launch {
            update {
                it.copy(
                    isLoading = true, playbackError = null, isPlaying = false, engineLabel = null,
                    playlistChannels = emptyList(), currentPlaylistIndex = -1
                )
            }
            val aceId = AceStreamContent.extractId(url)
            if (aceId != null) {
                update { it.copy(isLoading = true) }
                Log.i(TAG, "AceStream: preparant el motor per al contingut $aceId")
                val result = engineManager.prepare(aceId)
                if (generation != openGeneration) return@launch
                result.onSuccess { playback ->
                    Log.i(TAG, "AceStream: URL de reproducció ${playback.url} (${playback.engineLabel})")
                    update { it.copy(engineLabel = playback.engineLabel) }
                    startVideoPlayback(playback.url, null)
                }.onFailure { error ->
                    Log.e(TAG, "No s'ha pogut iniciar el motor AceStream: ${error.message}")
                    update {
                        it.copy(
                            isLoading = false,
                            playbackError = "No s'ha pogut iniciar el motor AceStream: ${error.message}"
                        )
                    }
                }
                return@launch
            }

            val lower = url.lowercase()
            val knownStream = lower.contains("streamtheworld") || lower.contains("icecast") ||
                    lower.contains("127.0.0.1") || lower.contains("/ace/getstream") ||
                    lower.contains("/streams/ace/") || !(lower.startsWith("http://") || lower.startsWith("https://"))
            if (knownStream) {
                startVideoPlayback(url, null)
                return@launch
            }

            try {
                val probe = withContext(Dispatchers.IO) {
                    val response = Network.http.newCall(Request.Builder().url(url).header("User-Agent", "ASLTV").build()).execute()
                    response.use { r ->
                        val resolvedUrl = r.request.url.toString()
                        if (!r.isSuccessful) return@withContext Triple(resolvedUrl, r.header("Content-Type") ?: "", "HTTP ${r.code}")
                        val contentType = r.header("Content-Type") ?: ""
                        val isM3U = contentType.contains("mpegurl", ignoreCase = true) || resolvedUrl.contains(".m3u")
                        val body = if (isM3U) r.body?.string().orEmpty() else ""
                        Triple(resolvedUrl, contentType, body)
                    }
                }
                if (generation != openGeneration) return@launch
                val (resolvedUrl, contentType, bodyOrError) = probe
                if (bodyOrError.startsWith("HTTP ")) {
                    update { it.copy(isLoading = false, playbackError = "Error HTTP: ${bodyOrError.removePrefix("HTTP ")}") }
                    return@launch
                }
                val isM3U = contentType.contains("mpegurl", ignoreCase = true) || resolvedUrl.contains(".m3u")
                if (isM3U && bodyOrError.contains("#EXTINF") && !bodyOrError.contains("#EXT-X-TARGETDURATION")) {
                    val channels = parseIptvPlaylist(bodyOrError)
                    update { it.copy(playlistChannels = channels, currentPlaylistIndex = -1) }
                    if (channels.isNotEmpty()) selectPlaylistChannel(0)
                    else update { it.copy(isLoading = false, playbackError = "La llista IPTV és buida") }
                } else {
                    startVideoPlayback(resolvedUrl, contentType)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error preparant el contingut: ${e.message}", e)
                if (generation == openGeneration) {
                    update { it.copy(isLoading = false, playbackError = "Error: ${e.message}") }
                }
            }
        }
    }

    /** Reintenta la reproducció del contingut actual (des del botó de l'error). */
    fun retryPlayback() {
        val content = currentContentUrl ?: return
        videoRetryJob?.cancel()
        stopAuxAudio()
        update {
            it.copy(
                isAuxActive = false, activeRadioName = null, auxError = null, showAudioSelector = false,
                showDelaySelector = false, playbackError = null
            )
        }
        resetDelayState()
        video.stop()
        playContent(content)
    }

    private fun handleVideoError(message: String) {
        if (_state.value.url == null) return
        Log.e(TAG, "Error de vídeo: $message")
        update { it.copy(playbackError = message, isLoading = false, isPlaying = false) }
        val content = currentContentUrl ?: return
        if (videoErrorRetries < 1 && AceStreamContent.extractId(content) == null) {
            // Un reintent automàtic per errors transitoris d'obertura (xarxa/TLS/HLS).
            videoErrorRetries++
            val generation = openGeneration
            Log.i(TAG, "Reintent automàtic de reproducció (1/1)")
            videoRetryJob?.cancel()
            videoRetryJob = scope.launch {
                delay(1200)
                if (generation != openGeneration) return@launch
                update { it.copy(playbackError = null) }
                playContent(content)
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
                currentName = trimmed.substringAfter(",", "").trim().ifEmpty { "Canal sense nom" }
                currentLogo = if (trimmed.contains("tvg-logo=\"")) trimmed.substringAfter("tvg-logo=\"").substringBefore("\"") else null
            } else if (trimmed.startsWith("http")) {
                channels.add(PlaylistChannel(currentName, trimmed, currentLogo))
                currentName = ""
                currentLogo = null
            }
        }
        return channels.distinctBy { it.url }
    }

    fun selectPlaylistChannel(index: Int) {
        val channel = _state.value.playlistChannels.getOrNull(index) ?: return
        update { it.copy(currentPlaylistIndex = index) }
        stopAuxAudio()
        update { it.copy(isAuxActive = false, activeRadioName = null, auxError = null) }
        resetDelayState()
        startVideoPlayback(channel.url, null)
    }

    private fun startVideoPlayback(url: String, contentType: String?) {
        val lower = url.lowercase()
        val isHls = lower.contains(".m3u8") || contentType?.contains("mpegurl") == true
        val isAce = lower.contains("/ace/getstream") || lower.contains("/streams/ace/")
        val isRadio = !isHls && !isAce && (contentType?.startsWith("audio/") == true ||
                listOf(".mp3", ".aac", "stream", "audio", "radio").any { lower.contains(it) })

        lastUrl = url
        Log.i(TAG, "Obrint vídeo amb VLC: $url (tipus=${contentType ?: "desconegut"}, radio=$isRadio)")
        watchdogJob?.cancel(); playbackPollerJob?.cancel(); audioTracksJob?.cancel()
        defaultTrackId = null
        resetPlaybackStats()
        update {
            it.copy(
                url = url, isAudioOnly = isRadio, isLoading = true, isPlaying = false, playbackError = null,
                videoTracks = emptyList(), selectedTrackId = null, showAudioSelector = false
            )
        }
        if (video.getOrCreateComponent() == null) {
            Log.e(TAG, "No s'ha trobat VLC (libvlc): ${VlcRuntime.errorDetail}")
            update {
                it.copy(
                    isLoading = false,
                    playbackError = "No s'ha trobat VLC (libvlc). Executa desktop/scripts/fetch-binaries.ps1 o instal·la VLC."
                )
            }
            return
        }
        video.playUrl(url)
        if (isRadio) video.setMuted(false)
        startStatsPolling(url)

        val generation = openGeneration
        watchdogJob = scope.launch {
            // Els canals AceStream en fred poden trigar 20-60 s a començar a enviar dades.
            val deadline = now() + 90_000
            while (isActive && generation == openGeneration && now() < deadline) {
                if (video.isPlaying) {
                    Log.i(TAG, "VLC ha començat a reproduir: $url")
                    update { it.copy(isLoading = false, isPlaying = true) }
                    break
                }
                if (_state.value.playbackError != null) break
                delay(300)
            }
            if (isActive && generation == openGeneration && !video.isPlaying && _state.value.playbackError == null && _state.value.isLoading) {
                Log.w(TAG, "Temps d'espera exhaurit obrint el canal: $url")
                update { it.copy(isLoading = false, playbackError = "Temps d'espera exhaurit obrint el canal. Comprova la connexió o torna-ho a provar.") }
            }
        }
        playbackPollerJob = scope.launch {
            while (isActive && generation == openGeneration) {
                delay(1000)
                val playing = video.isPlaying
                if (_state.value.isPlaying != playing) update { it.copy(isPlaying = playing) }
                if (!_state.value.isAudioOnly) {
                    val dims = video.videoDimension()
                    if (dims != null) {
                        val stats = _state.value.playbackStats
                        if (stats.width != dims.first || stats.height != dims.second) {
                            update { it.copy(playbackStats = stats.copy(width = dims.first, height = dims.second)) }
                        }
                    }
                }
                // Mentre hi hagi àudio auxiliar actiu, el vídeo principal ha d'estar sempre silenciat
                // (també si VLC reinicia la sortida d'àudio en connectar el directe).
                if (playing && _state.value.isAuxActive) {
                    video.setMuted(true)
                }
            }
        }
        audioTracksJob = scope.launch {
            // VLC renumera les pistes en desactivar-les i tornar-les a activar; refresquem
            // la llista periòdicament perquè la pista seleccionada segueixi sent la correcta.
            while (isActive && generation == openGeneration) {
                delay(1500)
                if (generation != openGeneration) return@launch
                val tracks = video.audioTracks()
                if (tracks.isEmpty()) continue
                if (defaultTrackId == null) {
                    val activeId = video.currentAudioTrackId()
                    defaultTrackId = tracks.firstOrNull { it.first == activeId }?.first ?: tracks.first().first
                }
                val current = _state.value
                val activeId = video.currentAudioTrackId()
                val selected = when {
                    current.isAuxActive -> current.selectedTrackId ?: defaultTrackId
                    tracks.any { it.first == activeId } -> activeId
                    else -> current.selectedTrackId?.takeIf { id -> tracks.any { it.first == id } } ?: defaultTrackId
                }
                if (current.videoTracks != tracks || current.selectedTrackId != selected) {
                    update { it.copy(videoTracks = tracks, selectedTrackId = selected) }
                    rebuildAudioOptions()
                }
            }
        }
    }

    // ── Selector d'àudio ─────────────────────────────────────────────────────

    private fun externalRadios(): List<Station> =
        channelRepository.activeList.value?.groups?.flatMap { it.stations }?.filter { it.audiovideo } ?: emptyList()

    private fun rebuildAudioOptions() {
        val current = _state.value
        val options = buildList {
            add(AudioOption.StopAux())
            current.videoTracks.forEach { (id, label) -> add(AudioOption.VideoTrack(id, label)) }
            externalRadios().forEach { add(AudioOption.ExternalRadio(it)) }
            current.youtubeRadios.forEach { add(AudioOption.YouTubeLive(it)) }
        }
        update { it.copy(audioOptions = options) }
    }

    fun toggleAudioSelector(show: Boolean) {
        update { it.copy(showAudioSelector = show) }
        if (show) {
            rebuildAudioOptions()
            refreshYouTubeRadios()
        } else {
            cancelYouTubeCheck()
        }
    }

    fun refreshYouTubeRadios() {
        youtubeCheckJob?.cancel()
        val generation = ++youtubeCheckGeneration
        youtubeCheckJob = scope.launch {
            val sources = channelRepository.activeList.value?.youtubeRadios.orEmpty().filter { it.isUsable }
            if (sources.isEmpty()) {
                if (generation == youtubeCheckGeneration) {
                    update { it.copy(youtubeRadios = emptyList(), isCheckingYouTube = false) }
                    rebuildAudioOptions()
                }
                return@launch
            }
            update { it.copy(isCheckingYouTube = true) }
            try {
                val results = youtubeRepository.findLiveSources(sources)
                if (generation != youtubeCheckGeneration) return@launch
                update { it.copy(youtubeRadios = results, isCheckingYouTube = false) }
                rebuildAudioOptions()
                Log.i(TAG, "YouTube: ${results.size}/${sources.size} canals en directe")
            } catch (e: Exception) {
                if (generation == youtubeCheckGeneration) {
                    update { it.copy(isCheckingYouTube = false) }
                    rebuildAudioOptions()
                }
            }
        }
    }

    fun cancelYouTubeCheck() {
        youtubeCheckGeneration++
        youtubeCheckJob?.cancel()
        youtubeCheckJob = null
        update { it.copy(isCheckingYouTube = false) }
    }

    fun selectAudioOption(option: AudioOption) {
        val selectionGeneration = ++audioSelectionGeneration
        when (option) {
            is AudioOption.StopAux -> switchToVideoAudio(null)
            is AudioOption.VideoTrack -> switchToVideoAudio(option.trackId)
            is AudioOption.ExternalRadio -> {
                val station = option.station
                if (_state.value.isAuxActive && currentAuxType == AuxType.EXTERNAL && currentAuxUrl == station.url) {
                    update { it.copy(showDelaySelector = true, showAudioSelector = false) }
                    return
                }
                startExternalRadio(station.url, station.name, regularAudioDelay, showDelaySelector = true, saveProfile = true)
            }
            is AudioOption.YouTubeLive -> {
                val radio = option.radio
                if (_state.value.isAuxActive && currentAuxType == AuxType.YOUTUBE && currentAuxYouTubeId == radio.sourceId) {
                    update { it.copy(showDelaySelector = true, showAudioSelector = false) }
                    return
                }
                // El retard d'un directe de YouTube no es recupera automàticament en triar-lo:
                // només s'aplica el retard desat si es prem "Aplicar" a l'avís d'àudio recordat.
                startYouTubeRadio(
                    sourceId = radio.sourceId,
                    sourceName = radio.name,
                    channelUrl = radio.channelUrl,
                    videoUrl = radio.videoUrl,
                    delaySeconds = 0,
                    showDelaySelector = true,
                    saveProfile = true
                )
            }
        }
    }

    private fun switchToVideoAudio(trackId: Int?) {
        stopAuxAudio(restoreVideo = false)
        // Si s'ha triat una pista concreta, es desa abans de desmutar perquè el vídeo
        // restauri exactament aquesta; amb StopAux es restaura la pista que sonava abans.
        if (trackId != null) video.setAudioTrack(trackId)
        video.setMuted(false)
        val activeTrackId = video.currentAudioTrackId().takeIf { it >= 0 } ?: trackId ?: defaultTrackId
        update {
            it.copy(
                auxError = null, isAuxActive = false, showDelaySelector = false,
                activeRadioName = null, showAudioSelector = false,
                selectedTrackId = activeTrackId
            )
        }
        rebuildAudioOptions()
    }

    fun dismissSavedAudioPrompt() {
        update { it.copy(savedAudioPrompt = null) }
    }

    fun applySavedAudioProfile(profile: ChannelAudioProfile) {
        update { it.copy(savedAudioPrompt = null) }
        val generation = ++audioSelectionGeneration
        when (profile.sourceType) {
            AudioSourceType.EXTERNAL -> scope.launch {
                val list = channelRepository.activeList.value
                if (generation != audioSelectionGeneration || profile.channelKey != currentChannelKey) return@launch
                if (list == null) {
                    update { it.copy(auxError = "No s'ha pogut carregar la llista de canals") }
                    return@launch
                }
                val external = list.groups.flatMap { it.stations }.filter { it.audiovideo }
                val station = external.firstOrNull { it.url == profile.sourceId }
                    ?: external.firstOrNull { it.name.trim().equals(profile.sourceName.trim(), ignoreCase = true) }
                if (station == null) {
                    update { it.copy(auxError = "La ràdio guardada ja no està disponible") }
                    return@launch
                }
                startExternalRadio(station.url, station.name, profile.delaySeconds, showDelaySelector = false, saveProfile = false)
            }
            AudioSourceType.YOUTUBE -> scope.launch {
                update { it.copy(isAuxLoading = true, auxError = null) }
                val source = YouTubeSource(
                    id = profile.sourceId, name = profile.sourceName, channelUrl = profile.sourceChannelUrl,
                    enabled = true, type = "youtube_live", audioOnly = true
                )
                val live = runCatching { youtubeRepository.findLive(source) }.getOrNull()
                if (generation != audioSelectionGeneration || profile.channelKey != currentChannelKey) {
                    update { it.copy(isAuxLoading = false) }
                    return@launch
                }
                if (live == null) {
                    update { it.copy(isAuxLoading = false, auxError = "El directe guardat de YouTube ja no està actiu") }
                    return@launch
                }
                update { it.copy(isAuxLoading = false) }
                startYouTubeRadio(
                    sourceId = live.sourceId, sourceName = live.name, channelUrl = live.channelUrl,
                    videoUrl = live.videoUrl, delaySeconds = profile.delaySeconds,
                    showDelaySelector = false, saveProfile = false
                )
            }
        }
    }

    private fun startExternalRadio(
        stationUrl: String,
        stationName: String,
        delaySeconds: Int,
        showDelaySelector: Boolean,
        saveProfile: Boolean
    ) {
        Log.i(TAG, "Ràdio externa seleccionada: '$stationName' ($stationUrl) retard=${delaySeconds}s")
        stopAuxAudio(restoreVideo = false)
        update { it.copy(auxError = null) }
        currentAuxType = AuxType.EXTERNAL
        currentAuxYouTubeId = null
        currentAuxVideoUrl = null
        currentAuxChannelUrl = null
        currentAuxUrl = stationUrl
        currentAuxSourceName = stationName
        val delay = DelayLimits.clamp(delaySeconds)
        regularAudioDelay = delay
        update {
            it.copy(
                activeRadioName = stationName, audioDelay = delay, isAuxActive = true,
                showDelaySelector = showDelaySelector, showAudioSelector = false
            )
        }
        video.setMuted(true)
        queueAuxStart(url = stationUrl, isYouTube = false, isLive = false)
        if (saveProfile) saveCurrentAudioProfile()
        rebuildAudioOptions()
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
        Log.i(TAG, "Ràdio YouTube seleccionada: '$sourceName' ($sourceId) retard=${delaySeconds}s")
        stopAuxAudio(restoreVideo = false)
        update { it.copy(auxError = null) }
        currentAuxType = AuxType.YOUTUBE
        currentAuxYouTubeId = sourceId
        currentAuxVideoUrl = videoUrl
        currentAuxChannelUrl = channelUrl
        currentAuxUrl = null
        currentAuxSourceName = sourceName
        val delay = DelayLimits.clamp(delaySeconds)
        update {
            it.copy(
                activeRadioName = sourceName, audioDelay = delay, isAuxActive = true,
                showDelaySelector = showDelaySelector, showAudioSelector = false, isAuxLoading = true
            )
        }
        video.setMuted(true)
        scope.launch { runCatching { settingsRepository.setYouTubeDelay(sourceId, delay) } }
        if (saveProfile) saveCurrentAudioProfile()

        youtubeResolveJob?.cancel()
        youtubeResolveJob = scope.launch {
            try {
                val stream = youtubeRepository.resolveAudioForSource(channelUrl, videoUrl)
                if (currentAuxType != AuxType.YOUTUBE || currentAuxYouTubeId != sourceId || !_state.value.isAuxActive) return@launch
                currentAuxUrl = stream.url
                currentAuxVideoUrl = stream.videoUrl ?: videoUrl
                queueAuxStart(url = stream.url, isYouTube = true, isLive = stream.isLive)
            } catch (e: Exception) {
                if (currentAuxType == AuxType.YOUTUBE && currentAuxYouTubeId == sourceId) {
                    Log.e(TAG, "No s'ha pogut obrir el directe de YouTube: ${e.message}")
                    failYouTube("No s'ha pogut obrir el directe de YouTube")
                }
            }
        }
    }

    private fun queueAuxStart(url: String, isYouTube: Boolean, isLive: Boolean) {
        pendingAuxStartJob?.cancel()
        auxStartPending = true
        update { it.copy(isAuxLoading = true) }
        pendingAuxStartJob = scope.launch {
            val videoReady = awaitMainVideoPlaying()
            if (!videoReady) {
                auxStartPending = false
                update { it.copy(isAuxLoading = false) }
                return@launch
            }
            if (!_state.value.isAuxActive || currentAuxType == AuxType.NONE || currentAuxUrl != url) {
                auxStartPending = false
                return@launch
            }
            // El vídeo pot haver arrencat després de silenciar-lo: torna a silenciar-lo abans de l'àudio auxiliar.
            if (_state.value.isAuxActive) {
                video.setMuted(true)
                delay(150)
                video.setMuted(true)
            }
            auxStartPending = false
            playAuxAudio(url, isYouTube, isLive)
        }
    }

    private fun cancelPendingAuxStart() {
        pendingAuxStartJob?.cancel()
        pendingAuxStartJob = null
        auxStartPending = false
    }

    private suspend fun awaitMainVideoPlaying(): Boolean {
        if (_state.value.isAudioOnly) return true
        val deadline = now() + 60_000
        while (now() < deadline) {
            if (_state.value.isAudioOnly) return true
            if (video.isPlaying) {
                delay(300)
                return true
            }
            if (_state.value.playbackError != null) return false
            delay(100)
        }
        return video.isPlaying
    }

    private fun stopHlsProxy() {
        val old = hlsProxy
        hlsProxy = null
        runCatching { old?.stop() }
    }

    private fun nextPlaylistNonce(): Long = ++auxPlaylistNonce

    private suspend fun playAuxAudio(url: String, isYouTube: Boolean, isLive: Boolean) {
        val previousDelayJob = delayJob
        previousDelayJob?.cancel()
        delayJob = null
        auxGeneration++
        update { it.copy(delayCountdown = null, isAdjustingDelay = false) }
        currentAuxUrl = url
        val initialTarget = DelayLimits.clamp(_state.value.audioDelay)
        val isHls = url.contains(".m3u8", ignoreCase = true)
        Log.i(TAG, "Reproduint àudio auxiliar: $url (youtube=$isYouTube, live=$isLive, hls=$isHls, retard=$initialTarget)")
        aux.stop()
        aux.setSpeed(1f)
        if (isHls) {
            // Els directes HLS no mantenen el retard amb pausa a VLC: proxy local amb time-shift.
            stopHlsProxy()
            val proxy = HlsTimeShiftProxy(url, initialDelaySeconds = initialTarget.coerceAtLeast(0))
            hlsProxy = proxy
            proxy.start()
            val deadline = now() + 12_000
            while (now() < deadline) {
                if (hlsProxy !== proxy) return
                if (proxy.isReady()) break
                delay(100)
            }
            if (hlsProxy !== proxy || currentAuxType == AuxType.NONE || !_state.value.isAuxActive) return
            Log.i(TAG, "Proxy HLS a punt (ready=${proxy.isReady()}, historial=${"%.1f".format(proxy.availableHistorySeconds())}s)")
            val currentTarget = DelayLimits.clamp(_state.value.audioDelay)
            aux.setMuted(currentTarget > 0)
            aux.playUrl(proxy.localPlaylistUrl(nextPlaylistNonce()))
        } else {
            stopHlsProxy()
            val currentTarget = DelayLimits.clamp(_state.value.audioDelay)
            aux.setMuted(currentTarget > 0)
            aux.playUrl(url)
        }
        update { it.copy(isAuxLoading = false) }
        launchDelayTransition(target = DelayLimits.clamp(_state.value.audioDelay), previous = previousDelayJob, resetPositive = true)
    }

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
            sourceChannelUrl = if (type == AudioSourceType.YOUTUBE) currentAuxChannelUrl else null,
            delaySeconds = DelayLimits.clamp(_state.value.audioDelay)
        )
        Log.i(TAG, "Guardant àudio del canal '${profile.channelName}': ${profile.sourceName} (${profile.sourceType}) retard=${profile.delaySeconds}s")
        scope.launch { runCatching { settingsRepository.saveAudioProfile(profile) } }
    }

    private fun stopAuxAudio(restoreVideo: Boolean = true) {
        youtubeResolveJob?.cancel(); youtubeResolveJob = null
        cancelPendingAuxStart()
        cancelDelayForAuxStop()
        stopHlsProxy()
        auxRetryCount = 0
        currentAuxType = AuxType.NONE
        currentAuxYouTubeId = null
        currentAuxVideoUrl = null
        currentAuxChannelUrl = null
        currentAuxSourceName = null
        currentAuxUrl = null
        update { it.copy(isAuxLoading = false, isAuxActive = false, activeRadioName = null) }
        aux.setSpeed(1f)
        aux.setMuted(false)
        aux.stop()
        if (restoreVideo) video.setMuted(false)
    }

    private fun handleAuxPlaybackError() {
        if (!_state.value.isAuxActive || currentAuxType == AuxType.NONE) return
        if (currentAuxType == AuxType.YOUTUBE) {
            Log.e(TAG, "Error d'àudio YouTube (${currentAuxYouTubeId}); reintent")
            retryYouTubeAfterFailure()
            return
        }
        if (currentAuxType == AuxType.EXTERNAL) {
            val failedUrl = currentAuxUrl
            Log.e(TAG, "Error d'àudio de la ràdio externa: $failedUrl")
            if (failedUrl != null && auxRetryCount < MAX_AUX_RETRIES) {
                auxRetryCount++
                Log.i(TAG, "Reintent de ràdio externa $auxRetryCount/$MAX_AUX_RETRIES: $failedUrl")
                val expectedUrl = failedUrl
                val expectedGeneration = auxGeneration
                scope.launch {
                    delay(1000)
                    if (_state.value.isAuxActive && currentAuxType == AuxType.EXTERNAL &&
                        currentAuxUrl == expectedUrl && auxGeneration == expectedGeneration
                    ) {
                        // Es recrea el reproductor auxiliar perquè un error de xarxa no el deixi en mal estat.
                        aux.reset()
                        playAuxAudio(expectedUrl, isYouTube = false, isLive = false)
                    }
                }
                return
            }
            update { it.copy(auxError = "No s'ha pogut reproduir la ràdio", isAuxLoading = false) }
            restoreMainAudio()
        }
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
        Log.i(TAG, "Reintent de YouTube $auxRetryCount/$MAX_AUX_RETRIES")
        update { it.copy(isAuxLoading = true, auxError = null) }
        youtubeResolveJob?.cancel()
        youtubeResolveJob = scope.launch {
            try {
                val stream = youtubeRepository.resolveAudioForSource(channelUrl, videoUrl)
                if (currentAuxType != AuxType.YOUTUBE || currentAuxYouTubeId != sourceId || !_state.value.isAuxActive) return@launch
                currentAuxUrl = stream.url
                currentAuxVideoUrl = stream.videoUrl ?: videoUrl
                queueAuxStart(url = stream.url, isYouTube = true, isLive = stream.isLive)
            } catch (e: Exception) {
                if (currentAuxType == AuxType.YOUTUBE && currentAuxYouTubeId == sourceId) {
                    failYouTube("No s'ha pogut recuperar el directe de YouTube")
                }
            }
        }
    }

    private fun failYouTube(message: String) {
        Log.e(TAG, message)
        update { it.copy(auxError = message) }
        restoreMainAudio()
    }

    private fun restoreMainAudio() {
        cancelPendingAuxStart()
        cancelDelayForAuxStop()
        stopHlsProxy()
        auxRetryCount = 0
        currentAuxType = AuxType.NONE
        currentAuxYouTubeId = null
        currentAuxVideoUrl = null
        currentAuxChannelUrl = null
        currentAuxSourceName = null
        currentAuxUrl = null
        aux.setSpeed(1f)
        aux.setMuted(false)
        aux.stop()
        video.setMuted(false)
        if (defaultTrackId != null) video.setAudioTrack(defaultTrackId!!)
        update {
            it.copy(
                isAuxLoading = false, isAuxActive = false, showDelaySelector = false,
                activeRadioName = null, selectedTrackId = defaultTrackId
            )
        }
        rebuildAudioOptions()
    }

    fun clearAuxError() = update { it.copy(auxError = null) }

    // ── Retards ──────────────────────────────────────────────────────────────

    fun setShowDelaySelector(show: Boolean) = update { it.copy(showDelaySelector = show) }

    fun setAudioDelay(seconds: Int) {
        val clamped = DelayLimits.clamp(seconds)
        val current = _state.value
        if (current.audioDelay == clamped && appliedDelaySeconds == clamped && delayJob?.isActive != true) return
        update { it.copy(audioDelay = clamped) }

        if (currentAuxType == AuxType.YOUTUBE) {
            currentAuxYouTubeId?.let { id ->
                scope.launch { runCatching { settingsRepository.setYouTubeDelay(id, clamped) } }
            }
        }
        if (currentAuxType == AuxType.EXTERNAL) regularAudioDelay = clamped

        if (auxStartPending) {
            if (currentAuxType == AuxType.YOUTUBE || currentAuxType == AuxType.EXTERNAL) saveCurrentAudioProfile()
            return
        }
        if (_state.value.isAuxActive || appliedDelaySeconds != 0 || clamped < 0) {
            startDelayTransition(clamped)
        }
        if (currentAuxType == AuxType.YOUTUBE || currentAuxType == AuxType.EXTERNAL) saveCurrentAudioProfile()
    }

    private fun startDelayTransition(target: Int) {
        val previous = delayJob
        previous?.cancel()
        launchDelayTransition(target, previous, resetPositive = false)
    }

    private fun launchDelayTransition(target: Int, previous: Job?, resetPositive: Boolean) {
        delayJob = scope.launch {
            previous?.join()
            if (resetPositive && appliedDelaySeconds > 0) appliedDelaySeconds = 0
            applyDelayTarget(DelayLimits.clamp(target))
        }
    }

    private suspend fun applyDelayTarget(target: Int) {
        val proxy = hlsProxy
        if (proxy != null && _state.value.isAuxActive) {
            // Àudio HLS (ràdios HLS / YouTube): el retard positiu es fa amb el proxy time-shift;
            // el negatiu continua sent pausar el vídeo.
            val plan = planDelayChange(appliedDelaySeconds, target)
            if (plan.isEmpty) {
                update { it.copy(appliedDelaySeconds = appliedDelaySeconds) }
                return
            }
            Log.i(TAG, "Retard HLS: aplicat=${appliedDelaySeconds}s objectiu=${target}s (proxy=${proxy.currentDelay()}s)")
            // Mateixa mecànica que les ràdios: pausa enrere per afegir retard i 2x per recuperar-lo.
            if (plan.audioCatchUpSeconds > 0) runHlsAudioCatchUpStep(proxy, target, plan.audioCatchUpSeconds)
            if (plan.videoCatchUpSeconds > 0) runDelayStep(true, false, plan.videoCatchUpSeconds)
            if (plan.audioPauseSeconds > 0) runHlsAudioPauseStep(proxy, target, plan.audioPauseSeconds)
            if (plan.videoPauseSeconds > 0) runDelayStep(true, true, plan.videoPauseSeconds)
            appliedDelaySeconds = if (target >= 0) proxy.currentDelay() else target
            update { it.copy(appliedDelaySeconds = appliedDelaySeconds) }
            return
        }
        val plan = planDelayChange(appliedDelaySeconds, target)
        if (plan.isEmpty) {
            update { it.copy(appliedDelaySeconds = appliedDelaySeconds) }
            return
        }
        Log.i(TAG, "Retard: aplicat=${appliedDelaySeconds}s objectiu=${target}s")
        if (plan.audioCatchUpSeconds > 0) runDelayStep(false, false, plan.audioCatchUpSeconds)
        if (plan.videoCatchUpSeconds > 0) runDelayStep(true, false, plan.videoCatchUpSeconds)
        if (plan.audioPauseSeconds > 0) runDelayStep(false, true, plan.audioPauseSeconds)
        if (plan.videoPauseSeconds > 0) runDelayStep(true, true, plan.videoPauseSeconds)
        update { it.copy(appliedDelaySeconds = appliedDelaySeconds) }
    }

    /**
     * Aplica un retard positiu a l'àudio HLS canviant el time-shift del proxy local i
     * recarregant la playlist local a VLC. Si encara no hi ha prou historial, espera
     * mostrant el compte enrere.
     */
    private suspend fun applyHlsProxyDelay(proxy: HlsTimeShiftProxy, target: Int) {
        val epoch = delayEpoch
        val proxyTarget = target.coerceAtLeast(0)
        if (proxyTarget == 0 && proxy.currentDelay() == 0) {
            if (_state.value.isAuxActive) aux.setMuted(false)
            return
        }
        update { it.copy(isAdjustingDelay = true) }
        try {
            var ok = withContext(Dispatchers.IO) { proxy.prepareDelay(proxyTarget) }
            if (!ok && proxyTarget > 0) {
                val needed = proxyTarget + 13.0
                val deadline = now() + proxyTarget * 1000L + 30_000
                while (now() < deadline && epoch == delayEpoch) {
                    val avail = proxy.availableHistorySeconds()
                    if (avail >= needed) break
                    val remaining = kotlin.math.ceil(needed - avail).toInt().coerceIn(1, 600)
                    update { it.copy(delayCountdown = remaining) }
                    delay(500)
                }
                if (epoch != delayEpoch) return
                update { it.copy(delayCountdown = null) }
                ok = withContext(Dispatchers.IO) { proxy.prepareDelay(proxyTarget) }
            }
            if (epoch != delayEpoch) return
            var effective = proxyTarget
            if (proxyTarget > 0 && !ok) {
                effective = kotlin.math.floor(proxy.availableHistorySeconds() - 13.0).toInt().coerceIn(0, proxyTarget)
                Log.w(TAG, "Historial insuficient per ${proxyTarget}s; s'aplica ${effective}s")
                update { it.copy(audioDelay = effective) }
            }
            proxy.setDelay(effective)
            if (_state.value.isAuxActive && currentAuxType != AuxType.NONE && hlsProxy === proxy) {
                aux.setSpeed(1f)
                aux.setMuted(false)
                aux.setPaused(false)
                // URL amb nonce nou perquè VLC recarregui la playlist local des del punt endarrerit.
                aux.playUrl(proxy.localPlaylistUrl(nextPlaylistNonce()))
                Log.i(TAG, "Retard HLS aplicat: ${effective}s (playlist local recarregada)")
            }
        } finally {
            if (epoch == delayEpoch) update { it.copy(delayCountdown = null, isAdjustingDelay = false) }
        }
    }

    /** Afegir retard positiu a l'àudio HLS: pausa l'àudio els segons indicats, com a les ràdios. */
    private suspend fun runHlsAudioPauseStep(proxy: HlsTimeShiftProxy, target: Int, seconds: Int) {
        if (seconds <= 0) return
        val epoch = delayEpoch
        val generation = auxGeneration
        if (!_state.value.isAuxActive) return
        Log.i(TAG, "Retard HLS pas: àudio pausa +${seconds}s (objectiu ${target}s)")
        var completed = false
        try {
            aux.setSpeed(1f)
            aux.setPaused(true)
            for (i in seconds downTo 1) {
                if (epoch != delayEpoch) return
                update { it.copy(delayCountdown = i) }
                delay(1000)
            }
            if (epoch != delayEpoch || generation != auxGeneration || !_state.value.isAuxActive || hlsProxy !== proxy) return
            applyHlsProxyDelay(proxy, target)
            completed = true
        } finally {
            if (epoch == delayEpoch) {
                update { it.copy(delayCountdown = null) }
                if (!completed && generation == auxGeneration && _state.value.isAuxActive) {
                    // Cancel·lat durant el compte enrere: reprèn l'àudio amb el retard anterior.
                    runCatching { aux.setSpeed(1f) }
                    runCatching { aux.setPaused(false) }
                }
            }
        }
    }

    /** Recuperar retard positiu a l'àudio HLS: el reprodueix a 2x els segons indicats, com a les ràdios. */
    private suspend fun runHlsAudioCatchUpStep(proxy: HlsTimeShiftProxy, target: Int, seconds: Int) {
        if (seconds <= 0) return
        val epoch = delayEpoch
        val generation = auxGeneration
        if (!_state.value.isAuxActive) {
            appliedDelaySeconds = target.coerceAtLeast(0)
            return
        }
        var wait = 0
        while (!aux.isPlaying && wait++ < 100 && epoch == delayEpoch) delay(100)
        if (epoch != delayEpoch) return
        if (!aux.isPlaying) {
            proxy.setDelay(target.coerceAtLeast(0))
            return
        }
        val startApplied = appliedDelaySeconds.coerceAtLeast(0)
        val proxyTarget = target.coerceAtLeast(0)
        val startedAtMs = now()
        val durationMs = seconds * 1000L
        Log.i(TAG, "Retard HLS pas: àudio recuperació ${seconds}s a 2x (objectiu ${target}s)")
        update { it.copy(isAdjustingDelay = true) }
        try {
            aux.setSpeed(2.0f)
            while (true) {
                val elapsedMs = now() - startedAtMs
                if (elapsedMs >= durationMs) break
                val fraction = elapsedMs.toDouble() / durationMs
                val currentProxyDelay = kotlin.math.round(
                    startApplied - (startApplied - proxyTarget) * fraction
                ).toInt().coerceIn(proxyTarget, startApplied)
                if (proxy.currentDelay() != currentProxyDelay) proxy.setDelay(currentProxyDelay)
                delay(200)
            }
        } finally {
            val elapsedMs = (now() - startedAtMs).coerceIn(0, durationMs)
            val actualDelay = if (elapsedMs >= durationMs) {
                proxyTarget
            } else {
                val fraction = elapsedMs.toDouble() / durationMs
                kotlin.math.round(startApplied - (startApplied - proxyTarget) * fraction)
                    .toInt().coerceIn(proxyTarget, startApplied)
            }
            if (epoch == delayEpoch) {
                proxy.setDelay(actualDelay)
                if (generation == auxGeneration && _state.value.isAuxActive) {
                    runCatching { aux.setSpeed(1.0f) }
                }
                appliedDelaySeconds = actualDelay
                update {
                    it.copy(
                        isAdjustingDelay = false, delayCountdown = null,
                        appliedDelaySeconds = appliedDelaySeconds
                    )
                }
            }
        }
    }

    private suspend fun runDelayStep(isVideo: Boolean, addDelay: Boolean, seconds: Int) {
        if (seconds <= 0) return
        val epoch = delayEpoch
        val handle: PlaybackHandle = if (isVideo) video else aux
        if (!isVideo && !_state.value.isAuxActive) {
            if (!addDelay) appliedDelaySeconds = 0
            return
        }
        if (isVideo) {
            var wait = 0
            while (!video.isPlaying && wait++ < 100 && epoch == delayEpoch) delay(100)
            if (epoch != delayEpoch || !video.isPlaying) {
                if (!addDelay) appliedDelaySeconds = 0
                return
            }
        }
        val startApplied = appliedDelaySeconds
        val startedAtMs = now()
        val step = ActiveDelayStep(isVideo, addDelay, seconds, startApplied, startedAtMs, epoch, auxGeneration)
        activeDelayStep = step
        Log.i(
            TAG,
            "Retard pas: ${if (isVideo) "vídeo" else "àudio"} " +
                (if (addDelay) "pausa +${seconds}s" else "recuperació ${seconds}s a 2x")
        )
        try {
            if (addDelay) {
                if (!isVideo && !handle.isPlaying) {
                    handle.setMuted(true)
                    handle.setPaused(false)
                    var wait = 0
                    while (!handle.isPlaying && wait++ < 100) delay(100)
                }
                handle.setPaused(true)
                for (i in seconds downTo 1) {
                    update { it.copy(delayCountdown = i) }
                    delay(1000)
                }
            } else {
                update { it.copy(isAdjustingDelay = true) }
                handle.setSpeed(2.0f)
                if (!handle.isPlaying) handle.setPaused(false)
                var wait = 0
                while (!handle.isPlaying && wait++ < 100) delay(100)
                repeat(seconds) { delay(1000) }
            }
        } finally {
            if (activeDelayStep === step) activeDelayStep = null
            update { it.copy(delayCountdown = null, isAdjustingDelay = false) }
            if (step.epoch == delayEpoch) {
                if (!isVideo) {
                    if (step.auxGeneration == auxGeneration && _state.value.isAuxActive) {
                        runCatching { handle.setSpeed(1.0f) }
                        handle.setMuted(false)
                        handle.setPaused(false)
                    }
                } else {
                    runCatching { handle.setSpeed(1.0f) }
                    handle.setPaused(false)
                }
                val elapsed = ((now() - startedAtMs) / 1000L).toInt().coerceIn(0, seconds)
                appliedDelaySeconds = when {
                    isVideo && addDelay -> startApplied - elapsed
                    isVideo -> (startApplied + elapsed).coerceAtMost(0)
                    addDelay -> startApplied + elapsed
                    else -> (startApplied - elapsed).coerceAtLeast(0)
                }
                update { it.copy(appliedDelaySeconds = appliedDelaySeconds) }
            }
        }
    }

    private fun cancelDelayForAuxStop() {
        val oldEpoch = delayEpoch
        val step = activeDelayStep
        delayEpoch++
        delayJob?.cancel(); delayJob = null
        activeDelayStep = null
        auxGeneration++
        update { it.copy(delayCountdown = null, isAdjustingDelay = false, appliedDelaySeconds = appliedDelaySeconds) }
        if (step != null && step.epoch == oldEpoch) {
            if (step.isVideo) {
                val elapsed = ((now() - step.startedAtMs) / 1000L).toInt().coerceIn(0, step.seconds)
                appliedDelaySeconds = if (step.addsDelay) step.startApplied - elapsed
                else (step.startApplied + elapsed).coerceAtMost(0)
                video.setSpeed(1f)
                video.setPaused(false)
            } else {
                appliedDelaySeconds = appliedDelaySeconds.coerceAtMost(0)
            }
        } else if (appliedDelaySeconds > 0) {
            appliedDelaySeconds = 0
        }
        update { it.copy(appliedDelaySeconds = appliedDelaySeconds) }
    }

    private fun resetPlaybackStats() {
        statsGeneration++
        statsPollJob?.cancel()
        statsPollJob = null
        update { it.copy(playbackStats = PlaybackStats()) }
    }

    private fun publishEngineStats(stats: OutpaceStats) {
        update { state ->
            state.copy(
                playbackStats = state.playbackStats.copy(
                    nominalBitrateBps = stats.nominalBitrateBps,
                    actualBitrateBps = stats.actualBitrateBps,
                    peers = stats.peers
                )
            )
        }
    }

    private data class OutpaceStats(
        val nominalBitrateBps: Long?,
        val actualBitrateBps: Long?,
        val peers: Int?
    )

    private fun startStatsPolling(url: String) {
        val statusUrl = outpaceStatusUrl(url) ?: return
        val generation = statsGeneration
        statsPollJob = scope.launch {
            while (isActive && generation == statsGeneration) {
                val stats = withContext(Dispatchers.IO) { fetchOutpaceStats(statusUrl) }
                if (generation != statsGeneration) return@launch
                if (stats != null) publishEngineStats(stats)
                delay(15_000)
            }
        }
    }

    private fun outpaceStatusUrl(url: String): String? {
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return null
        val segments = uri.path?.split('/')?.filter { it.isNotEmpty() } ?: return null
        val streamsIndex = segments.indexOf("streams")
        if (streamsIndex < 0 || streamsIndex + 2 >= segments.size) return null
        if (segments[streamsIndex + 1] != "ace") return null
        val host = uri.host ?: return null
        val hostPart = if (host.contains(":")) "[$host]" else host
        val portPart = if (uri.port != -1) ":${uri.port}" else ""
        val id = segments[streamsIndex + 2]
        return "${uri.scheme ?: "http"}://$hostPart$portPart/streams/ace/$id/status"
    }

    private fun fetchOutpaceStats(statusUrl: String): OutpaceStats? = runCatching {
        val request = Request.Builder().url(statusUrl).header("User-Agent", "ASLTV").build()
        statsHttp.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use null
            val body = response.body?.string() ?: return@use null
            val json = JsonParser.parseString(body).asJsonObject
            val metadata = json.get("metadata")?.takeIf { it.isJsonObject }?.asJsonObject
            val nominal = metadata?.get("bitrate")?.takeIf { it.isJsonPrimitive }?.asLong?.takeIf { it > 0 }
            val actual = json.get("bitrate")?.takeIf { it.isJsonPrimitive }?.asLong?.takeIf { it > 0 }
            val peers = if (json.has("peers") && json.get("peers").isJsonPrimitive) json.get("peers").asInt else null
            OutpaceStats(nominal, actual, peers)
        }
    }.getOrNull()

    private fun resetDelayState() {
        delayEpoch++
        delayJob?.cancel(); delayJob = null
        activeDelayStep = null
        auxGeneration++
        appliedDelaySeconds = 0
        regularAudioDelay = 0
        update {
            it.copy(
                delayCountdown = null, isAdjustingDelay = false, audioDelay = 0,
                appliedDelaySeconds = 0
            )
        }
        runCatching { video.setSpeed(1f) }
        runCatching { aux.setSpeed(1f) }
    }

    fun release() {
        openGeneration++
        epgJob?.cancel()
        watchdogJob?.cancel()
        playbackPollerJob?.cancel()
        audioTracksJob?.cancel()
        delayJob?.cancel()
        youtubeResolveJob?.cancel()
        youtubeCheckJob?.cancel()
        pendingAuxStartJob?.cancel()
        statsPollJob?.cancel()
        statsPollJob = null
        statsGeneration++
        aux.release()
        video.release()
    }
}
