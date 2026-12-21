package com.xesc.asltv.desktop.util

import com.xesc.asltv.desktop.data.EpgProgram
import com.xesc.asltv.desktop.data.sanitizeEpgId
import java.net.URI
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Valors permesos per al retard de sincronització (negatiu: vídeo, positiu: àudio). */
object DelayLimits {
    const val MIN_VIDEO_DELAY_SECONDS = -40
    const val MAX_AUDIO_DELAY_SECONDS = 180
    fun clamp(seconds: Int): Int = seconds.coerceIn(MIN_VIDEO_DELAY_SECONDS, MAX_AUDIO_DELAY_SECONDS)
}

data class DelayPlan(
    val audioCatchUpSeconds: Int = 0,
    val videoCatchUpSeconds: Int = 0,
    val audioPauseSeconds: Int = 0,
    val videoPauseSeconds: Int = 0
) {
    val isEmpty: Boolean
        get() = audioCatchUpSeconds == 0 && videoCatchUpSeconds == 0 &&
                audioPauseSeconds == 0 && videoPauseSeconds == 0
}

fun planDelayChange(currentSeconds: Int, targetSeconds: Int): DelayPlan {
    val current = DelayLimits.clamp(currentSeconds)
    val target = DelayLimits.clamp(targetSeconds)
    if (current == target) return DelayPlan()

    if (current > 0 && target > 0) {
        return if (target > current) DelayPlan(audioPauseSeconds = target - current)
        else DelayPlan(audioCatchUpSeconds = current - target)
    }
    if (current < 0 && target < 0) {
        return if (target < current) DelayPlan(videoPauseSeconds = current - target)
        else DelayPlan(videoCatchUpSeconds = target - current)
    }
    return DelayPlan(
        audioCatchUpSeconds = if (current > 0) current else 0,
        videoCatchUpSeconds = if (current < 0) -current else 0,
        audioPauseSeconds = if (target > 0) target else 0,
        videoPauseSeconds = if (target < 0) -target else 0
    )
}

/** Clau estable per recordar l'àudio d'un canal (compartida entre mirrors). */
object ChannelKey {
    fun from(name: String?, url: String): String {
        val cleanName = name
            ?.let { stripFlags(it) }
            ?.trim()
            ?.replace(Regex("\\s+"), " ")
            ?.lowercase(Locale.ROOT)
            .orEmpty()
        return if (cleanName.isNotBlank() && cleanName != "asltv") "name:$cleanName"
        else "url:${url.trim().lowercase(Locale.ROOT)}"
    }

    private fun stripFlags(value: String): String {
        val result = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val codePoint = value.codePointAt(index)
            val charCount = Character.charCount(codePoint)
            when {
                codePoint in 0x1F1E6..0x1F1FF -> index += charCount
                codePoint == 0x1F3F4 -> {
                    index += charCount
                    while (index < value.length) {
                        val next = value.codePointAt(index)
                        index += Character.charCount(next)
                        if (next == 0xE007F) break
                    }
                }
                else -> {
                    result.appendCodePoint(codePoint)
                    index += charCount
                }
            }
        }
        return result.toString()
    }
}

/** Selecciona la playlist d'àudio d'un manifest HLS mestres de YouTube. */
object HlsAudioSelector {
    private val attributeRegex = Regex("""([A-Z0-9-]+)=("[^"]*"|[^,]*)""")

    fun selectAudioPlaylist(masterPlaylist: String, masterUrl: String): String? {
        val audioRenditions = masterPlaylist.lineSequence()
            .filter { it.startsWith("#EXT-X-MEDIA:") }
            .map { parseAttributes(it.removePrefix("#EXT-X-MEDIA:")) }
            .filter { it["TYPE"].equals("AUDIO", ignoreCase = true) }
            .filter { !it["URI"].isNullOrBlank() }
            .toList()
        if (audioRenditions.isEmpty()) return null

        val bestAudioGroup = masterPlaylist.lineSequence()
            .filter { it.startsWith("#EXT-X-STREAM-INF:") }
            .map { parseAttributes(it.removePrefix("#EXT-X-STREAM-INF:")) }
            .mapNotNull { attrs ->
                val bandwidth = attrs["BANDWIDTH"]?.toLongOrNull() ?: return@mapNotNull null
                val group = attrs["AUDIO"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                bandwidth to group
            }
            .maxByOrNull { it.first }
            ?.second

        val preferred = bestAudioGroup?.let { g -> audioRenditions.filter { it["GROUP-ID"] == g } }.orEmpty()
        val candidates = preferred.ifEmpty { audioRenditions }
        val chosen = candidates.firstOrNull { it["DEFAULT"].equals("YES", ignoreCase = true) }
            ?: candidates.firstOrNull { it["AUTOSELECT"].equals("YES", ignoreCase = true) }
            ?: candidates.first()
        return resolveUrl(masterUrl, chosen.getValue("URI"))
    }

    internal fun parseAttributes(input: String): Map<String, String> =
        attributeRegex.findAll(input).associate { m ->
            m.groupValues[1] to m.groupValues[2].removeSurrounding("\"")
        }

    internal fun resolveUrl(baseUrl: String, url: String): String? = try {
        URI(baseUrl).resolve(url).toString()
    } catch (_: Exception) {
        if (url.startsWith("http://") || url.startsWith("https://")) url else null
    }
}

/** Utilitats per identificar i normalitzar enllaços d'AceStream. */
object AceStreamContent {
    private val contentId = Regex("^[0-9a-fA-F]{40}$")

