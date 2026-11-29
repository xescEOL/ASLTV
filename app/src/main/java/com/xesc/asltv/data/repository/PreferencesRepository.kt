package com.xesc.asltv.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.google.gson.Gson
import com.xesc.asltv.data.model.ChannelAudioProfile
import com.xesc.asltv.utils.DelayLimits
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

// Extensió per accedir al DataStore de preferències de l'aplicació.
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore("settings")

/**
 * Repositori per gestionar les preferències de l'usuari utilitzant Jetpack DataStore.
 */
@Singleton
class PreferencesRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gson: Gson
) {
    companion object {
        /** Clau per a la preferència del mode "Lite" (sense imatges pesades). */
        val LITE_MODE = booleanPreferencesKey("lite_mode")

        private val CHANNEL_AUDIO_PROFILES =
            stringPreferencesKey("channel_audio_profiles")
    }



    /**
     * Flow que emet el valor actual de la preferència de mode Lite.
     */
    val isLiteMode: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[LITE_MODE] ?: false
    }

    /**
     * Actualitza el valor de la preferència de mode Lite.
     */
    suspend fun setLiteMode(enabled: Boolean) {
        context.dataStore.edit { prefs -> 
            prefs[LITE_MODE] = enabled 
        }
    }

    /**
     * Retard de sincronització guardat per a una font de YouTube concreta.
     * Els valors negatius retarden el vídeo i els positius l'àudio.
     * El valor viu només a l'aplicació; no es llegeix del JSON.
     */
    suspend fun getYouTubeDelay(sourceId: String): Int =
        context.dataStore.data
            .map { prefs -> prefs[youtubeDelayKey(sourceId)] ?: 0 }
            .first()
            .let { DelayLimits.clamp(it) }

    suspend fun setYouTubeDelay(sourceId: String, seconds: Int) {
        context.dataStore.edit { prefs ->
            prefs[youtubeDelayKey(sourceId)] = DelayLimits.clamp(seconds)
        }
    }

    private fun youtubeDelayKey(sourceId: String): Preferences.Key<Int> {
        val safeId = sourceId.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return intPreferencesKey("youtube_delay_$safeId")
    }

    /**
     * Retorna la ràdio i el delay recordats per a un canal concret.
     */
    suspend fun getAudioProfile(channelKey: String): ChannelAudioProfile? =
        context.dataStore.data
            .map { prefs -> parseAudioProfiles(prefs[CHANNEL_AUDIO_PROFILES])[channelKey] }
            .first()

    /**
     * Guarda o actualitza la ràdio i el delay d'un canal.
     */
    suspend fun saveAudioProfile(profile: ChannelAudioProfile) {
        context.dataStore.edit { prefs ->
            val profiles = parseAudioProfiles(prefs[CHANNEL_AUDIO_PROFILES]).toMutableMap()
            profiles[profile.channelKey] = profile
            prefs[CHANNEL_AUDIO_PROFILES] = gson.toJson(profiles.values.toList())
        }
    }

    private fun parseAudioProfiles(json: String?): Map<String, ChannelAudioProfile> {
        if (json.isNullOrBlank()) return emptyMap()
        return try {
            gson.fromJson(json, Array<ChannelAudioProfile>::class.java)
                ?.associateBy { it.channelKey }
                ?: emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }
    }
}
