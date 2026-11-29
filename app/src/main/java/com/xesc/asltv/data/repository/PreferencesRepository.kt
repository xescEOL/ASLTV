package com.xesc.asltv.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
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
    @ApplicationContext private val context: Context
) {
    companion object {
        /** Clau per a la preferència del mode "Lite" (sense imatges pesades). */
        val LITE_MODE = booleanPreferencesKey("lite_mode")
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
}
