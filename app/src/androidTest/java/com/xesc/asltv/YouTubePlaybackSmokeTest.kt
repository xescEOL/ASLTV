package com.xesc.asltv

import android.content.Intent
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.xesc.asltv.data.model.YouTubeSource
import com.xesc.asltv.data.repository.YouTubeRepository
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Prova manual de xarxa i reproducció real. No s'executa per defecte:
 *
 * ./gradlew :app:connectedDebugAndroidTest \
 *   -Pandroid.testInstrumentationRunnerArguments.youtubeSmoke=true \
 *   -Pandroid.testInstrumentationRunnerArguments.class=com.xesc.asltv.YouTubePlaybackSmokeTest
 */
@RunWith(AndroidJUnit4::class)
class YouTubePlaybackSmokeTest {

    private val channels = listOf(
        // Canal 24/7 per a una prova de reproducció estable
        "https://www.youtube.com/@LofiGirl",
        // Canal facilitat per l'usuari; pot no estar en directe segons l'horari
        "https://www.youtube.com/@SoyMotor"
    )

    @Test
    fun liveAudioResolvesAndPlaysWithDelay() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(
            "Cal passar youtubeSmoke=true per executar aquesta prova",
            args.getString("youtubeSmoke") == "true"
        )

        val context = InstrumentationRegistry.getInstrumentation().targetContext

        // Manté el procés en primer pla, com quan l'usuari està veient un canal.
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        Thread.sleep(2_000L)

        val okHttp = OkHttpClient.Builder()
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
        val repository = YouTubeRepository(okHttp)

        val live = runBlocking {
            channels.firstNotNullOfOrNull { channelUrl ->
                repository.findLive(
                    YouTubeSource(
                        id = channelUrl.substringAfterLast('@'),
                        name = "Smoke test",
                        channelUrl = channelUrl,
                        enabled = true,
                        type = "youtube_live",
                        audioOnly = true
                    )
                )
            }
        }
        assertNotNull("No s'ha trobat cap directe als canals de prova", live)

        val stream = runBlocking { repository.resolveAudio(live!!.videoUrl) }
        Log.i(TAG, "Flux resolt: kind=${stream.kind}, live=${stream.isLive}, mime=${stream.mimeType}")
        assertTrue("El flux hauria de ser HLS", stream.url.contains(".m3u8"))
        assertTrue(stream.isLive)

        val dataSource = DefaultDataSource.Factory(
            context,
            OkHttpDataSource.Factory(okHttp).setUserAgent(
                "Mozilla/5.0 (Linux; Android 13; Android TV) AppleWebKit/537.36 " +
                        "(KHTML, like Gecko) Chrome/124.0 Safari/537.36"
            )
        )
        val mediaSourceFactory = DefaultMediaSourceFactory(context)
            .setDataSourceFactory(dataSource)

        val player = onMain {
            ExoPlayer.Builder(context)
                .setMediaSourceFactory(mediaSourceFactory)
                .build()
        }
        val ready = CountDownLatch(1)
        val error = AtomicReference<PlaybackException?>(null)

