package com.xesc.asltv.desktop.engine

import com.xesc.asltv.desktop.data.AppPaths
import com.xesc.asltv.desktop.util.Log
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.security.MessageDigest

object EngineHttp {
    data class Response(val code: Int, val body: String)

    fun baseUrl(host: String, port: Int): String {
        val formattedHost = if (host.contains(":") && !host.startsWith("[")) "[$host]" else host
        return "http://$formattedHost:$port"
    }

    fun get(
        host: String,
        port: Int,
        path: String,
        connectTimeoutMs: Int = 700,
        readTimeoutMs: Int = 1_200,
        maxBytes: Int = 16_384
    ): Response? {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(baseUrl(host, port) + path)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "ASLTV")
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { reader ->
                val builder = StringBuilder()
                val buffer = CharArray(2048)
                while (builder.length < maxBytes) {
                    val read = reader.read(buffer, 0, minOf(buffer.size, maxBytes - builder.length))
                    if (read <= 0) break
                    builder.append(buffer, 0, read)
                }
                builder.toString()
            }.orEmpty()
            Response(code, body)
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    fun tcpOpen(host: String, port: Int, timeoutMs: Int = 450): Boolean = try {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            true
        }
    } catch (_: Exception) {
        false
    }
}

data class ExternalEngineInfo(
    val host: String,
    val port: Int,
    val version: String?,
    val isOutpace: Boolean
) {
    val displayAddress: String get() = if (host.contains(":")) "[$host]:$port" else "$host:$port"
}

object ExternalEngineDetector {
    private const val DEFAULT_PORT = 6878

    fun detect(excludePort: Int? = null): ExternalEngineInfo? {
        val candidates = listOf("127.0.0.1" to DEFAULT_PORT, "::1" to DEFAULT_PORT)
        for ((host, port) in candidates) {
            if (port == excludePort) continue
            if (!EngineHttp.tcpOpen(host, port)) continue
            val health = EngineHttp.get(host, port, "/healthz")
            if (health?.code == 200 && health.body.trim().equals("ok", ignoreCase = true)) {
                Log.i("AceStreamExternal", "Motor Outpace extern detectat a $host:$port")
                return ExternalEngineInfo(host, port, null, isOutpace = true)
            }
            val versionResponse = EngineHttp.get(
                host, port, "/server/api?method=get_version", readTimeoutMs = 1_500, maxBytes = 8_192
            )
            if (versionResponse?.code == 200) {
                val body = versionResponse.body.trim()
                val version = Regex("\"version\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.getOrNull(1)
                Log.i("AceStreamExternal", "Motor AceStream extern detectat a $host:$port (versiÃ³=$version)")
                return ExternalEngineInfo(host, port, version, isOutpace = body.contains("outpace", ignoreCase = true))
            }
        }
        return null
    }
}

enum class EngineProxyAction { NONE, WAIT, MARK_PENDING, RESTART }

data class EngineProxyDecision(
    val action: EngineProxyAction,
    val controlPath: EngineControlPath?,
    val detail: String
)

object EngineProxyReconciler {
    fun decide(
        appliedProxy: String?,
        desiredProxy: String?,
        warpStarting: Boolean,
        activeStreams: Boolean?
    ): EngineProxyDecision {
        if (warpStarting && appliedProxy != desiredProxy) {
            return EngineProxyDecision(
                action = EngineProxyAction.WAIT,
                controlPath = if (appliedProxy != null) EngineControlPath.WARP_PENDING else EngineControlPath.DIRECT,
                detail = "WARP s'estÃ  reiniciant; el motor esperarÃ  que torni a estar operatiu."
            )
        }
        if (appliedProxy == desiredProxy) {
            return EngineProxyDecision(
                action = EngineProxyAction.NONE,
                controlPath = if (appliedProxy != null) EngineControlPath.WARP else EngineControlPath.DIRECT,
                detail = if (appliedProxy != null) {
                    "El catÃ leg i les APIs surten pel tÃºnel selectiu; el vÃ­deo i els peers van directes."
                } else {
                    "El motor no tÃ© cap proxy WARP actiu; el catÃ leg sortirÃ  directe."
                }
            )
        }
        if (activeStreams == null || activeStreams) {
            val desiredWarp = desiredProxy != null
            return EngineProxyDecision(
                action = EngineProxyAction.MARK_PENDING,
                controlPath = if (desiredWarp) EngineControlPath.WARP_PENDING else EngineControlPath.DIRECT,
                detail = when {
                    activeStreams == true && desiredWarp ->
                        "WARP ja funciona; el motor es reiniciarÃ  quan acabi el canal actual."
                    activeStreams == true ->
                        "WARP no estÃ  actiu; el motor continua directe fins que acabi el canal actual."
                    desiredWarp ->
                        "No s'ha pogut comprovar si hi ha un canal actiu; no es reinicia per seguretat."
                    else ->
                        "No s'ha pogut comprovar si hi ha un canal actiu; el proxy anterior es netejarÃ  mÃ©s tard."
                }
            )
        }
        return EngineProxyDecision(
            action = EngineProxyAction.RESTART,
            controlPath = if (desiredProxy != null) EngineControlPath.WARP_PENDING else EngineControlPath.DIRECT,
            detail = if (desiredProxy != null) "Reiniciant el motor per aplicar el tÃºnel WARP..."
            else "Reiniciant el motor per tornar a connexiÃ³ directa..."
        )
    }
}

object EngineLauncher {
    fun environment(
        port: Int,
        dataDir: File = AppPaths.engineDataDir,
        cacheDir: File = AppPaths.engineCacheDir,
        catalogProxy: String? = null
    ): Map<String, String> {
        val env = linkedMapOf(
            "OUTPACE_BIND" to "127.0.0.1:$port",
            "OUTPACE_DATA_DIR" to dataDir.absolutePath,
            "OUTPACE_CACHE_DIR" to cacheDir.absolutePath,
            "OUTPACE_ACE_COMPAT" to "1",
            "OUTPACE_BEP9_CONTENT_ID_FALLBACK" to "1",
            "OUTPACE_PREBUFFER_MS" to "12000",
            "OUTPACE_SESSION_BUFFER" to "1024",
            "OUTPACE_MAX_ACTIVE_UPSTREAMS" to "8",
            "OUTPACE_MAX_PARALLEL_CONNECT" to "16",
            "OUTPACE_ENABLE_PORT_MAPPING" to "1",
            "OUTPACE_DESCRIPTOR_FALLBACK_ENTRIES" to "256"
        )
        catalogProxy?.let { env["OUTPACE_CATALOG_PROXY"] = it }
        return env
    }

