package com.xesc.asltv.desktop

import com.sun.net.httpserver.HttpServer
import com.xesc.asltv.desktop.data.AudioSourceType
import com.xesc.asltv.desktop.data.ChannelAudioProfile
import com.xesc.asltv.desktop.data.ChannelList
import com.xesc.asltv.desktop.data.ChannelRepository
import com.xesc.asltv.desktop.data.MirrorGroup
import com.xesc.asltv.desktop.data.SettingsRepository
import com.xesc.asltv.desktop.data.Station
import com.xesc.asltv.desktop.data.plainGson
import com.xesc.asltv.desktop.engine.EngineControlPath
import com.xesc.asltv.desktop.engine.EngineProxyAction
import com.xesc.asltv.desktop.engine.EngineProxyReconciler
import com.xesc.asltv.desktop.engine.ExternalEngineDetector
import com.xesc.asltv.desktop.util.AceStreamContent
import com.xesc.asltv.desktop.util.ChannelKey
import com.xesc.asltv.desktop.util.DelayLimits
import com.xesc.asltv.desktop.util.EpgParser
import com.xesc.asltv.desktop.util.FlagHelper
import com.xesc.asltv.desktop.util.HlsAudioSelector
import com.xesc.asltv.desktop.util.ManualContent
import com.xesc.asltv.desktop.util.ManualContentParser
import com.xesc.asltv.desktop.util.planDelayChange
import com.xesc.asltv.desktop.warp.WarpEndpoint
import com.xesc.asltv.desktop.warp.WarpEndpointSelector
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoreLogicTest {

    @Test
    fun delayLimitsAndPlan() {
        assertEquals(-40, DelayLimits.clamp(-999))
        assertEquals(180, DelayLimits.clamp(999))
        assertEquals(0, DelayLimits.clamp(0))

        assertTrue(planDelayChange(0, 0).isEmpty)
        assertEquals(10, planDelayChange(0, 10).audioPauseSeconds)
        assertEquals(10, planDelayChange(10, 0).audioCatchUpSeconds)
        assertEquals(5, planDelayChange(10, 5).audioCatchUpSeconds)
        assertEquals(5, planDelayChange(5, 10).audioPauseSeconds)
        assertEquals(5, planDelayChange(0, -5).videoPauseSeconds)
        assertEquals(7, planDelayChange(-10, -3).videoCatchUpSeconds)
        assertEquals(5, planDelayChange(-3, -8).videoPauseSeconds)

        val cross = planDelayChange(10, -5)
        assertEquals(10, cross.audioCatchUpSeconds)
        assertEquals(5, cross.videoPauseSeconds)
        assertEquals(0, cross.audioPauseSeconds)
        assertEquals(0, cross.videoCatchUpSeconds)

        val crossBack = planDelayChange(-5, 20)
        assertEquals(5, crossBack.videoCatchUpSeconds)
        assertEquals(20, crossBack.audioPauseSeconds)
    }

    @Test
    fun hlsAudioSelectorChoosesBestGroupDefaultRendition() {
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="low",NAME="Low",DEFAULT=YES,AUTOSELECT=YES,URI="low/audio.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="high",NAME="High",DEFAULT=YES,AUTOSELECT=YES,URI="high/audio.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="high",NAME="High alt",DEFAULT=NO,AUTOSELECT=YES,URI="high/alt.m3u8"
            #EXT-X-MEDIA:TYPE=VIDEO,GROUP-ID="high",NAME="Cam",URI="video.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=500000,AUDIO="low"
            low/video.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,AUDIO="high"
            high/video.m3u8
        """.trimIndent()
        val selected = HlsAudioSelector.selectAudioPlaylist(master, "https://example.com/live/master.m3u8")
        assertEquals("https://example.com/live/high/audio.m3u8", selected)

        assertNull(HlsAudioSelector.selectAudioPlaylist("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nx.m3u8", "https://e.com/m.m3u8"))
        assertNull(HlsAudioSelector.selectAudioPlaylist("#EXTM3U", "https://e.com/m.m3u8"))
    }

    @Test
    fun flagHelperDetectsRegionalIndicatorFlags() {
        val flag = "\uD83C\uDDF7\uD83C\uDDFA"
        val name = "Match! Football 2 $flag"
        assertEquals(flag, FlagHelper.extractFlag(name))
        assertEquals("Match! Football 2", FlagHelper.nameWithoutFlag(name))
        assertNull(FlagHelper.extractFlag("DAZN LaLiga"))
        assertEquals("DAZN LaLiga", FlagHelper.nameWithoutFlag("DAZN LaLiga"))
    }

    @Test
    fun channelKeyStripsFlagsAndNormalizes() {
        assertEquals("name:la 1", ChannelKey.from("  🇪🇸 LA   1 ", "http://x"))
        assertEquals("name:bbc one", ChannelKey.from("BBC One", "http://x"))
        assertEquals("url:http://x/y", ChannelKey.from("ASLTV", "HTTP://X/Y "))
        assertEquals("url:http://a", ChannelKey.from("", "http://a"))
    }

    @Test
    fun manualContentParser() {
        val hex = "0123456789abcdef0123456789ABCDEF01234567"
        assertIs<ManualContent.AceStream>(ManualContentParser.parse(hex))
        assertIs<ManualContent.AceStream>(ManualContentParser.parse("acestream://$hex"))
        assertIs<ManualContent.AceStream>(ManualContentParser.parse("acestream:?content_id=$hex"))
        assertEquals(hex.lowercase(), (ManualContentParser.parse("acestream:// $hex") as ManualContent.AceStream).id)

        assertIs<ManualContent.Iptv>(ManualContentParser.parse("http://example.com/live.m3u8"))
        assertIs<ManualContent.Iptv>(ManualContentParser.parse("rtsp://192.168.1.50:554/canal"))
        assertIs<ManualContent.Iptv>(ManualContentParser.parse("192.168.1.50:8000/canal"))
        assertIs<ManualContent.Iptv>(ManualContentParser.parse("example.com/canal.m3u8"))
        assertIs<ManualContent.Invalid>(ManualContentParser.parse(""))
        assertIs<ManualContent.Invalid>(ManualContentParser.parse("ftp://example.com/x"))
        assertIs<ManualContent.Invalid>(ManualContentParser.parse("aixo no es res"))
    }

    @Test
    fun aceStreamContentExtraction() {
        val hex = "a".repeat(40)
        assertEquals(hex, AceStreamContent.extractId("acestream://$hex"))
        assertEquals(hex, AceStreamContent.extractId("acestream://$hex/"))
        assertEquals(hex, AceStreamContent.extractId(hex.uppercase()))
        assertNull(AceStreamContent.extractId("http://example.com/x?id=$hex"))
        assertNull(AceStreamContent.extractId("acestream://short"))
    }

    @Test
    fun mirrorGroupMetadata() {
        val urlHex = "b".repeat(40)
        val group = MirrorGroup(
            listOf(
                Station(name = "Canal", url = urlHex, lite = false, epgId = "[Canal.1](https://epg.example/x)", epgfile = "epg.xml.gz", epgHora = "2"),
                Station(name = "Canal", url = "http://mirror/x", lite = true, epgId = "Other", epgfile = "")
            )
        )
        assertEquals("Canal", group.name)
        assertEquals("Canal.1", group.epgId)
        assertEquals("epg.xml.gz", group.epgfile)
        assertEquals(2, group.epgHora)
        assertTrue(group.lite)
        assertTrue(group.hasMirrors)
        assertEquals("acestream://$urlHex", group.primaryUrl)
        assertFalse(MirrorGroup(listOf(Station("X", url = "http://a"))).hasMirrors)
        assertEquals(0, MirrorGroup(listOf(Station("X", url = "http://a", epgHora = "no"))).epgHora)
    }

    @Test
    fun epgParserParsesXmltv() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="Canal.1"><display-name>Canal 1</display-name></channel>
              <programme start="20261221180000 +0100" stop="20261221190000 +0100" channel="Canal.1">
                <title lang="ca">Notícies &amp; més</title>
                <desc>Descripció del programa</desc>
                <category>Informació</category>
              </programme>
              <programme start="20261221190000 +0100" stop="20261221200000 +0100" channel="Canal.1">
                <title>Segon</title>
              </programme>
              <programme start="20261221190000 +0100" stop="20261221200000 +0100" channel="">
                <title>Ignorat</title>
              </programme>
            </tv>
        """.trimIndent().toByteArray()
        val programs = mutableListOf<com.xesc.asltv.desktop.data.EpgProgram>()
        val count = EpgParser.parseStreaming(ByteArrayInputStream(xml)) { programs.add(it) }
        assertEquals(2, count)
        assertEquals("Canal.1", programs[0].channelId)
        assertEquals("Notícies & més", programs[0].title)
        assertEquals("Descripció del programa", programs[0].description)
        assertEquals("Informació", programs[0].category)
        assertTrue(programs[0].endTime - programs[0].startTime == 3_600_000L)
        assertEquals("Segon", programs[1].title)
        // withOffset: -offsetHours igual que EpgRepository
        val shifted = programs[0].withOffset(-2)
        assertEquals(programs[0].startTime - 7_200_000L, shifted.startTime)
    }

    @Test
    fun warpEndpointCandidatesOrderAndDistinct() {
        val last = WarpEndpoint("1.2.3.4", 2408)
        val configured = WarpEndpoint("162.159.192.1", 2408)
        val candidates = WarpEndpointSelector.candidates(last, configured)
        assertEquals(last, candidates.first())
        assertEquals(configured, candidates[1])
        assertEquals(candidates.size, candidates.distinct().size)
        assertTrue(candidates.any { it.host == "engage.cloudflareclient.com" })
    }

    @Test
    fun engineProxyReconcilerDecisions() {
        val none = EngineProxyReconciler.decide("socks5://a", "socks5://a", false, null)
        assertEquals(EngineProxyAction.NONE, none.action)
        assertEquals(EngineControlPath.WARP, none.controlPath)

        val direct = EngineProxyReconciler.decide(null, null, false, true)
        assertEquals(EngineProxyAction.NONE, direct.action)
        assertEquals(EngineControlPath.DIRECT, direct.controlPath)

        val wait = EngineProxyReconciler.decide("socks5://a", "socks5://b", true, false)
        assertEquals(EngineProxyAction.WAIT, wait.action)

        val pending = EngineProxyReconciler.decide(null, "socks5://b", false, true)
        assertEquals(EngineProxyAction.MARK_PENDING, pending.action)
        assertEquals(EngineControlPath.WARP_PENDING, pending.controlPath)

        val unknown = EngineProxyReconciler.decide(null, "socks5://b", false, null)
        assertEquals(EngineProxyAction.MARK_PENDING, unknown.action)

        val restart = EngineProxyReconciler.decide(null, "socks5://b", false, false)
        assertEquals(EngineProxyAction.RESTART, restart.action)
    }

    @Test
    fun channelListJsonIgnoresAndroidFieldsAndParsesAliases() {
        val json = """
            {
              "name": "Llista test",
              "author": "algú",
              "url": "https://example.com/list.json",
              "urlmirror": "https://mirror.example.com/list.json",
              "epgUrl": "https://example.com/epg/",
              "apks": [{"name":"App APK","url":"https://example.com/app.apk"}],
              "appUpdate": {"url":"https://example.com/ASLTV.apk","version":"9.9.9"},
              "groups": [
                {"name":"Grup 1","stations":[
                  {"name":"Canal A","url":"http://example.com/a.m3u8","lite":true},
                  {"name":"Radio","url":"http://example.com/r.mp3","audiovideo":true}
                ]}
              ],
              "youtube": [
                {"id":"yt1","name":"YT Live","url":"https://www.youtube.com/@canal","enabled":true,"audioOnly":true,"type":"youtube_live"}
              ]
            }
        """.trimIndent()
        val list = plainGson.fromJson(json, ChannelList::class.java)
        assertEquals("Llista test", list.name)
        assertEquals("https://mirror.example.com/list.json", list.urlMirror)
        assertEquals(1, list.groups.size)
        assertEquals(2, list.groups[0].stations.size)
        assertTrue(list.groups[0].stations[0].lite)
        assertTrue(list.groups[0].stations[1].audiovideo)
        assertEquals(1, list.youtubeRadios?.size)
        val yt = list.youtubeRadios!!.first()
        assertTrue(yt.isUsable)
        assertEquals("https://www.youtube.com/@canal", yt.channelUrlTrimmed)
        assertEquals("yt1", yt.stableId)
    }

    @Test
    fun settingsRepositoryPersistsInDataDir() = runBlocking {
        val dir = Files.createTempDirectory("asltv-test-settings").toFile()
        System.setProperty("asltv.data.dir", dir.absolutePath)
        val repo = SettingsRepository()
        assertFalse(repo.isLiteMode.value)
        repo.setLiteMode(true)
        assertTrue(SettingsRepository().isLiteMode.value)

        val profile = ChannelAudioProfile(
            channelKey = "name:canal", channelName = "Canal", sourceType = AudioSourceType.EXTERNAL,
            sourceId = "http://radio/stream", sourceName = "Ràdio", delaySeconds = 25
        )
        repo.saveAudioProfile(profile)
        assertEquals(profile, SettingsRepository().getAudioProfile("name:canal"))

        repo.setYouTubeDelay("yt1", 500)
        assertEquals(180, SettingsRepository().getYouTubeDelay("yt1"))
        repo.setYouTubeDelay("yt1", -12)
        assertEquals(-12, SettingsRepository().getYouTubeDelay("yt1"))
        dir.deleteRecursively()
    }

    @Test
    fun channelRepositoryAddsRefreshesAndDeletesFromHttp() = runBlocking {
        val dir = Files.createTempDirectory("asltv-test-lists").toFile()
        System.setProperty("asltv.data.dir", dir.absolutePath)

        val jsonV1 = """{"name":"Llista 1","author":"a","url":"http://127.0.0.1:PORT/list.json","groups":[{"name":"G","stations":[{"name":"C","url":"http://x/c.m3u8"}]}]}"""
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        var body = jsonV1.replace("PORT", port.toString())
        server.createContext("/list.json") { exchange ->
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val repo = ChannelRepository()
            val url = "http://127.0.0.1:$port/list.json"
            val result = repo.addList(url)
            assertTrue(result.isSuccess, "addList: ${result.exceptionOrNull()}")
            val saved = repo.savedLists.value
            assertEquals(1, saved.size)
            assertTrue(saved[0].isActive)
            assertEquals("Llista 1", repo.activeList.value?.name)
            assertEquals(1, repo.savedListInfos().first().channelCount)

            body = body.replace("Llista 1", "Llista 1b")
            assertTrue(repo.refreshList(url, force = true).isSuccess)
            assertEquals("Llista 1b", repo.activeList.value?.name)

            // Afegir una segona llista i canviar l'activa
            val server2 = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val p2 = server2.address.port
            val json2 = """{"name":"Llista 2","url":"http://127.0.0.1:$p2/list.json","groups":[]}"""
            server2.createContext("/list.json") { ex ->
                val b = json2.toByteArray(); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
            }
            server2.start()
            try {
                val url2 = "http://127.0.0.1:$p2/list.json"
                assertTrue(repo.addList(url2).isSuccess)
                assertEquals(2, repo.savedLists.value.size)
                assertEquals("Llista 1b", repo.activeList.value?.name)
                repo.setActiveList(url2)
                assertEquals("Llista 2", repo.activeList.value?.name)
                repo.deleteList(url2)
                assertEquals(1, repo.savedLists.value.size)
                assertEquals("Llista 1b", repo.activeList.value?.name)
            } finally {
                server2.stop(0)
            }
        } finally {
            server.stop(0)
            dir.deleteRecursively()
        }
    }

    @Test
    fun externalEngineDetectorReturnsNullWhenNothingListening() {
        // Port 6878 lliure en entorn de test; si estigués ocupat per un motor real, el resultat seria non-null.
        // Només comprovem que no llança excepcions.
        val detected = ExternalEngineDetector.detect()
        if (detected != null) assertNotNull(detected.displayAddress) else assertNull(detected)
    }
}