        onMain {
            player.volume = 0f
            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) ready.countDown()
                }

                override fun onPlayerError(playbackError: PlaybackException) {
                    error.set(playbackError)
                    ready.countDown()
                }
            })

            val item = MediaItem.Builder()
                .setUri(stream.url)
                .setMimeType(MimeTypes.APPLICATION_M3U8)
                .setLiveConfiguration(
                    MediaItem.LiveConfiguration.Builder()
                        .setTargetOffsetMs(0L)
                        .setMinOffsetMs(0L)
                        .setMaxOffsetMs(180_000L)
                        .setMinPlaybackSpeed(1f)
                        .setMaxPlaybackSpeed(1f)
                        .build()
                )
                .build()

            player.setMediaSource(mediaSourceFactory.createMediaSource(item))
            player.prepare()
        }

        try {
            assertTrue(
                "El reproductor no ha arribat a READY",
                ready.await(90, TimeUnit.SECONDS)
            )
            assertNull("Error de reproducció: ${error.get()?.errorCodeName}", error.get())

            // Deixa que el timeline actualitzi el live offset abans de comprovar-lo.
            Thread.sleep(2_000L)

            val info = onMain {
                val groups = player.currentTracks.groups
                val hasAudio = groups.any { it.type == C.TRACK_TYPE_AUDIO }
                val hasVideo = groups.any { it.type == C.TRACK_TYPE_VIDEO }
                PlaybackInfo(
                    isLive = player.isCurrentMediaItemLive,
                    liveOffsetMs = player.currentLiveOffset,
                    durationMs = player.duration,
                    hasAudio = hasAudio,
                    hasVideo = hasVideo,
                    isPlaying = player.isPlaying,
                    playWhenReady = player.playWhenReady,
                    playbackState = player.playbackState
                )
            }

            Log.i(TAG, "READY: $info")
            assertTrue("El reproductor no detecta un directe", info.isLive)
            assertTrue("No hi ha pista d'àudio", info.hasAudio)
            assertTrue("La playlist d'àudio hauria de ser només àudio", !info.hasVideo)

            var offsetReady = onMain { player.currentLiveOffset }
            if (offsetReady == C.TIME_UNSET) {
                Thread.sleep(2_000L)
                offsetReady = onMain { player.currentLiveOffset }
            }
            Log.i(TAG, "Offset inicial: $offsetReady")
            assertTrue(
                "No s'ha pogut llegir el live offset inicial",
                offsetReady != C.TIME_UNSET && offsetReady >= 0
            )

            // Simula el delay inicial: arrencar mut, pausar 5 s i reprendre.
            onMain {
                player.volume = 0f
                player.play()
            }
            var playing = false
            for (i in 1..100) {
                if (onMain { player.isPlaying }) {
                    playing = true
                    break
                }
                Thread.sleep(100L)
            }
            assertTrue("El reproductor no ha començat a reproduir", playing)

            Thread.sleep(500L)
            onMain { player.pause() }
            Thread.sleep(5_000L)
            onMain {
                player.volume = 1f
                player.play()
            }
            Thread.sleep(2_000L)
            val offsetAfterInitial = onMain { player.currentLiveOffset }
            Log.i(TAG, "Offset després del delay inicial de 5 s: $offsetAfterInitial")
            assertTrue(
                "El delay inicial no s'ha aplicat (offset=$offsetAfterInitial)",
                offsetAfterInitial >= offsetReady + 3_000L
            )

            // Pausa de 5 s = 5 s més de retard.
            onMain { player.pause() }
            Thread.sleep(5_000L)
            onMain { player.play() }
            Thread.sleep(2_000L)
            val offsetAfterPause = onMain { player.currentLiveOffset }
            Log.i(TAG, "Offset després de la pausa de 5 s: $offsetAfterPause")
            assertTrue(
                "La pausa no ha afegit retard (offset=$offsetAfterPause)",
                offsetAfterPause >= offsetAfterInitial + 3_000L
            )

            // 2x durant 5 s = 5 s menys de retard.
            onMain { player.setPlaybackSpeed(2.0f) }
            Thread.sleep(5_000L)
            onMain { player.setPlaybackSpeed(1.0f) }
            Thread.sleep(2_000L)
            val offsetAfterCatchup = onMain { player.currentLiveOffset }
            Log.i(TAG, "Offset després del 2x de 5 s: $offsetAfterCatchup")
            assertTrue(
                "El 2x no ha reduït el retard (offset=$offsetAfterCatchup)",
                offsetAfterCatchup <= offsetAfterPause - 3_000L
            )
        } finally {
            onMain { player.release() }
        }
    }

    private data class PlaybackInfo(
        val isLive: Boolean,
        val liveOffsetMs: Long,
        val durationMs: Long,
        val hasAudio: Boolean,
        val hasVideo: Boolean,
        val isPlaying: Boolean,
        val playWhenReady: Boolean,
        val playbackState: Int
    )

    private data class PlaybackProgress(
        val positionMs: Long,
        val isPlaying: Boolean,
        val playWhenReady: Boolean,
        val playbackState: Int
    )

    private fun <T> onMain(block: () -> T): T {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var result: T? = null
        var failure: Throwable? = null
        instrumentation.runOnMainSync {
            try {
                result = block()
            } catch (throwable: Throwable) {
                failure = throwable
            }
        }
        failure?.let { throw it }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    companion object {
        private const val TAG = "YouTubeSmokeTest"
    }
}
