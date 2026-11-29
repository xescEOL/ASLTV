package com.xesc.asltv

import com.xesc.asltv.utils.HlsAudioSelector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsAudioSelectorTest {

    @Test
    fun selectsAudioFromTheHighestBandwidthVariant() {
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="233",NAME="Default",DEFAULT=YES,AUTOSELECT=YES,URI="audio/233.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="234",NAME="Default",DEFAULT=YES,AUTOSELECT=YES,URI="audio/234.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=500000,CODECS="avc1.4D4015,mp4a.40.5",AUDIO="233"
            low.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=4000000,CODECS="avc1.640028,mp4a.40.2",AUDIO="234"
            high.m3u8
        """.trimIndent()

        val selected = HlsAudioSelector.selectAudioPlaylist(
            master,
            "https://example.com/live/master.m3u8"
        )

        assertEquals("https://example.com/live/audio/234.m3u8", selected)
    }

    @Test
    fun resolvesAbsoluteAudioUri() {
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="Default",DEFAULT=YES,URI="https://cdn.example.com/audio.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=1000000,AUDIO="a"
            video.m3u8
        """.trimIndent()

        val selected = HlsAudioSelector.selectAudioPlaylist(
            master,
            "https://example.com/master.m3u8"
        )

        assertEquals("https://cdn.example.com/audio.m3u8", selected)
    }

    @Test
    fun fallsBackToFirstAudioWhenBestGroupIsMissing() {
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="Default",DEFAULT=YES,URI="a.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=1000000,AUDIO="unknown"
            video.m3u8
        """.trimIndent()

        val selected = HlsAudioSelector.selectAudioPlaylist(
            master,
            "https://example.com/master.m3u8"
        )

        assertEquals("https://example.com/a.m3u8", selected)
    }

    @Test
    fun returnsNullWhenThereIsNoSeparateAudioRendition() {
        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=1000000
            video.m3u8
        """.trimIndent()

        assertNull(
            HlsAudioSelector.selectAudioPlaylist(
                master,
                "https://example.com/master.m3u8"
            )
        )
    }

    @Test
    fun parsesQuotedCommasInAttributes() {
        val attributes = HlsAudioSelector.parseAttributes(
            """TYPE=AUDIO,NAME="English, US",URI="https://example.com/a.m3u8""""
        )

        assertEquals("AUDIO", attributes["TYPE"])
        assertEquals("English, US", attributes["NAME"])
        assertTrue(attributes.getValue("URI").endsWith("a.m3u8"))
    }
}
