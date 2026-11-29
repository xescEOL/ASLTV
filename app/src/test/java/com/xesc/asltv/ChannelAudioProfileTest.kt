package com.xesc.asltv

import com.google.gson.Gson
import com.xesc.asltv.data.model.AudioSourceType
import com.xesc.asltv.data.model.ChannelAudioProfile
import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelAudioProfileTest {

    private val gson = Gson()

    @Test
    fun serializesAndDeserializesTheProfileList() {
        val original = ChannelAudioProfile(
            channelKey = "name:canal esportiu",
            channelName = "Canal esportiu",
            sourceType = AudioSourceType.EXTERNAL,
            sourceId = "https://radio.example/rac1.mp3",
            sourceName = "RAC1",
            delaySeconds = 23
        )

        val json = gson.toJson(listOf(original))
        val parsed = gson.fromJson(json, Array<ChannelAudioProfile>::class.java).single()

        assertEquals(original.channelKey, parsed.channelKey)
        assertEquals(original.channelName, parsed.channelName)
        assertEquals(AudioSourceType.EXTERNAL, parsed.sourceType)
        assertEquals(original.sourceId, parsed.sourceId)
        assertEquals(original.sourceName, parsed.sourceName)
        assertEquals(23, parsed.delaySeconds)
    }

    @Test
    fun serializesYouTubeProfileWithChannelUrl() {
        val original = ChannelAudioProfile(
            channelKey = "name:canal",
            channelName = "Canal",
            sourceType = AudioSourceType.YOUTUBE,
            sourceId = "youtube_soymotor",
            sourceName = "SoyMotor",
            sourceChannelUrl = "https://www.youtube.com/@SoyMotor",
            delaySeconds = 15
        )

        val parsed = gson.fromJson(
            gson.toJson(listOf(original)),
            Array<ChannelAudioProfile>::class.java
        ).single()

        assertEquals(AudioSourceType.YOUTUBE, parsed.sourceType)
        assertEquals("https://www.youtube.com/@SoyMotor", parsed.sourceChannelUrl)
        assertEquals(15, parsed.delaySeconds)
    }
}
