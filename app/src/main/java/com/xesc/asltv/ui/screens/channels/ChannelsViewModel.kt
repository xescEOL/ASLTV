package com.xesc.asltv.ui.screens.channels

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xesc.asltv.data.local.entity.EpgProgramEntity
import com.xesc.asltv.data.model.AppUpdate
import com.xesc.asltv.data.model.ChannelList
import com.xesc.asltv.data.model.Group
import com.xesc.asltv.data.model.MirrorGroup
import com.xesc.asltv.data.model.Station
import com.xesc.asltv.data.repository.ChannelRepository
import com.xesc.asltv.data.repository.EpgRepository
import com.xesc.asltv.data.repository.PreferencesRepository
import com.xesc.asltv.utils.ApkInstaller
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import javax.inject.Inject

/**
 * Representa un esdeveniment de navegació cap al reproductor d'un canal.
 *
 * @property url L'URL de reproducció del canal.
 * @property name El nom del canal.
 * @property logo L'URL del logotip del canal.
 * @property signalNumber Número de senyal triat (1..N) si el canal té diversos mirrors.
 * @property timestamp Marca de temps per garantir que cada esdeveniment sigui únic i processat pel Flow.
 */
data class ChannelNavigation(
    val url: String,
    val name: String?,
    val logo: String? = null,
    val signalNumber: Int? = null,
    val timestamp: Long = System.nanoTime()
)

/**
 * ViewModel encarregat de gestionar la lògica de la pantalla principal de canals.
 *
 * S'encarrega de:
 * - Carregar i filtrar la llista de canals segons el mode (Lite o Full).
 * - Sincronitzar i mostrar la guia de programació (EPG) en segon pla.
 * - Gestionar la navegació i selecció de grups/canalls.
 * - Comprovar i facilitar la instal·lació d'actualitzacions de l'aplicació.
 *
 * @property channelRepository Repositori per accedir a la llista de canals i actualitzacions.
 * @property epgRepository Repositori per gestionar la descàrrega i consulta de l'EPG.
 * @property preferencesRepository Repositori per accedir a les preferències locals (ex: mode Lite).
 */
