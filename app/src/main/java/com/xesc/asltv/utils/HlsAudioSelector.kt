package com.xesc.asltv.utils

import java.net.URI

/**
 * Selecciona la playlist d'àudio d'un manifest HLS mestres de YouTube.
 *
 * Els directes de YouTube solen exposar audio i vídeo per separat amb
 * `#EXT-X-MEDIA:TYPE=AUDIO`. Reproduir directament aquesta playlist evita
 * descarregar vídeo i aprofita tota la finestra DVR per al retard.
 */
object HlsAudioSelector {

    private val attributeRegex = Regex("""([A-Z0-9-]+)=("[^"]*"|[^,]*)""")

    /**
     * @return URL absoluta de la playlist d'àudio, o null si el manifest no en té.
     */
    fun selectAudioPlaylist(masterPlaylist: String, masterUrl: String): String? {
        val audioRenditions = masterPlaylist.lineSequence()
            .filter { it.startsWith("#EXT-X-MEDIA:") }
            .map { parseAttributes(it.removePrefix("#EXT-X-MEDIA:")) }
            .filter { it["TYPE"].equals("AUDIO", ignoreCase = true) }
            .filter { !it["URI"].isNullOrBlank() }
            .toList()

        if (audioRenditions.isEmpty()) return null

        // YouTube acostuma a publicar diverses pistes d'àudio. La de més qualitat
        // és la que utilitza la variant de vídeo amb més BANDWIDTH.
        val bestAudioGroup = masterPlaylist.lineSequence()
            .filter { it.startsWith("#EXT-X-STREAM-INF:") }
            .map { parseAttributes(it.removePrefix("#EXT-X-STREAM-INF:")) }
            .mapNotNull { attrs ->
                val bandwidth = attrs["BANDWIDTH"]?.toLongOrNull() ?: return@mapNotNull null
                val group = attrs["AUDIO"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                bandwidth to group
            }
            .maxByOrNull { it.first }
            ?.second

        val preferredRenditions = bestAudioGroup?.let { group ->
            audioRenditions.filter { it["GROUP-ID"] == group }
        }.orEmpty()

        val candidates = preferredRenditions.ifEmpty { audioRenditions }
        val chosen = candidates.firstOrNull {
            it["DEFAULT"].equals("YES", ignoreCase = true)
        } ?: candidates.firstOrNull {
            it["AUTOSELECT"].equals("YES", ignoreCase = true)
        } ?: candidates.first()

        return resolveUrl(masterUrl, chosen.getValue("URI"))
    }

    internal fun parseAttributes(input: String): Map<String, String> =
        attributeRegex.findAll(input).associate { match ->
            val key = match.groupValues[1]
            val value = match.groupValues[2].removeSurrounding("\"")
            key to value
        }

    internal fun resolveUrl(baseUrl: String, url: String): String? =
        try {
            URI(baseUrl).resolve(url).toString()
        } catch (_: Exception) {
            if (url.startsWith("http://") || url.startsWith("https://")) url else null
        }
}
