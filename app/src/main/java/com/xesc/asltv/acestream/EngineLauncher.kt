package com.xesc.asltv.acestream

import android.os.Build
import com.xesc.asltv.warp.WarpTunnelManager
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket

internal object EngineLauncher {

    /**
     * Android 10 (API 29) bloqueja executar fitxers de l'app directament.
     * Des d'aquesta versió s'ha de fer servir el linker del sistema.
     */
    private const val LOADER_MIN_API = 29

    fun command(binary: File, abi: EngineAssets.EngineAbi): List<String> {
        return if (Build.VERSION.SDK_INT >= LOADER_MIN_API) {
            val loader = if (abi.is64Bit) "/system/bin/linker64" else "/system/bin/linker"
            listOf(loader, binary.absolutePath, "serve")
        } else {
            listOf(binary.absolutePath, "serve")
        }
    }

    fun environment(
        port: Int,
        dataDir: File,
        cacheDir: File
    ): Map<String, String> {
        val environment = linkedMapOf(
            "OUTPACE_BIND" to "127.0.0.1:$port",
            "OUTPACE_DATA_DIR" to dataDir.absolutePath,
            "OUTPACE_CACHE_DIR" to cacheDir.absolutePath,
            // API compatible amb els clients que ja fan servir un motor AceStream.
            "OUTPACE_ACE_COMPAT" to "1",
            // Si el catàleg d'AceStream no respon, prova la resolució BEP-9 amb
            // els peers. No afecta els canals que ja es resolen pel catàleg.
            "OUTPACE_BEP9_CONTENT_ID_FALLBACK" to "1",
            // Coixí una mica més gran que els 10 s inicials: Amb el pool corregit
            // (#605) i el catàleg ràpid, 12 s ens acosten al delay d'AceServe i
            // donen una mica més de marge en canals amb molt de moviment.
            "OUTPACE_PREBUFFER_MS" to "12000",
            // Marge per al reproductor. Per defecte el motor només encua 256
            // missatges (~4 MB, uns 6 s a 5 Mbps). Si la TV triga un moment a
            // llegir, el motor descarta mitja i el vídeo fa un salt o un tall.
            // 1024 missatges (~16 MB) donen uns 25 s de marge sense endarrerir
            // l'arrencada ni canviar el prebuffer.
            "OUTPACE_SESSION_BUFFER" to "1024",
            // Més peers actius, però sense la tempesta de 32 connexions
            // simultànies que saturava la TV i feia tancar handshakes. Amb 16
            // hi ha prou candidates alhora i moltes més connexions acaben bé.
            "OUTPACE_MAX_ACTIVE_UPSTREAMS" to "8",
            "OUTPACE_MAX_PARALLEL_CONNECT" to "16",
            // Demana al router que obri el port de peers (UPnP/NAT-PMP). Així
            // entren peers directes i el swarm és més estable. Si el router no
            // ho suporta, el motor només ho registra i continua igual.
            "OUTPACE_ENABLE_PORT_MAPPING" to "1",
            // Guarda més descriptors de canals ja reproduïts. Si el catàleg
            // d'AceStream no respon, aquests canals poden arrencar igualment.
            "OUTPACE_DESCRIPTOR_FALLBACK_ENTRIES" to "256"
            // La resta de valors queden als defaults d'Outpace (timeouts de
            // recuperació, caché, límits d'inbound, etc.).
        )
        WarpTunnelManager.catalogProxyUrl()?.let {
            environment["OUTPACE_CATALOG_PROXY"] = it
        }
        WarpTunnelManager.controlRoutesPath()?.let {
            environment["OUTPACE_CONTROL_ROUTES"] = it
        }
        return environment
    }

    fun findFreePort(): Int? {
        // 6878 és el port amb què funcionen els motors AceStream coneguts.
        // Si està ocupat per un motor extern, ni tan sols arrenquem l'intern;
        // si està ocupat per una altra cosa, proven 6879, 6880...
        for (port in 6878..6889) {
            try {
                ServerSocket().use { socket ->
                    socket.bind(
                        InetSocketAddress(InetAddress.getByName("127.0.0.1"), port),
                        1
                    )
                }
                return port
            } catch (_: Exception) {
                // Prova el següent.
            }
        }
        return null
    }
}
