package com.xesc.asltv.desktop.engine

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.xesc.asltv.desktop.data.AppPaths
import com.xesc.asltv.desktop.process.ProcessLauncher
import com.xesc.asltv.desktop.util.Log
import com.xesc.asltv.desktop.warp.WarpTunnelManager
import com.xesc.asltv.desktop.warp.WarpTunnelState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit

enum class InternalEngineState { STOPPED, PREPARING, STARTING, RUNNING, STOPPING, ERROR }

enum class EngineControlPath { DIRECT, WARP, WARP_PENDING, EXTERNAL }

data class AceStreamEngineState(
    val internalState: InternalEngineState = InternalEngineState.STOPPED,
    val internalPort: Int? = null,
    val internalVersion: String = EngineAssets.OUTPACE_VERSION,
    val externalEngine: ExternalEngineInfo? = null,
    val externalChecked: Boolean = false,
    val externalChecking: Boolean = false,
    val message: String? = null,
    val controlPath: EngineControlPath? = null,
    val controlDetail: String? = null
)

data class AceStreamPlayback(val url: String, val isExternal: Boolean, val engineLabel: String)

/**
 * Coordinador únic del motor AceStream a Windows (equivalent a
 * AceStreamEngineManager + AceStreamEngineService d'Android).
 *
 * Ordre de preferència: motor extern a 127.0.0.1:6878 i, si no n'hi ha,
 * motor intern Outpace (outpace.exe) gestionat com a procés fill.
 */
