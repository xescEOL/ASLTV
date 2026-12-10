package com.xesc.asltv.warp

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit

/**
 * Estat i cicle de vida del túnel WARP selectiu.
 *
 * No és una `VpnService`: wireproxy escolta un SOCKS5 local i Outpace hi
 * envia tot el control (catàleg, APIs, registre i descriptors). Els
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
        val proxyPort: Int? = null
    )

    private const val TAG = "WarpTunnel"
    private const val MAX_LOG_LINES = 500
    private const val START_TIMEOUT_MS = 45_000L
    private const val SUPERVISOR_INTERVAL_MS = 20_000L
    private const val START_STUCK_MS = 90_000L
    private const val HEALTH_FAILURES_BEFORE_RESTART = 2
    private const val RETRY_BASE_MS = 5_000L
    private const val RETRY_MAX_MS = 60_000L
    private const val PROBE_TIMEOUT_MS = 4_000
    private const val PROBE_FALLBACK_TIMEOUT_MS = 3_000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val logs = ArrayDeque<String>()
    private val logLock = Any()

    private var appContext: Context? = null
    private var repository: WarpRepository? = null
    @Volatile private var process: Process? = null
    @Volatile private var proxyUrl: String? = null
    @Volatile private var stopping = false
    @Volatile private var autoStartAttempted = false
    @Volatile private var autoStartAtLaunch = false
    @Volatile private var manualStop = false
    @Volatile private var sessionStartRequested = false
    @Volatile private var startInFlight = false
    @Volatile private var lastEnsureAttemptMs = 0L
    private var supervisorJob: Job? = null
    @Volatile private var startAttemptAtMs = 0L
    @Volatile private var consecutiveHealthFailures = 0
    @Volatile private var retryAttempt = 0
    @Volatile private var nextRetryAtMs = 0L

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    fun initialize(context: Context) {
        val app = context.applicationContext
        appContext = app
        val repo = WarpRepository(app)
        repository = repo
        autoStartAtLaunch = repo.autoStart()
        _state.update { it.copy(autoStart = repo.autoStart()) }
    }

    /**
     * Arrencada automàtica en obrir l'app. Es decideix una vegada per procés;
     * si falla per xarxa, [ensureStarted] pot reintentar-ho mentre l'usuari és
     * a la llista de canals.
     */
    fun startIfEnabled() {
        val repo = repository ?: return
        ensureSupervisor()
        if (autoStartAttempted) return
        autoStartAttempted = true
        autoStartAtLaunch = repo.autoStart()
        if (!autoStartAtLaunch) return
        start()
    }

    /**
     * Reintenta l'arrencada automàtica si el túnel no està operatiu i no ha
     * estat aturat manualment per l'usuari. S'ha de cridar periòdicament
     * mentre la pantalla de canals és visible: cobreix els arrencades en què
     * Android encara no té xarxa i la primera connexió fa time-out.
     */
    fun ensureStarted() {
        if (manualStop) return
        if (!autoStartAtLaunch && !sessionStartRequested) return
        ensureSupervisor()
    }

    fun start() {
        ensureSupervisor()
        if (startInFlight) return
        startInFlight = true
        manualStop = false
        sessionStartRequested = true
        consecutiveHealthFailures = 0
        lastEnsureAttemptMs = SystemClock.elapsedRealtime()
        scope.launch {
            mutex.withLock {
                try {
                    startInternal()
                } finally {
                    startInFlight = false
                }
            }
        }
    }

    fun stop() {
        manualStop = true
        sessionStartRequested = false
        consecutiveHealthFailures = 0
        retryAttempt = 0
        nextRetryAtMs = 0L
        startAttemptAtMs = 0L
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
                val result = probeTunnel(port, user, pass)
                addLog("Comprovació: ${result.message} (${result.latencyMs} ms)")
                if (result.ok) {
                    consecutiveHealthFailures = 0
                    retryAttempt = 0
                    nextRetryAtMs = 0L
                }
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

    @Synchronized
    private fun ensureSupervisor() {
        if (supervisorJob?.isActive == true) return
        supervisorJob = scope.launch {
            while (isActive) {
                delay(SUPERVISOR_INTERVAL_MS)
                runCatching { superviseOnce() }
                    .onFailure { addLog("Supervisor WARP: ${it.message}") }
            }
        }
    }

    private suspend fun superviseOnce() {
        val context = appContext ?: return
        if (manualStop) return

        if (hasExternalVpn(context)) {
            if (_state.value.state != WarpTunnelState.ExternalVpn) {
                mutex.withLock {
                    if (hasExternalVpn(context)) {
                        addLog("VPN externa detectada; aturant el túnel intern.")
                        stopInternal(WarpTunnelState.ExternalVpn)
                    }
                }
            }
            return
        }

        if (_state.value.state == WarpTunnelState.ExternalVpn) {
            retryAttempt = 0
            nextRetryAtMs = 0L
            _state.update { it.copy(state = WarpTunnelState.Disabled, externalVpn = false) }
        }

        if (!autoStartAtLaunch && !sessionStartRequested) return

        val now = SystemClock.elapsedRealtime()
        when (_state.value.state) {
            WarpTunnelState.Running -> checkHealth()

            WarpTunnelState.Starting -> {
                val startedAt = startAttemptAtMs
                if (startInFlight && startedAt > 0L && now - startedAt >= START_STUCK_MS) {
                    addLog("WARP encallat en Starting; forçant reinici...")
                    stopProcess()
                    startAttemptAtMs = 0L
                    _state.update {
                        it.copy(
                            state = WarpTunnelState.Error("WARP encallat en l'arrencada"),
                            message = "WARP encallat en l'arrencada",
                            proxyPort = null,
                            latencyMs = null
                        )
                    }
                }
            }

            is WarpTunnelState.Error, WarpTunnelState.Disabled -> {
                if (startInFlight) return
                if (now < nextRetryAtMs) return
                addLog("Reintentant WARP (intent ${retryAttempt + 1})...")
                start()
            }

            else -> Unit
        }
    }

    private suspend fun checkHealth() {
        val repo = repository ?: return
        val port = _state.value.proxyPort
        if (port == null) {
            restartFromSupervisor("el túnel no té port de proxy")
            return
        }
        val (user, pass) = repo.credentials()
        val result = probeTunnel(port, user, pass)

        if (result.ok) {
            consecutiveHealthFailures = 0
            retryAttempt = 0
            nextRetryAtMs = 0L
            _state.update {
                it.copy(
                    latencyMs = result.latencyMs,
                    message = null,
                    externalVpn = false
                )
            }
            return
        }

        consecutiveHealthFailures += 1
        addLog(
            "Comprovació WARP fallida " +
                    "(${consecutiveHealthFailures}/${HEALTH_FAILURES_BEFORE_RESTART}): ${result.message}"
        )
        if (consecutiveHealthFailures >= HEALTH_FAILURES_BEFORE_RESTART) {
            restartFromSupervisor("el túnel no respon")
        } else {
            _state.update { it.copy(message = "Comprovació fallida; reintent...") }
        }
    }

    private suspend fun restartFromSupervisor(reason: String) {
        if (manualStop) return
        addLog("Reiniciant WARP: $reason")
        mutex.withLock {
            if (manualStop) return@withLock
            stopInternal(WarpTunnelState.Starting)
            startInternal()
        }
    }

    private fun retryDelayMs(attempt: Int): Long {
        val exponent = (attempt - 1).coerceIn(0, 5)
        return (RETRY_BASE_MS shl exponent).coerceAtMost(RETRY_MAX_MS)
    }

    private suspend fun probeTunnel(
        proxyPort: Int,
        user: String,
        password: String
    ): WarpSocks5.Result {
        val cloudflare = WarpSocks5.probe(
            targetHost = "cloudflare.com",
            targetPort = 443,
            proxyPort = proxyPort,
            user = user,
            password = password,
            timeoutMs = PROBE_TIMEOUT_MS
        )
        if (cloudflare.ok) return cloudflare

        return WarpSocks5.probe(
            targetHost = "api.acestream.me",
            targetPort = 80,
            proxyPort = proxyPort,
            user = user,
            password = password,
            timeoutMs = PROBE_FALLBACK_TIMEOUT_MS
        )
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
        startAttemptAtMs = SystemClock.elapsedRealtime()
        _state.update { it.copy(state = WarpTunnelState.Starting, message = "Preparant WARP...") }
        try {
            addLog("Registrant o recuperant el compte WARP...")
            val config = repo.ensureConfig()
            val (user, pass) = repo.credentials()
            val port = findFreePort(repo.proxyPort())
            repo.setProxyPort(port)
            val warpDir = File(context.filesDir, "warp").apply { mkdirs() }
            val configFile = File(warpDir, "wireproxy.conf")

            val abi = WarpAssets.selectAbi()
                ?: throw IllegalStateException("Aquesta CPU no té cap wireproxy compatible")
            val binary = WarpAssets.ensureBinary(context, abi)
            val command = command(binary, abi, configFile)
            val candidates = WarpEndpointSelector.candidates(
                lastGood = repo.lastGoodEndpoint(),
                configured = WarpEndpoint(config.endpointHost, config.endpointPort)
            )
            addLog("Iniciant wireproxy ${WarpAssets.WIREPROXY_VERSION} (${abi.name})...")

            var lastError = "El túnel no ha respost"
            val deadline = System.currentTimeMillis() + START_TIMEOUT_MS
            for ((index, endpoint) in candidates.withIndex()) {
                if (stopping) {
                    addLog("Arrencada de WARP aturada")
                    return
                }
                if (System.currentTimeMillis() >= deadline) break

                if (index > 0) {
                    addLog("Provant endpoint alternatiu ${endpoint.host}:${endpoint.port}...")
                } else {
                    addLog("Endpoint WARP: ${endpoint.host}:${endpoint.port}")
                }

                configFile.writeText(buildConfig(config, user, pass, port, endpoint))
                val started = ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .directory(warpDir)
                    .start()
                process = started
                pumpLogs(started)
                watchExit(started)

                if (stopping) {
                    stopProcess()
                    addLog("Arrencada de WARP aturada")
                    return
                }

                if (!waitForProxySocket(port, 3_000)) {
                    lastError = if (started.isAlive) {
                        "el proxy local no ha escoltat"
                    } else {
                        "wireproxy s'ha aturat"
                    }
                    addLog("Endpoint ${endpoint.host}:${endpoint.port} descartat: $lastError")
                    stopProcess()
                    continue
                }

                val probe = probeTunnel(port, user, pass)
                if (probe.ok) {
                    proxyUrl = "socks5://$user:$pass@$PROXY_HOST:$port"
                    startAttemptAtMs = 0L
                    consecutiveHealthFailures = 0
                    retryAttempt = 0
                    nextRetryAtMs = 0L
                    _state.update {
                        it.copy(
                            state = WarpTunnelState.Running,
                            message = null,
                            externalVpn = false,
                            latencyMs = probe.latencyMs,
                            proxyPort = port
                        )
                    }
                    repo.setLastGoodEndpoint(endpoint)
                    addLog(
                        "Túnel operatiu (${probe.latencyMs} ms) endpoint " +
                                "${endpoint.host}:${endpoint.port}"
                    )
                    return
                }

                lastError = probe.message
                addLog("Endpoint ${endpoint.host}:${endpoint.port} descartat: $lastError")
                stopProcess()
            }

            repo.clearLastGoodEndpoint()
            throw IllegalStateException("Temps d'espera esgotat: $lastError")
        } catch (e: Exception) {
            addLog("Error del túnel: ${e.message}")
            stopProcess()
            startAttemptAtMs = 0L
            if (!manualStop) {
                retryAttempt += 1
                nextRetryAtMs = SystemClock.elapsedRealtime() + retryDelayMs(retryAttempt)
            }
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
        stopProcess()
        startAttemptAtMs = 0L
        proxyUrl = null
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

    private fun waitForProxySocket(port: Int, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        val address = InetSocketAddress(InetAddress.getByName(PROXY_HOST), port)
        while (System.currentTimeMillis() < deadline) {
            if (stopping) return false
            val current = process
            if (current == null || !current.isAlive) return false
            try {
                Socket().use { socket ->
                    socket.connect(address, 300)
                    return true
                }
            } catch (_: Exception) {
                Thread.sleep(100)
            }
        }
        return false
    }

    private fun watchExit(process: Process) {
        Thread({
            val code = runCatching { process.waitFor() }.getOrDefault(-1)
            if (this@WarpTunnelManager.process === process && !this@WarpTunnelManager.stopping) {
                addLog("wireproxy ha sortit amb codi $code")
                proxyUrl = null
                _state.update {
                    it.copy(
                        state = WarpTunnelState.Error("wireproxy ha sortit (codi $code)"),
                        proxyPort = null
                    )
                }
            }
        }, "asltv-wireproxy-wait").start()
    }

    private fun buildConfig(
        config: WarpConfig,
        user: String,
        password: String,
        port: Int,
        endpoint: WarpEndpoint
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
        val endpointText = if (endpoint.host.contains(':')) {
            "[${endpoint.host}]:${endpoint.port}"
        } else {
            "${endpoint.host}:${endpoint.port}"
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
            appendLine("Endpoint = $endpointText")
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
