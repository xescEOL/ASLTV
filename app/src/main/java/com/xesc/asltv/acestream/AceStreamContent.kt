package com.xesc.asltv.acestream

import android.net.Uri

/**
 * Utilitats per identificar i normalitzar enllaços d'AceStream.
 */
object AceStreamContent {

    private val contentId = Regex("^[0-9a-fA-F]{40}$")

    fun isAceStream(raw: String?): Boolean = extractId(raw) != null

    /**
     * Retorna l'ID de contingut de 40 caràcters, o null si l'enllaç no és AceStream.
     *
     * S'accepten les formes habituals:
     * - `acestream://<id>`
     * - `acestream:?content_id=<id>`
     * - un ID de 40 caràcters solt
     */
    fun extractId(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null

        if (contentId.matches(value)) return value.lowercase()

        val withoutScheme = when {
            value.startsWith("acestream://", ignoreCase = true) -> value.substring(12)
            value.startsWith("acestream:", ignoreCase = true) -> value.substring(10)
            else -> value
        }.trim().trim('/')

        if (contentId.matches(withoutScheme)) return withoutScheme.lowercase()

        return try {
            val uri = Uri.parse(value)
            // Només interpretem paràmetres en enllaços acestream. Un canal
            // IPTV normal no s'ha de confondre amb un AceStream per un ?id=.
            if (uri.scheme?.equals("acestream", ignoreCase = true) != true) {
                return null
            }
            val fromQuery = uri.getQueryParameter("content_id")
                ?: uri.getQueryParameter("contentId")
                ?: uri.getQueryParameter("id")
            val candidate = fromQuery?.trim()?.trim('/')
            if (candidate != null && contentId.matches(candidate)) {
                candidate.lowercase()
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }
}
