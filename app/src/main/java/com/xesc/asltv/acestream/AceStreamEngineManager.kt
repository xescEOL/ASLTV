package com.xesc.asltv.acestream

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class InternalEngineState {
    STOPPED,
    PREPARING,
    STARTING,
    RUNNING,
    STOPPING,
    ERROR
}

/**
 * Camí real que està fent servir el procés del motor intern.
 *
 * No es dedueix de l'estat de WARP: el motor fixa el proxy en el moment
 * d'arrencar, i pot quedar-se directe encara que WARP ja estigui operatiu.
 */
enum class EngineControlPath {
    DIRECT,
    WARP,
    WARP_PENDING,
    EXTERNAL
}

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

data class AceStreamPlayback(
    val url: String,
    val isExternal: Boolean,
    val engineLabel: String
)

/**
 * Coordinador únic del motor AceStream.
 *
 * Ordre de preferència:
 * 1. Un motor extern que ja estigui en marxa (AceServe, AceStream, Outpace...).
 * 2. El motor intern inclòs a ASLTV.
 *
 * El motor extern no s'atura mai des d'aquí.
 */
object AceStreamEngineManager {

    private const val TAG = "AceStreamEngine"
    private const val START_TIMEOUT_MS = 90_000L
    // Evita reiniciar el motor just després que l'usuari hagi demanat un
    // canal però abans que ExoPlayer hagi obert el stream.
    private const val PLAYBACK_REQUEST_GUARD_MS = 30_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prepareMutex = Mutex()
    private var externalCheckJob: Job? = null
    private val logs = ArrayDeque<String>()
    @Volatile private var lastPlaybackRequestAt = 0L

    private val _state = MutableStateFlow(AceStreamEngineState())
    val state: StateFlow<AceStreamEngineState> = _state.asStateFlow()

    fun updateInternal(
        state: InternalEngineState,
        port: Int? = null,
        message: String? = null
    ) {
        _state.update {
            it.copy(
                internalState = state,
                internalPort = port,
                internalVersion = EngineAssets.OUTPACE_VERSION,
                message = message,
                controlPath = if (state == InternalEngineState.RUNNING) {
                    it.controlPath
                } else {
                    null
                },
                controlDetail = if (state == InternalEngineState.RUNNING) {
                    it.controlDetail
                } else {
                    null
                }
            )
        }
    }

    /**
     * Actualitza el camí de control real del motor intern. El servei el crida
     * després d'arrencar el procés i quan canvia el proxy de WARP.
     */
    fun updateControl(path: EngineControlPath?, detail: String? = null) {
        _state.update { it.copy(controlPath = path, controlDetail = detail) }
    }

    /**
     * Indica si fa poc que s'ha demanat obrir un canal. El servei ho fa
     * servir per no reiniciar el motor mentre el reproductor encara s'està
     * connectant.
     */
    internal fun hasRecentPlaybackRequest(): Boolean {
        val last = lastPlaybackRequestAt
        return last != 0L && SystemClock.elapsedRealtime() - last < PLAYBACK_REQUEST_GUARD_MS
    }

    fun addLog(line: String) {
        synchronized(logs) {
            if (logs.size >= 200) logs.removeFirst()
            logs.addLast(line)
        }
        Log.d(TAG, line)
    }

    fun recentLogs(): String = synchronized(logs) { logs.joinToString("\n") }

    /**
     * Escalfament en obrir l'aplicació: mira si hi ha un motor extern i, si
     * no n'hi ha, arrenca l'intern per tenir-lo a punt abans que l'usuari
     * triï un canal.
     */
    fun warmUp(context: Context) {
        scope.launch {
            val current = _state.value
            if (current.internalState in listOf(
                    InternalEngineState.PREPARING,
                    InternalEngineState.STARTING,
                    InternalEngineState.RUNNING,
                    InternalEngineState.STOPPING
                )
            ) {
                return@launch
            }

            val external = ExternalEngineDetector.detect(excludePort = current.internalPort)
            _state.update {
                it.copy(
                    externalEngine = external,
                    externalChecked = true,
                    externalChecking = false
                )
            }
            if (external == null) {
                startInternal(context)
            }
        }
    }

    /**
     * Comprova l'estat del motor extern sense arrencar ni aturar res.
     */
    fun refresh() {
        if (_state.value.externalChecking) return
        externalCheckJob?.cancel()
        externalCheckJob = scope.launch {
            _state.update { it.copy(externalChecking = true) }
            val internalPort = _state.value.internalPort
            val external = ExternalEngineDetector.detect(excludePort = internalPort)
            _state.update {
                it.copy(
                    externalEngine = external,
                    externalChecked = true,
                    externalChecking = false
                )
            }
        }
    }

