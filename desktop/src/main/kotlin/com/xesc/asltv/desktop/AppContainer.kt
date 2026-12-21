package com.xesc.asltv.desktop

import com.xesc.asltv.desktop.data.ChannelRepository
import com.xesc.asltv.desktop.data.EpgRepository
import com.xesc.asltv.desktop.data.SettingsRepository
import com.xesc.asltv.desktop.engine.BinaryResolver
import com.xesc.asltv.desktop.engine.EngineManager
import com.xesc.asltv.desktop.player.PlayerController
import com.xesc.asltv.desktop.ui.ChannelsViewModel
import com.xesc.asltv.desktop.ui.SettingsViewModel
import com.xesc.asltv.desktop.util.Log
import com.xesc.asltv.desktop.warp.WarpRepository
import com.xesc.asltv.desktop.warp.WarpTunnelManager
import com.xesc.asltv.desktop.youtube.YouTubeRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Contenidor d'injecció manual de dependències (substitueix Hilt a desktop). */
class AppContainer {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    val settingsRepository = SettingsRepository()
    val channelRepository = ChannelRepository()
    val epgRepository = EpgRepository()
    val youtubeRepository = YouTubeRepository()
    val warpRepository = WarpRepository()

    val warpTunnelManager = WarpTunnelManager(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        repository = warpRepository,
        wireproxyBinary = { BinaryResolver.find("wireproxy.exe") }
    )

    val engineManager = EngineManager(
        scope = scope,
        warp = warpTunnelManager,
        outpaceBinary = { BinaryResolver.find("outpace.exe") }
    )

    val playerController = PlayerController(
        scope = scope,
        channelRepository = channelRepository,
        epgRepository = epgRepository,
        settingsRepository = settingsRepository,
        youtubeRepository = youtubeRepository,
        engineManager = engineManager
    )

    val channelsViewModel = ChannelsViewModel(scope, channelRepository, epgRepository, settingsRepository)
    val settingsViewModel = SettingsViewModel(scope, channelRepository, settingsRepository)

    @Volatile private var closed = false

    fun start() {
        Log.i("App", "ASLTV Windows 1.0.8 iniciant-se (dades: ${com.xesc.asltv.desktop.data.AppPaths.dataDir})")
        // 1. Túnel WARP automàtic (si està activat) i motor a punt.
        warpTunnelManager.startIfEnabled()
        engineManager.warmUp()
        // 2. Actualització de totes les llistes en obrir l'app i cada 6 hores.
        scope.launch(Dispatchers.IO) {
            runCatching { channelRepository.refreshAll(force = true) }
            while (isActive && !closed) {
                delay(6 * 60 * 60 * 1000L)
                runCatching { channelRepository.refreshIfStale() }
            }
        }
        // 3. Reintents d'arrencada automàtica de WARP (xarxa no disponible en obrir).
        scope.launch {
            while (isActive && !closed) {
                delay(30_000)
                runCatching { warpTunnelManager.ensureStarted() }
            }
        }
    }

    /** En tancar l'aplicació: atura motor i túnel i allibera el reproductor. */
    fun shutdown() {
        if (closed) return
        closed = true
        Log.i("App", "Tancant ASLTV...")
        runCatching { playerController.release() }
        runCatching { warpTunnelManager.shutdownNow() }
        runCatching { engineManager.shutdownNow() }
        runCatching { epgRepository.close() }
        runCatching { scope.cancel() }
    }
}
