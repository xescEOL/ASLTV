package com.xesc.asltv.data.model

import com.google.gson.annotations.SerializedName

/**
 * Tipus de font d'àudio externa que es pot recordar per a un canal.
 */
enum class AudioSourceType {
    EXTERNAL,
    YOUTUBE
}

/**
 * Preferència d'àudio guardada per a un canal del reproductor intern.
 *
 * No s'aplica mai a l'AceStream que s'obre amb una app externa.
 */
data class ChannelAudioProfile(
    @SerializedName("channelKey")
    val channelKey: String,

    @SerializedName("channelName")
    val channelName: String,

    @SerializedName("sourceType")
    val sourceType: AudioSourceType,

    /** URL de l'estació externa o identificador estable de la font de YouTube. */
    @SerializedName("sourceId")
    val sourceId: String,

    /** Nom visible de la ràdio. */
    @SerializedName("sourceName")
    val sourceName: String,

    /** Només per a YouTube: URL permanent del canal. */
    @SerializedName("sourceChannelUrl")
    val sourceChannelUrl: String? = null,

    /**
     * Retard de sincronització en segons.
     * Negatiu: s'endarrereix el vídeo. Positiu: s'endarrereix l'àudio.
     */
    @SerializedName("delaySeconds")
    val delaySeconds: Int = 0,

    @SerializedName("updatedAt")
    val updatedAt: Long = System.currentTimeMillis()
)