@HiltViewModel
class ChannelsViewModel @Inject constructor(
    private val channelRepository: ChannelRepository,
    private val epgRepository: EpgRepository,
    private val preferencesRepository: PreferencesRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChannelsUiState())
    val uiState: StateFlow<ChannelsUiState> = _uiState.asStateFlow()

    private val _navigationEvents = MutableSharedFlow<ChannelNavigation>(extraBufferCapacity = 1)
    val navigationEvents: SharedFlow<ChannelNavigation> = _navigationEvents.asSharedFlow()

    private var epgSyncJob: Job? = null
    private var epgDataJob: Job? = null
    private var focusedEpgJob: Job? = null
    private var pendingFocusJob: Job? = null

    init {
        // Observa canvis en la llista activa de canals i preferències
        viewModelScope.launch {
            combine(
                channelRepository.getActiveChannelList(),
                preferencesRepository.isLiteMode
            ) { list, isLite ->
                Pair(list, isLite)
            }.collect { (list, isLite) ->
                val groups = buildGroups(list, isLite)
                val bannerImage = list?.bannerImage
                val epgBaseUrl = list?.epgUrl

                _uiState.update { current ->
                    // Validar si el grup seleccionat encara existeix
                    val stillValid = current.selectedGroup != null &&
                            groups.any { it.first.name == current.selectedGroup }
                    val selectedGroup = if (stillValid) current.selectedGroup else null
                    val channels = if (selectedGroup != null)
                        groups.firstOrNull { it.first.name == selectedGroup }?.second ?: emptyList()
                    else emptyList()
                    
                    val focusedChannel = if (selectedGroup == null) null 
                                         else if (stillValid) current.focusedChannel ?: channels.firstOrNull()
                                         else channels.firstOrNull()

                    current.copy(
                        groups = groups,
                        selectedGroup = selectedGroup,
                        channels = channels,
                        bannerImage = bannerImage,
                        focusedChannel = focusedChannel
                    )
                }

                // Inici de la sincronització de l'EPG si hi ha un URL configurat
                if (!epgBaseUrl.isNullOrBlank()) {
                    startEpgSync(epgBaseUrl, groups)
                } else {
                    epgRepository.updateSyncState(false)
                }

                // Refresca la informació EPG bàsica per als canals visibles
                val currentChannels = _uiState.value.channels
                if (currentChannels.isNotEmpty()) {
                    loadEpgForChannels(currentChannels)
                }
            }
        }
        
        checkForAppUpdate()
    }

    /**
     * Inicia el procés de sincronització de fitxers EPG en segon pla.
     * Prioritza els fitxers de l'estat espanyol per a una millor experiència d'usuari.
     *
     * @param baseUrl URL base on es troben els fitxers XML d'EPG.
     * @param groups Llista de grups i canals per extreure els fitxers EPG necessaris.
     */
    private fun startEpgSync(baseUrl: String, groups: List<Pair<Group, List<MirrorGroup>>>) {
        epgSyncJob?.cancel()
        epgSyncJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val epgFiles = groups.flatMap { it.second }
                    .mapNotNull { it.epgfile }
                    .filter { it.isNotBlank() }
                    .distinct()
                
                // Priorització: primer els fitxers que contenen "ES" o "spain"
                val prioritized = epgFiles.filter { it.contains("ES") || it.contains("spain") } +
                                 epgFiles.filter { !it.contains("ES") && !it.contains("spain") }

                if (prioritized.isEmpty()) {
                    epgRepository.updateSyncState(false)
                    return@launch
                }

                epgRepository.updateSyncState(true, 0f)

                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(epgLoadingStatus = "Iniciant EPG...", epgError = null) }
                }

                prioritized.forEachIndexed { index, file ->
                    val progress = (index.toFloat() / prioritized.size.toFloat())
                    epgRepository.updateSyncState(true, progress)

                    withContext(Dispatchers.Main) {
                        _uiState.update { it.copy(epgLoadingStatus = "EPG ${index + 1}/${prioritized.size}") }
                    }
                    
                    // Descàrrega i parseig del fitxer EPG amb un timeout de seguretat
                    runCatching {
                        withTimeout(90000L) {
                            epgRepository.refreshEpg(baseUrl, file).getOrNull()
                        }
                    }

                    // Refresca la info visible periòdicament per mostrar progrés a l'usuari
                    val currentChannels = _uiState.value.channels
                    if (currentChannels.isNotEmpty()) {
                        loadEpgForChannels(currentChannels)
                    }

                    _uiState.value.focusedChannel?.let { 
                        loadFocusedChannelEpg(it)
                    }
                }

                epgRepository.updateSyncState(false, 1f)

                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(epgLoadingStatus = "EPG Actualitzat", epgError = null) }
                }
            } catch (e: Exception) {
                Log.e("ChannelsViewModel", "Error en la sincronització EPG", e)
                epgRepository.updateSyncState(false)
            }
        }
    }

    /**
     * Carrega la informació bàsica de l'EPG (programa actual i següent) per a una llista de canals.
     * S'utilitza principalment per a les targetes de la llista de canals.
     *
     * @param channels Llista de canals dels quals es vol carregar la informació.
     */
    private fun loadEpgForChannels(channels: List<MirrorGroup>) {
        epgDataJob?.cancel()
        epgDataJob = viewModelScope.launch(Dispatchers.IO) {
            val epgToChannelNames = mutableMapOf<String, MutableList<Pair<String, Int>>>()
            channels.forEach { ch ->
                ch.epgId?.let { epgId ->
                    epgToChannelNames.getOrPut(epgId) { mutableListOf() }.add(ch.name to ch.epgHora)
                }
            }
            
            val epgIds = epgToChannelNames.keys.toList()
            if (epgIds.isEmpty()) return@launch

            val now = System.currentTimeMillis()
            // Busquem programes en una finestra de 24 hores
            val programs = epgRepository.getProgramsForChannels(epgIds, now - 12 * 3600000L, now + 12 * 3600000L)
            val programsByEpgId = programs.groupBy { it.channelId }
            
            withContext(Dispatchers.Main) {
                _uiState.update { state ->
                    val newEpgData = state.epgData.toMutableMap()
                    
                    epgToChannelNames.forEach { (epgId, nameAndOffsets) ->
                        val basePrograms = programsByEpgId[epgId] ?: emptyList()
                        
                        nameAndOffsets.forEach { (name, offset) ->
                            // Aplica el desplaçament horari configurat per al canal
                            val shiftedPrograms = basePrograms.map { it.withOffset(-offset) }
                            val current = shiftedPrograms.firstOrNull { it.startTime <= now && it.endTime > now }
                            val upcoming = shiftedPrograms.filter { it.startTime >= (current?.endTime ?: now) }
                            
                            val existing = newEpgData[name]
                            // Només actualitzem si no hi ha dades o si volem refrescar les properes hores
                            if (existing == null || existing.upcoming.size <= 2) {
                                newEpgData[name] = EpgInfo(current, upcoming.take(2))
                            }
                        }
                    }
                    state.copy(epgData = newEpgData)
                }
            }
        }
    }

    /**
     * Carrega la programació completa detallada per al canal que té el focus actualment.
     * Aquesta informació s'utilitza en la barra lateral de detalls.
     *
     * @param channel El grup de canals enfocat.
     */
    private fun loadFocusedChannelEpg(channel: MirrorGroup) {
        focusedEpgJob?.cancel()
        focusedEpgJob = viewModelScope.launch(Dispatchers.IO) {
            val epgId = channel.epgId ?: return@launch
            val offset = channel.epgHora
            val info = epgRepository.getChannelEpgInfo(epgId, offset)
            
            withContext(Dispatchers.Main) {
                _uiState.update { state ->
                    val newEpgData = state.epgData.toMutableMap()
                    newEpgData[channel.name] = EpgInfo(info.current, info.upcoming)
                    state.copy(epgData = newEpgData)
                }
            }
        }
    }

    // ── Interaccions de l'Usuari ──────────────────────────────────────────────

    /**
     * Selecciona un grup de canals i actualitza la llista visible.
     *
     * @param groupName Nom del grup seleccionat.
     */
    fun selectGroup(groupName: String) {
        val groups = _uiState.value.groups
        val groupData = groups.firstOrNull { it.first.name == groupName } ?: return
        val channels = groupData.second
        
        _uiState.update { it.copy(
            selectedGroup = groupName,
            channels = channels,
            focusedChannel = channels.firstOrNull()
        ) }

        loadEpgForChannels(channels)
        channels.firstOrNull()?.let { loadFocusedChannelEpg(it) }
    }

    /**
     * Neteja la selecció actual del grup de canals.
     */
    fun clearGroup() {
        _uiState.update { it.copy(selectedGroup = null, channels = emptyList(), focusedChannel = null) }
    }

    /**
     * Actualitza el canal enfocat actualment i carrega la seva informació EPG.
     * Implementa un petit retard (debounce) per evitar càrregues innecessàries durant la navegació ràpida.
     *
     * @param mirrorGroup El canal que ha rebut el focus.
     */
    fun selectChannel(mirrorGroup: MirrorGroup?) {
        if (mirrorGroup == null) return
        if (_uiState.value.focusedChannel?.name == mirrorGroup.name) return

        _uiState.update { it.copy(focusedChannel = mirrorGroup) }
        
        pendingFocusJob?.cancel()
        pendingFocusJob = viewModelScope.launch {
            delay(150)
            loadFocusedChannelEpg(mirrorGroup)
        }
    }

    /**
     * Gestiona el clic en un canal. Si el canal té múltiples fonts (mirrors), mostra un diàleg.
     * Si només té una font, inicia directament la reproducció.
     *
     * @param mirrorGroup El grup de canals clicat.
     */
    fun onChannelClicked(mirrorGroup: MirrorGroup) {
        selectChannel(mirrorGroup)
        if (mirrorGroup.hasMirrors) {
            _uiState.update { it.copy(showMirrorDialog = true, currentMirrors = mirrorGroup.stations) }
        } else {
            playChannel(mirrorGroup.primaryUrl, mirrorGroup.name, mirrorGroup.image)
        }
    }

    /**
     * Emet un esdeveniment de navegació per iniciar la reproducció d'un canal.
     *
     * @param url L'URL de streaming.
     * @param name Nom del canal.
     * @param logo URL del logotip.
     */
    fun playChannel(
        url: String,
        name: String? = null,
        logo: String? = null,
        signalNumber: Int? = null
    ) {
        viewModelScope.launch {
            _navigationEvents.emit(
                ChannelNavigation(
                    url = url,
                    name = name,
                    logo = logo,
                    signalNumber = signalNumber
                )
            )
        }
    }

    /**
     * Tanca el diàleg de selecció de fonts (mirrors).
     */
    fun dismissMirrors() {
        _uiState.update { it.copy(showMirrorDialog = false) }
    }

    /**
     * Construeix l'estructura de grups i canals a partir de la llista bruta del repositori.
     * Agrupa els canals per nom per gestionar els "mirrors" (fonts alternatives).
     *
     * @param list Llista original de canals.
     * @param isLite Si s'ha d'aplicar el filtre de mode Lite.
     * @return Una llista estructurada de grups i els seus canals agrupats.
     */
    private fun buildGroups(list: ChannelList?, isLite: Boolean): List<Pair<Group, List<MirrorGroup>>> {
        return list?.groups?.mapNotNull { group ->
            val mirrorGroups = group.stations
                .filter { if (isLite) it.lite else true }
                .groupBy { it.name.trim() }
                .values
                .map { MirrorGroup(it) }
            if (mirrorGroups.isEmpty()) null else group to mirrorGroups
        } ?: emptyList()
    }

    /**
     * Comprova si hi ha cap actualització de l'aplicació disponible al servidor.
     */
    private fun checkForAppUpdate() {
        viewModelScope.launch {
            try {
                val appUpdate = channelRepository.checkForAppUpdate()
                if (appUpdate != null) {
                    _uiState.update { it.copy(appUpdate = appUpdate) }
                }
            } catch (e: Exception) {
                Log.e("ChannelsViewModel", "Error en comprovar actualitzacions", e)
            }
        }
    }

    /**
     * Amaga el banner d'actualització d'aplicació.
     */
    fun dismissAppUpdate() {
        _uiState.update { it.copy(appUpdate = null) }
    }

    /**
     * Baixa i inicia la instal·lació d'una actualització de l'aplicació.
     *
     * @param context Context de l'aplicació per iniciar la instal·lació.
     * @param appUpdate Informació sobre la versió a instal·lar.
     */
    fun installAppUpdate(context: android.content.Context, appUpdate: AppUpdate) {
        viewModelScope.launch {
            try {
                _uiState.update { it.copy(isDownloadingUpdate = true, downloadProgress = 0f) }
                ApkInstaller.downloadAndInstallApk(
                    context = context,
                    url = appUpdate.url,
                    version = appUpdate.version,
                    onProgress = { progress ->
                        _uiState.update { it.copy(downloadProgress = progress) }
                    }
                )
                _uiState.update { it.copy(isDownloadingUpdate = false, downloadProgress = 0f) }
                dismissAppUpdate()
            } catch (e: Exception) {
                _uiState.update { it.copy(isDownloadingUpdate = false, downloadProgress = 0f) }
                Log.e("ChannelsViewModel", "Error instal·lant l'actualització", e)
            }
        }
    }
}

