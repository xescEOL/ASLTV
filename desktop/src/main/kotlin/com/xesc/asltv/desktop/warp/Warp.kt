package com.xesc.asltv.desktop.warp

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.xesc.asltv.desktop.data.JsonFile
import com.xesc.asltv.desktop.data.Network
import com.xesc.asltv.desktop.data.plainGson
import com.xesc.asltv.desktop.engine.EngineAssets
import com.xesc.asltv.desktop.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.bouncycastle.math.ec.rfc7748.X25519
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.concurrent.TimeUnit

data class WarpConfig(
    val deviceId: String = "",
    val token: String = "",
    val privateKey: String = "",
    val publicKey: String = "",
    val peerPublicKey: String = "",
    val endpointHost: String = "162.159.192.1",
    val endpointPort: Int = 2408,
    val clientIpv4: String = "",
    val clientIpv6: String? = null,
    val mtu: Int = 1280
) {
    fun toJson(): String = plainGson.toJson(this)

    companion object {
        fun fromJson(raw: String): WarpConfig? = runCatching {
            val config = plainGson.fromJson(raw, WarpConfig::class.java)
            config.takeIf {
                it.deviceId.isNotBlank() && it.privateKey.isNotBlank() &&
                        it.peerPublicKey.isNotBlank() && it.clientIpv4.isNotBlank()
            }
        }.getOrNull()
    }
}

sealed class WarpTunnelState {
    data object Disabled : WarpTunnelState()
    data object Starting : WarpTunnelState()
    data object Running : WarpTunnelState()
    data class Error(val message: String) : WarpTunnelState()
}

data class WarpEndpoint(val host: String, val port: Int)

object WarpEndpointSelector {
    private val fallbacks = listOf(
        WarpEndpoint("engage.cloudflareclient.com", 2408),
        WarpEndpoint("162.159.192.1", 2408),
        WarpEndpoint("162.159.193.10", 2408),
        WarpEndpoint("162.159.195.1", 2408)
    )

    fun candidates(lastGood: WarpEndpoint?, configured: WarpEndpoint): List<WarpEndpoint> = buildList {
        lastGood?.let(::add)
        add(configured)
        addAll(fallbacks)
    }.distinct()
}

data class WarpStoreData(
    val config: WarpConfig? = null,
    val autoStart: Boolean = true,
    val proxyPort: Int = 0,
    val lastGoodEndpoint: String? = null,
    val authUser: String? = null,
    val authPass: String? = null
)

/** Registre i persistència del compte WARP (fitxer warp.json a %LOCALAPPDATA%/ASLTV). */
class WarpRepository {
    private val store = JsonFile(File(com.xesc.asltv.desktop.data.AppPaths.dataDir, "warp.json"), WarpStoreData::class.java) { WarpStoreData() }
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    fun config(): WarpConfig? = store.read().config

    fun saveConfig(config: WarpConfig) {
        val cur = store.read()
        store.write(cur.copy(config = config))
    }

    fun clearConfig() {
        store.write(store.read().copy(config = null))
    }

    fun autoStart(): Boolean = store.read().autoStart
    fun setAutoStart(enabled: Boolean) { store.write(store.read().copy(autoStart = enabled)) }
    fun proxyPort(): Int = store.read().proxyPort
    fun setProxyPort(port: Int) { store.write(store.read().copy(proxyPort = port)) }

    fun lastGoodEndpoint(): WarpEndpoint? {
        val raw = store.read().lastGoodEndpoint ?: return null
        val parts = raw.split('|', limit = 2)
        val host = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return null
        val port = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        return WarpEndpoint(host, port)
    }

    fun setLastGoodEndpoint(endpoint: WarpEndpoint) {
        store.write(store.read().copy(lastGoodEndpoint = "${endpoint.host}|${endpoint.port}"))
    }

    fun clearLastGoodEndpoint() {
        store.write(store.read().copy(lastGoodEndpoint = null))
    }

    fun credentials(): Pair<String, String> {
        val cur = store.read()
        if (!cur.authUser.isNullOrBlank() && !cur.authPass.isNullOrBlank()) return cur.authUser to cur.authPass
        val random = SecureRandom()
        val newUser = "asltv" + random.nextInt(1_000_000)
        val bytes = ByteArray(18).also(random::nextBytes)
        val newPass = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        store.write(cur.copy(authUser = newUser, authPass = newPass))
        return newUser to newPass
    }

