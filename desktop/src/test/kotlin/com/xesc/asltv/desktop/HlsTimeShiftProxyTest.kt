package com.xesc.asltv.desktop

import com.sun.net.httpserver.HttpServer
import com.xesc.asltv.desktop.data.AppPaths
import com.xesc.asltv.desktop.player.HlsTimeShiftProxy
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetSocketAddress
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HlsTimeShiftProxyTest {
    private fun mediaPlaylist(seqs: LongRange): String = buildString {
        appendLine("#EXTM3U")
        appendLine("#EXT-X-VERSION:3")
        appendLine("#EXT-X-TARGETDURATION:6")
        appendLine("#EXT-X-MEDIA-SEQUENCE:${seqs.first}")
        seqs.forEach { seq ->
            appendLine("#EXTINF:6.0,")
            appendLine("/seg/$seq.ts")
        }
    }

    private fun waitUntil(timeoutMs: Long = 5000, cond: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return true
            Thread.sleep(50)
        }
        return cond()
    }

    @Test
    fun proxyServesDelayedPlaylistAndFollowsLive() = runBlocking {
        val tmpDir = File(System.getProperty("java.io.tmpdir"), "asltv-proxy-test-${System.nanoTime()}").apply { mkdirs() }
        System.setProperty("asltv.data.dir", tmpDir.absolutePath)
        AppPaths.dataDir.mkdirs()

        val seqStart = java.util.concurrent.atomic.AtomicLong(100L)
        val seqCount = java.util.concurrent.atomic.AtomicInteger(10)
        val origin = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        origin.createContext("/media.m3u8") { ex ->
            val start = seqStart.get()
            val body = mediaPlaylist(start until start + seqCount.get()).toByteArray()
            ex.responseHeaders.add("Content-Type", "application/vnd.apple.mpegurl")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        origin.createContext("/seg/") { ex ->
            val seq = ex.requestURI.path.substringAfterLast('/').removeSuffix(".ts")
            val bytes = "SEG$seq".toByteArray()
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        origin.start()
        val base = "http://127.0.0.1:${origin.address.port}"

        val proxy = HlsTimeShiftProxy("$base/media.m3u8", initialDelaySeconds = 12)
        try {
            proxy.start()
            assertTrue(waitUntil { proxy.isReady() }, "el proxy hauria d'estar llest")
            assertTrue(proxy.prepareDelay(12), "hauria de tenir historial suficient per a 12s")
            proxy.setDelay(12)

            val playlistUrl = proxy.localPlaylistUrl(1)
            val p1 = URL(playlistUrl).readText()
            // Amb retard inicial 12s el proxy descarrega l'última finestra suficient (104..109).
            // Retard 12s -> exclou 108 i 109; la resta és 104..107.
            assertTrue(p1.contains("#EXT-X-MEDIA-SEQUENCE:104"), p1)
            assertTrue(p1.contains("/seg/107.ts"), p1)
            assertFalse(p1.contains("/seg/108.ts"), p1)
            assertFalse(p1.contains("/seg/109.ts"), p1)
            assertEquals(4, Regex("/seg/").findAll(p1).count())

            // Els segments locals es serveixen amb el contingut del segment original.
            val localPort = playlistUrl.substringAfter("127.0.0.1:").substringBefore("/")
            val localSeg = URL("http://127.0.0.1:$localPort/seg/104.ts").readText()
            assertEquals("SEG104", localSeg)

            // Sense retard, la playlist acaba a l'últim segment (109) amb finestra 104..109.
            proxy.setDelay(0)
            val p0 = URL(proxy.localPlaylistUrl(2)).readText()
            assertTrue(p0.contains("#EXT-X-MEDIA-SEQUENCE:104"), p0)
            assertTrue(p0.contains("/seg/109.ts"), p0)

            // Avança el directe amb dos segments nous (110, 111) i comprova que el proxy els descarrega.
            seqStart.set(102L)
            seqCount.set(10) // 102..111
            assertTrue(waitUntil(6000) { proxy.availableHistorySeconds() > 47.9 }, "historial=${proxy.availableHistorySeconds()}")
            proxy.setDelay(12)
            val p2 = URL(proxy.localPlaylistUrl(3)).readText()
            // Amb historial 104..111 i retard 12s, exclou 110 i 111 -> acaba a 109.
            assertTrue(p2.contains("/seg/109.ts"), p2)
            assertFalse(p2.contains("/seg/110.ts"), p2)
            assertFalse(p2.contains("/seg/111.ts"), p2)
        } finally {
            proxy.stop()
            origin.stop(0)
            tmpDir.deleteRecursively()
        }
    }
}
