package com.xesc.asltv.warp

import android.content.Context
import com.google.gson.JsonParser
import java.io.File
import java.net.InetAddress
import java.util.Locale

/**
 * Conjunt de destinacions de control que poden passar pel túnel.
 *
 * Els dominis i les IPs es guarden en forma canònica; els CIDR es validen i es
 * desen com `xarxa/prefix`. Les xarxes privades/locals es descarten sempre.
 */
data class WarpRouteSet(
    val domains: Set<String> = emptySet(),
    val ips: Set<String> = emptySet(),
    val cidrs: Set<String> = emptySet()
) {
    val size: Int get() = domains.size + ips.size + cidrs.size

    fun mergedWith(other: WarpRouteSet): WarpRouteSet = WarpRouteSet(
        domains = domains + other.domains,
        ips = ips + other.ips,
        cidrs = cidrs + other.cidrs
    )

    fun entries(): List<String> =
        (domains + ips + cidrs).sorted()
}

object WarpRoutes {

    private val ipv4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
    private val ipv6 = Regex("""^[0-9a-fA-F:]+$""")

    private val localCidrs: List<Cidr> by lazy {
        listOf(
            "0.0.0.0/8", "10.0.0.0/8", "100.64.0.0/10", "127.0.0.0/8",
            "169.254.0.0/16", "172.16.0.0/12", "192.168.0.0/16",
            "224.0.0.0/4", "240.0.0.0/4",
            "::1/128", "fc00::/7", "fe80::/10", "ff00::/8"
        ).mapNotNull(Cidr::parse)
    }

    fun bundled(context: Context): WarpRouteSet = runCatching {
        context.assets.open("warp/domains.json").bufferedReader().use { reader ->
            val resolver = JsonParser.parseReader(reader).asJsonObject
                .getAsJsonObject("resolver") ?: return@use WarpRouteSet()
            var routes = WarpRouteSet()
            resolver.keySet().forEach { key ->
                routes = routes.mergedWith(parseLine(key))
            }
            routes
        }
    }.getOrDefault(WarpRouteSet())

    fun parseFeed(text: String): WarpRouteSet {
        val domains = LinkedHashSet<String>()
        val ips = LinkedHashSet<String>()
        val cidrs = LinkedHashSet<String>()
        text.lineSequence().forEach { line ->
            parseInto(line, domains, ips, cidrs)
        }
        return WarpRouteSet(domains, ips, cidrs)
    }

    fun merge(base: WarpRouteSet, cached: WarpRouteSet, fresh: WarpRouteSet): WarpRouteSet =
        base.mergedWith(cached).mergedWith(fresh)

    fun writeControlRoutes(file: File, routes: WarpRouteSet) {
        file.parentFile?.mkdirs()
        file.writeText(
            buildString {
                appendLine("# ASLTV WARP control routes")
                routes.entries().forEach { appendLine(it) }
            }
        )
    }

    fun parseLine(raw: String): WarpRouteSet {
        val domains = LinkedHashSet<String>()
        val ips = LinkedHashSet<String>()
        val cidrs = LinkedHashSet<String>()
        parseInto(raw, domains, ips, cidrs)
        return WarpRouteSet(domains, ips, cidrs)
    }

    private fun parseInto(
        raw: String,
        domains: MutableSet<String>,
        ips: MutableSet<String>,
        cidrs: MutableSet<String>
    ) {
        var value = raw.trim()
        if (value.isEmpty() || value.startsWith("#") || value.startsWith("//")) return
        value = value.substringBefore('#').trim().lowercase(Locale.ROOT)
        value = value
            .removePrefix("https://")
            .removePrefix("http://")
            .removePrefix("||")
            .removePrefix("*.")
            .trim()
            .trimEnd('.', '^')
        if (value.isEmpty()) return

        if (value.contains('/')) {
            val host = value.substringBefore('/')
            val prefix = value.substringAfter('/')
            if (prefix.isNotEmpty() && prefix.all(Char::isDigit) &&
                (ipv4.matches(host) || (host.contains(':') && ipv6.matches(host)))
            ) {
                Cidr.parse(value)?.let { cidr ->
                    if (cidr.isAllowed()) cidrs.add(cidr.canonical)
                }
                return
            }
            value = host
        }
        parseIp(value)?.let { ip ->
            val address = ip.hostAddress ?: return
            if (!WarpRoutes.isLocalIp(ip)) {
                ips.add(address.lowercase(Locale.ROOT))
            }
            return
        }

        sanitizeDomain(value)?.let(domains::add)
    }

