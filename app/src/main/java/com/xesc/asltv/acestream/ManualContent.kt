package com.xesc.asltv.acestream

import android.net.Uri

/**
 * Contingut introduït manualment a Configuració.
 */
sealed interface ManualContent {
    data class AceStream(val id: String) : ManualContent
    data class Iptv(val url: String) : ManualContent
    data class Invalid(val reason: String) : ManualContent
}

object ManualContentParser {

    private val urlSchemes = setOf(
        "http", "https", "rtsp", "rtmp", "mms"
    )

    /**
     * Accepta:
     * - un ID d'AceStream de 40 caràcters, amb o sense `acestream://`;
     * - una URL IPTV HTTP/HTTPS/RTSP/RTMP;
     * - una URL IPTV sense esquema, com `192.168.1.50:8000/canal`.
     *
     * Els espais exteriors i els espais dins d'un enllaç AceStream
     * s'eliminen. En una URL normal només es retallen els extrems.
     */
    fun parse(raw: String): ManualContent {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return ManualContent.Invalid("Enganxa un codi AceStream o una URL IPTV.")
        }

        // Alguns usuaris enganxen "acestream:// id" amb espais entremig.
        val compactAce = trimmed.filterNot { it.isWhitespace() }
        AceStreamContent.extractId(compactAce)?.let { id ->
            return ManualContent.AceStream(id)
        }

        val candidate = when {
            trimmed.startsWith("//") -> "http:$trimmed"
            else -> trimmed
        }

        val uri = try {
            Uri.parse(candidate)
        } catch (_: Exception) {
            return ManualContent.Invalid("L'enllaç no és vàlid.")
        }

        val scheme = uri.scheme?.lowercase()
        if (scheme != null) {
            if (scheme !in urlSchemes) {
                return ManualContent.Invalid(
                    "Esquema no suportat. Fes servir http, https, rtsp o rtmp."
                )
            }
            if (uri.host.isNullOrBlank()) {
                return ManualContent.Invalid("La URL no té un servidor vàlid.")
            }
            return ManualContent.Iptv(candidate)
        }

        // URL sense esquema: només l'acceptem si sembla un host:port o un domini.
        if (!trimmed.contains(" ") && !trimmed.contains("://") &&
            (trimmed.contains(".") || trimmed.contains(":"))
        ) {
            val withHttp = "http://$trimmed"
            val withScheme = try {
                Uri.parse(withHttp)
            } catch (_: Exception) {
                null
            }
            if (withScheme?.host?.isNotBlank() == true) {
                return ManualContent.Iptv(withHttp)
            }
        }

        return ManualContent.Invalid(
            "No sembla un codi AceStream ni una URL IPTV vàlida."
        )
    }
}
