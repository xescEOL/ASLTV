package com.xesc.asltv.data.local.entity

import androidx.room.Entity

/**
 * Entitat que representa un programa de la guia de televisió (EPG).
 */
@Entity(tableName = "epg_programs", primaryKeys = ["channelId", "startTime"])
data class EpgProgramEntity(
    /** Identificador del canal (coincideix amb Station.epgId). */
    val channelId: String,
    
    /** Hora d'inici en mil·lisegons UTC. Part de la clau primària. */
    val startTime: Long,
    
    /** Hora de finalització en mil·lisegons UTC. */
    val endTime: Long,
    
    /** Títol del programa. */
    val title: String,
    
    /** Descripció opcional del programa. */
    val description: String = "",
    
    /** Categoria o gènere del programa. */
    val category: String = "",
    
    /** URL de la imatge del programa, si n'hi ha. */
    val imageUrl: String? = null
) {
    /**
     * Aplica un desplaçament horari (offset) als temps d'inici i final.
     * Útil per ajustar programes a diferents zones horàries.
     */
    fun withOffset(hours: Int): EpgProgramEntity {
        if (hours == 0) return this
        val offsetMillis = hours * 3600000L
        return copy(
            startTime = startTime + offsetMillis,
            endTime = endTime + offsetMillis
        )
    }
}
