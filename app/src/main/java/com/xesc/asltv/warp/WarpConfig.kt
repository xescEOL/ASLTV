package com.xesc.asltv.warp

import androidx.annotation.Keep
import com.google.gson.Gson

/**
 * Credencials i paràmetres d'un compte WARP registrat per ASLTV.
 *
 * La clau privada es guarda a l'emmagatzematge privat de l'app. No es registra
 * mai als logs.
 */
@Keep
data class WarpConfig(
    val deviceId: String,
    val token: String,
    val privateKey: String,
    val publicKey: String,
    val peerPublicKey: String,
    val endpointHost: String,
    val endpointPort: Int,
    val clientIpv4: String,
    val clientIpv6: String?,
    val mtu: Int = 1280
) {
    fun toJson(): String = Gson().toJson(this)

    companion object {
        private val gson = Gson()

        fun fromJson(raw: String): WarpConfig? = runCatching {
            val config = gson.fromJson(raw, WarpConfig::class.java)
            config.takeIf {
                it.deviceId.isNotBlank() &&
                    it.privateKey.isNotBlank() &&
                    it.peerPublicKey.isNotBlank() &&
                    it.clientIpv4.isNotBlank()
            }
        }.getOrNull()
    }
}

/**
 * Estat visible del túnel selectiu.
 */
sealed class WarpTunnelState {
    data object Disabled : WarpTunnelState()
    data object Starting : WarpTunnelState()
    data object Running : WarpTunnelState()
    data object ExternalVpn : WarpTunnelState()
    data class Error(val message: String) : WarpTunnelState()
}