    fun isAceStream(raw: String?): Boolean = extractId(raw) != null

    fun extractId(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        if (contentId.matches(value)) return value.lowercase()

        val withoutScheme = when {
            value.startsWith("acestream://", ignoreCase = true) -> value.substring(12)
            value.startsWith("acestream:", ignoreCase = true) -> value.substring(10)
            else -> value
        }.trim().trim('/')
        if (contentId.matches(withoutScheme)) return withoutScheme.lowercase()

        return try {
            val uri = URI(value)
            if (!uri.scheme.equals("acestream", ignoreCase = true)) return null
            // Els enllaços opacs (acestream:?content_id=...) no tenen rawQuery a java.net.URI.
            val query = uri.rawQuery ?: uri.schemeSpecificPart.substringAfter('?', "")
            val params = parseQuery(query)
            val candidate = (params["content_id"] ?: params["contentId"] ?: params["id"])
                ?.trim()?.trim('/')
            if (candidate != null && contentId.matches(candidate)) candidate.lowercase() else null
        } catch (_: Exception) {
            null
        }
    }

    private fun parseQuery(query: String?): Map<String, String> {
        if (query.isNullOrBlank()) return emptyMap()
        return query.split("&").mapNotNull { part ->
            val idx = part.indexOf('=')
            if (idx <= 0) null else {
                val key = java.net.URLDecoder.decode(part.substring(0, idx), Charsets.UTF_8)
                val value = java.net.URLDecoder.decode(part.substring(idx + 1), Charsets.UTF_8)
                key to value
            }
        }.toMap()
    }
}

sealed interface ManualContent {
    data class AceStream(val id: String) : ManualContent
    data class Iptv(val url: String) : ManualContent
    data class Invalid(val reason: String) : ManualContent
}

object ManualContentParser {
    private val urlSchemes = setOf("http", "https", "rtsp", "rtmp", "mms")

