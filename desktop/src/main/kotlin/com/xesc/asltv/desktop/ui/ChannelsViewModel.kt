package com.xesc.asltv.desktop.ui

import com.xesc.asltv.desktop.data.ChannelList
import com.xesc.asltv.desktop.data.ChannelRepository
import com.xesc.asltv.desktop.data.EpgChannelInfo
import com.xesc.asltv.desktop.data.EpgRepository
import com.xesc.asltv.desktop.data.Group
import com.xesc.asltv.desktop.data.MirrorGroup
import com.xesc.asltv.desktop.data.SettingsRepository
import com.xesc.asltv.desktop.data.Station
import com.xesc.asltv.desktop.player.PlayTarget
import com.xesc.asltv.desktop.util.ChannelKey
import com.xesc.asltv.desktop.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

data class ChannelsUiState(
    val list: ChannelList? = null,
    val groups: List<Pair<Group, List<MirrorGroup>>> = emptyList(),
    val selectedGroup: String? = null,
    val channels: List<MirrorGroup> = emptyList(),
    val bannerImage: String? = null,
    val focusedChannel: MirrorGroup? = null,
    val epgData: Map<String, EpgChannelInfo> = emptyMap(),
    val epgLoadingStatus: String? = null,
    val epgSyncing: Boolean = false
)

class ChannelsViewModel(
    private val scope: CoroutineScope,
    private val channelRepository: ChannelRepository,
    private val epgRepository: EpgRepository,
    private val settingsRepository: SettingsRepository
) {
    private val _uiState = MutableStateFlow(ChannelsUiState())
    val uiState: StateFlow<ChannelsUiState> = _uiState.asStateFlow()

    private var epgSyncJob: Job? = null
    private var epgInfoJob: Job? = null
    private var lastEpgListJson: String? = null

    init {
        scope.launch {
            combine(channelRepository.activeList, settingsRepository.isLiteMode) { list, isLite -> list to isLite }
                .collect { (list, isLite) ->
                    val groups = buildGroups(list, isLite)
                    _uiState.update { current ->
                        val stillValid = current.selectedGroup != null && groups.any { it.first.name == current.selectedGroup }
                        val selectedGroup = if (stillValid) current.selectedGroup else null
                        val channels = if (selectedGroup != null) groups.firstOrNull { it.first.name == selectedGroup }?.second ?: emptyList() else emptyList()
                        val focused = if (selectedGroup == null) null
                        else channels.firstOrNull { it.name == current.focusedChannel?.name } ?: channels.firstOrNull()
                        current.copy(
                            list = list,
                            groups = groups,
                            selectedGroup = selectedGroup,
                            channels = channels,
                            bannerImage = list?.bannerImage,
                            focusedChannel = focused,
                            epgData = if (list == null) emptyMap() else current.epgData
                        )
                    }
                    val epgBase = list?.epgUrl
                    if (!epgBase.isNullOrBlank() && groups.isNotEmpty()) {
                        startEpgSync(epgBase, groups)
                    } else if (epgBase.isNullOrBlank()) {
                        _uiState.update { it.copy(epgLoadingStatus = null, epgSyncing = false) }
                    }
                    refreshVisibleEpg()
                }
        }
        // Refresca la programació actual/següent periòdicament.
        scope.launch {
            while (isActive) {
                delay(60_000)
                refreshVisibleEpg()
            }
        }
    }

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

    private fun startEpgSync(baseUrl: String, groups: List<Pair<Group, List<MirrorGroup>>>) {
        val files = groups.flatMap { it.second }.mapNotNull { it.epgfile }.filter { it.isNotBlank() }.distinct()
        if (files.isEmpty()) {
            _uiState.update { it.copy(epgLoadingStatus = null, epgSyncing = false) }
            return
        }
        epgSyncJob?.cancel()
        epgSyncJob = scope.launch {
            try {
                val prioritized = files.filter { it.contains("ES") || it.contains("spain") } +
                        files.filter { !it.contains("ES") && !it.contains("spain") }
                _uiState.update { it.copy(epgSyncing = true, epgLoadingStatus = "Iniciant EPG...") }
                prioritized.forEachIndexed { index, file ->
                    _uiState.update { it.copy(epgLoadingStatus = "EPG ${index + 1}/${prioritized.size}") }
                    withContext(Dispatchers.IO) {
                        runCatching {
                            withTimeout(90_000L) { epgRepository.refreshEpg(baseUrl, file).getOrNull() }
                        }.onFailure { Log.w("Channels", "EPG $file: ${it.message}") }
                    }
                    refreshVisibleEpg()
                }
                _uiState.update { it.copy(epgSyncing = false, epgLoadingStatus = "EPG actualitzat") }
            } catch (e: Exception) {
                Log.e("Channels", "Error en la sincronització EPG", e)
                _uiState.update { it.copy(epgSyncing = false) }
            }
        }
    }

    private fun refreshVisibleEpg() {
        val current = _uiState.value
        val channels = (current.channels + listOfNotNull(current.focusedChannel)).distinctBy { it.name }
        if (channels.isEmpty()) return
        epgInfoJob?.cancel()
        epgInfoJob = scope.launch(Dispatchers.IO) {
            val result = mutableMapOf<String, EpgChannelInfo>()
            channels.forEach { ch ->
                val epgId = ch.epgId ?: return@forEach
                val info = runCatching { epgRepository.getChannelEpgInfo(epgId, ch.epgHora) }.getOrNull()
                if (info != null) result[ch.name] = info
            }
            withContext(Dispatchers.Main) {
                _uiState.update { state ->
                    val merged = state.epgData.toMutableMap()
                    merged.putAll(result)
                    state.copy(epgData = merged)
                }
            }
        }
    }

    fun selectGroup(groupName: String) {
        val state = _uiState.value
        val group = state.groups.firstOrNull { it.first.name == groupName } ?: return
        _uiState.update {
            it.copy(selectedGroup = groupName, channels = group.second, focusedChannel = group.second.firstOrNull())
        }
        refreshVisibleEpg()
    }

    fun clearGroup() {
        _uiState.update { it.copy(selectedGroup = null, channels = emptyList(), focusedChannel = null) }
    }

    fun focusChannel(channel: MirrorGroup) {
        val state = _uiState.value
        if (state.focusedChannel?.name == channel.name) return
        _uiState.update { it.copy(focusedChannel = channel) }
        epgInfoJob?.cancel()
        epgInfoJob = scope.launch(Dispatchers.IO) {
            val epgId = channel.epgId ?: return@launch
            val info = runCatching { epgRepository.getChannelEpgInfo(epgId, channel.epgHora) }.getOrNull() ?: return@launch
            withContext(Dispatchers.Main) {
                _uiState.update { s -> s.copy(epgData = s.epgData + (channel.name to info)) }
            }
        }
    }

    fun playTarget(channel: MirrorGroup, station: Station, signalNumber: Int? = null): PlayTarget = PlayTarget(
        url = station.url.trim(),
        name = com.xesc.asltv.desktop.util.FlagHelper.nameWithoutFlag(channel.name),
        logo = station.image?.takeIf { it.isNotBlank() } ?: channel.image,
        signalNumber = signalNumber,
        channelKey = ChannelKey.from(channel.name, station.url),
        epgId = channel.epgId,
        epgHora = channel.epgHora
    )
}
