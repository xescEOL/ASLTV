package com.xesc.asltv.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xesc.asltv.data.model.Apk
import com.xesc.asltv.data.model.AppUpdate
import com.xesc.asltv.data.model.SavedListInfo
import com.xesc.asltv.data.repository.ApkRepository
import com.xesc.asltv.data.repository.ChannelRepository
import com.xesc.asltv.data.repository.PreferencesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

/**
 * ViewModel encarregat de la gestió de la configuració de l'aplicació.
 *
 * S'ocupa de la gestió de llistes de canals (afegir, seleccionar, eliminar),
 * les preferències de l'usuari (com el mode Lite) i la comprovació d'actualitzacions.
 *
 * @property channelRepository Repositori per a la gestió de llistes i dades de canals.
 * @property preferencesRepository Repositori per a la gestió de preferències d'usuari persistents.
 * @property apkRepository Repositori per a la descàrrega i gestió de fitxers APK.
 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val channelRepository: ChannelRepository,
    private val preferencesRepository: PreferencesRepository,
    private val apkRepository: ApkRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())

    /**
     * Estat de la interfície d'usuari de la pantalla de configuració.
     */
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        loadSavedLists()
        loadPreferences()
    }

    /**
     * Carrega les preferències de l'usuari des del repositori.
     */
    private fun loadPreferences() {
        viewModelScope.launch {
            val isLite = preferencesRepository.isLiteMode.first()
            _uiState.update { it.copy(isLiteMode = isLite) }
        }
    }

    /**
     * Carrega i subscriu-se a les llistes guardades a la base de dades.
     */
    private fun loadSavedLists() {
        viewModelScope.launch {
            channelRepository.getAllSavedLists().collect { entities ->
                val lists = entities.map { entity ->
                    SavedListInfo(
                        userUrl      = entity.userUrl,
                        name         = entity.name,
                        author       = entity.author,
                        isActive     = entity.isActive,
                        lastUpdated  = entity.lastUpdated,
                        groupCount   = 0,
                        channelCount = 0,
                        epgUrl       = entity.epgUrl
                    )
                }
                _uiState.update { it.copy(savedLists = lists) }
            }
        }
    }

    /**
     * Defineix una llista com a activa per a la reproducció.
     * @param userUrl URL identificadora de la llista.
     */
    fun setActiveList(userUrl: String) {
        viewModelScope.launch {
            channelRepository.setActiveList(userUrl)
        }
    }

    /**
     * Elimina una llista de la base de dades.
     * @param userUrl URL identificadora de la llista a eliminar.
     */
    fun deleteList(userUrl: String) {
        viewModelScope.launch {
            channelRepository.deleteList(userUrl)
        }
    }

    /**
     * Mostra el diàleg per afegir una nova llista.
     */
    fun showAddListDialog() {
        _uiState.update { it.copy(showAddListDialog = true) }
    }

    /**
     * Oculta el diàleg per afegir una nova llista.
     */
    fun hideAddListDialog() {
        _uiState.update { it.copy(showAddListDialog = false) }
    }

    /**
     * Activa o desactiva el mode Lite (llista simplificada).
     * @param isLite True per activar, False per desactivar.
     */
    fun setLiteMode(isLite: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setLiteMode(isLite)
            _uiState.update { it.copy(isLiteMode = isLite) }
        }
    }

    /**
     * Força una actualització de la llista activa actual.
     */
    fun refreshActiveList() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true) }
            val activeList = _uiState.value.savedLists.firstOrNull { it.isActive }
            if (activeList != null) {
                channelRepository.refreshList(activeList.userUrl, force = true)
                val fmt = SimpleDateFormat("HH:mm dd/MM/yyyy", Locale.getDefault())
                _uiState.update { it.copy(lastUpdateText = "Actualitzat: ${fmt.format(Date())}") }
                
                checkForAppUpdate()
            }
            _uiState.update { it.copy(isRefreshing = false) }
        }
    }

    /**
     * Realitza una cerca manual d'actualitzacions de l'aplicació.
     */
    fun manualCheckForAppUpdate() {
        viewModelScope.launch {
            _uiState.update { it.copy(isCheckingUpdates = true) }
            try {
                val appUpdate = channelRepository.checkForAppUpdate()
                if (appUpdate != null) {
                    _uiState.update { it.copy(appUpdate = appUpdate) }
                } else {
                    _uiState.update { it.copy(errorMessage = "Ja tens l'última versió instal·lada") }
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "Error al comprovar actualitzacions: ${e.message}") }
            }
            _uiState.update { it.copy(isCheckingUpdates = false) }
        }
    }

    /**
     * Inicia el procés de descàrrega i instal·lació d'una actualització.
     * @param appUpdate Informació sobre l'actualització disponible.
     */
    fun installUpdate(appUpdate: AppUpdate) {
        viewModelScope.launch {
            val apk = Apk(
                name = "ASLTV Update",
                url = appUpdate.url,
                version = appUpdate.version,
                description = appUpdate.description
            )
            
            _uiState.update { it.copy(updateDownloadProgress = 0f) }
            
            apkRepository.downloadApk(
                apk = apk,
                onProgress = { progress ->
                    _uiState.update { it.copy(updateDownloadProgress = progress) }
                },
                onComplete = { file ->
                    _uiState.update { it.copy(updateDownloadProgress = null, appUpdateFile = file) }
                },
                onError = { error ->
                    _uiState.update { it.copy(updateDownloadProgress = null, errorMessage = "Error en descarregar l'actualització: $error") }
                }
            )
        }
    }

    /**
     * Comprova si hi ha actualitzacions disponibles de l'aplicació de forma silenciosa.
     */
    private fun checkForAppUpdate() {
        viewModelScope.launch {
            val appUpdate = channelRepository.checkForAppUpdate()
            if (appUpdate != null) {
                _uiState.update { it.copy(appUpdate = appUpdate) }
            }
        }
    }

    /**
     * Tanca el diàleg d'actualització disponible.
     */
    fun dismissAppUpdate() {
        _uiState.update { it.copy(appUpdate = null) }
    }

    /**
     * Afegeix una nova llista d'IPTV des d'una URL.
     * @param url L'adreça de la llista (es normalitza a https si cal).
     */
    fun addList(url: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true, errorMessage = null) }
            
            val normalizedUrl = if (!url.startsWith("http://") && !url.startsWith("https://")) {
                "https://$url"
            } else {
                url
            }
            
            val result = channelRepository.addList(normalizedUrl)
            
            result.onSuccess {
                hideAddListDialog()
            }.onFailure { e ->
                _uiState.update { it.copy(errorMessage = "Error: ${e.message ?: "Desconegut"}") }
            }
            _uiState.update { it.copy(isRefreshing = false) }
        }
    }

    /**
     * Neteja el missatge d'error de l'estat.
     */
    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }
}

