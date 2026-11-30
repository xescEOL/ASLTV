package com.xesc.asltv.acestream

import android.util.Log

/**
 * Motor AceStream que ja estava en marxa en aquest dispositiu.
 */
data class ExternalEngineInfo(
    val host: String,
    val port: Int,
    val version: String?,
    val isOutpace: Boolean
) {
    val displayAddress: String
        get() = if (host.contains(":")) "[$host]:$port" else "$host:$port"
}

/**
 * Detecta un motor extern abans d'iniciar el nostre.
 *
 * Es comprova el port habitual 6878 a IPv4 i IPv6. No es fa cap escaneig de
 * xarxa: només localhost. Un port obert no n'hi ha prou; cal que respongui
 * alguna de les API conegudes del motor.
 */
object ExternalEngineDetector {

    private const val TAG = "AceStreamExternal"
    private const val DEFAULT_PORT = 6878

    fun detect(excludePort: Int? = null): ExternalEngineInfo? {
        val candidates = listOf(
            "127.0.0.1" to DEFAULT_PORT,
            "::1" to DEFAULT_PORT
        )

        for ((host, port) in candidates) {
            if (port == excludePort) continue
            if (!EngineHttp.tcpOpen(host, port)) continue

            val health = EngineHttp.get(host, port, "/healthz")
            if (health?.code == 200 && health.body.trim().equals("ok", ignoreCase = true)) {
                Log.i(TAG, "Motor Outpace extern detectat a $host:$port")
                return ExternalEngineInfo(host, port, null, isOutpace = true)
            }

            val versionResponse = EngineHttp.get(
                host,
                port,
                "/server/api?method=get_version",
                readTimeoutMs = 1_500,
                maxBytes = 8_192
            )
            if (versionResponse?.code == 200) {
                val body = versionResponse.body.trim()
                val version = Regex("\"version\"\\s*:\\s*\"([^\"]+)\"")
                    .find(body)
                    ?.groupValues
                    ?.getOrNull(1)
                Log.i(TAG, "Motor AceStream extern detectat a $host:$port (versió=$version)")
                return ExternalEngineInfo(
                    host = host,
                    port = port,
                    version = version,
                    isOutpace = body.contains("outpace", ignoreCase = true)
                )
            }
        }

        return null
    }
}