    fun findFreePort(): Int? {
        for (port in 6878..6889) {
            try {
                ServerSocket().use { socket ->
                    socket.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 1)
                }
                return port
            } catch (_: Exception) {
                // Prova el segÃ¼ent.
            }
        }
        return null
    }
}

object EngineAssets {
    const val OUTPACE_VERSION = "1.4.0+fix634.3"
    const val WIREPROXY_VERSION = "1.1.3"

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}

/**
 * Localitza binaris externs al costat de l'aplicaciÃ³ o a la carpeta de dades.
 * Ordre: ASLTV_BIN_DIR, runtime/bin del projecte/instalÂ·laciÃ³, %LOCALAPPDATA%/ASLTV/bin,
 * i recurs embegut al JAR (/bin/<name>).
 */
object BinaryResolver {
    /** Directoris on pot viure l'aplicaciÃ³ empaquetada (jpackage / Compose distributable). */
    fun appDirs(): List<File> = buildList {
        System.getProperty("jpackage.app-path")?.takeIf { it.isNotBlank() }?.let { path ->
            File(path).parentFile?.let { add(it) }
        }
        // Recursos empaquetats per Compose Desktop (appResourcesRootDir/common).
        System.getProperty("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let { path ->
            File(path).parentFile?.let { add(it) }
            add(File(path))
        }
        runCatching {
            val loc = BinaryResolver::class.java.protectionDomain.codeSource?.location ?: return@runCatching
            val file = File(loc.toURI())
            val base = if (file.isFile) file.parentFile else file
            // Empaquetat: <app>/app/<jar> -> <app>; desenvolupament: build/libs -> build
            base?.parentFile?.let { add(it) }
        }
    }

    private val searchedDirs: List<File> by lazy {
        val dirs = mutableListOf<File>()
        System.getenv("ASLTV_BIN_DIR")?.takeIf { it.isNotBlank() }?.let { dirs.add(File(it)) }
        System.getProperty("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let { path ->
            val resDir = File(path)
            dirs.add(File(resDir, "bin"))
            dirs.add(File(resDir, "common/bin"))
            resDir.parentFile?.let { dirs.add(File(it, "bin")) }
        }
        val userDir = File(System.getProperty("user.dir"))
        appDirs().forEach { dirs.add(File(it, "bin")) }
        dirs.add(File(userDir, "runtime/bin"))
        dirs.add(File(userDir, "desktop/runtime/bin"))
        dirs.add(File(userDir.parentFile ?: userDir, "runtime/bin"))
        dirs.add(File(userDir, "bin"))
        dirs.add(AppPaths.binDir)
        dirs.distinct()
    }

    fun find(name: String): File? {
        searchedDirs.forEach { dir ->
            val f = File(dir, name)
            if (f.isFile && f.length() > 0) return f
        }
        val resource = "/bin/$name"
        val stream = BinaryResolver::class.java.getResourceAsStream(resource) ?: return null
        val target = File(AppPaths.binDir, name)
        if (target.isFile && target.length() > 0) return target
        stream.use { input ->
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "$name.tmp")
            tmp.outputStream().use { out -> input.copyTo(out) }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
        return target
    }

    fun describeSearchPath(): String = searchedDirs.joinToString("; ") { it.absolutePath }
}

/** Directori de runtime (binaris). Ordre coherent amb BinaryResolver. */
object RuntimePaths {
    val binDir: File by lazy {
        val candidates = buildList {
            System.getenv("ASLTV_BIN_DIR")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
            System.getProperty("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let { path ->
                add(File(File(path), "bin"))
                add(File(File(path), "common/bin"))
                File(path).parentFile?.let { add(File(it, "bin")) }
            }
            BinaryResolver.appDirs().forEach { add(File(it, "bin")) }
            val userDir = File(System.getProperty("user.dir"))
            add(File(userDir, "runtime/bin"))
            add(File(userDir, "desktop/runtime/bin"))
            add(File(userDir.parentFile ?: userDir, "runtime/bin"))
            add(AppPaths.binDir)
        }.distinct()
        candidates.firstOrNull { dir ->
            dir.isDirectory && (File(dir, "outpace.exe").isFile || File(dir, "wireproxy.exe").isFile)
        } ?: AppPaths.binDir
    }
}