class EngineManager(
    private val scope: CoroutineScope,
    private val warp: WarpTunnelManager,
    private val outpaceBinary: () -> File?
) {
    companion object {
        private const val TAG = "AceStreamEngine"
        private const val START_TIMEOUT_MS = 60_000L
        private const val PLAYBACK_REQUEST_GUARD_MS = 30_000L
        private const val IDLE_STOP_MS = 30 * 60_000L
    }

    private val prepareMutex = Mutex()
    private val lifecycleMutex = Mutex()
    private val logs = ArrayDeque<String>()
    private val logLock = Any()

    @Volatile private var engineProcess: Process? = null
    @Volatile private var port: Int = 0
    @Volatile private var stopping = false
    @Volatile private var appliedProxy: String? = null
    @Volatile private var proxyRestartPending = false
    @Volatile private var reconcileRequested = false
    @Volatile private var lastPlaybackRequestAt = 0L
    @Volatile private var closed = false
    @Volatile private var lastFatalLine: String? = null
    private var autoRestarted = false
    private var idleJob: Job? = null
    private var reconcileJob: Job? = null
    private var externalCheckJob: Job? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(AceStreamEngineState())
    val state: StateFlow<AceStreamEngineState> = _state.asStateFlow()

    init {
        serviceScope.launch {
            warp.state.collect {
                if (engineProcess?.isAlive == true) requestProxyReconcile()
            }
        }
    }

    private fun addLog(line: String) {
        Log.d(TAG, line)
        synchronized(logLock) {
            if (logs.size >= 400) logs.removeFirst()
            logs.addLast(line)
        }
    }

    private fun handleEngineLine(line: String) {
        addLog(line)
        val trimmed = line.trim()
        if (trimmed.contains("fatal:", ignoreCase = true) ||
            trimmed.startsWith("Error:", ignoreCase = true) ||
            trimmed.contains("os error 10048", ignoreCase = true)
        ) {
            lastFatalLine = trimmed.take(240)
        }
    }

    fun recentLogs(): String = synchronized(logLock) { logs.joinToString("\n") }
    fun clearLogs() { synchronized(logLock) { logs.clear() } }

    private fun updateInternal(state: InternalEngineState, port: Int? = null, message: String? = null) {
        _state.update {
            it.copy(
                internalState = state,
                internalPort = port,
                internalVersion = EngineAssets.OUTPACE_VERSION,
                message = message,
                controlPath = if (state == InternalEngineState.RUNNING) it.controlPath else null,
                controlDetail = if (state == InternalEngineState.RUNNING) it.controlDetail else null
            )
        }
    }

    private fun updateControl(path: EngineControlPath?, detail: String? = null) {
        _state.update { it.copy(controlPath = path, controlDetail = detail) }
    }

    private fun hasRecentPlaybackRequest(): Boolean {
        val last = lastPlaybackRequestAt
        return last != 0L && System.currentTimeMillis() - last < PLAYBACK_REQUEST_GUARD_MS
    }

    /** Escalfament en obrir l'aplicació: detecta motor extern o arrenca l'intern. */
    fun warmUp() {
        scope.launch {
            val current = _state.value
            if (current.internalState in listOf(
                    InternalEngineState.PREPARING, InternalEngineState.STARTING,
                    InternalEngineState.RUNNING, InternalEngineState.STOPPING
                )
            ) return@launch
            val external = withContext(Dispatchers.IO) {
                ExternalEngineDetector.detect(excludePort = current.internalPort)
            }
            _state.update {
                it.copy(externalEngine = external, externalChecked = true, externalChecking = false)
            }
            if (external == null) startInternal()
        }
    }

    fun refreshExternal() {
        if (_state.value.externalChecking) return
        externalCheckJob?.cancel()
        externalCheckJob = scope.launch {
            _state.update { it.copy(externalChecking = true) }
            val internalPort = _state.value.internalPort
            val external = withContext(Dispatchers.IO) { ExternalEngineDetector.detect(excludePort = internalPort) }
            _state.update {
                it.copy(externalEngine = external, externalChecked = true, externalChecking = false)
            }
        }
    }

    fun startInternal(): Boolean {
        if (closed) return false
        val current = _state.value
        if (current.externalEngine != null) {
            updateInternal(current.internalState, current.internalPort,
                "Hi ha un motor extern en marxa; no cal iniciar el motor intern.")
            return false
        }
        if (current.internalState in listOf(
                InternalEngineState.PREPARING, InternalEngineState.STARTING,
                InternalEngineState.RUNNING, InternalEngineState.STOPPING
            )
        ) return true
        _state.update { it.copy(internalState = InternalEngineState.STARTING, message = "Iniciant motor intern...") }
        serviceScope.launch { lifecycleMutex.withLock { startEngine() } }
        return true
    }

    fun stopInternal() {
        if (_state.value.internalState == InternalEngineState.STOPPED) return
        _state.update { it.copy(internalState = InternalEngineState.STOPPING, message = "Aturant motor intern...") }
        serviceScope.launch { lifecycleMutex.withLock { stopEngineProcess() } }
    }

    suspend fun prepare(contentId: String): Result<AceStreamPlayback> {
        lastPlaybackRequestAt = System.currentTimeMillis()
        return prepareMutex.withLock {
            val current = _state.value
            val external = withContext(Dispatchers.IO) {
                ExternalEngineDetector.detect(excludePort = current.internalPort)
            }
            _state.update { it.copy(externalEngine = external, externalChecked = true, externalChecking = false) }
            if (external != null) {
                addLog("AceStream: s'utilitza motor extern ${external.displayAddress} (outpace=${external.isOutpace})")
                return@withLock Result.success(externalPlayback(external, contentId))
            }
            if (current.internalState == InternalEngineState.RUNNING && current.internalPort != null) {
                return@withLock Result.success(internalPlayback(current.internalPort!!, contentId))
            }
            if (current.internalState == InternalEngineState.STOPPING) {
                withTimeoutOrNull(5_000) { _state.first { it.internalState == InternalEngineState.STOPPED } }
            }
            val started = startInternal()
            if (!started) {
                val latest = _state.value
                latest.externalEngine?.let { return@withLock Result.success(externalPlayback(it, contentId)) }
                return@withLock Result.failure(IllegalStateException(latest.message ?: "No s'ha pogut iniciar el motor AceStream"))
            }
            val ready = withTimeoutOrNull(START_TIMEOUT_MS) {
                _state.first { it.internalState == InternalEngineState.RUNNING || it.internalState == InternalEngineState.ERROR }
            } ?: _state.value
            if (ready.internalState == InternalEngineState.RUNNING && ready.internalPort != null) {
                Result.success(internalPlayback(ready.internalPort!!, contentId))
            } else {
                if (ready.internalState != InternalEngineState.ERROR) stopInternal()
                Result.failure(IllegalStateException(ready.message ?: "El motor AceStream no ha arrencat a temps"))
            }
        }
    }

    private fun internalPlayback(port: Int, contentId: String): AceStreamPlayback {
        val normalizedId = contentId.lowercase()
        return AceStreamPlayback(
            url = "${EngineHttp.baseUrl("127.0.0.1", port)}/streams/ace/cid:$normalizedId",
            isExternal = false,
            engineLabel = "Motor intern Outpace ${EngineAssets.OUTPACE_VERSION} (Windows)"
        )
    }

    private fun externalPlayback(external: ExternalEngineInfo, contentId: String): AceStreamPlayback {
        val normalizedId = contentId.lowercase()
        val base = EngineHttp.baseUrl(external.host, external.port)
        val url = if (external.isOutpace) "$base/streams/ace/cid:$normalizedId"
        else "$base/ace/getstream?id=$normalizedId"
        val label = buildString {
            append("Motor extern")
            external.version?.let { append(" v$it") }
            append(" (${external.displayAddress})")
        }
        return AceStreamPlayback(url = url, isExternal = true, engineLabel = label)
    }

    private suspend fun startEngine() {
        if (engineProcess?.isAlive == true) return
        stopping = false
        proxyRestartPending = false
        lastFatalLine = null
        updateInternal(InternalEngineState.PREPARING, null, "Preparant el motor AceStream...")
        try {
            addLog("Preparant Outpace ${EngineAssets.OUTPACE_VERSION} (Windows x64)")
            val binary = outpaceBinary() ?: throw IllegalStateException(
                "No s'ha trobat outpace.exe. Executa desktop/scripts/fetch-binaries.ps1"
            )
            if (stopping) return
            val selectedPort = EngineLauncher.findFreePort()
                ?: throw IllegalStateException("No hi ha cap port lliure per al motor AceStream")
            port = selectedPort
            val environment = EngineLauncher.environment(
                port = selectedPort,
                catalogProxy = warp.catalogProxyUrl()
            )
            appliedProxy = environment["OUTPACE_CATALOG_PROXY"]
            addLog("Outpace ${EngineAssets.OUTPACE_VERSION} x86_64: 127.0.0.1:$selectedPort, bind=${environment["OUTPACE_BIND"]}")
            addLog(
                "Perfil d'estabilitat: prebuffer=${environment["OUTPACE_PREBUFFER_MS"]} ms, " +
                "sessió=${environment["OUTPACE_SESSION_BUFFER"]}, upstreams=${environment["OUTPACE_MAX_ACTIVE_UPSTREAMS"]}, " +
                "connexions=${environment["OUTPACE_MAX_PARALLEL_CONNECT"]}, port mapping=${environment["OUTPACE_ENABLE_PORT_MAPPING"]}"
            )
            addLog(
                when {
                    appliedProxy != null -> "Control: túnel WARP selectiu (la resta de trànsit va directe)"
                    warp.state.value.state == WarpTunnelState.Starting -> "Control: directe (WARP encara s'està connectant)"
                    else -> "Control: connexió directa"
                }
            )
            updateInternal(InternalEngineState.STARTING, selectedPort, "Iniciant motor intern...")
            if (stopping) return

            val process = ProcessLauncher.start(
                command = listOf(binary.absolutePath, "serve"),
                workingDir = AppPaths.engineDataDir,
                environment = environment,
                onLine = { handleEngineLine(it) },
                onExit = { code -> serviceScope.launch { onProcessExit(code) } }
            )
            engineProcess = process
            if (stopping) {
                runCatching { process.destroy() }
                engineProcess = null
                return
            }
            if (!waitUntilHealthy(selectedPort, START_TIMEOUT_MS)) {
                if (stopping) { runCatching { process.destroy() }; engineProcess = null; return }
                val extra = lastFatalLine?.let { " ($it)" } ?: ""
                if (process.isAlive) throw IllegalStateException("El motor no ha respost a temps. Revisa la connexió o el port.$extra")
                throw IllegalStateException("El motor s'ha aturat durant l'arrencada.$extra")
            }
            if (stopping) { runCatching { process.destroy() }; engineProcess = null; return }
            autoRestarted = false
            updateControlForAppliedProxy()
            updateInternal(InternalEngineState.RUNNING, selectedPort, null)
            addLog("Motor a punt al port $selectedPort")
            startIdleMonitor(selectedPort)
            requestProxyReconcile()
        } catch (e: Exception) {
            Log.e(TAG, "No s'ha pogut iniciar el motor", e)
            appliedProxy = null
            val baseMessage = e.message ?: "No s'ha pogut iniciar el motor AceStream"
            val message = if (lastFatalLine != null && !baseMessage.contains(lastFatalLine!!)) {
                "$baseMessage (${lastFatalLine!!})"
            } else baseMessage
            fail(message)
        }
    }

    private suspend fun onProcessExit(code: Int) {
        val process = engineProcess ?: return
        if (process.isAlive) return
        engineProcess = null
        idleJob?.cancel(); idleJob = null
        if (stopping) return
        addLog("El motor ha sortit amb codi $code")
        if (!autoRestarted) {
            autoRestarted = true
            serviceScope.launch { lifecycleMutex.withLock { startEngine() } }
        } else {
            fail("El motor s'ha aturat (codi $code)")
        }
    }

    private suspend fun waitUntilHealthy(port: Int, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (stopping) return false
            val process = engineProcess
            if (process == null || !process.isAlive) return false
            val health = EngineHttp.get("127.0.0.1", port, "/healthz", 800, 1_000, 64)
            if (health?.code == 200 && health.body.trim().equals("ok", ignoreCase = true)) return true
            delay(300)
        }
        return false
    }

    private fun startIdleMonitor(port: Int) {
        idleJob?.cancel()
        idleJob = serviceScope.launch {
            var emptySince = 0L
            var lastStatsAt = 0L
            while (isActive) {
                delay(10_000)
                val process = engineProcess
                if (process == null || !process.isAlive) break
                val streams = EngineHttp.get("127.0.0.1", port, "/streams", 800, 1_500, 64 * 1024)
                if (streams?.code == 200) {
                    val noStreams = !streams.body.contains("\"id\"")
                    if (noStreams) {
                        if (emptySince == 0L) emptySince = System.currentTimeMillis()
                        if (warp.catalogProxyUrl() != appliedProxy &&
                            warp.state.value.state != WarpTunnelState.Starting
                        ) requestProxyReconcile()
                        if (System.currentTimeMillis() - emptySince >= IDLE_STOP_MS) {
                            addLog("Motor aturat per inactivitat")
                            serviceScope.launch {
                                lifecycleMutex.withLock {
                                    if (engineProcess !== process) return@withLock
                                    stopping = true
                                    stopEngineProcess()
                                }
                            }
                            break
                        }
                    } else {
                        emptySince = 0L
                        val now = System.currentTimeMillis()
                        if (now - lastStatsAt >= 30_000) {
                            lastStatsAt = now
                            logStreamStats(port, streams.body)
                        }
                    }
                }
            }
        }
    }

    private fun logStreamStats(port: Int, body: String) {
        runCatching {
            val root = JsonParser.parseString(body).asJsonObject
            val list = root.getAsJsonArray("streams") ?: return@runCatching
            for (element in list) {
                val stream = element.asJsonObject
                val network = stream.get("network")?.takeIf { !it.isJsonNull }?.asString ?: "ace"
                val fullId = stream.get("id")?.takeIf { !it.isJsonNull }?.asString ?: continue
                if (fullId.isBlank()) continue
                val shortId = fullId.takeLast(12)
                val status = EngineHttp.get("127.0.0.1", port, "/streams/$network/$fullId/status", 800, 1_500, 64 * 1024)
                val statusJson = if (status?.code == 200) runCatching { JsonParser.parseString(status.body).asJsonObject }.getOrNull() else null
                if (statusJson != null) logStreamStatus(shortId, statusJson)
                else addLog("Canal $shortId: estat no disponible; clients=${stream.get("clients")?.asInt ?: 0}")
            }
        }
    }

    private fun logStreamStatus(shortId: String, status: JsonObject) {
        fun opt(name: String): String = status.get(name)?.takeIf { !it.isJsonNull }?.asString ?: "-"
        val phase = opt("phase")
        val stalled = status.get("stalled")?.asBoolean ?: false
        val idle = status.get("idle_ms")?.takeIf { !it.isJsonNull }?.let { "${it.asLong}ms" } ?: "-"
        val peers = status.get("peers")?.asInt ?: 0
        val clients = status.get("clients")?.asInt ?: 0
        val bitrate = (status.get("bitrate")?.asLong ?: 0L) / 1000
        val recovery = status.getAsJsonObject("recovery")
        val counters = if (recovery != null) {
            "reconnects=${recovery.get("upstream_reconnects")?.asInt ?: 0} " +
            "stale=${recovery.get("stale_teardowns")?.asInt ?: 0} " +
            "gaps=${recovery.get("skipped_evicted_gaps")?.asInt ?: 0} " +
            "bad=${recovery.get("signature_rejects")?.asInt ?: 0}"
        } else "-"
        addLog("Canal $shortId: phase=$phase stalled=$stalled idle=$idle peers=$peers clients=$clients bitrate=$bitrate kbps $counters")
    }

    private fun updateControlForAppliedProxy() {
        val path = if (appliedProxy != null) EngineControlPath.WARP else EngineControlPath.DIRECT
        val detail = when {
            appliedProxy != null -> "El catàleg i les APIs surten pel túnel selectiu; el vídeo i els peers van directes."
            warp.state.value.state == WarpTunnelState.Starting -> "WARP encara s'estava connectant quan es va iniciar el motor."
            else -> "El motor no té cap proxy WARP actiu; el catàleg sortirà directe."
        }
        updateControl(path, detail)
    }

    @Synchronized
    private fun requestProxyReconcile() {
        if (closed) return
        if (reconcileJob?.isActive == true) {
            reconcileRequested = true
            return
        }
        val job = serviceScope.launch {
            do {
                reconcileRequested = false
                delay(250)
                reconcileProxy()
            } while (reconcileRequested)
        }
        reconcileJob = job
        job.invokeOnCompletion { cause ->
            val again = synchronized(this) {
                if (reconcileJob === job) reconcileJob = null
                val pending = cause == null && reconcileRequested && !closed
                reconcileRequested = false
                pending
            }
            if (again) requestProxyReconcile()
        }
    }

    private suspend fun reconcileProxy() {
        if (engineProcess?.isAlive != true) return
        val desired = warp.catalogProxyUrl()
        val warpStarting = warp.state.value.state == WarpTunnelState.Starting
        val needCheck = desired != appliedProxy && !warpStarting
        val active = if (needCheck) activeStreamStatus() else null
        val decision = EngineProxyReconciler.decide(appliedProxy, desired, warpStarting, active)
        when (decision.action) {
            EngineProxyAction.NONE -> { proxyRestartPending = false; applyControlDecision(decision) }
            EngineProxyAction.WAIT, EngineProxyAction.MARK_PENDING -> {
                val wasPending = proxyRestartPending
                proxyRestartPending = true
                applyControlDecision(decision)
                if (!wasPending) {
                    when {
                        decision.controlPath == EngineControlPath.WARP_PENDING ->
                            addLog("WARP pendent: el motor es reiniciarà quan no hi hagi cap canal actiu")
                        desired == null && appliedProxy != null ->
                            addLog("WARP aturat: el motor tornarà a connexió directa quan quedi lliure")
                    }
                }
            }
            EngineProxyAction.RESTART -> {
                applyControlDecision(decision)
                delay(3_000)
                if (engineProcess?.isAlive != true) return
                if (warp.catalogProxyUrl() != desired) { requestProxyReconcile(); return }
                val stillActive = activeStreamStatus()
                if (stillActive == null || stillActive) {
                    val pending = EngineProxyReconciler.decide(
                        appliedProxy, warp.catalogProxyUrl(),
                        warp.state.value.state == WarpTunnelState.Starting, stillActive
                    )
                    proxyRestartPending = true
                    applyControlDecision(pending)
                    return
                }
                restartEngineForProxy(desired)
            }
        }
    }

    private fun applyControlDecision(decision: EngineProxyDecision) {
        decision.controlPath?.let { updateControl(it, decision.detail) }
    }

    private suspend fun restartEngineForProxy(desired: String?) {
        lifecycleMutex.withLock {
            if (stopping) return
            if (warp.catalogProxyUrl() != desired) return
            val active = activeStreamStatus()
            if (active == null || active) {
                proxyRestartPending = true
                updateControl(
                    if (desired != null) EngineControlPath.WARP_PENDING else EngineControlPath.DIRECT,
                    "No s'ha reiniciat el motor perquè encara hi ha un canal actiu."
                )
                return
            }
            addLog("Reiniciant el motor intern per ${if (desired != null) "aplicar el túnel WARP" else "tornar a connexió directa"}...")
            updateControl(if (desired != null) EngineControlPath.WARP_PENDING else EngineControlPath.DIRECT, "Reiniciant el motor...")
            stopEngineProcess()
            if (stopping) return
            startEngine()
        }
    }

    private fun activeStreamStatus(): Boolean? {
        if (hasRecentPlaybackRequest()) return true
        return hasActiveStreams()
    }

    private fun hasActiveStreams(): Boolean? {
        val currentPort = port
        if (currentPort == 0) return null
        val streams = EngineHttp.get("127.0.0.1", currentPort, "/streams", 800, 1_500, 64 * 1024)
        if (streams?.code != 200) return null
        return streams.body.contains("\"id\"")
    }

    private suspend fun stopEngineProcess() {
        idleJob?.cancel(); idleJob = null
        proxyRestartPending = false
        appliedProxy = null
        val process = engineProcess
        engineProcess = null
        port = 0
        if (process != null) {
            runCatching { process.descendants().forEach { it.destroyForcibly() } }
            runCatching { process.destroy() }
            runCatching { if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly() }
            addLog("Motor intern aturat")
        }
        updateInternal(InternalEngineState.STOPPED, null, null)
    }

    private fun fail(message: String) {
        appliedProxy = null
        proxyRestartPending = false
        updateInternal(InternalEngineState.ERROR, port.takeIf { it > 0 }, message)
        serviceScope.launch {
            val process = engineProcess
            engineProcess = null
            idleJob?.cancel(); idleJob = null
            if (process != null) {
                runCatching { process.destroy() }
                runCatching { if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly() }
            }
        }
    }

    /** Aturada immediata en tancar l'aplicació (sense esperar l'idle monitor). */
    fun shutdownNow() {
        closed = true
        stopping = true
        idleJob?.cancel(); idleJob = null
        reconcileJob?.cancel(); reconcileJob = null
        externalCheckJob?.cancel(); externalCheckJob = null
        val process = engineProcess
        engineProcess = null
        port = 0
        if (process != null) {
            runCatching { process.descendants().forEach { it.destroyForcibly() } }
            runCatching { process.destroy() }
            runCatching { if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly() }
        }
        serviceScope.coroutineContext[Job]?.cancelChildren()
    }
}
