package com.xesc.asltv.warp

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit

/**
 * Estat i cicle de vida del túnel WARP selectiu.
 *
 * No és una `VpnService`: wireproxy escolta un SOCKS5 local i Outpace només hi
 * envia el control seleccionat (catàleg, APIs, registre i descriptors). Els
 * peers, els trackers i el vídeo continuen sortint directes per la xarxa de
 * l'usuari.
 */
object WarpTunnelManager {

    const val PROXY_HOST = "127.0.0.1"

    data class UiState(
        val state: WarpTunnelState = WarpTunnelState.Disabled,
        val message: String? = null,
        val externalVpn: Boolean = false,
        val autoStart: Boolean = true,
        val latencyMs: Long? = null,
        val proxyPort: Int? = null,
        val feed: WarpFeedStatus = WarpFeedStatus()
    )

    private const val TAG = "WarpTunnel"
    private const val MAX_LOG_LINES = 500
    private const val START_TIMEOUT_MS = 35_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val logs = ArrayDeque<String>()
    private val logLock = Any()

    private var appContext: Context? = null
    private var repository: WarpRepository? = null
    private var feedRepository: WarpFeedRepository? = null
    @Volatile private var feedJob: kotlinx.coroutines.Job? = null
    @Volatile private var process: Process? = null
    @Volatile private var proxyUrl: String? = null
    @Volatile private var stopping = false
    @Volatile private var autoStartAttempted = false

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    fun initialize(context: Context) {
        val app = context.applicationContext
        appContext = app
        val repo = WarpRepository(app)
        repository = repo
        feedRepository = WarpFeedRepository(app)
        _state.update {
            it.copy(
                autoStart = repo.autoStart(),
                feed = WarpFeedStatus(rules = WarpRoutes.bundled(app).size)
            )
        }
    }

    /**
     * Arrencada automàtica en obrir l'app. Només s'intenta una vegada per
     * procés: si l'usuari atura el túnel, una recreació de l'Activity no el
     * torna a engegar.
     */
    fun startIfEnabled() {
        val repo = repository ?: return
        if (autoStartAttempted) return
        autoStartAttempted = true
        if (!repo.autoStart()) return
        start()
    }

    fun start() {
        scope.launch {
            mutex.withLock { startInternal() }
        }
    }

    fun stop() {
        scope.launch {
            mutex.withLock { stopInternal(WarpTunnelState.Disabled) }
        }
    }

    /**
     * Només decideix si el túnel s'iniciarà sol la propera vegada que s'obri
     * l'app. No arrenca ni atura el túnel de la sessió actual.
     */
    fun setAutoStart(autoStart: Boolean) {
        val repo = repository ?: return
        repo.setAutoStart(autoStart)
        _state.update { it.copy(autoStart = autoStart) }
    }

    fun refreshFeed() {
        scope.launch { refreshFeedOnce(force = true) }
    }

    fun controlRoutesPath(): String? =
        if (_state.value.state == WarpTunnelState.Running) {
            feedRepository?.controlRoutesFile()?.absolutePath
        } else {
            null
        }

    fun restart() {
        scope.launch {
            mutex.withLock {
                stopInternal(WarpTunnelState.Starting)
                startInternal()
            }
        }
    }

    fun check() {
        scope.launch {
            mutex.withLock {
                val context = appContext ?: return@withLock
                val external = hasExternalVpn(context)
                if (external) {
                    stopInternal(WarpTunnelState.ExternalVpn)
                    return@withLock
                }
                val repo = repository ?: return@withLock
                if (_state.value.state != WarpTunnelState.Running) {
                    _state.update { it.copy(externalVpn = false) }
                    return@withLock
                }
                val (user, pass) = repo.credentials()
                val port = _state.value.proxyPort ?: return@withLock
                val result = WarpSocks5.probe(
                    proxyPort = port,
                    user = user,
                    password = pass
                )
                addLog("Comprovació: ${result.message} (${result.latencyMs} ms)")
                _state.update {
                    it.copy(
                        externalVpn = false,
                        latencyMs = if (result.ok) result.latencyMs else it.latencyMs,
                        message = if (result.ok) null else result.message
                    )
                }
            }
        }
    }

    fun refresh() {
        val context = appContext ?: return
        val external = hasExternalVpn(context)
        if (external && process?.isAlive == true) {
            scope.launch {
                mutex.withLock {
                    if (hasExternalVpn(context)) {
                        stopInternal(WarpTunnelState.ExternalVpn)
                    }
                }
            }
            return
        }
        _state.update { current ->
            if (external) {
                current.copy(state = WarpTunnelState.ExternalVpn, externalVpn = true)
            } else {
                current.copy(
                    externalVpn = false,
                    state = if (current.state == WarpTunnelState.ExternalVpn) {
                        WarpTunnelState.Disabled
                    } else {
                        current.state
                    }
                )
            }
        }
    }

