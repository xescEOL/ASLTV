package com.xesc.asltv.warp

/** Endpoint concret de WARP que es pot provar amb wireproxy. */
data class WarpEndpoint(
    val host: String,
    val port: Int
)

/**
 * Ordre de candidats per connectar WARP:
 *
 * 1. L'últim endpoint que va funcionar.
 * 2. L'endpoint que retorna el registre de Cloudflare.
 * 3. El domini anycast de Cloudflare.
 * 4. IPs conegudes de reserva.
 *
 * Els duplicats s'eliminen respectant l'ordre.
 */
internal object WarpEndpointSelector {

    private val fallbacks = listOf(
        WarpEndpoint("engage.cloudflareclient.com", 2408),
        WarpEndpoint("162.159.192.1", 2408),
        WarpEndpoint("162.159.193.10", 2408),
        WarpEndpoint("162.159.195.1", 2408)
    )

    fun candidates(
        lastGood: WarpEndpoint?,
        configured: WarpEndpoint
    ): List<WarpEndpoint> = buildList {
        lastGood?.let(::add)
        add(configured)
        addAll(fallbacks)
    }.distinct()
}
