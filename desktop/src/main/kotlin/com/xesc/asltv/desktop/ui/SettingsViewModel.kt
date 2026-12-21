package com.xesc.asltv.desktop.ui

import com.xesc.asltv.desktop.data.ChannelRepository
import com.xesc.asltv.desktop.data.SavedListInfo
import com.xesc.asltv.desktop.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SettingsUiState(
    val savedLists: List<SavedListInfo> = emptyList(),
    val isLiteMode: Boolean = false,
    val isRefreshing: Boolean = false,
    val lastUpdateText: String? = null,
    val showAddListDialog: Boolean = false,
    val errorMessage: String? = null
)

class SettingsViewModel(
    private val scope: CoroutineScope,
    private val channelRepository: ChannelRepository,
    private val settingsRepository: SettingsRepository
) {
    private val _uiState = MutableStateFlow(SettingsUiState(isLiteMode = settingsRepository.isLiteMode.value))
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        scope.launch {
            channelRepository.savedLists.collect {
                _uiState.update { it.copy(savedLists = channelRepository.savedListInfos()) }
            }
        }
        scope.launch {
            settingsRepository.isLiteMode.collect { lite ->
                _uiState.update { it.copy(isLiteMode = lite) }
            }
        }
    }

    fun setActiveList(userUrl: String) {
        channelRepository.setActiveList(userUrl)
        _uiState.update { it.copy(savedLists = channelRepository.savedListInfos()) }
    }

    fun deleteList(userUrl: String) {
        channelRepository.deleteList(userUrl)
        _uiState.update { it.copy(savedLists = channelRepository.savedListInfos()) }
    }

    fun showAddListDialog() = _uiState.update { it.copy(showAddListDialog = true, errorMessage = null) }
    fun hideAddListDialog() = _uiState.update { it.copy(showAddListDialog = false) }

    fun setLiteMode(isLite: Boolean) {
        scope.launch { settingsRepository.setLiteMode(isLite) }
    }

    fun refreshActiveList() {
        val active = _uiState.value.savedLists.firstOrNull { it.isActive } ?: return
        scope.launch {
            _uiState.update { it.copy(isRefreshing = true, errorMessage = null) }
            val result = withContext(Dispatchers.IO) { channelRepository.refreshList(active.userUrl, force = true) }
            result.onSuccess {
                val fmt = SimpleDateFormat("HH:mm dd/MM/yyyy", Locale.getDefault())
                _uiState.update { it.copy(lastUpdateText = "Actualitzat: ${fmt.format(Date())}") }
            }.onFailure { e ->
                _uiState.update { it.copy(errorMessage = "Error: ${e.message ?: "desconegut"}") }
            }
            _uiState.update { it.copy(isRefreshing = false) }
        }
    }

    fun addList(url: String) {
        if (url.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Enganxa una URL de llista vàlida") }
            return
        }
        scope.launch {
            _uiState.update { it.copy(isRefreshing = true, errorMessage = null) }
            val result = withContext(Dispatchers.IO) { channelRepository.addList(url) }
            result.onSuccess { hideAddListDialog() }
                .onFailure { e -> _uiState.update { it.copy(errorMessage = "Error: ${e.message ?: "desconegut"}") } }
            _uiState.update { it.copy(isRefreshing = false) }
        }
    }

    fun clearError() = _uiState.update { it.copy(errorMessage = null) }
}
