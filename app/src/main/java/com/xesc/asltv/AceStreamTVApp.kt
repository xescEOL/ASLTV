package com.xesc.asltv

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.xesc.asltv.utils.ApkInstaller
import com.xesc.asltv.warp.WarpTunnelManager
import com.xesc.asltv.worker.ListSyncWorker
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

/**
 * Classe d'aplicació principal.
 * Configura Hilt per a la injecció de dependències i inicialitza tasques de fons.
 */
@HiltAndroidApp
class AceStreamTVApp : Application(), Configuration.Provider {

    @Inject 
    lateinit var workerFactory: HiltWorkerFactory

    override fun onCreate() {
        super.onCreate()
        
        // Neteja de fitxers APK temporals en iniciar l'aplicació per alliberar espai.
        ApkInstaller.cleanOldApks(this, maxAgeDays = 0)
        
        // Prepara el túnel WARP selectiu. L'arrencada automàtica es fa des de
        // MainActivity, perquè els processos de fons no iniciïn el túnel.
        WarpTunnelManager.initialize(this)

        // Programa la tasca periòdica de sincronització de llistes de canals.
        ListSyncWorker.schedule(this)
    }

    /**
     * Configuració de WorkManager per utilitzar la factoria d'Hilt.
     */
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()
}
