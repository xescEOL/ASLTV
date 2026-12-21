package com.xesc.asltv.desktop.data

import com.google.gson.annotations.SerializedName

/**
 * Llista de canals completa descarregada d'un fitxer JSON.
 *
 * Els camps exclusius d'Android (`apks`, `appUpdate`) s'ignoren a Windows.
 */
data class ChannelList(
    @SerializedName("name") val name: String = "",
    @SerializedName("author") val author: String = "",
    @SerializedName("url") val url: String = "",
    @SerializedName("urlmirror") val urlMirror: String? = null,
    @SerializedName("epgUrl") val epgUrl: String? = null,
    @SerializedName("bannerImage") val bannerImage: String? = null,
    @SerializedName("msginfo") val msginfo: String? = null,
    @SerializedName("groups") val groups: List<Group> = emptyList(),
    @SerializedName(value = "youtubeRadios", alternate = ["youtube", "youtubeChannels"])
    val youtubeRadios: List<YouTubeSource>? = null
)

data class Group(
    @SerializedName("name") val name: String,
    @SerializedName("image") val image: String? = null,
    @SerializedName("stations") val stations: List<Station> = emptyList()
)

data class Station(
    @SerializedName("name") val name: String,
    @SerializedName("image") val image: String? = null,
    @SerializedName("url") val url: String,
    @SerializedName("lite") val lite: Boolean = false,
    @SerializedName("audiovideo") val audiovideo: Boolean = false,
    @SerializedName("epgId") val epgId: String? = null,
    @SerializedName("epgfile") val epgfile: String? = null,
    @SerializedName("epghora") val epgHora: String? = null
)

/** Agrupació de diferents fonts (mirrors) d'un mateix canal. */
data class MirrorGroup(val stations: List<Station>) {
    val name: String get() = stations.firstOrNull()?.name ?: ""
    val image: String?
        get() = stations.firstNotNullOfOrNull { it.image?.takeIf { img -> img.isNotBlank() } }
            ?: stations.firstOrNull()?.image

    val epgId: String?
        get() = stations.firstNotNullOfOrNull {
            it.epgId?.takeIf { id -> id.isNotBlank() }
        }?.sanitizeEpgId()

    val epgfile: String?
        get() = stations.firstNotNullOfOrNull { it.epgfile?.takeIf { f -> f.isNotBlank() } }

    val epgHora: Int
        get() = stations.firstNotNullOfOrNull { it.epgHora?.trim()?.toIntOrNull() } ?: 0

    val lite: Boolean get() = stations.any { it.lite }
    val hasMirrors: Boolean get() = stations.size > 1
    val primaryUrl: String get() = stations.firstOrNull()?.url?.normalizeAceStream() ?: ""
}

fun String.sanitizeEpgId(): String {
    val markdownMatch = Regex("""\[([^\]]+)]\([^)]+\)""").find(this)
    if (markdownMatch != null) return markdownMatch.groupValues[1].trim()
    if (startsWith("http://") || startsWith("https://")) {
        return removePrefix("https://").removePrefix("http://").trimEnd('/')
    }
    return trim()
}

fun String.normalizeAceStream(): String {
    val trimmed = this.trim()
    if (trimmed.startsWith("acestream://", ignoreCase = true)) return trimmed
    if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("rtmp://", ignoreCase = true) ||
        trimmed.startsWith("rtsp://", ignoreCase = true)
    ) return trimmed

    if (trimmed.length == 40 && trimmed.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
        return "acestream://$trimmed"
    }
    return trimmed
}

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

/** Entrada persistent d'una llista guardada. */
data class SavedListEntity(
    val userUrl: String,
    val name: String,
    val author: String,
    val currentUrl: String,
    val mirrorUrl: String?,
    val epgUrl: String?,
    val rawJson: String,
    val lastUpdated: Long,
    val isActive: Boolean
)

// ── YouTube ──────────────────────────────────────────────────────────────────

data class YouTubeSource(
    @SerializedName("id") val id: String? = null,
    @SerializedName("name") val name: String? = null,
    @SerializedName(value = "channelUrl", alternate = ["url"]) val channelUrl: String? = null,
    @SerializedName("image") val image: String? = null,
    @SerializedName("enabled") val enabled: Boolean? = null,
    @SerializedName("type") val type: String? = null,
    @SerializedName("audioOnly") val audioOnly: Boolean? = null
) {
    val isEnabled: Boolean get() = enabled != false
    val isAudioOnly: Boolean get() = audioOnly != false
    val isValid: Boolean get() = !name.isNullOrBlank() && !channelUrl.isNullOrBlank()
    val displayName: String get() = name?.trim().orEmpty()
    val channelUrlTrimmed: String get() = channelUrl?.trim().orEmpty()
    val stableId: String get() = id?.trim()?.takeIf { it.isNotEmpty() } ?: channelUrlTrimmed
    val isSupportedType: Boolean
        get() = type.isNullOrBlank() || type.equals("youtube_live", ignoreCase = true) ||
                type.equals("youtube", ignoreCase = true)
    val isUsable: Boolean get() = isEnabled && isAudioOnly && isValid && isSupportedType
}

data class YouTubeLiveRadio(
    val sourceId: String,
    val name: String,
    val channelUrl: String,
    val videoId: String,
    val videoUrl: String,
    val streamTitle: String,
    val image: String? = null
)

data class YouTubeAudioStream(
    val url: String,
    val mimeType: String,
    val isLive: Boolean,
    val kind: Kind,
    val videoUrl: String? = null
) {
    enum class Kind { HLS_AUDIO, HLS_MASTER, DASH, PROGRESSIVE }
}

// ── Àudio per canal ──────────────────────────────────────────────────────────

enum class AudioSourceType { EXTERNAL, YOUTUBE }

data class ChannelAudioProfile(
    @SerializedName("channelKey") val channelKey: String,
    @SerializedName("channelName") val channelName: String,
    @SerializedName("sourceType") val sourceType: AudioSourceType,
    @SerializedName("sourceId") val sourceId: String,
    @SerializedName("sourceName") val sourceName: String,
    @SerializedName("sourceChannelUrl") val sourceChannelUrl: String? = null,
    @SerializedName("delaySeconds") val delaySeconds: Int = 0,
    @SerializedName("updatedAt") val updatedAt: Long = System.currentTimeMillis()
)

// ── EPG ──────────────────────────────────────────────────────────────────────

data class EpgProgram(
    val channelId: String,
    val startTime: Long,
    val endTime: Long,
    val title: String,
    val description: String = "",
    val category: String = ""
) {
    fun withOffset(hours: Int): EpgProgram {
        if (hours == 0) return this
        val offsetMillis = hours * 3_600_000L
        return copy(startTime = startTime + offsetMillis, endTime = endTime + offsetMillis)
    }
}

data class EpgChannelInfo(
    val current: EpgProgram?,
    val upcoming: List<EpgProgram>
)
