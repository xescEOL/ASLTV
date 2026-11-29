package com.xesc.asltv.utils

import java.util.Locale

/**
 * Clau estable per recordar l'àudio d'un canal.
 *
 * S'usa el nom sense bandera perquè els diferents mirrors del mateix canal
 * comparteixin la preferència. Si no hi ha nom, s'usa la URL.
 */
object ChannelKey {
    fun from(name: String?, url: String): String {
        val cleanName = name
            ?.let { stripFlags(it) }
            ?.trim()
            ?.replace(Regex("\\s+"), " ")
            ?.lowercase(Locale.ROOT)
            .orEmpty()

        return if (cleanName.isNotBlank() && cleanName != "asltv") {
            "name:$cleanName"
        } else {
            "url:${url.trim().lowercase(Locale.ROOT)}"
        }
    }

    /**
     * Elimina banderes de dos Regional Indicators i banderes de seqüència
     * d'etiquetes (Anglaterra, Escòcia, Gal·les) sense dependre del regex
     * d'emojis del dispositiu.
     */
    private fun stripFlags(value: String): String {
        val result = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val codePoint = value.codePointAt(index)
            val charCount = Character.charCount(codePoint)

            when {
                codePoint in 0x1F1E6..0x1F1FF -> {
                    index += charCount
                }

                codePoint == 0x1F3F4 -> {
                    index += charCount
                    while (index < value.length) {
                        val next = value.codePointAt(index)
                        index += Character.charCount(next)
                        if (next == 0xE007F) break
                    }
                }

                else -> {
                    result.appendCodePoint(codePoint)
                    index += charCount
                }
            }
        }
        return result.toString()
    }
}
