package com.xesc.asltv.data.model

import com.google.gson.annotations.SerializedName

/**
 * Representa una llista de canals completa descarregada des d'un fitxer JSON.
 */
data class ChannelList(
    @SerializedName("name")        val name: String,
    @SerializedName("author")      val author: String = "",
    @SerializedName("url")         val url: String,
    @SerializedName("urlmirror")   val urlMirror: String? = null,
    @SerializedName("epgUrl")      val epgUrl: String? = null,  // URL base per als fitxers EPG
    // Imatge de banner opcional per a la pantalla principal
    @SerializedName("bannerImage") val bannerImage: String? = null,
    @SerializedName("msginfo")     val msginfo: String? = null,
    @SerializedName("groups")      val groups: List<Group> = emptyList(),
    // Fonts d'àudio de YouTube (opcional; els JSON antics no en tenen)
    @SerializedName(value = "youtubeRadios", alternate = ["youtube", "youtubeChannels"])
    val youtubeRadios: List<YouTubeSource>? = null,
    @SerializedName("apks")        val apks: List<Apk> = emptyList(),
    // Informació de l'actualització de l'aplicació mateixa
    @SerializedName("appUpdate")   val appUpdate: AppUpdate? = null
)

/**
 * Grup de canals (Categoria).
 */
data class Group(
    @SerializedName("name")     val name: String,
    @SerializedName("image")    val image: String? = null,
    @SerializedName("stations") val stations: List<Station> = emptyList()
)

/**
 * Canal individual (Estació) tal com es defineix al JSON.
 */
data class Station(
    @SerializedName("name")       val name: String,
    @SerializedName("image")      val image: String? = null,
    @SerializedName("url")        val url: String,
    @SerializedName("lite")       val lite: Boolean = false,
    @SerializedName("audiovideo") val audiovideo: Boolean = false,
    @SerializedName("epgId")      val epgId: String? = null,
    @SerializedName("epgfile")    val epgfile: String? = null,
    @SerializedName("epghora")    val epgHora: String? = null
)

/**
 * Informació d'una aplicació APK complementària.
 */
data class Apk(
    @SerializedName("name")        val name: String,
    @SerializedName("url")         val url: String,
    @SerializedName("armv")        val armv: Int? = null,
    @SerializedName("version")     val version: String? = null,
    @SerializedName("description") val description: String? = null,
    @SerializedName("image")       val image: String? = null
)

/**
 * Informació sobre una actualització disponible de l'aplicació.
 */
data class AppUpdate(
    @SerializedName("url")         val url: String,
    @SerializedName("version")     val version: String,
    @SerializedName("description") val description: String? = null
)

/**
 * Compara dues versions en format X.Y.Z (ex: 1.0.0).
 * Retorna -1 si la nova és més gran, 1 si és més petita, 0 si són iguals.
 */
fun compareVersions(current: String, new: String): Int {
    val currentParts = current.split(".").map { it.toIntOrNull() ?: 0 }
    val newParts = new.split(".").map { it.toIntOrNull() ?: 0 }
    
    for (i in 0 until maxOf(currentParts.size, newParts.size)) {
        val currentPart = currentParts.getOrNull(i) ?: 0
        val newPart = newParts.getOrNull(i) ?: 0
        
        if (newPart > currentPart) return -1
        if (newPart < currentPart) return 1
    }
    
    return 0
}

// ── Models de domini ────────────────────────────────────────────────────────

/**
 * Agrupació de diferents fonts (mirrors) d'un mateix canal.
 */
data class MirrorGroup(val stations: List<Station>) {
    val name: String    get() = stations.firstOrNull()?.name ?: ""
    val image: String?  get() = stations.firstNotNullOfOrNull { it.image?.takeIf { img -> img.isNotBlank() } } ?: stations.firstOrNull()?.image
    
    // Obté el primer epgId vàlid entre tots els mirrors
    val epgId: String?  get() = stations.firstNotNullOfOrNull { 
        it.epgId?.takeIf { id -> id.isNotBlank() } 
    }?.sanitizeEpgId()
    
    // Obté el primer fitxer EPG vàlid
    val epgfile: String? get() = stations.firstNotNullOfOrNull { 
        it.epgfile?.takeIf { f -> f.isNotBlank() } 
    }

    // Obté el desplaçament horari de l'EPG
    val epgHora: Int get() = stations.firstNotNullOfOrNull {
        it.epgHora?.toIntOrNull()
    } ?: 0

    val lite: Boolean   get() = stations.any { it.lite }
    val hasMirrors: Boolean get() = stations.size > 1
    val primaryUrl: String  get() = stations.firstOrNull()?.url?.normalizeAceStream() ?: ""
}

/**
 * Neteja els epgIds que puguin tenir formats especials com Markdown o URLs.
 */
fun String.sanitizeEpgId(): String {
    val markdownMatch = Regex("""\[([^\]]+)]\([^)]+\)""").find(this)
    if (markdownMatch != null) return markdownMatch.groupValues[1].trim()
    if (startsWith("http://") || startsWith("https://")) {
        return removePrefix("https://").removePrefix("http://").trimEnd('/')
    }
    return trim()
}

/**
 * Normalitza les URLs de AceStream assegurant el protocol correcte.
 */
fun String.normalizeAceStream(): String {
    val trimmed = this.trim()
    if (trimmed.startsWith("acestream://", ignoreCase = true)) return trimmed
    if (trimmed.startsWith("http://", ignoreCase = true) || 
        trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("rtmp://", ignoreCase = true) ||
        trimmed.startsWith("rtsp://", ignoreCase = true)) return trimmed
    
    // Si és un hash de 40 caràcters hexadecimal, és un ID de AceStream
    if (trimmed.length == 40 && trimmed.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
        return "acestream://$trimmed"
    }
    return trimmed
}

/**
 * Informació simplificada d'una llista guardada per a la interfície d'usuari.
 */
data class SavedListInfo(
    val userUrl: String,
    val name: String,
    val author: String,
    val isActive: Boolean,
    val lastUpdated: Long,
    val groupCount: Int = 0,
    val channelCount: Int = 0,
    val epgUrl: String? = null
)
