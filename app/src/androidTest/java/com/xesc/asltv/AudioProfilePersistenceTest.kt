package com.xesc.asltv

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.xesc.asltv.data.model.AudioSourceType
import com.xesc.asltv.data.model.ChannelAudioProfile
import com.xesc.asltv.data.repository.PreferencesRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AudioProfilePersistenceTest {

    @Test
    fun savesAndReadsAChannelAudioProfile() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = PreferencesRepository(context, Gson())
        val key = "test:${System.currentTimeMillis()}"

        val profile = ChannelAudioProfile(
            channelKey = key,
            channelName = "Canal de prova",
            sourceType = AudioSourceType.EXTERNAL,
            sourceId = "https://radio.example/rac1.mp3",
            sourceName = "RAC1",
            delaySeconds = 23
        )

        repository.saveAudioProfile(profile)
        val read = repository.getAudioProfile(key)

        assertNotNull(read)
        assertEquals(profile.channelKey, read!!.channelKey)
        assertEquals(profile.channelName, read.channelName)
        assertEquals(profile.sourceType, read.sourceType)
        assertEquals(profile.sourceId, read.sourceId)
        assertEquals(profile.sourceName, read.sourceName)
        assertEquals(profile.delaySeconds, read.delaySeconds)
    }
}