    fun catalogProxyUrl(): String? {
        val current = _state.value.state
        return if (current == WarpTunnelState.Running) proxyUrl else null
    }

    fun recentLogs(): String = synchronized(logLock) { logs.joinToString("\n") }

    fun clearLogs() {
        synchronized(logLock) { logs.clear() }
    }

    fun renewKeys() {
        scope.launch {
            mutex.withLock {
                stopInternal(WarpTunnelState.Starting)
                addLog("Renovant les claus WARP...")
                try {
                    repository?.renew()
                    addLog("Claus renovades. Reiniciant el túnel...")
                } catch (e: Exception) {
                    addLog("No s'han pogut renovar les claus: ${e.message}")
                    _state.update {
                        it.copy(state = WarpTunnelState.Error(e.message ?: "Error WARP"))
                    }
                    return@withLock
                }
                startInternal()
            }
        }
    }

    private suspend fun startInternal() {
        val context = appContext ?: return
        val repo = repository ?: return
        if (process?.isAlive == true) return
        if (hasExternalVpn(context)) {
            addLog("VPN externa detectada; no s'inicia el túnel intern.")
            _state.update {
                it.copy(state = WarpTunnelState.ExternalVpn, externalVpn = true)
            }
            return
        }

        stopping = false
        _state.update { it.copy(state = WarpTunnelState.Starting, message = "Preparant WARP...") }
        try {
            addLog("Registrant o recuperant el compte WARP...")
            val config = repo.ensureConfig()
            val feedRepo = feedRepository ?: WarpFeedRepository(context).also {
                feedRepository = it
            }
            feedRepo.writeCachedRoutes()
            addLog("Regles de control base: ${WarpRoutes.bundled(context).size}")
            val (user, pass) = repo.credentials()
            val port = findFreePort(repo.proxyPort())
            repo.setProxyPort(port)
            val warpDir = File(context.filesDir, "warp").apply { mkdirs() }
            val configFile = File(warpDir, "wireproxy.conf")
            configFile.writeText(buildConfig(config, user, pass, port))

            val abi = WarpAssets.selectAbi()
                ?: throw IllegalStateException("Aquesta CPU no té cap wireproxy compatible")
            val binary = WarpAssets.ensureBinary(context, abi)
            addLog("Iniciant wireproxy ${WarpAssets.WIREPROXY_VERSION} (${abi.name})...")
            val command = command(binary, abi, configFile)
            val started = ProcessBuilder(command)
                .redirectErrorStream(true)
                .directory(warpDir)
                .start()
            process = started
            pumpLogs(started)
            watchExit(started)

            var lastError = "El túnel no ha respost"
            val deadline = System.currentTimeMillis() + START_TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                if (!started.isAlive) {
                    throw IllegalStateException("wireproxy s'ha aturat: $lastError")
                }
                val probe = WarpSocks5.probe(
                    proxyPort = port,
                    user = user,
                    password = pass,
                    timeoutMs = 5_000
                )
                if (probe.ok) {
                    proxyUrl = "socks5://$user:$pass@$PROXY_HOST:$port"
                    _state.update {
                        it.copy(
                            state = WarpTunnelState.Running,
                            message = null,
                            externalVpn = false,
                            latencyMs = probe.latencyMs,
                            proxyPort = port
                        )
                    }
                    addLog("Túnel operatiu (${probe.latencyMs} ms)")
                    startFeedRefresh()
                    return
                }
                lastError = probe.message
                Thread.sleep(700)
            }
            throw IllegalStateException("Temps d'espera esgotat: $lastError")
        } catch (e: Exception) {
            addLog("Error del túnel: ${e.message}")
            stopProcess()
            runCatching { feedRepository?.clearControlRoutes() }
            _state.update {
                it.copy(
                    state = WarpTunnelState.Error(e.message ?: "No s'ha pogut iniciar WARP"),
                    message = e.message,
                    proxyPort = null,
                    latencyMs = null
                )
            }
        }
    }

    private suspend fun stopInternal(next: WarpTunnelState) {
        stopping = true
        feedJob?.cancel()
        feedJob = null
        stopProcess()
        proxyUrl = null
        runCatching { feedRepository?.clearControlRoutes() }
        _state.update {
            it.copy(
                state = next,
                message = null,
                proxyPort = null,
                latencyMs = null
            )
        }
    }

    private fun stopProcess() {
        val current = process
        process = null
        if (current != null) {
            runCatching { current.destroy() }
            runCatching {
                if (!current.waitFor(2, TimeUnit.SECONDS)) current.destroyForcibly()
            }
        }
    }

    private fun pumpLogs(process: Process) {
        Thread({
            try {
                process.inputStream.bufferedReader().forEachLine { line ->
                    addLog(line)
                    Log.d(TAG, line)
                }
            } catch (_: Exception) {
                // El flux es tanca quan el procés acaba.
            }
        }, "asltv-wireproxy-log").start()
    }

    private fun watchExit(process: Process) {
        Thread({
            val code = runCatching { process.waitFor() }.getOrDefault(-1)
            if (this@WarpTunnelManager.process === process && !this@WarpTunnelManager.stopping) {
                addLog("wireproxy ha sortit amb codi $code")
                proxyUrl = null
                feedJob?.cancel()
                feedJob = null
                scope.launch { feedRepository?.clearControlRoutes() }
                _state.update {
                    it.copy(
                        state = WarpTunnelState.Error("wireproxy ha sortit (codi $code)"),
                        proxyPort = null
                    )
                }
            }
        }, "asltv-wireproxy-wait").start()
    }

    private fun startFeedRefresh() {
        feedJob?.cancel()
        feedJob = scope.launch {
            refreshFeedOnce(force = false)
            while (isActive) {
                kotlinx.coroutines.delay(10 * 60_000L)
                refreshFeedOnce(force = false)
            }
        }
    }

    private suspend fun refreshFeedOnce(force: Boolean) {
        val feed = feedRepository ?: return
        val status = feed.refresh(force)
        if (_state.value.state != WarpTunnelState.Running) {
            // El túnel no està actiu: actualitzem la cache, però no permetem
            // que un motor que ja té el proxy instal·lat hi enviï res.
            feed.clearControlRoutes()
        }
        _state.update { it.copy(feed = status) }
        addLog(
            "Feed: ${status.rules} regles" +
                (status.message?.let { " · $it" } ?: "")
        )
    }

    private fun buildConfig(
        config: WarpConfig,
        user: String,
        password: String,
        port: Int
    ): String {
        val address = buildString {
            append(config.clientIpv4.trim().substringBefore('/'))
            append("/32")
            config.clientIpv6?.takeIf { it.isNotBlank() }?.let {
                append(", ")
                append(it.trim().substringBefore('/'))
                append("/128")
            }
        }
        val endpoint = if (config.endpointHost.contains(':')) {
            "[${config.endpointHost}]:${config.endpointPort}"
        } else {
            "${config.endpointHost}:${config.endpointPort}"
        }
        return buildString {
            appendLine("[Interface]")
            appendLine("Address = $address")
            appendLine("PrivateKey = ${config.privateKey}")
            appendLine("DNS = 1.1.1.1")
            appendLine("MTU = ${config.mtu}")
            appendLine()
            appendLine("[Peer]")
            appendLine("PublicKey = ${config.peerPublicKey}")
            appendLine("Endpoint = $endpoint")
            appendLine("AllowedIPs = 0.0.0.0/0, ::/0")
            appendLine("PersistentKeepalive = 25")
            appendLine()
            appendLine("[Socks5]")
            appendLine("BindAddress = $PROXY_HOST:$port")
            appendLine("Username = $user")
            appendLine("Password = $password")
            appendLine("LogDomains = true")
        }
    }

    private fun command(binary: File, abi: WarpAssets.WarpAbi, config: File): List<String> {
        val args = listOf(binary.absolutePath, "-c", config.absolutePath)
        return if (Build.VERSION.SDK_INT >= 29) {
            val loader = if (abi.is64Bit) "/system/bin/linker64" else "/system/bin/linker"
            listOf(loader) + args
        } else {
            args
        }
    }

    private fun findFreePort(preferred: Int = 0): Int {
        if (preferred in 1024..65535) {
            try {
                java.net.ServerSocket(preferred, 1, java.net.InetAddress.getByName(PROXY_HOST)).use { socket ->
                    return socket.localPort
                }
            } catch (_: Exception) {
                // El port preferit ja no és lliure; prova'n un d'efímer.
            }
        }
        java.net.ServerSocket(0, 1, java.net.InetAddress.getByName(PROXY_HOST)).use { socket ->
            return socket.localPort
        }
    }

    private fun hasExternalVpn(context: Context): Boolean = runCatching {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        manager.allNetworks.any { network ->
            manager.getNetworkCapabilities(network)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
    }.getOrDefault(false)

    private fun addLog(line: String) {
        Log.d(TAG, line)
        synchronized(logLock) {
            if (logs.size >= MAX_LOG_LINES) logs.removeFirst()
            logs.addLast(line)
        }
    }
}
