package com.xesc.asltv.data.model

import com.google.gson.annotations.SerializedName

/**
 * Font d'àudio de YouTube configurada al JSON.
 *
 * Només conté la URL permanent del canal. Les URL temporals dels directes
 * es resolen en memòria quan l'usuari obre el selector d'àudio i mai es guarden.
 */
data class YouTubeSource(
    @SerializedName("id")
    val id: String? = null,

    @SerializedName("name")
    val name: String? = null,

    @SerializedName(value = "channelUrl", alternate = ["url"])
    val channelUrl: String? = null,

    @SerializedName("image")
    val image: String? = null,

    @SerializedName("enabled")
    val enabled: Boolean? = null,

    @SerializedName("type")
    val type: String? = null,

    @SerializedName("audioOnly")
    val audioOnly: Boolean? = null
) {
    /** Gson no aplica els valors per defecte de Kotlin; un camp absent arriba com a null. */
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

/**
 * Directe de YouTube detectat en obrir el selector d'àudio.
 */
data class YouTubeLiveRadio(
    val sourceId: String,
    val name: String,
    val channelUrl: String,
    val videoId: String,
    val videoUrl: String,
    val streamTitle: String,
    val image: String? = null
)

/**
 * Flux d'àudio ja resolt per reproduir amb ExoPlayer.
 */
data class YouTubeAudioStream(
    val url: String,
    val mimeType: String,
    val isLive: Boolean,
    val kind: Kind,
    val videoUrl: String? = null
) {
    enum class Kind {
        HLS_AUDIO,
        HLS_MASTER,
        DASH,
        PROGRESSIVE
    }
}
