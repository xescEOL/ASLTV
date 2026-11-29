package com.xesc.asltv.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Entitat que representa una llista de canals guardada localment.
 */
@Entity(tableName = "channel_lists")
data class ChannelListEntity(
    /** URL original introduïda per l'usuari. Actua com a clau primària. */
    @PrimaryKey val userUrl: String,
    
    /** Nom descriptiu de la llista. */
    val name: String,
    
    /** Autor de la llista. */
    val author: String,
    
    /** URL actual de descàrrega (podria ser diferent de la de l'usuari si hi ha redireccions). */
    val currentUrl: String,
    
    /** URL mirall per si la principal falla. */
    val mirrorUrl: String?,
    
    /** URL base per a les dades EPG. */
    val epgUrl: String?,
    
    /** Contingut JSON complet de la llista per a ús offline. */
    val rawJson: String,
    
    /** Marca de temps de l'última actualització amb èxit. */
    val lastUpdated: Long,
    
    /** Indica si aquesta és la llista que s'està utilitzant actualment a l'app. */
    val isActive: Boolean = false
)