    /**
     * Arrenca manualment el motor intern. Retorna false si hi ha un motor
     * extern en marxa o si ja s'està arrencant.
     */
    fun startInternal(context: Context): Boolean {
        val current = _state.value
        if (current.externalEngine != null) {
            updateInternal(
                current.internalState,
                current.internalPort,
                "Hi ha un motor extern en marxa; no cal iniciar el motor intern."
            )
            return false
        }
        if (current.internalState in listOf(
                InternalEngineState.PREPARING,
                InternalEngineState.STARTING,
                InternalEngineState.RUNNING,
                InternalEngineState.STOPPING
            )
        ) {
            return true
        }

        _state.update {
            it.copy(
                internalState = InternalEngineState.STARTING,
                message = "Iniciant motor intern..."
            )
        }
        return try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, AceStreamEngineService::class.java)
                    .setAction(AceStreamEngineService.ACTION_START)
            )
            true
        } catch (e: Exception) {
            updateInternal(
                InternalEngineState.ERROR,
                null,
                e.message ?: "No s'ha pogut iniciar el servei del motor"
            )
            false
        }
    }

    fun stopInternal(context: Context) {
        val current = _state.value
        if (current.internalState == InternalEngineState.STOPPED) return
        _state.update {
            it.copy(
                internalState = InternalEngineState.STOPPING,
                message = "Aturant motor intern..."
            )
        }
        try {
            context.startService(
                Intent(context, AceStreamEngineService::class.java)
                    .setAction(AceStreamEngineService.ACTION_STOP)
            )
        } catch (e: Exception) {
            Log.w(TAG, "No s'ha pogut aturar el servei", e)
            updateInternal(InternalEngineState.STOPPED, null, null)
        }
    }

    /**
     * Prepara el motor que s'ha d'utilitzar per a un contingut.
     * Primer mira si hi ha un motor extern; si no n'hi ha, arrenca l'intern.
     */
    suspend fun prepare(context: Context, contentId: String): Result<AceStreamPlayback> {
        lastPlaybackRequestAt = SystemClock.elapsedRealtime()
        return prepareMutex.withLock {
            val current = _state.value

            val external = withContext(Dispatchers.IO) {
                ExternalEngineDetector.detect(excludePort = current.internalPort)
            }
            _state.update {
                it.copy(
                    externalEngine = external,
                    externalChecked = true,
                    externalChecking = false
                )
            }
            if (external != null) {
                Log.i(
                    TAG,
                    "AceStream: s'utilitza motor extern ${external.displayAddress} " +
                            "(outpace=${external.isOutpace})"
                )
                return@withLock Result.success(externalPlayback(external, contentId))
            }

            if (current.internalState == InternalEngineState.RUNNING &&
                current.internalPort != null
            ) {
                Log.i(TAG, "AceStream: s'utilitza motor intern al port ${current.internalPort}")
                return@withLock Result.success(internalPlayback(current.internalPort, contentId))
            }

            if (current.internalState == InternalEngineState.STOPPING) {
                withTimeoutOrNull(5_000) {
                    _state.first { it.internalState == InternalEngineState.STOPPED }
                }
            }

            val started = startInternal(context)
            if (!started) {
                val latest = _state.value
                latest.externalEngine?.let {
                    return@withLock Result.success(externalPlayback(it, contentId))
                }
                return@withLock Result.failure(
                    IllegalStateException(
                        latest.message ?: "No s'ha pogut iniciar el motor AceStream"
                    )
                )
            }

            val ready = withTimeoutOrNull(START_TIMEOUT_MS) {
                _state.first {
                    it.internalState == InternalEngineState.RUNNING ||
                            it.internalState == InternalEngineState.ERROR
                }
            } ?: _state.value

            if (ready.internalState == InternalEngineState.RUNNING &&
                ready.internalPort != null
            ) {
                Log.i(TAG, "AceStream: motor intern a punt al port ${ready.internalPort}")
                Result.success(internalPlayback(ready.internalPort, contentId))
            } else {
                if (ready.internalState != InternalEngineState.ERROR) {
                    stopInternal(context)
                }
                Result.failure(
                    IllegalStateException(
                        ready.message ?: "El motor AceStream no ha arrencat a temps"
                    )
                )
            }
        }
    }

    private fun internalPlayback(port: Int, contentId: String): AceStreamPlayback {
        val normalizedId = contentId.lowercase()
        return AceStreamPlayback(
            url = "${EngineHttp.baseUrl("127.0.0.1", port)}/streams/ace/cid:$normalizedId",
            isExternal = false,
            engineLabel = "Motor intern Outpace ${EngineAssets.OUTPACE_VERSION}"
        )
    }

    private fun externalPlayback(
        external: ExternalEngineInfo,
        contentId: String
    ): AceStreamPlayback {
        val normalizedId = contentId.lowercase()
        val base = EngineHttp.baseUrl(external.host, external.port)
        val url = if (external.isOutpace) {
            "$base/streams/ace/cid:$normalizedId"
        } else {
            "$base/ace/getstream?id=$normalizedId"
        }
        val label = buildString {
            append("Motor extern")
            external.version?.let { append(" v$it") }
            append(" (")
            append(external.displayAddress)
            append(")")
        }
        return AceStreamPlayback(
            url = url,
            isExternal = true,
            engineLabel = label
        )
    }
}
