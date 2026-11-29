package com.xesc.asltv

import com.google.gson.Gson
import com.xesc.asltv.data.model.ChannelList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeModelsTest {

    private val gson = Gson()

    @Test
    fun parsesYouTubeSourcesWithSafeDefaults() {
        val json = """
            {
              "name": "Llista",
              "url": "https://example.com/list.json",
              "youtubeRadios": [
                {
                  "id": "youtube_esport",
                  "name": "Canal esportiu",
                  "type": "youtube_live",
                  "channelUrl": "https://www.youtube.com/@SoyMotor"
                }
              ]
            }
        """.trimIndent()

        val list = gson.fromJson(json, ChannelList::class.java)
        val source = list.youtubeRadios!!.single()

        assertEquals("youtube_esport", source.stableId)
        assertEquals("Canal esportiu", source.displayName)
        assertTrue(source.isEnabled)
        assertTrue(source.isAudioOnly)
        assertTrue(source.isUsable)
    }

    @Test
    fun missingYouTubeListIsSafe() {
        val json = """{"name":"Llista","url":"https://example.com/list.json"}"""
        val list = gson.fromJson(json, ChannelList::class.java)

        assertNull(list.youtubeRadios)
        assertTrue(list.youtubeRadios.orEmpty().isEmpty())
    }

    @Test
    fun supportsLegacyUrlAlias() {
        val json = """
            {
              "name": "Llista",
              "url": "https://example.com/list.json",
              "youtubeRadios": [
                {"name": "Canal", "url": "https://www.youtube.com/@SoyMotor"}
              ]
            }
        """.trimIndent()

        val source = gson.fromJson(json, ChannelList::class.java).youtubeRadios!!.single()

        assertEquals("https://www.youtube.com/@SoyMotor", source.channelUrlTrimmed)
        assertTrue(source.isUsable)
    }

    @Test
    fun disabledOrNonAudioSourcesAreNotUsable() {
        val json = """
            {
              "name": "Llista",
              "url": "https://example.com/list.json",
              "youtubeRadios": [
                {
                  "name": "Desactivat",
                  "channelUrl": "https://www.youtube.com/@SoyMotor",
                  "enabled": false
                },
                {
                  "name": "No audio",
                  "channelUrl": "https://www.youtube.com/@SoyMotor",
                  "audioOnly": false
                },
                {
                  "name": "Altre tipus",
                  "channelUrl": "https://www.youtube.com/@SoyMotor",
                  "type": "video"
                }
              ]
            }
        """.trimIndent()

        val sources = gson.fromJson(json, ChannelList::class.java).youtubeRadios!!

        assertFalse(sources[0].isUsable)
        assertFalse(sources[1].isUsable)
        assertFalse(sources[2].isUsable)
    }
}