    private fun sanitizeDomain(value: String): String? {
        if (value.isEmpty() || value.length > 253 || isLocalName(value)) return null
        if (!value.contains('.') || value.startsWith('.') || value.endsWith('.')) return null
        for (label in value.split('.')) {
            if (label.isEmpty() || label.length > 63 ||
                label.startsWith('-') || label.endsWith('-') ||
                !label.all { it.isLetterOrDigit() || it == '-' }
            ) return null
        }
        return value
    }

    private fun parseIp(value: String): InetAddress? {
        val candidate = value.removePrefix("[").removeSuffix("]")
        if (!ipv4.matches(candidate) && !(candidate.contains(':') && ipv6.matches(candidate))) return null
        return runCatching { InetAddress.getByName(candidate) }.getOrNull()
    }

    private fun isLocalName(value: String): Boolean =
        value == "localhost" || value.endsWith(".local") ||
            value.endsWith(".localhost") || value.endsWith(".lan") ||
            value.endsWith(".home.arpa")

    private fun isLocalIp(ip: InetAddress): Boolean {
        if (ip.isAnyLocalAddress || ip.isLoopbackAddress || ip.isLinkLocalAddress ||
            ip.isSiteLocalAddress || ip.isMulticastAddress
        ) return true
        val bytes = ip.address
        if (bytes.size == 4) {
            val first = bytes[0].toInt() and 0xff
            val second = bytes[1].toInt() and 0xff
            if (first == 100 && second in 64..127) return true
            if (bytes.all { (it.toInt() and 0xff) == 0xff }) return true
        }
        if (bytes.size == 16 && (bytes[0].toInt() and 0xfe) == 0xfc) return true
        return false
    }

    data class Cidr(val address: ByteArray, val prefix: Int) {
        val canonical: String
            get() = "${InetAddress.getByAddress(address).hostAddress}/$prefix"

        fun isAllowed(): Boolean {
            val max = if (address.size == 4) 32 else 128
            if (prefix !in 0..max) return false
            if (WarpRoutes.isLocalIp(InetAddress.getByAddress(address))) return false
            return localCidrs.none { it.overlaps(this) }
        }

        fun contains(candidate: ByteArray): Boolean {
            if (address.size != candidate.size) return false
            return matchesPrefix(address, candidate, prefix)
        }

        fun overlaps(other: Cidr): Boolean {
            if (address.size != other.address.size) return false
            val bits = minOf(prefix, other.prefix)
            return matchesPrefix(address, other.address, bits)
        }

        companion object {
            fun parse(value: String): Cidr? {
                val (host, prefixText) = value.splitOnce('/') ?: return null
                val ip = runCatching { InetAddress.getByName(host.removePrefix("[").removeSuffix("]")) }
                    .getOrNull() ?: return null
                val prefix = prefixText.toIntOrNull() ?: return null
                val max = if (ip.address.size == 4) 32 else 128
                if (prefix !in 0..max) return null
                return Cidr(ip.address, prefix)
            }

            private fun String.splitOnce(separator: Char): Pair<String, String>? {
                val index = indexOf(separator)
                if (index <= 0 || index == lastIndex) return null
                return substring(0, index) to substring(index + 1)
            }

            private fun matchesPrefix(a: ByteArray, b: ByteArray, bits: Int): Boolean {
                val fullBytes = bits / 8
                for (i in 0 until fullBytes) {
                    if (a[i] != b[i]) return false
                }
                val remainder = bits % 8
                if (remainder == 0) return true
                val mask = (0xff shl (8 - remainder)) and 0xff
                return (a[fullBytes].toInt() and mask) == (b[fullBytes].toInt() and mask)
            }
        }
    }
}
