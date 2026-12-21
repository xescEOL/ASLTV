package com.xesc.asltv.desktop.data

import com.xesc.asltv.desktop.util.EpgParser
import com.xesc.asltv.desktop.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.util.zip.GZIPInputStream

/**
 * Guia de programació (EPG) amb SQLite. Mateixa lògica que EpgRepository d'Android.
 */
class EpgRepository {
    private val dbFile = File(AppPaths.dataDir, "epg.db")
    private val lock = Any()
    private val loadedEpgFiles = mutableSetOf<String>()
    private val connection: Connection by lazy {
        DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}").also { conn ->
            conn.createStatement().use { st ->
                st.executeUpdate(
                    """CREATE TABLE IF NOT EXISTS epg_programs (
                        channel_id TEXT NOT NULL,
                        start_time INTEGER NOT NULL,
                        end_time INTEGER NOT NULL,
                        title TEXT NOT NULL,
                        description TEXT NOT NULL DEFAULT '',
                        category TEXT NOT NULL DEFAULT '',
                        PRIMARY KEY (channel_id, start_time)
                    )"""
                )
                st.executeUpdate("CREATE INDEX IF NOT EXISTS idx_epg_time ON epg_programs(start_time, end_time)")
            }
        }
    }

    suspend fun refreshEpg(baseUrl: String, epgfile: String): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            if (epgfile.isBlank()) return@runCatching 0
            val actualFile = if (epgfile.contains("epg_ripper_ES2.xml.gz")) {
                epgfile.replace("epg_ripper_ES2", "epg_ripper_ES1")
            } else epgfile
            val base = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
            val fullUrl = "$base$actualFile"
            if (fullUrl in loadedEpgFiles) return@runCatching 0

            val bytes = fetchBytes(fullUrl)
            val decompressed = if (fullUrl.endsWith(".gz", ignoreCase = true)) {
                GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }
            } else bytes

            synchronized(lock) {
                if (loadedEpgFiles.isEmpty()) {
                    connection.createStatement().use { it.executeUpdate("DELETE FROM epg_programs") }
                }
                connection.createStatement().use {
                    it.executeUpdate("DELETE FROM epg_programs WHERE end_time < ${System.currentTimeMillis() - 86_400_000L}")
                }
                val sql = "INSERT OR REPLACE INTO epg_programs(channel_id,start_time,end_time,title,description,category) VALUES (?,?,?,?,?,?)"
                var total = 0
                var batchCount = 0
                connection.autoCommit = false
                val ps = connection.prepareStatement(sql)
                try {
                    EpgParser.parseStreaming(ByteArrayInputStream(decompressed)) { p ->
                        ps.setString(1, p.channelId)
                        ps.setLong(2, p.startTime)
                        ps.setLong(3, p.endTime)
                        ps.setString(4, p.title)
                        ps.setString(5, p.description)
                        ps.setString(6, p.category)
                        ps.addBatch()
                        total++
                        batchCount++
                        if (batchCount >= 500) {
                            ps.executeBatch()
                            batchCount = 0
                        }
                    }
                    if (batchCount > 0) ps.executeBatch()
                    connection.commit()
                } catch (e: Exception) {
                    connection.rollback()
                    throw e
                } finally {
                    ps.close()
                    connection.autoCommit = true
                }
                loadedEpgFiles.add(fullUrl)
                Log.i("EpgRepository", "EPG carregat: $actualFile ($total programes)")
                total
            }
        }.onFailure { Log.e("EpgRepository", "Error carregant EPG: ${it.message}") }
    }

    private fun fetchBytes(url: String): ByteArray {
        val request = Request.Builder().url(url).header("User-Agent", "ASLTV").build()
        Network.http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw Exception("HTTP ${response.code}")
            return response.body?.bytes() ?: throw Exception("Resposta buida")
        }
    }

    fun getProgramsForChannels(channelIds: List<String>, now: Long, until: Long): List<EpgProgram> {
        if (channelIds.isEmpty()) return emptyList()
        val placeholders = channelIds.joinToString(",") { "?" }
        val sql = "SELECT channel_id,start_time,end_time,title,description,category FROM epg_programs " +
                "WHERE channel_id IN ($placeholders) AND end_time > ? AND start_time < ? ORDER BY start_time ASC"
        synchronized(lock) {
            connection.prepareStatement(sql).use { ps ->
                channelIds.forEachIndexed { i, id -> ps.setString(i + 1, id) }
                ps.setLong(channelIds.size + 1, now)
                ps.setLong(channelIds.size + 2, until)
                ps.executeQuery().use { rs -> return readList(rs) }
            }
        }
    }

    fun getChannelEpgInfo(epgId: String?, offsetHours: Int = 0, now: Long = System.currentTimeMillis()): EpgChannelInfo {
        if (epgId.isNullOrBlank()) return EpgChannelInfo(null, emptyList())
        val programs = getProgramsInRange(epgId, now - 24 * 3_600_000L, now + 24 * 3_600_000L)
        val shifted = if (offsetHours != 0) programs.map { it.withOffset(-offsetHours) } else programs
        val current = shifted.firstOrNull { it.startTime <= now && it.endTime > now }
        val upcoming = shifted.filter { it.startTime >= (current?.endTime ?: now) }
            .filter { it != current }
            .take(20)
        return EpgChannelInfo(current, upcoming)
    }

    fun getProgramsInRange(channelId: String, from: Long, to: Long): List<EpgProgram> {
        val sql = "SELECT channel_id,start_time,end_time,title,description,category FROM epg_programs " +
                "WHERE channel_id = ? AND end_time > ? AND start_time < ? ORDER BY start_time ASC"
        synchronized(lock) {
            connection.prepareStatement(sql).use { ps ->
                ps.setString(1, channelId)
                ps.setLong(2, from)
                ps.setLong(3, to)
                ps.executeQuery().use { rs -> return readList(rs) }
            }
        }
    }

    private fun readList(rs: java.sql.ResultSet): List<EpgProgram> {
        val list = mutableListOf<EpgProgram>()
        while (rs.next()) {
            list.add(
                EpgProgram(
                    channelId = rs.getString(1),
                    startTime = rs.getLong(2),
                    endTime = rs.getLong(3),
                    title = rs.getString(4),
                    description = rs.getString(5) ?: "",
                    category = rs.getString(6) ?: ""
                )
            )
        }
        return list
    }

    fun clearLoadedCache() {
        loadedEpgFiles.clear()
    }

    fun close() {
        runCatching { connection.close() }
    }
}
