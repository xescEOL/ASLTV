package com.xesc.asltv.desktop.player

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.xesc.asltv.desktop.data.AppPaths
import com.xesc.asltv.desktop.data.Network
import com.xesc.asltv.desktop.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.ceil

/**
 * Proxy HLS local amb time-shift (DVR) per a l'àudio auxiliar.
 *
 * VLC, en pausar un directe HLS, torna al directe en reprendre i es perd el retard
 * positiu. Aquest proxy descarrega els segments del directe, en guarda historial i
 * serveix una playlist local que acaba exactament N segons enrere. Així el retard
 * positiu funciona igual amb ràdios HLS i amb directes de YouTube.
 */
class HlsTimeShiftProxy(
    private val remoteUrl: String,
    private val initialDelaySeconds: Int = 0,
    private val maxHistorySeconds: Double = 300.0
) {
    companion object {
        private const val PLAYLIST_WINDOW_SEGMENTS = 6
        private const val HISTORY_MARGIN_SECONDS = 12.0
        private const val INITIAL_EXTRA_SECONDS = 18.0
        private const val TAG = "HlsProxy"
    }

    data class Seg(val seq: Long, val duration: Double, val url: String, var file: File? = null)

    private val lock = Any()
    private val workMutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val serverExecutor = Executors.newFixedThreadPool(4) { r ->
        Thread(r, "asltv-hls-proxy").apply { isDaemon = true }
    }

    private var server: HttpServer? = null
    @Volatile private var baseUrl: String = ""
    private var dir: File? = null
    private var mediaPlaylistUrl: String = remoteUrl
    private var targetDuration: Double = 6.0
    @Volatile private var delaySeconds: Int = 0
    private val downloaded = ArrayList<Seg>() // ordenats per seq, contigus, amb fitxer
    private var latestMeta: List<Seg> = emptyList()
    @Volatile private var ready = false
    private var fetchJob: Job? = null

    fun currentDelay(): Int = delaySeconds

    fun start() {
        val workDir = File(AppPaths.dataDir, "aux-hls").apply {
            runCatching { deleteRecursively() }
            mkdirs()
        }
        dir = workDir
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        srv.createContext("/playlist.m3u8") { exchange -> handlePlaylist(exchange) }
        srv.createContext("/seg/") { exchange -> handleSegment(exchange) }
        srv.executor = serverExecutor
        srv.start()
        server = srv
        baseUrl = "http://127.0.0.1:${srv.address.port}"
        Log.i(TAG, "Proxy HLS time-shift iniciat a $baseUrl per a ${remoteUrl.take(120)} (retard inicial ${initialDelaySeconds}s)")
        fetchJob = scope.launch {
            try {
                resolveMediaPlaylistUrl()
                while (isActive) {
                    runCatching { refreshOnce() }.onFailure {
                        if (it is CancellationException) throw it
                        Log.w(TAG, "Error refrescant la playlist HLS: ${it.message}")
                    }
                    delay(800)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Error resolent la playlist HLS: ${e.message}", e)
            }
        }
    }

    fun localPlaylistUrl(nonce: Long): String = "$baseUrl/playlist.m3u8?n=$nonce"

    fun availableHistorySeconds(): Double = synchronized(lock) { downloaded.sumOf { it.duration } }

    fun hasHistoryForDelay(seconds: Int): Boolean {
        if (seconds <= 0) return synchronized(lock) { downloaded.isNotEmpty() }
        return availableHistorySeconds() >= seconds + HISTORY_MARGIN_SECONDS
    }

    fun isReady(): Boolean = synchronized(lock) {
        if (downloaded.isEmpty()) return false
        // Calen unes quantes mostres perquè VLC pugui arrencar la playlist local.
        downloaded.size >= 3 || downloaded.size >= latestMeta.size
    }

    fun setDelay(seconds: Int) {
        delaySeconds = seconds.coerceIn(0, 240)
    }

    /** Intenta ampliar l'historial amb segments més antics que encara són a l'última playlist. */
    suspend fun prepareDelay(seconds: Int): Boolean = withContext(Dispatchers.IO) {
        workMutex.withLock {
            extendHistoryLocked(seconds)
            synchronized(lock) {
                seconds <= 0 || downloaded.sumOf { it.duration } >= seconds + HISTORY_MARGIN_SECONDS
            }
        }
    }

    fun stop() {
        fetchJob?.cancel()
        fetchJob = null
        runCatching { server?.stop(0) }
        server = null
        serverExecutor.shutdownNow()
        runCatching { dir?.deleteRecursively() }
        dir = null
        scope.cancel()
    }

    // ── HTTP local ───────────────────────────────────────────────────────────

    private fun handlePlaylist(exchange: HttpExchange) {
        try {
            runCatching {
                val body = buildPlaylist().toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", "application/vnd.apple.mpegurl")
                exchange.responseHeaders.add("Cache-Control", "no-store")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }.onFailure {
                runCatching { exchange.sendResponseHeaders(500, -1) }
            }
        } finally {
            exchange.close()
        }
    }

    private fun handleSegment(exchange: HttpExchange) {
        try {
            runCatching {
                val path = exchange.requestURI.path
                val seq = path.substringAfterLast('/').removeSuffix(".ts").removeSuffix(".bin").toLongOrNull()
                val seg = synchronized(lock) { downloaded.firstOrNull { it.seq == seq } }
                val file = seg?.file
                if (seg == null || file == null || !file.isFile) {
                    exchange.sendResponseHeaders(404, -1)
                    return@runCatching
                }
                val bytes = file.readBytes()
                val contentType = if (seg.url.contains(".aac", true) || seg.url.contains(".m4s", true) || seg.url.contains(".mp4", true))
                    "audio/mp4" else "video/mp2t"
                exchange.responseHeaders.add("Content-Type", contentType)
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }.onFailure {
                runCatching { exchange.sendResponseHeaders(500, -1) }
            }
        } finally {
            exchange.close()
        }
    }

    private fun buildPlaylist(): String {
        val (segs, delayTarget) = synchronized(lock) { downloaded.toList() to delaySeconds }
        val targetDur = synchronized(lock) { targetDuration }
        val tgt = ceil(targetDur.coerceAtLeast(1.0)).toInt()
        if (segs.isEmpty()) {
            return "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:$tgt\n#EXT-X-MEDIA-SEQUENCE:0\n"
        }
        // El final de la playlist local ha de quedar endarrerit delayTarget segons
        // respecte del final del directe (últim segment descarregat).
        var excluded = 0.0
        var end = segs.lastIndex
        val target = delayTarget.toDouble()
        while (end > 0) {
            val dur = segs[end].duration
            if (excluded + dur <= target + dur / 2.0) {
                excluded += dur
                end--
            } else break
        }
        val start = maxOf(0, end - (PLAYLIST_WINDOW_SEGMENTS - 1))
        val included = segs.subList(start, end + 1)
        val maxDur = included.maxOf { it.duration }.coerceAtLeast(1.0)
        return buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-VERSION:3")
            appendLine("#EXT-X-TARGETDURATION:${ceil(maxDur).toInt()}")
            appendLine("#EXT-X-MEDIA-SEQUENCE:${included.first().seq}")
            for (s in included) {
                appendLine("#EXTINF:${"%.3f".format(java.util.Locale.ROOT, s.duration)},")
                appendLine("/seg/${s.seq}.ts")
            }
        }
    }

    // ── Descàrrega i finestra temporal ───────────────────────────────────────

    private fun resolveMediaPlaylistUrl() {
        var url = remoteUrl
        repeat(3) {
            val text = fetchText(url)
            if (!text.contains("#EXT-X-STREAM-INF")) {
                mediaPlaylistUrl = url
                return
            }
            // Playlist mestra: tria la variant de més BANDWIDTH.
            val lines = text.lines()
            var bestBandwidth = -1L
            var bestUri: String? = null
            var i = 0
            while (i < lines.size) {
                val line = lines[i].trim()
                if (line.startsWith("#EXT-X-STREAM-INF:")) {
                    val bw = Regex("BANDWIDTH=(\\d+)").find(line)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                    var j = i + 1
                    while (j < lines.size && (lines[j].isBlank() || lines[j].startsWith("#"))) j++
                    if (j < lines.size && bw >= bestBandwidth) {
                        bestBandwidth = bw
                        bestUri = lines[j].trim()
                    }
                    i = j
                }
                i++
            }
            val next = bestUri ?: return
            url = URI(url).resolve(next).toString()
        }
        mediaPlaylistUrl = url
    }

    private fun parsePlaylist(text: String, baseUrl: String): Pair<Double, List<Seg>> {
        val lines = text.lines()
        var mediaSeq: Long? = null
        var targetDur = 6.0
        var pendingDuration: Double? = null
        val entries = ArrayList<Seg>()
        var currentSeq: Long? = null
        for (raw in lines) {
            val line = raw.trim()
            when {
                line.startsWith("#EXT-X-TARGETDURATION:") -> {
                    targetDur = line.substringAfter(':').toDoubleOrNull() ?: targetDur
                }
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> {
                    mediaSeq = line.substringAfter(':').toLongOrNull()
                }
                line.startsWith("#EXTINF:") -> {
                    pendingDuration = line.removePrefix("#EXTINF:").substringBefore(',').trim().toDoubleOrNull() ?: targetDur
                }
                line.isNotEmpty() && !line.startsWith("#") && pendingDuration != null -> {
                    val seq = currentSeq ?: mediaSeq ?: 0L
                    val resolved = runCatching { URI(baseUrl).resolve(line).toString() }.getOrElse { line }
                    entries.add(Seg(seq, pendingDuration, resolved))
                    currentSeq = seq + 1
                    pendingDuration = null
                }
            }
        }
        return targetDur to entries
    }

    private suspend fun refreshOnce() {
        workMutex.withLock {
            val text = fetchText(mediaPlaylistUrl)
            val (tgt, entries) = parsePlaylist(text, mediaPlaylistUrl)
            if (entries.isEmpty()) return@withLock
            synchronized(lock) {
                targetDuration = tgt
                latestMeta = entries
            }
            if (synchronized(lock) { downloaded.isEmpty() }) {
                downloadInitialLocked(entries)
            } else {
                downloadNewLocked(entries)
            }
            pruneLocked()
            synchronized(lock) {
                if (downloaded.isNotEmpty() && (downloaded.size >= 3 || downloaded.size >= entries.size)) ready = true
            }
            // Si el retard demanat supera el que tenim, intenta completar-lo amb segments antics.
            val currentDelay = delaySeconds
            if (currentDelay > 0 && !hasHistoryForDelay(currentDelay)) {
                extendHistoryLocked(currentDelay)
            }
        }
    }

    private fun downloadInitialLocked(meta: List<Seg>) {
        if (meta.isEmpty()) return
        val wanted = maxOf(initialDelaySeconds + INITIAL_EXTRA_SECONDS, 24.0)
        // Trieu els últims segments de la llista que cobreixin el retard inicial desitjat.
        var sum = 0.0
        var startIdx = meta.lastIndex
        while (startIdx > 0 && (sum < wanted || meta.size - startIdx < 3)) {
            sum += meta[startIdx].duration
            startIdx--
        }
        val chosen = meta.subList(startIdx, meta.size).toList()
        val newDownloaded = ArrayList<Seg>()
        for (seg in chosen) {
            val file = downloadSegment(seg) ?: continue
            newDownloaded.add(seg.copy(file = file))
            if (newDownloaded.size >= 1 && sum >= wanted && newDownloaded.size >= minOf(3, chosen.size)) {
                // Ja tenim prou per començar; la resta es descarregarà als refrescos.
            }
        }
        if (newDownloaded.isNotEmpty()) {
            synchronized(lock) {
                downloaded.clear()
                downloaded.addAll(newDownloaded)
            }
        }
    }

    private fun downloadNewLocked(meta: List<Seg>) {
        var lastSeq = synchronized(lock) { downloaded.last().seq }
        val newOnes = meta.filter { it.seq > lastSeq }.sortedBy { it.seq }
        // Si ens hem saltat algun segment (p. ex. error de xarxa), continua des del més antic disponible.
        if (newOnes.isNotEmpty() && newOnes.first().seq > lastSeq + 1) {
            lastSeq = newOnes.first().seq - 1
        }
        for (seg in newOnes) {
            if (seg.seq != lastSeq + 1) break
            val file = downloadSegment(seg) ?: break
            synchronized(lock) { downloaded.add(seg.copy(file = file)) }
            lastSeq = seg.seq
        }
    }

    private fun extendHistoryLocked(seconds: Int) {
        if (seconds <= 0) return
        val needed = seconds + HISTORY_MARGIN_SECONDS
        val meta = synchronized(lock) { latestMeta }
        while (true) {
            val (firstSeq, available) = synchronized(lock) {
                val d = downloaded
                (if (d.isEmpty()) Long.MAX_VALUE else d.first().seq) to d.sumOf { it.duration }
            }
            if (available >= needed) return
            if (firstSeq == Long.MAX_VALUE) return
            val olderIdx = meta.indexOfLast { it.seq < firstSeq }
            if (olderIdx < 0) return
            val older = meta[olderIdx]
            val file = downloadSegment(older) ?: return
            synchronized(lock) {
                if (downloaded.isEmpty() || downloaded.first().seq > older.seq) {
                    downloaded.add(0, older.copy(file = file))
                }
            }
        }
    }

    private fun pruneLocked() {
        synchronized(lock) {
            while (downloaded.size > 8) {
                val total = downloaded.sumOf { it.duration }
                if (total <= maxHistorySeconds) break
                val removed = downloaded.removeAt(0)
                runCatching { removed.file?.delete() }
            }
        }
    }

    private fun downloadSegment(seg: Seg): File? {
        val workDir = dir ?: return null
        return runCatching {
            val request = Request.Builder().url(seg.url).header("User-Agent", "ASLTV").build()
            Network.http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val bytes = response.body?.bytes() ?: return null
                if (bytes.isEmpty() || bytes.size > 32 * 1024 * 1024) return null
                val name = "seg_${seg.seq}.ts"
                val file = File(workDir, name)
                val tmp = File(workDir, "$name.tmp")
                tmp.writeBytes(bytes)
                if (file.exists()) file.delete()
                if (!tmp.renameTo(file)) {
                    tmp.copyTo(file, overwrite = true)
                    tmp.delete()
                }
                file
            }
        }.getOrNull()
    }

    private fun fetchText(url: String): String {
        val request = Request.Builder().url(url).header("User-Agent", "ASLTV").build()
        Network.http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw Exception("HTTP ${response.code}")
            return response.body?.string() ?: throw Exception("Resposta buida")
        }
    }
}