    fun parse(raw: String): ManualContent {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ManualContent.Invalid("Enganxa un codi AceStream o una URL IPTV.")

        val compactAce = trimmed.filterNot { it.isWhitespace() }
        AceStreamContent.extractId(compactAce)?.let { return ManualContent.AceStream(it) }

        val candidate = if (trimmed.startsWith("//")) "http:$trimmed" else trimmed
        val uri = try {
            URI(candidate)
        } catch (_: Exception) {
            null
        }
        if (uri == null && candidate.contains("://")) {
            return ManualContent.Invalid("L'enllaç no és vàlid.")
        }

        val scheme = uri?.scheme?.lowercase(Locale.ROOT)
        if (scheme != null) {
            if (scheme !in urlSchemes) {
                return ManualContent.Invalid("Esquema no suportat. Fes servir http, https, rtsp o rtmp.")
            }
            if (uri.host.isNullOrBlank()) return ManualContent.Invalid("La URL no té un servidor vàlid.")
            return ManualContent.Iptv(candidate)
        }

        // URL sense esquema: només l'acceptem si sembla un host:port o un domini.
        if (!trimmed.contains(" ") && !trimmed.contains("://") &&
            (trimmed.contains(".") || trimmed.contains(":"))
        ) {
            val withHttp = "http://$trimmed"
            val withScheme = try { URI(withHttp) } catch (_: Exception) { null }
            if (withScheme?.host?.isNotBlank() == true) return ManualContent.Iptv(withHttp)
        }
        return ManualContent.Invalid("No sembla un codi AceStream ni una URL IPTV vàlida.")
    }
}

/** Parser XMLTV equivalent al d'Android (StAX del JDK). */
object EpgParser {
    fun parseStreaming(input: java.io.InputStream, onProgram: (EpgProgram) -> Unit): Int {
        var count = 0
        try {
            val factory = javax.xml.stream.XMLInputFactory.newInstance()
            factory.setProperty(javax.xml.stream.XMLInputFactory.IS_COALESCING, true)
            factory.setProperty(javax.xml.stream.XMLInputFactory.SUPPORT_DTD, false)
            factory.setProperty(javax.xml.stream.XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
            val reader = factory.createXMLStreamReader(input, "UTF-8")
            var channelId = ""
            var start = 0L
            var stop = 0L
            var title = StringBuilder()
            var desc = StringBuilder()
            var category = StringBuilder()
            var inTitle = false
            var inDesc = false
            var inCategory = false
            var inProgramme = false

            while (reader.hasNext()) {
                when (reader.next()) {
                    javax.xml.stream.XMLStreamConstants.START_ELEMENT -> when (reader.localName) {
                        "programme" -> {
                            inProgramme = true
                            channelId = reader.getAttributeValue(null, "channel")?.sanitizeEpgId() ?: ""
                            start = parseDate(reader.getAttributeValue(null, "start"))
                            stop = parseDate(reader.getAttributeValue(null, "stop"))
                            title = StringBuilder(); desc = StringBuilder(); category = StringBuilder()
                        }
                        "title" -> if (inProgramme) inTitle = true
                        "desc" -> if (inProgramme) inDesc = true
                        "category" -> if (inProgramme) inCategory = true
                    }
                    javax.xml.stream.XMLStreamConstants.CHARACTERS,
                    javax.xml.stream.XMLStreamConstants.CDATA -> if (inProgramme) {
                        val text = reader.text ?: ""
                        when {
                            inTitle -> title.append(text)
                            inDesc -> desc.append(text)
                            inCategory -> category.append(text)
                        }
                    }
                    javax.xml.stream.XMLStreamConstants.END_ELEMENT -> when (reader.localName) {
                        "programme" -> {
                            inProgramme = false
                            val t = title.toString().trim()
                            if (channelId.isNotBlank() && t.isNotBlank()) {
                                onProgram(
                                    EpgProgram(
                                        channelId = channelId,
                                        startTime = start,
                                        endTime = stop,
                                        title = t,
                                        description = desc.toString().trim(),
                                        category = category.toString().trim()
                                    )
                                )
                                count++
                            }
                        }
                        "title" -> inTitle = false
                        "desc" -> inDesc = false
                        "category" -> inCategory = false
                    }
                }
            }
            reader.close()
        } catch (e: Exception) {
            Log.w("EpgParser", "Error al parsear XMLTV: ${e.message}")
        }
        return count
    }

    private fun parseDate(value: String?): Long {
        if (value.isNullOrBlank()) return 0L
        val v = value.trim()
        return try {
            val datePart = if (v.length >= 14) v.substring(0, 14) else return 0L
            val ldt = LocalDateTime.parse(datePart, DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
            ldt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        } catch (_: Exception) {
            0L
        }
    }
}

/** Detecció d'emojis de bandera de país als noms de canal (com a FlagHelper d'Android). */
object FlagHelper {
    private fun isRegionalIndicator(cp: Int) = cp in 0x1F1E6..0x1F1FF

    fun extractFlag(channelName: String): String? {
        var i = 0
        while (i < channelName.length) {
            val cp = channelName.codePointAt(i)
            if (isRegionalIndicator(cp)) {
                val next = i + Character.charCount(cp)
                if (next < channelName.length) {
                    val cp2 = channelName.codePointAt(next)
                    if (isRegionalIndicator(cp2)) {
                        val end = next + Character.charCount(cp2)
                        return channelName.substring(i, end)
                    }
                }
            }
            i += Character.charCount(cp)
        }
        return null
    }

    fun nameWithoutFlag(channelName: String): String {
        var result = channelName
        while (true) {
            val flag = extractFlag(result) ?: break
            result = result.replace(flag, "")
        }
        return result.trim()
    }
}

/** Log amb memòria per a la interfície i fitxer a %LOCALAPPDATA%\ASLTV\logs\asltv.log. */
object Log {
    private const val MAX = 600
    private const val MAX_LOG_BYTES = 4L * 1024 * 1024
    private val lines = ArrayDeque<String>()
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<(String) -> Unit>()
    private val fileLock = Any()

    fun d(tag: String, message: String) = add("D/$tag: $message")
    fun i(tag: String, message: String) = add("I/$tag: $message")
    fun w(tag: String, message: String, error: Throwable? = null) {
        add("W/$tag: $message" + (error?.message?.let { " ($it)" } ?: ""))
    }
    fun e(tag: String, message: String, error: Throwable? = null) {
        add("E/$tag: $message" + (error?.message?.let { " ($it)" } ?: ""))
    }

    private fun add(line: String) {
        val stamped = "${java.time.LocalDateTime.now().withNano(0)} $line"
        synchronized(lines) {
            if (lines.size >= MAX) lines.removeFirst()
            lines.addLast(stamped)
        }
        writeToFile(stamped)
        listeners.forEach { runCatching { it(stamped) } }
    }

    private fun writeToFile(line: String) {
        synchronized(fileLock) {
            runCatching {
                val dir = com.xesc.asltv.desktop.data.AppPaths.logsDir
                val file = java.io.File(dir, "asltv.log")
                if (file.length() > MAX_LOG_BYTES) {
                    val old = java.io.File(dir, "asltv.old.log")
                    if (old.exists()) old.delete()
                    file.renameTo(old)
                }
                file.appendText(line + "\n", Charsets.UTF_8)
            }
        }
    }

    fun recent(): List<String> = synchronized(lines) { lines.toList() }
    fun onLine(listener: (String) -> Unit) { listeners.add(listener) }
    fun logFile(): java.io.File = java.io.File(com.xesc.asltv.desktop.data.AppPaths.logsDir, "asltv.log")
}