    @Synchronized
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
        val encoder = Base64.getEncoder()
        val privateKey = encoder.encodeToString(privateKeyBytes)
        val publicKey = encoder.encodeToString(publicKeyBytes)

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
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("WARP registration failed: HTTP ${response.code}")
            val raw = response.body?.string().orEmpty()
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
        val interfaceObj = config.getAsJsonObject("interface") ?: throw IOException("WARP: missing interface")
        val addresses = interfaceObj.getAsJsonObject("addresses") ?: throw IOException("WARP: missing addresses")
        val ipv4 = addresses.get("v4")?.takeUnless { it.isJsonNull }?.asString?.substringBefore('/')
            ?: throw IOException("WARP: missing IPv4")
        val ipv6 = addresses.get("v6")?.takeUnless { it.isJsonNull }?.asString?.substringBefore('/')
        val peers = config.getAsJsonArray("peers") ?: throw IOException("WARP: missing peers")
        val peer = peers.firstOrNull()?.asJsonObject ?: throw IOException("WARP: empty peers")
        val peerPublicKey = peer.get("public_key")?.asString ?: throw IOException("WARP: missing peer public key")
        val endpoint = peer.getAsJsonObject("endpoint")
        val host = endpoint?.get("v4")?.takeUnless { it.isJsonNull }?.asString
            ?.substringBefore(':')?.takeIf { it.isNotBlank() }
            ?: endpoint?.get("host")?.takeUnless { it.isJsonNull }?.asString
                ?.substringBefore(':')?.takeIf { it.isNotBlank() }
            ?: "162.159.192.1"
        val port = endpoint?.getAsJsonArray("ports")?.firstOrNull()?.asInt ?: 2408
        return WarpConfig(
            deviceId = deviceId, token = token, privateKey = privateKey, publicKey = publicKey,
            peerPublicKey = peerPublicKey, endpointHost = host, endpointPort = port,
            clientIpv4 = ipv4, clientIpv6 = ipv6, mtu = 1280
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
        private const val API_BASE = "https://api.cloudflareclient.com"
        private const val API_VERSION = "v0a5641"
        private val JSON = "application/json; charset=UTF-8".toMediaType()
        const val PROXY_HOST = "127.0.0.1"
    }
}

object WarpSocks5 {
    data class Result(val ok: Boolean, val latencyMs: Long, val message: String)

    suspend fun probe(
        targetHost: String = "api.acestream.me",
        targetPort: Int = 80,
        proxyPort: Int,
        user: String,
        password: String,
        timeoutMs: Int = 12_000
    ): Result = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress("127.0.0.1", proxyPort), 4_000)
                socket.soTimeout = timeoutMs
                val input = DataInputStream(socket.getInputStream())
                val output = DataOutputStream(socket.getOutputStream())

                output.write(byteArrayOf(0x05, 0x01, 0x02)); output.flush()
                val method = ByteArray(2); input.readFully(method)
                if (method[0] != 0x05.toByte() || method[1] != 0x02.toByte()) {
                    return@runCatching Result(false, System.currentTimeMillis() - started, "El proxy local no accepta autenticació")
                }
                val userBytes = user.toByteArray(Charsets.UTF_8)
                val passBytes = password.toByteArray(Charsets.UTF_8)
                output.write(byteArrayOf(0x01, userBytes.size.toByte())); output.write(userBytes)
                output.write(byteArrayOf(passBytes.size.toByte())); output.write(passBytes); output.flush()
                val auth = ByteArray(2); input.readFully(auth)
                if (auth[1] != 0x00.toByte()) {
                    return@runCatching Result(false, System.currentTimeMillis() - started, "Autenticació del proxy rebutjada")
                }
                val hostBytes = targetHost.toByteArray(Charsets.UTF_8)
                output.write(byteArrayOf(0x05, 0x01, 0x00, 0x03, hostBytes.size.toByte()))
                output.write(hostBytes)
                output.write(byteArrayOf((targetPort shr 8).toByte(), targetPort.toByte())); output.flush()
                val reply = ByteArray(4); input.readFully(reply)
                if (reply[1] != 0x00.toByte()) {
                    return@runCatching Result(false, System.currentTimeMillis() - started, "El túnel no ha pogut connectar (SOCKS5 ${reply[1]})")
                }
                when (reply[3].toInt()) {
                    0x01 -> input.readFully(ByteArray(4 + 2))
                    0x03 -> { val len = input.readUnsignedByte(); input.readFully(ByteArray(len + 2)) }
                    0x04 -> input.readFully(ByteArray(16 + 2))
                }
                Result(true, System.currentTimeMillis() - started, "Túnel operatiu")
            }
        }.getOrElse { error ->
            Result(false, System.currentTimeMillis() - started, error.message ?: "No s'ha pogut provar el túnel")
        }
    }
}
