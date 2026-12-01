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
import org.json.JSONObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
    private var engineProcess: Process? = null
    private var idleJob: Job? = null
    private var port: Int = 0
    private var stopping = false
    private var autoRestarted = false
    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action ?: ACTION_START) {
            ACTION_STOP -> {
                stopping = true
                serviceScope.launch {
                    stopEngineProcess()
                    updateNotification("Motor aturat")
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }

            else -> {
                startForegroundWithNotification("Preparant motor AceStream...")
                serviceScope.launch { startEngine() }
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopping = true
        idleJob?.cancel()
        idleJob = null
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
            AceStreamEngineManager.addLog(
                if (environment.containsKey("OUTPACE_CATALOG_PROXY")) {
                    "Control: túnel WARP selectiu (la resta de trànsit va directe)"
                } else {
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

            AceStreamEngineManager.updateInternal(
                InternalEngineState.RUNNING,
                selectedPort,
                null
            )
            updateNotification("Motor en marxa a 127.0.0.1:$selectedPort")
            AceStreamEngineManager.addLog("Motor a punt al port $selectedPort")
            startIdleMonitor(selectedPort)
        } catch (e: Exception) {
            Log.e(TAG, "No s'ha pogut iniciar el motor", e)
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
            serviceScope.launch { startEngine() }
        } else {
            fail("El motor s'ha aturat (codi $code)")
        }
    }

    private suspend fun waitUntilHealthy(port: Int, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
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
                        if (System.currentTimeMillis() - emptySince >= IDLE_STOP_MS) {
                            AceStreamEngineManager.addLog("Motor aturat per inactivitat")
                            stopping = true
                            stopEngineProcess()
                            updateNotification("Motor aturat")
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf()
                            break
                        }
                    } else {
                        emptySince = 0L
                        acquireRuntimeLocks()
                        val now = System.currentTimeMillis()
                        if (now - lastStatsAt >= 30_000) {
                            lastStatsAt = now
                            logStreamStats(streams.body)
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
     */
    private fun logStreamStats(body: String) {
        runCatching {
            val list = JSONObject(body).optJSONArray("streams") ?: return@runCatching
            for (i in 0 until list.length()) {
                val stream = list.optJSONObject(i) ?: continue
                val id = stream.optString("id").takeLast(12).ifEmpty { "?" }
                val phase = stream.optString("phase", "?")
                val stalled = stream.optBoolean("stalled", false)
                val idle = stream.opt("idle_ms")
                val peers = stream.optInt("peers", 0)
                val bitrate = stream.optLong("bitrate", 0L) / 1000
                val recovery = stream.optJSONObject("recovery")
                val counters = recovery?.let {
                    "reconnects=${it.optInt("upstream_reconnects")} " +
                            "stale=${it.optInt("stale_teardowns")} " +
                            "gaps=${it.optInt("skipped_evicted_gaps")} " +
                            "bad=${it.optInt("signature_rejects")}"
                } ?: "-"
                val lag = stream.optJSONObject("lag")
                val lagInfo = lag?.let {
                    "lag=${it.opt("head_pieces")}p/${it.opt("head_ms")}ms"
                } ?: "lag=-"
                AceStreamEngineManager.addLog(
                    "Canal $id: phase=$phase stalled=$stalled idle=${idle}ms " +
                            "peers=$peers bitrate=${bitrate} kbps $lagInfo $counters"
                )
            }
        }.onFailure {
            Log.w(TAG, "No s'han pogut llegir les estadístiques del motor", it)
        }
    }

    private suspend fun stopEngineProcess() {
        idleJob?.cancel()
        idleJob = null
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
