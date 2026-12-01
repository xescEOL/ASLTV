package com.xesc.asltv.warp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Prova mínima de SOCKS5 contra el proxy local de wireproxy.
 *
 * Connectar a un domini de la plantilla és una prova real del túnel: tot el
 * que arriba al SOCKS5 de wireproxy s'encamina per WARP.
 */
object WarpSocks5 {

    data class Result(
        val ok: Boolean,
        val latencyMs: Long,
        val message: String
    )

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

                output.write(byteArrayOf(0x05, 0x01, 0x02))
                output.flush()
                val method = ByteArray(2)
                input.readFully(method)
                if (method[0] != 0x05.toByte() || method[1] != 0x02.toByte()) {
                    return@runCatching Result(
                        false,
                        System.currentTimeMillis() - started,
                        "El proxy local no accepta autenticació"
                    )
                }

                val userBytes = user.toByteArray(Charsets.UTF_8)
                val passBytes = password.toByteArray(Charsets.UTF_8)
                output.write(byteArrayOf(0x01, userBytes.size.toByte()))
                output.write(userBytes)
                output.write(byteArrayOf(passBytes.size.toByte()))
                output.write(passBytes)
                output.flush()
                val auth = ByteArray(2)
                input.readFully(auth)
                if (auth[1] != 0x00.toByte()) {
                    return@runCatching Result(
                        false,
                        System.currentTimeMillis() - started,
                        "Autenticació del proxy rebutjada"
                    )
                }

                val hostBytes = targetHost.toByteArray(Charsets.UTF_8)
                output.write(byteArrayOf(0x05, 0x01, 0x00, 0x03, hostBytes.size.toByte()))
                output.write(hostBytes)
                output.write(byteArrayOf((targetPort shr 8).toByte(), targetPort.toByte()))
                output.flush()

                val reply = ByteArray(4)
                input.readFully(reply)
                if (reply[1] != 0x00.toByte()) {
                    return@runCatching Result(
                        false,
                        System.currentTimeMillis() - started,
                        "El túnel no ha pogut connectar (SOCKS5 ${reply[1]})"
                    )
                }
                when (reply[3].toInt()) {
                    0x01 -> input.readFully(ByteArray(4 + 2))
                    0x03 -> {
                        val len = input.readUnsignedByte()
                        input.readFully(ByteArray(len + 2))
                    }
                    0x04 -> input.readFully(ByteArray(16 + 2))
                }
                Result(
                    true,
                    System.currentTimeMillis() - started,
                    "Túnel operatiu"
                )
            }
        }.getOrElse { error ->
            Result(
                false,
                System.currentTimeMillis() - started,
                error.message ?: "No s'ha pogut provar el túnel"
            )
        }
    }
}
