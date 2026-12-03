package com.xesc.asltv.acestream

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import com.xesc.asltv.MainActivity
import com.xesc.asltv.R
import com.xesc.asltv.warp.WarpTunnelManager
import com.xesc.asltv.warp.WarpTunnelState
import org.json.JSONObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Servei en primer pla que executa el motor Outpace inclòs a l'APK.
 *
 * El motor escolta només a 127.0.0.1. El servei és l'únic amo del procés:
 * l'atura en sortir o després d'un temps sense cap stream actiu.
 */
class AceStreamEngineService : Service() {

    companion object {
        const val ACTION_START = "com.xesc.asltv.acestream.START"
        const val ACTION_STOP = "com.xesc.asltv.acestream.STOP"

        private const val TAG = "AceStreamService"
        private const val CHANNEL_ID = "acestream_engine"
        private const val NOTIFICATION_ID = 4201
        private const val START_TIMEOUT_MS = 60_000L
        // Manté el motor calent entre canals. AceServe també queda en marxa; si
        // s'atura als 5 min, el següent canal torna a fer catalog + DHT des de zero.
        private const val IDLE_STOP_MS = 30 * 60_000L
        private const val LOCK_TAG = "ASLTV:AceStreamEngine"
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleMutex = Mutex()
    @Volatile private var engineProcess: Process? = null
    private var idleJob: Job? = null
    private var reconcileJob: Job? = null
    @Volatile private var port: Int = 0
    @Volatile private var stopping = false
    @Volatile private var appliedProxy: String? = null
    @Volatile private var proxyRestartPending = false
    @Volatile private var reconcileRequested = false
    private var autoRestarted = false
    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        // Cada canvi de WARP pot requerir reiniciar el motor, perquè el
        // proxy es fixa a l'entorn del procés quan arrenca.
        serviceScope.launch {
            WarpTunnelManager.state.collect {
                if (engineProcess?.isAlive == true) requestProxyReconcile()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action ?: ACTION_START) {
            ACTION_STOP -> {
                stopping = true
                serviceScope.launch {
                    lifecycleMutex.withLock {
                        stopEngineProcess()
                        updateNotification("Motor aturat")
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }

            else -> {
                startForegroundWithNotification("Preparant motor AceStream...")
                serviceScope.launch {
                    lifecycleMutex.withLock { startEngine() }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopping = true
        idleJob?.cancel()
        idleJob = null
        reconcileJob?.cancel()
        reconcileJob = null
        appliedProxy = null
        proxyRestartPending = false
        engineProcess?.let { process ->
            runCatching { process.destroy() }
            runCatching {
                if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
            }
        }
        engineProcess = null
        releaseRuntimeLocks()
        if (AceStreamEngineManager.state.value.internalState != InternalEngineState.ERROR) {
            AceStreamEngineManager.updateInternal(InternalEngineState.STOPPED, null, null)
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun startEngine() {
        if (engineProcess?.isAlive == true) return

        stopping = false
        proxyRestartPending = false
        // Mentre el motor baixa dades P2P, la TV no ha de poder adormir la CPU
        // ni posar el Wi-Fi en mode d'estalvi: això provoca talls de diversos
        // segons que semblen problemes del canal.
        acquireRuntimeLocks()
        AceStreamEngineManager.updateInternal(
            InternalEngineState.PREPARING,
            null,
            "Preparant el motor AceStream..."
        )
        updateNotification("Preparant motor AceStream...")

        try {
            val abi = EngineAssets.selectAbi()
                ?: throw IllegalStateException("Aquesta CPU no té cap motor AceStream compatible")

            AceStreamEngineManager.addLog("Preparant Outpace ${EngineAssets.OUTPACE_VERSION} (${abi.name})")
            val binary = EngineAssets.ensureBinary(this, abi)
            if (stopping) return
            val dataDir = File(filesDir, "acestream/data").apply { mkdirs() }
            // A filesDir i no a cacheDir: així Android no esborra la memòria de
            // peers calents sota pressió d'emmagatzematge i els canals arrenquen
            // més de pressa després de reiniciar l'app.
            val engineCacheDir = File(filesDir, "acestream/cache").apply { mkdirs() }
            val selectedPort = EngineLauncher.findFreePort()
                ?: throw IllegalStateException("No hi ha cap port lliure per al motor AceStream")

            port = selectedPort
            val command = EngineLauncher.command(binary, abi)
            val environment = EngineLauncher.environment(selectedPort, dataDir, engineCacheDir)
            appliedProxy = environment["OUTPACE_CATALOG_PROXY"]
            AceStreamEngineManager.addLog(
                "Outpace ${EngineAssets.OUTPACE_VERSION} ${abi.name}: " +
                        "127.0.0.1:$selectedPort, bind=${environment["OUTPACE_BIND"]}"
            )
            AceStreamEngineManager.addLog(
                "Perfil d'estabilitat: prebuffer=${environment["OUTPACE_PREBUFFER_MS"]} ms, " +
                        "sessió=${environment["OUTPACE_SESSION_BUFFER"]}, " +
                        "upstreams=${environment["OUTPACE_MAX_ACTIVE_UPSTREAMS"]}, " +
                        "connexions=${environment["OUTPACE_MAX_PARALLEL_CONNECT"]}, " +
                        "port mapping=${environment["OUTPACE_ENABLE_PORT_MAPPING"]}"
            )
            val warpStarting = WarpTunnelManager.state.value.state == WarpTunnelState.Starting
            AceStreamEngineManager.addLog(
                when {
                    appliedProxy != null ->
                        "Control: túnel WARP selectiu (la resta de trànsit va directe)"
                    warpStarting ->
                        "Control: directe (WARP encara s'està connectant)"
                    else ->
                        "Control: connexió directa"
                }
            )

            AceStreamEngineManager.updateInternal(
                InternalEngineState.STARTING,
                selectedPort,
                "Iniciant motor intern..."
            )
            updateNotification("Iniciant motor a 127.0.0.1:$selectedPort...")

            if (stopping) return

            val process = ProcessBuilder(command)
                .redirectErrorStream(true)
                .directory(dataDir)
                .apply { environment().putAll(environment) }
                .start()

            engineProcess = process
            pumpLogs(process)
            watchExit(process)

            if (stopping) {
                runCatching { process.destroy() }
                engineProcess = null
                return
            }

            if (!waitUntilHealthy(selectedPort, START_TIMEOUT_MS)) {
                if (stopping) {
                    runCatching { process.destroy() }
                    engineProcess = null
                    return
                }
                if (process.isAlive) {
                    throw IllegalStateException(
                        "El motor no ha respost a temps. Revisa la connexió o el port."
                    )
                }
                throw IllegalStateException("El motor s'ha aturat durant l'arrencada")
            }

            if (stopping) {
                runCatching { process.destroy() }
                engineProcess = null
                return
            }

            // El control s'ha de fixar abans de publicar RUNNING perquè la
            // interfície no vegi mai un motor en marxa sense camí de control.
            updateControlForAppliedProxy()
            AceStreamEngineManager.updateInternal(
                InternalEngineState.RUNNING,
                selectedPort,
                null
            )
            updateNotification("Motor en marxa a 127.0.0.1:$selectedPort")
            AceStreamEngineManager.addLog("Motor a punt al port $selectedPort")
            startIdleMonitor(selectedPort)
            // Si WARP ha canviat mentre el motor arrencava, aplica-ho ara.
            requestProxyReconcile()
        } catch (e: Exception) {
            Log.e(TAG, "No s'ha pogut iniciar el motor", e)
            appliedProxy = null
            fail(e.message ?: "No s'ha pogut iniciar el motor AceStream")
        }
    }

    private fun pumpLogs(process: Process) {
        Thread({
            try {
                process.inputStream.bufferedReader().forEachLine { line ->
                    AceStreamEngineManager.addLog(line)
                }
            } catch (_: Exception) {
                // El flux es tanca quan el procés acaba.
            }
        }, "asltv-outpace-log").start()
    }

    private fun watchExit(process: Process) {
        Thread({
            val code = try {
                process.waitFor()
            } catch (_: InterruptedException) {
                -1
            }
            serviceScope.launch { onProcessExit(process, code) }
        }, "asltv-outpace-wait").start()
    }

    private fun onProcessExit(process: Process, code: Int) {
        if (process !== engineProcess) return
        engineProcess = null
        idleJob?.cancel()
        idleJob = null
        if (stopping) return

        AceStreamEngineManager.addLog("El motor ha sortit amb codi $code")
        if (!autoRestarted) {
            autoRestarted = true
            updateNotification("Reiniciant motor...")
            serviceScope.launch {
                lifecycleMutex.withLock { startEngine() }
            }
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

            val health = EngineHttp.get(
                host = "127.0.0.1",
                port = port,
                path = "/healthz",
                connectTimeoutMs = 800,
                readTimeoutMs = 1_000,
                maxBytes = 64
            )
            if (health?.code == 200 && health.body.trim().equals("ok", ignoreCase = true)) {
                return true
            }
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
                // Cada 10 s: així el wake lock es torna a agafar de seguida que
                // comença un canal, sense esperar mig minut.
                delay(10_000)
                val process = engineProcess
                if (process == null || !process.isAlive) break

                val streams = EngineHttp.get(
                    host = "127.0.0.1",
                    port = port,
                    path = "/streams",
                    connectTimeoutMs = 800,
                    readTimeoutMs = 1_500,
                    maxBytes = 64 * 1024
                )
                if (streams?.code == 200) {
                    val noStreams = !streams.body.contains("\"id\"")
                    if (noStreams) {
                        // Sense cap canal no cal mantenir CPU i Wi-Fi desperts.
                        releaseRuntimeLocks()
                        if (emptySince == 0L) emptySince = System.currentTimeMillis()
                        // WARP pot haver canviat mentre el motor era en marxa.
                        // Aprofitem el moment de repòs per aplicar el proxy nou.
                        if (WarpTunnelManager.catalogProxyUrl() != appliedProxy &&
                            WarpTunnelManager.state.value.state != WarpTunnelState.Starting
                        ) {
                            requestProxyReconcile()
                        }
                        if (System.currentTimeMillis() - emptySince >= IDLE_STOP_MS) {
                            AceStreamEngineManager.addLog("Motor aturat per inactivitat")
                            serviceScope.launch {
                                lifecycleMutex.withLock {
                                    // Si mentrestant s'ha reiniciat per WARP,
                                    // aquest procés ja no és el vigent.
                                    if (engineProcess !== process) return@withLock
                                    stopping = true
                                    stopEngineProcess()
                                    updateNotification("Motor aturat")
                                    stopForeground(STOP_FOREGROUND_REMOVE)
                                    stopSelf()
                                }
                            }
                            break
                        }
                    } else {
                        emptySince = 0L
                        acquireRuntimeLocks()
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

    /**
     * Deixa una línia compacta a Configuració > Motor AceStream cada 30 s.
     * Si el canal es talla, `stalled`, `idle_ms` i els comptadors de
     * recuperació diuen si el problema és del motor o del reproductor.
     *
     * `/streams` només retorna network/id/clients/metadata. Les dades de
     * reproducció són a `/streams/{network}/{id}/status`; per això cal
     * consultar el status de cada canal abans de registrar-lo.
     */
    private fun logStreamStats(port: Int, body: String) {
        runCatching {
            val list = JSONObject(body).optJSONArray("streams") ?: return@runCatching
            for (i in 0 until list.length()) {
                val stream = list.optJSONObject(i) ?: continue
                val network = stream.optString("network", "ace")
                val fullId = stream.optString("id")
                if (fullId.isBlank()) continue
                val shortId = fullId.takeLast(12)

                val status = EngineHttp.get(
                    host = "127.0.0.1",
                    port = port,
                    path = "/streams/$network/$fullId/status",
                    connectTimeoutMs = 800,
                    readTimeoutMs = 1_500,
                    maxBytes = 64 * 1024
                )
                val statusJson = if (status?.code == 200) {
                    runCatching { JSONObject(status.body) }.getOrNull()
                } else {
                    null
                }

                if (statusJson != null) {
                    logStreamStatus(shortId, statusJson)
                } else {
                    val clients = stream.optInt("clients", 0)
                    val code = status?.code?.let { " (HTTP $it)" }.orEmpty()
                    AceStreamEngineManager.addLog(
                        "Canal $shortId: estat no disponible$code; clients=$clients"
                    )
                }
            }
        }.onFailure {
            Log.w(TAG, "No s'han pogut llegir les estadístiques del motor", it)
        }
    }

    private fun logStreamStatus(shortId: String, status: JSONObject) {
        val phase = status.optString("phase", "?")
        val stalled = status.optBoolean("stalled", false)
        val idleValue = status.opt("idle_ms")
        val idle = if (idleValue == null || idleValue == JSONObject.NULL) {
            "-"
        } else {
            "${idleValue}ms"
        }
        val peers = status.optInt("peers", 0)
        val clients = status.optInt("clients", 0)
        val bitrate = status.optLong("bitrate", 0L) / 1000
        val recovery = status.optJSONObject("recovery")
        val counters = recovery?.let {
            "reconnects=${it.optInt("upstream_reconnects")} " +
                    "stale=${it.optInt("stale_teardowns")} " +
                    "gaps=${it.optInt("skipped_evicted_gaps")} " +
                    "bad=${it.optInt("signature_rejects")}"
        } ?: "-"
        val lag = status.optJSONObject("lag")
        val lagInfo = lag?.let {
            val piecesValue = it.opt("head_pieces")
            val pieces = if (piecesValue == null || piecesValue == JSONObject.NULL) {
                "-"
            } else {
                piecesValue.toString()
            }
            val headMsValue = it.opt("head_ms")
            val headMs = if (headMsValue == null || headMsValue == JSONObject.NULL) {
                "-"
            } else {
                "${headMsValue}ms"
            }
            "lag=${pieces}p/${headMs}"
        } ?: "lag=-"
        AceStreamEngineManager.addLog(
            "Canal $shortId: phase=$phase stalled=$stalled idle=$idle " +
                    "peers=$peers clients=$clients bitrate=${bitrate} kbps $lagInfo $counters"
        )
    }

    private fun updateControlForAppliedProxy() {
        val warpState = WarpTunnelManager.state.value.state
        val path = if (appliedProxy != null) {
            EngineControlPath.WARP
        } else {
            EngineControlPath.DIRECT
        }
        val detail = when {
            appliedProxy != null ->
                "El catàleg i les APIs surten pel túnel selectiu; el vídeo i els peers van directes."
            warpState == WarpTunnelState.Starting ->
                "WARP encara s'estava connectant quan es va iniciar el motor."
            else ->
                "El motor no té cap proxy WARP actiu; el catàleg sortirà directe."
        }
        AceStreamEngineManager.updateControl(path, detail)
    }

    @Synchronized
    private fun requestProxyReconcile() {
        if (reconcileJob?.isActive == true) {
            // Pot haver arribat un estat nou de WARP mentre la comprovació
            // anterior encara estava en curs. Torna-la a fer en acabar.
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
                val pending = cause == null && reconcileRequested
                reconcileRequested = false
                pending
            }
            if (again) requestProxyReconcile()
        }
    }

    /**
     * Compara el proxy que té el procés amb el WARP actual. Si són diferents
     * i no hi ha cap canal actiu, reinicia el motor perquè agafi l'entorn nou.
     * Si hi ha un canal, no el toca: queda pendent fins que quedi lliure.
     */
    private suspend fun reconcileProxy() {
        if (engineProcess?.isAlive != true) return

        val desired = WarpTunnelManager.catalogProxyUrl()
        val warpStarting = WarpTunnelManager.state.value.state == WarpTunnelState.Starting
        val needCheck = desired != appliedProxy && !warpStarting
        val active = if (needCheck) activeStreamStatus() else null
        val decision = EngineProxyReconciler.decide(
            appliedProxy = appliedProxy,
            desiredProxy = desired,
            warpStarting = warpStarting,
            activeStreams = active
        )

        when (decision.action) {
            EngineProxyAction.NONE -> {
                proxyRestartPending = false
                applyControlDecision(decision)
            }

            EngineProxyAction.WAIT,
            EngineProxyAction.MARK_PENDING -> {
                val wasPending = proxyRestartPending
                proxyRestartPending = true
                applyControlDecision(decision)
                if (!wasPending) {
                    when {
                        decision.controlPath == EngineControlPath.WARP_PENDING ->
                            AceStreamEngineManager.addLog(
                                "WARP pendent: el motor es reiniciarà quan no hi hagi cap canal actiu"
                            )
                        desired == null && appliedProxy != null ->
                            AceStreamEngineManager.addLog(
                                "WARP aturat: el motor tornarà a connexió directa quan quedi lliure"
                            )
                    }
                }
            }

            EngineProxyAction.RESTART -> {
                applyControlDecision(decision)
                // Deixa marge per si l'usuari acaba d'obrir un canal.
                delay(3_000)
                if (engineProcess?.isAlive != true) return
                if (WarpTunnelManager.catalogProxyUrl() != desired) {
                    requestProxyReconcile()
                    return
                }
                val stillActive = activeStreamStatus()
                if (stillActive == null || stillActive) {
                    val pending = EngineProxyReconciler.decide(
                        appliedProxy = appliedProxy,
                        desiredProxy = WarpTunnelManager.catalogProxyUrl(),
                        warpStarting = WarpTunnelManager.state.value.state == WarpTunnelState.Starting,
                        activeStreams = stillActive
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
        val path = decision.controlPath ?: return
        AceStreamEngineManager.updateControl(path, decision.detail)
    }

    private suspend fun restartEngineForProxy(desired: String?) {
        lifecycleMutex.withLock {
            if (stopping) return
            if (WarpTunnelManager.catalogProxyUrl() != desired) return

            // Última comprovació abans de tocar el procés.
            val active = activeStreamStatus()
            if (active == null || active) {
                proxyRestartPending = true
                AceStreamEngineManager.updateControl(
                    if (desired != null) {
                        EngineControlPath.WARP_PENDING
                    } else {
                        EngineControlPath.DIRECT
                    },
                    "No s'ha reiniciat el motor perquè encara hi ha un canal actiu."
                )
                return
            }

            val target = if (desired != null) {
                "aplicar el túnel WARP"
            } else {
                "tornar a connexió directa"
            }
            AceStreamEngineManager.addLog("Reiniciant el motor intern per $target...")
            updateNotification("Reiniciant motor...")
            AceStreamEngineManager.updateControl(
                if (desired != null) {
                    EngineControlPath.WARP_PENDING
                } else {
                    EngineControlPath.DIRECT
                },
                "Reiniciant el motor..."
            )

            stopEngineProcess()
            if (stopping) return
            startEngine()
        }
    }

    /**
     * `true` si hi ha un canal actiu, `false` si es pot reiniciar amb
     * seguretat i `null` si no s'ha pogut comprovar. També protegeix el
     * moment entre `prepare()` i l'obertura real del stream per ExoPlayer.
     */
    private fun activeStreamStatus(): Boolean? {
        if (AceStreamEngineManager.hasRecentPlaybackRequest()) return true
        return hasActiveStreams()
    }

    private fun hasActiveStreams(): Boolean? {
        val currentPort = port
        if (currentPort == 0) return null
        val streams = EngineHttp.get(
            host = "127.0.0.1",
            port = currentPort,
            path = "/streams",
            connectTimeoutMs = 800,
            readTimeoutMs = 1_500,
            maxBytes = 64 * 1024
        )
        if (streams?.code != 200) return null
        return streams.body.contains("\"id\"")
    }

    private suspend fun stopEngineProcess() {
        idleJob?.cancel()
        idleJob = null
        proxyRestartPending = false
        appliedProxy = null
        val process = engineProcess
        engineProcess = null
        port = 0
        if (process != null) {
            runCatching { process.destroy() }
            runCatching {
                if (!process.waitFor(2, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                }
            }
            AceStreamEngineManager.addLog("Motor intern aturat")
        }
        releaseRuntimeLocks()
        AceStreamEngineManager.updateInternal(InternalEngineState.STOPPED, null, null)
    }

    private fun fail(message: String) {
        appliedProxy = null
        proxyRestartPending = false
        AceStreamEngineManager.updateInternal(
            InternalEngineState.ERROR,
            port.takeIf { it > 0 },
            message
        )
        updateNotification("Error: $message")
        serviceScope.launch {
            val process = engineProcess
            engineProcess = null
            idleJob?.cancel()
            idleJob = null
            runCatching { process?.destroy() }
            runCatching {
                if (process != null && !process.waitFor(2, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                }
            }
            releaseRuntimeLocks()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireRuntimeLocks() {
        if (cpuWakeLock?.isHeld != true) {
            runCatching {
                val manager = getSystemService(PowerManager::class.java) ?: return@runCatching
                val lock = cpuWakeLock ?: manager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    LOCK_TAG
                ).apply {
                    setReferenceCounted(false)
                }.also { cpuWakeLock = it }
                if (!lock.isHeld) lock.acquire()
            }.onFailure {
                Log.w(TAG, "No s'ha pogut mantenir la CPU desperta", it)
            }
        }

        if (wifiLock?.isHeld != true) {
            runCatching {
                val manager = applicationContext.getSystemService(WifiManager::class.java)
                    ?: return@runCatching
                val lock = wifiLock ?: manager.createWifiLock(
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF,
                    LOCK_TAG
                ).apply {
                    setReferenceCounted(false)
                }.also { wifiLock = it }
                if (!lock.isHeld) lock.acquire()
            }.onFailure {
                Log.w(TAG, "No s'ha pogut mantenir el Wi-Fi actiu", it)
            }
        }
    }

    private fun releaseRuntimeLocks() {
        runCatching { cpuWakeLock?.takeIf { it.isHeld }?.release() }
        cpuWakeLock = null
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        wifiLock = null
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Motor AceStream",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Manté el motor AceStream intern en marxa"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun startForegroundWithNotification(text: String) {
        val notification = buildNotification(text)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            flags
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, AceStreamEngineService::class.java).setAction(ACTION_STOP),
            flags
        )

        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("ASLTV - Motor AceStream")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(
                Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(
                        this,
                        R.drawable.ic_launcher_foreground
                    ),
                    "Aturar",
                    stopIntent
                ).build()
            )
            .build()
    }
}
