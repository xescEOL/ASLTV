package com.xesc.asltv.desktop.warp

import com.xesc.asltv.desktop.data.AppPaths
import com.xesc.asltv.desktop.data.Network
import com.xesc.asltv.desktop.util.Log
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers.IO
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit

/**
 * Estat i cicle de vida del túnel WARP selectiu a Windows.
 * Mateixa lògica que WarpTunnelManager d'Android: wireproxy.exe escolta un SOCKS5
 * local i Outpace hi envia tot el control; la resta de trànsit va directe.
 */
class WarpTunnelManager(
    private val scope: CoroutineScope,
    private val repository: WarpRepository,
    private val wireproxyBinary: () -> File?
) {
    data class UiState(
        val state: WarpTunnelState = WarpTunnelState.Disabled,
        val message: String? = null,
        val autoStart: Boolean = true,
        val latencyMs: Long? = null,
        val proxyPort: Int? = null
    )

    companion object {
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
    }

    private val mutex = Mutex()
    private val logs = ArrayDeque<String>()
    private val logLock = Any()

    @Volatile private var process: Process? = null
    @Volatile private var proxyUrl: String? = null
    @Volatile private var stopping = false
    @Volatile private var autoStartAttempted = false
    @Volatile private var autoStartAtLaunch = repository.autoStart()
    @Volatile private var manualStop = false
    @Volatile private var sessionStartRequested = false
    @Volatile private var startInFlight = false
    @Volatile private var lastEnsureAttemptMs = 0L
    private var supervisorJob: Job? = null
    @Volatile private var startAttemptAtMs = 0L
    @Volatile private var consecutiveHealthFailures = 0
    @Volatile private var retryAttempt = 0
    @Volatile private var nextRetryAtMs = 0L
    @Volatile private var closed = false

    private val _state = MutableStateFlow(UiState(autoStart = repository.autoStart()))
    val state: StateFlow<UiState> = _state.asStateFlow()

    private fun now() = System.currentTimeMillis()

    fun startIfEnabled() {
        ensureSupervisor()
        if (autoStartAttempted) return
        autoStartAttempted = true
        autoStartAtLaunch = repository.autoStart()
        _state.update { it.copy(autoStart = autoStartAtLaunch) }
        if (!autoStartAtLaunch) return
        start()
    }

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
        lastEnsureAttemptMs = now()
        scope.launch {
            mutex.withLock {
                try { startInternal() } finally { startInFlight = false }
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
        scope.launch { mutex.withLock { stopInternal(WarpTunnelState.Disabled) } }
    }

    fun setAutoStart(autoStart: Boolean) {
        repository.setAutoStart(autoStart)
        _state.update { it.copy(autoStart = autoStart) }
    }

    fun restart() {
        scope.launch { mutex.withLock { stopInternal(WarpTunnelState.Starting); startInternal() } }
    }

    fun check() {
        scope.launch {
            mutex.withLock {
                if (_state.value.state != WarpTunnelState.Running) return@withLock
                val (user, pass) = repository.credentials()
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
                        latencyMs = if (result.ok) result.latencyMs else it.latencyMs,
                        message = if (result.ok) null else result.message
                    )
                }
            }
        }
    }

    fun catalogProxyUrl(): String? = if (_state.value.state == WarpTunnelState.Running) proxyUrl else null

    fun recentLogs(): String = synchronized(logLock) { logs.joinToString("\n") }
    fun clearLogs() { synchronized(logLock) { logs.clear() } }

    fun renewKeys() {
        scope.launch {
            mutex.withLock {
                stopInternal(WarpTunnelState.Starting)
                addLog("Renovant les claus WARP...")
                try {
                    withContext(IO) { repository.renew() }
                    addLog("Claus renovades. Reiniciant el túnel...")
                } catch (e: Exception) {
                    addLog("No s'han pogut renovar les claus: ${e.message}")
                    _state.update { it.copy(state = WarpTunnelState.Error(e.message ?: "Error WARP")) }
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
                runCatching { superviseOnce() }.onFailure { addLog("Supervisor WARP: ${it.message}") }
            }
        }
    }

    private suspend fun superviseOnce() {
        if (manualStop) return
        if (!autoStartAtLaunch && !sessionStartRequested) return
        val t = now()
        when (_state.value.state) {
            WarpTunnelState.Running -> checkHealth()
            WarpTunnelState.Starting -> {
                val startedAt = startAttemptAtMs
                if (startInFlight && startedAt > 0L && t - startedAt >= START_STUCK_MS) {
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
                if (t < nextRetryAtMs) return
                addLog("Reintentant WARP (intent ${retryAttempt + 1})...")
                start()
            }
            else -> Unit
        }
    }

    private suspend fun checkHealth() {
        val port = _state.value.proxyPort
        if (port == null) {
            restartFromSupervisor("el túnel no té port de proxy")
            return
        }
        val (user, pass) = repository.credentials()
        val result = probeTunnel(port, user, pass)
        if (result.ok) {
            consecutiveHealthFailures = 0
            retryAttempt = 0
            nextRetryAtMs = 0L
            _state.update { it.copy(latencyMs = result.latencyMs, message = null) }
            return
        }
        consecutiveHealthFailures += 1
        addLog("Comprovació WARP fallida (${consecutiveHealthFailures}/$HEALTH_FAILURES_BEFORE_RESTART): ${result.message}")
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

    private suspend fun probeTunnel(proxyPort: Int, user: String, password: String): WarpSocks5.Result {
        val cloudflare = WarpSocks5.probe("cloudflare.com", 443, proxyPort, user, password, PROBE_TIMEOUT_MS)
        if (cloudflare.ok) return cloudflare
        return WarpSocks5.probe("api.acestream.me", 80, proxyPort, user, password, PROBE_FALLBACK_TIMEOUT_MS)
    }

    private suspend fun startInternal() {
        if (closed) return
        if (process?.isAlive == true) return
        stopping = false
        startAttemptAtMs = now()
        _state.update { it.copy(state = WarpTunnelState.Starting, message = "Preparant WARP...") }
        try {
            addLog("Registrant o recuperant el compte WARP...")
            val config = withContext(IO) { repository.ensureConfig() }
            val (user, pass) = repository.credentials()
            val port = findFreePort(repository.proxyPort())
            repository.setProxyPort(port)
            val configFile = File(AppPaths.warpDir, "wireproxy.conf")

            val binary = wireproxyBinary()
                ?: throw IllegalStateException(
                    "No s'ha trobat wireproxy.exe. Executa desktop/scripts/fetch-binaries.ps1"
                )
            val candidates = WarpEndpointSelector.candidates(
                lastGood = repository.lastGoodEndpoint(),
                configured = WarpEndpoint(config.endpointHost, config.endpointPort)
            )
            addLog("Iniciant wireproxy ${com.xesc.asltv.desktop.engine.EngineAssets.WIREPROXY_VERSION} (Windows x64)...")

            var lastError = "El túnel no ha respost"
            val deadline = now() + START_TIMEOUT_MS
            for ((index, endpoint) in candidates.withIndex()) {
                if (stopping) { addLog("Arrencada de WARP aturada"); return }
                if (now() >= deadline) break
                if (index > 0) addLog("Provant endpoint alternatiu ${endpoint.host}:${endpoint.port}...")
                else addLog("Endpoint WARP: ${endpoint.host}:${endpoint.port}")

                configFile.writeText(buildConfig(config, user, pass, port, endpoint), Charsets.UTF_8)
                val started = com.xesc.asltv.desktop.process.ProcessLauncher.start(
                    command = listOf(binary.absolutePath, "-c", configFile.absolutePath),
                    workingDir = AppPaths.warpDir,
                    onLine = { addLog(it) },
                    onExit = { }
                )
                process = started
                watchExit(started)
                if (stopping) { stopProcess(); addLog("Arrencada de WARP aturada"); return }

                if (!waitForProxySocket(port, 3_000)) {
                    lastError = if (started.isAlive) "el proxy local no ha escoltat" else "wireproxy s'ha aturat"
                    addLog("Endpoint ${endpoint.host}:${endpoint.port} descartat: $lastError")
                    stopProcess()
                    continue
                }
                val probe = probeTunnel(port, user, pass)
                if (probe.ok) {
                    proxyUrl = "socks5://$user:$pass@${WarpRepository.PROXY_HOST}:$port"
                    startAttemptAtMs = 0L
                    consecutiveHealthFailures = 0
                    retryAttempt = 0
                    nextRetryAtMs = 0L
                    _state.update {
                        it.copy(state = WarpTunnelState.Running, message = null, latencyMs = probe.latencyMs, proxyPort = port)
                    }
                    repository.setLastGoodEndpoint(endpoint)
                    addLog("Túnel operatiu (${probe.latencyMs} ms) endpoint ${endpoint.host}:${endpoint.port}")
                    return
                }
                lastError = probe.message
                addLog("Endpoint ${endpoint.host}:${endpoint.port} descartat: $lastError")
                stopProcess()
            }
            repository.clearLastGoodEndpoint()
            throw IllegalStateException("Temps d'espera esgotat: $lastError")
        } catch (e: Exception) {
            addLog("Error del túnel: ${e.message}")
            stopProcess()
            startAttemptAtMs = 0L
            if (!manualStop) {
                retryAttempt += 1
                nextRetryAtMs = now() + retryDelayMs(retryAttempt)
            }
            _state.update {
                it.copy(state = WarpTunnelState.Error(e.message ?: "No s'ha pogut iniciar WARP"),
                    message = e.message, proxyPort = null, latencyMs = null)
            }
        }
    }

    private fun watchExit(proc: Process) {
        Thread({
            val code = runCatching { proc.waitFor() }.getOrDefault(-1)
            if (process === proc && !stopping) {
                addLog("wireproxy ha sortit amb codi $code")
                proxyUrl = null
                _state.update {
                    it.copy(state = WarpTunnelState.Error("wireproxy ha sortit (codi $code)"), proxyPort = null)
                }
            }
        }, "asltv-wireproxy-wait").apply { isDaemon = true }.start()
    }

    private suspend fun stopInternal(next: WarpTunnelState) {
        stopping = true
        stopProcess()
        startAttemptAtMs = 0L
        proxyUrl = null
        _state.update { it.copy(state = next, message = null, proxyPort = null, latencyMs = null) }
    }

    private fun stopProcess() {
        val current = process
        process = null
        if (current != null) {
            runCatching { current.descendants().forEach { it.destroyForcibly() } }
            runCatching { current.destroy() }
            runCatching { if (!current.waitFor(2, TimeUnit.SECONDS)) current.destroyForcibly() }
        }
    }

    private fun waitForProxySocket(port: Int, timeoutMs: Long): Boolean {
        val deadline = now() + timeoutMs
        val address = InetSocketAddress(InetAddress.getByName(WarpRepository.PROXY_HOST), port)
        while (now() < deadline) {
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

    private fun buildConfig(config: WarpConfig, user: String, password: String, port: Int, endpoint: WarpEndpoint): String {
        val address = buildString {
            append(config.clientIpv4.trim().substringBefore('/'))
            append("/32")
            config.clientIpv6?.takeIf { it.isNotBlank() }?.let {
                append(", ")
                append(it.trim().substringBefore('/'))
                append("/128")
            }
        }
        val endpointText = if (endpoint.host.contains(':')) "[${endpoint.host}]:${endpoint.port}" else "${endpoint.host}:${endpoint.port}"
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
            appendLine("BindAddress = ${WarpRepository.PROXY_HOST}:$port")
            appendLine("Username = $user")
            appendLine("Password = $password")
            appendLine("LogDomains = true")
        }
    }

    private fun findFreePort(preferred: Int = 0): Int {
        if (preferred in 1024..65535) {
            try {
                ServerSocket(preferred, 1, InetAddress.getByName(WarpRepository.PROXY_HOST)).use { return it.localPort }
            } catch (_: Exception) { }
        }
        ServerSocket(0, 1, InetAddress.getByName(WarpRepository.PROXY_HOST)).use { return it.localPort }
    }

    private fun addLog(line: String) {
        Log.d(TAG, line)
        synchronized(logLock) {
            if (logs.size >= MAX_LOG_LINES) logs.removeFirst()
            logs.addLast(line)
        }
    }

    /** Aturada immediata en tancar l'aplicació. */
    fun shutdownNow() {
        closed = true
        manualStop = true
        supervisorJob?.cancel()
        stopProcess()
        proxyUrl = null
        _state.update { it.copy(state = WarpTunnelState.Disabled, proxyPort = null) }
    }
}