/**
 * Contenidor per a la informació de l'EPG d'un canal específic.
 *
 * @property current Programa que s'està emetent actualment.
 * @property upcoming Llista de programes que s'emetran properament.
 */
data class EpgInfo(
    val current: EpgProgramEntity?,
    val upcoming: List<EpgProgramEntity>
)

/**
 * Representa l'estat de la interfície d'usuari de la pantalla de canals.
 *
 * @property groups Llista de parelles de grups i els seus canals.
 * @property selectedGroup Nom del grup de canals seleccionat actualment.
 * @property channels Llista de canals a mostrar segons el grup seleccionat.
 * @property bannerImage URL de la imatge de capçalera de la llista.
 * @property epgData Mapa que relaciona el nom del canal amb la seva informació EPG.
 * @property focusedChannel Canal que té el focus de la interfície actualment.
 * @property showMirrorDialog Indica si s'ha de mostrar el diàleg de selecció de font.
 * @property currentMirrors Llista de fonts alternatives per al canal seleccionat.
 * @property appUpdate Informació sobre una possible actualització disponible.
 * @property epgLoadingStatus Missatge d'estat sobre la càrrega de l'EPG.
 * @property epgError Missatge d'error si la càrrega de l'EPG falla.
 * @property isDownloadingUpdate Indica si s'està baixant una actualització.
 * @property downloadProgress Progrés de la descàrrega de l'actualització (0.0 a 1.0).
 */
data class ChannelsUiState(
    val groups: List<Pair<Group, List<MirrorGroup>>> = emptyList(),
    val selectedGroup: String? = null,
    val channels: List<MirrorGroup> = emptyList(),
    val bannerImage: String? = null,
    val epgData: Map<String, EpgInfo> = emptyMap(),
    val focusedChannel: MirrorGroup? = null,
    val showMirrorDialog: Boolean = false,
    val currentMirrors: List<Station> = emptyList(),
    val appUpdate: AppUpdate? = null,
    val epgLoadingStatus: String = "Carregant EPG...",
    val epgError: String? = null,
    val isDownloadingUpdate: Boolean = false,
    val downloadProgress: Float = 0f
)
