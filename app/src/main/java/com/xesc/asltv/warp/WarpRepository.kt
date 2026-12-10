package com.xesc.asltv.warp

import android.content.Context
import android.util.Base64
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.bouncycastle.math.ec.rfc7748.X25519
import java.io.IOException
import java.security.SecureRandom
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * Registre i persistència del compte WARP d'ASLTV.
 *
 * L'API no és oficial; segueix el contracte que fa servir el client Android de
 * Cloudflare (6.38.9). Si Cloudflare canvia el contracte, caldrà actualitzar-ho.
 */
class WarpRepository(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    fun config(): WarpConfig? {
        val raw = prefs.getString(KEY_CONFIG, null) ?: return null
        return WarpConfig.fromJson(raw)
    }

    fun saveConfig(config: WarpConfig) {
        prefs.edit().putString(KEY_CONFIG, config.toJson()).apply()
    }

    fun clearConfig() {
        prefs.edit().remove(KEY_CONFIG).apply()
    }

    fun autoStart(): Boolean = prefs.getBoolean(
        KEY_AUTO_START,
        prefs.getBoolean(KEY_ENABLED_LEGACY, true)
    )

    fun setAutoStart(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_START, enabled).apply()
    }

    fun proxyPort(): Int = prefs.getInt(KEY_PROXY_PORT, 0)

    fun setProxyPort(port: Int) {
        prefs.edit().putInt(KEY_PROXY_PORT, port).apply()
    }

    fun lastGoodEndpoint(): WarpEndpoint? {
        val raw = prefs.getString(KEY_LAST_ENDPOINT, null) ?: return null
        val parts = raw.split('|', limit = 2)
        val host = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return null
        val port = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        return WarpEndpoint(host, port)
    }

    fun setLastGoodEndpoint(endpoint: WarpEndpoint) {
        prefs.edit()
            .putString(KEY_LAST_ENDPOINT, "${endpoint.host}|${endpoint.port}")
            .apply()
    }

    fun clearLastGoodEndpoint() {
        prefs.edit().remove(KEY_LAST_ENDPOINT).apply()
    }

    fun credentials(): Pair<String, String> {
        val user = prefs.getString(KEY_AUTH_USER, null)
        val pass = prefs.getString(KEY_AUTH_PASS, null)
        if (!user.isNullOrBlank() && !pass.isNullOrBlank()) return user to pass
        val random = SecureRandom()
        val newUser = "asltv" + random.nextInt(1_000_000)
        val bytes = ByteArray(18).also(random::nextBytes)
        val newPass = Base64.encodeToString(bytes, Base64.NO_WRAP or Base64.URL_SAFE)
        prefs.edit().putString(KEY_AUTH_USER, newUser).putString(KEY_AUTH_PASS, newPass).apply()
        return newUser to newPass
    }

    /**
     * Retorna el compte desat o en registra un de nou. Ha de cridar-se fora del
     * fil principal.
     */
    fun ensureConfig(): WarpConfig {
        config()?.let { return it }
        return register()
    }

    fun renew(): WarpConfig {
        clearConfig()
        return register()
    }

    private fun register(): WarpConfig {
        val random = SecureRandom()
        val privateKeyBytes = ByteArray(32).also { X25519.generatePrivateKey(random, it) }
        val publicKeyBytes = ByteArray(32).also { X25519.generatePublicKey(privateKeyBytes, 0, it, 0) }
        val privateKey = Base64.encodeToString(privateKeyBytes, Base64.NO_WRAP)
        val publicKey = Base64.encodeToString(publicKeyBytes, Base64.NO_WRAP)

        val body = JsonObject().apply {
            addProperty("fcm_token", "")
            addProperty("install_id", "")
            addProperty("key", publicKey)
            addProperty("locale", "en_US")
            addProperty("model", "ASLTV")
            addProperty("serial_number", "")
            addProperty("tos", Instant.now().toString())
            addProperty("os_version", "16.0.0")
            addProperty("key_type", "curve25519")
            addProperty("tunnel_type", "wireguard")
        }
        val request = Request.Builder()
            .url("$API_BASE/$API_VERSION/reg")
            .headers(defaultHeaders())
            .post(body.toString().toRequestBody(JSON))
            .build()
        val response = client.newCall(request).execute()
        response.use {
            if (!it.isSuccessful) {
                throw IOException("WARP registration failed: HTTP ${it.code}")
            }
            val raw = it.body?.string().orEmpty()
            val config = parseRegistration(raw, privateKey, publicKey)
            saveConfig(config)
            enableWarp(config)
            return config
        }
    }

    private fun parseRegistration(raw: String, privateKey: String, publicKey: String): WarpConfig {
        val root = JsonParser.parseString(raw).asJsonObject
        val deviceId = root.get("id")?.asString ?: throw IOException("WARP: missing device id")
        val token = root.get("token")?.asString ?: throw IOException("WARP: missing token")
        val config = root.getAsJsonObject("config") ?: throw IOException("WARP: missing config")
        val interfaceObj = config.getAsJsonObject("interface")
            ?: throw IOException("WARP: missing interface")
        val addresses = interfaceObj.getAsJsonObject("addresses")
            ?: throw IOException("WARP: missing addresses")
        val ipv4 = addresses.get("v4")?.takeUnless { it.isJsonNull }?.asString?.substringBefore('/')
            ?: throw IOException("WARP: missing IPv4")
        val ipv6 = addresses.get("v6")?.takeUnless { it.isJsonNull }?.asString?.substringBefore('/')
        val peers = config.getAsJsonArray("peers")
            ?: throw IOException("WARP: missing peers")
        val peer = peers.firstOrNull()?.asJsonObject
            ?: throw IOException("WARP: empty peers")
        val peerPublicKey = peer.get("public_key")?.asString
            ?: throw IOException("WARP: missing peer public key")
        val endpoint = peer.getAsJsonObject("endpoint")
        val host = endpoint?.get("v4")?.takeUnless { it.isJsonNull }?.asString
            ?.substringBefore(':')?.takeIf { it.isNotBlank() }
            ?: endpoint?.get("host")?.takeUnless { it.isJsonNull }?.asString
                ?.substringBefore(':')?.takeIf { it.isNotBlank() }
            ?: "162.159.192.1"
        val port = endpoint?.getAsJsonArray("ports")?.firstOrNull()?.asInt ?: 2408
        return WarpConfig(
            deviceId = deviceId,
            token = token,
            privateKey = privateKey,
            publicKey = publicKey,
            peerPublicKey = peerPublicKey,
            endpointHost = host,
            endpointPort = port,
            clientIpv4 = ipv4,
            clientIpv6 = ipv6,
            mtu = 1280
        )
    }

    private fun enableWarp(config: WarpConfig) {
        val body = JsonObject().apply { addProperty("warp_enabled", true) }
        val request = Request.Builder()
            .url("$API_BASE/$API_VERSION/reg/${config.deviceId}")
            .headers(defaultHeaders())
            .header("Authorization", "Bearer ${config.token}")
            .patch(body.toString().toRequestBody(JSON))
            .build()
        runCatching { client.newCall(request).execute().use { } }
    }

    private fun defaultHeaders() = okhttp3.Headers.Builder()
        .add("User-Agent", "1.1.1.1/6.38.9-5641 (Android 16.0.0)")
        .add("CF-Client-Version", "a-6.38.9-5641")
        .add("Accept", "application/json")
        .add("Connection", "Keep-Alive")
        .build()

    companion object {
        private const val PREFS = "warp_prefs"
        private const val KEY_CONFIG = "warp_config"
        private const val KEY_AUTO_START = "warp_auto_start"
        private const val KEY_ENABLED_LEGACY = "warp_enabled"
        private const val KEY_PROXY_PORT = "warp_proxy_port"
        private const val KEY_LAST_ENDPOINT = "warp_last_good_endpoint"
        private const val KEY_AUTH_USER = "warp_auth_user"
        private const val KEY_AUTH_PASS = "warp_auth_pass"
        private const val API_BASE = "https://api.cloudflareclient.com"
        private const val API_VERSION = "v0a5641"
        private val JSON = "application/json; charset=UTF-8".toMediaType()
    }
}