/**
 * Representa l'estat de la interfície d'usuari per a la pantalla de configuració.
 *
 * @property savedLists Llista d'informació de les llistes guardades.
 * @property isLiteMode Indica si el mode Lite està actiu.
 * @property isRefreshing Indica si s'està actualitzant la llista de canals.
 * @property isCheckingUpdates Indica si s'està comprovant si hi ha actualitzacions.
 * @property updateDownloadProgress Progrés de descàrrega de l'actualització (0..1) o null si no n'hi ha cap.
 * @property appUpdateFile Fitxer APK descarregat pendent d'instal·lació.
 * @property lastUpdateText Text informatiu de l'última actualització amb èxit.
 * @property showAddListDialog Indica si s'ha de mostrar el diàleg per afegir llistes.
 * @property errorMessage Missatge d'error per mostrar a l'usuari.
 * @property appUpdate Informació de l'actualització trobada, si n'hi ha.
 */
data class SettingsUiState(
    val savedLists: List<SavedListInfo> = emptyList(),
    val isLiteMode: Boolean = false,
    val isRefreshing: Boolean = false,
    val isCheckingUpdates: Boolean = false,
    val updateDownloadProgress: Float? = null,
    val appUpdateFile: java.io.File? = null,
    val lastUpdateText: String? = null,
    val showAddListDialog: Boolean = false,
    val errorMessage: String? = null,
    val appUpdate: AppUpdate? = null
)