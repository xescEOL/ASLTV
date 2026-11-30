package com.xesc.asltv.acestream

import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

internal object EngineHttp {

    data class Response(val code: Int, val body: String)

    fun baseUrl(host: String, port: Int): String {
        val formattedHost = if (host.contains(":") && !host.startsWith("[")) "[$host]" else host
        return "http://$formattedHost:$port"
    }

    fun get(
        host: String,
        port: Int,
        path: String,
        connectTimeoutMs: Int = 700,
        readTimeoutMs: Int = 1_200,
        maxBytes: Int = 16_384
    ): Response? {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(baseUrl(host, port) + path)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "ASLTV")
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { reader ->
                val builder = StringBuilder()
                val buffer = CharArray(2048)
                while (builder.length < maxBytes) {
                    val read = reader.read(buffer, 0, minOf(buffer.size, maxBytes - builder.length))
                    if (read <= 0) break
                    builder.append(buffer, 0, read)
                }
                builder.toString()
            }.orEmpty()
            Response(code, body)
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    fun tcpOpen(host: String, port: Int, timeoutMs: Int = 450): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                true
            }
        } catch (_: Exception) {
            false
        }
    }
}
