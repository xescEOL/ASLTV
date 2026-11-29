package com.xesc.asltv.ui

import androidx.lifecycle.ViewModel
import com.xesc.asltv.data.repository.EpgRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/**
 * ViewModel principal de l'activitat.
 * S'utilitza per exposar estats globals que afecten tota l'aplicació,
 * com el progrés de la sincronització de l'EPG.
 */
@HiltViewModel
class MainViewModel @Inject constructor(
    private val epgRepository: EpgRepository
) : ViewModel() {
    
    /** Indica si s'està sincronitzant la guia de programació (EPG). */
    val isEpgSyncing = epgRepository.isSyncing
    
    /** Progrés (0.0 a 1.0) de la sincronització de l'EPG. */
    val epgSyncProgress = epgRepository.syncProgress
}
