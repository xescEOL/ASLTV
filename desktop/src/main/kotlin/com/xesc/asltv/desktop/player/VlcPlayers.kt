package com.xesc.asltv.desktop.player

import com.xesc.asltv.desktop.data.AppPaths
import com.xesc.asltv.desktop.engine.RuntimePaths
import com.xesc.asltv.desktop.util.Log
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import uk.co.caprica.vlcj.player.component.EmbeddedMediaPlayerComponent
import java.io.File

/**
 * Localitza libVLC: primer VLC portable dins del runtime de l'app
 * (runtime/vlc, %LOCALAPPDATA%/ASLTV/vlc o VLC_HOME) i si no, una instalÂ·laciÃ³ del sistema.
 */
object VlcRuntime {
    @Volatile private var available: Boolean? = null
    @Volatile var vlcDir: File? = null
    @Volatile var errorDetail: String? = null
    @Volatile private var configured = false

    private fun portableCandidates(): List<File> = buildList {
        System.getenv("VLC_HOME")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
        System.getProperty("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let { path ->
            add(File(path, "vlc"))
            add(File(path, "common/vlc"))
            File(path).parentFile?.let { add(File(it, "vlc")) }
        }
        com.xesc.asltv.desktop.engine.BinaryResolver.appDirs().forEach { add(File(it, "vlc")) }
        val userDir = File(System.getProperty("user.dir"))
        add(File(RuntimePaths.binDir, "vlc"))
        add(File(userDir, "runtime/vlc"))
        add(File(userDir, "desktop/runtime/vlc"))
        add(File(userDir.parentFile ?: userDir, "runtime/vlc"))
        add(File(AppPaths.dataDir, "vlc"))
        val pf = System.getenv("ProgramFiles")?.takeIf { it.isNotBlank() }
        if (pf != null) add(File(pf, "VideoLAN/VLC"))
    }.distinct()

    @Synchronized
    fun ensureAvailable(): Boolean {
        available?.let { return it }
        errorDetail = null
        try {
            val dir = portableCandidates().firstOrNull { File(it, "libvlc.dll").isFile }
            if (dir != null) {
                if (!configured) {
                    System.setProperty("jna.library.path", listOfNotNull(
                        dir.absolutePath, System.getProperty("jna.library.path")
                    ).joinToString(File.pathSeparator))
                    configured = true
                }
                vlcDir = dir
                // Fa que el descobridor de vlcj (JnaLibraryPathDirectoryProvider) vegi aquesta carpeta.
                runCatching { NativeDiscovery().discover() }
                available = true
                Log.i("VLC", "VLC portable detectat a ${dir.absolutePath}")
                return true
            }
            val found = try { NativeDiscovery().discover() } catch (e: Throwable) {
                errorDetail = e.message
                false
            }
            if (found) {
                available = true
                Log.i("VLC", "VLC del sistema detectat")
                return true
            }
            errorDetail = "No s'ha trobat libvlc.dll"
        } catch (e: Throwable) {
            errorDetail = e.message ?: e.javaClass.simpleName
        }
        available = false
        Log.w("VLC", "VLC no disponible: $errorDetail")
        return false
    }

    /** Arguments comuns per a libvlc. */
    fun factoryArgs(extra: List<String> = emptyList()): Array<String> {
        val args = mutableListOf(
            "--quiet",
            "--no-video-title-show",
            "--no-osd",
            "--no-snapshot-preview",
            "--network-caching=2000",
            "--live-caching=2000",
            "--file-caching=1500",
            "--drop-late-frames",
            "--no-metadata-network-access"
        )
        // libVLC troba els plugins relatius a libvlc.dll; vlcj ja ha descobert la carpeta portable.
        args.addAll(extra)
        return args.toTypedArray()
    }
}

interface PlaybackHandle {
    fun playUrl(url: String)
    fun stop()
    fun setPaused(paused: Boolean)
    fun setSpeed(speed: Float)
    fun setMuted(muted: Boolean)
    val isPlaying: Boolean
}

/** Reproductor de vÃ­deo principal, incrustat a la finestra amb EmbeddedMediaPlayerComponent (SwingPanel). */
class VideoEngine(
    private val onPlaybackError: (String) -> Unit,
    private val onEnded: () -> Unit
) : PlaybackHandle {
    private var component: EmbeddedMediaPlayerComponent? = null

    fun getOrCreateComponent(): EmbeddedMediaPlayerComponent? {
        component?.let { return it }
        if (!VlcRuntime.ensureAvailable()) return null
        return try {
            val c = EmbeddedMediaPlayerComponent(*VlcRuntime.factoryArgs())
            c.mediaPlayer().events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
                override fun error(mediaPlayer: MediaPlayer) { onPlaybackError("Error de reproducciÃ³ del vÃ­deo") }
                override fun finished(mediaPlayer: MediaPlayer) { onEnded() }
            })
            component = c
            c
        } catch (e: Throwable) {
            Log.e("VLC", "No s'ha pogut crear el reproductor incrustat: ${e.message}", e)
            null
        }
    }

    private fun mp(): MediaPlayer? = component?.mediaPlayer()

    override fun playUrl(url: String) {
        val p = mp() ?: return
        runCatching { p.media().play(url) }
            .onFailure { onPlaybackError("No s'ha pogut obrir el vÃ­deo: ${it.message}") }
    }

    override fun stop() { runCatching { mp()?.controls()?.stop() } }
    override fun setPaused(paused: Boolean) { runCatching { mp()?.controls()?.setPause(paused) } }
    override fun setSpeed(speed: Float) { runCatching { mp()?.controls()?.setRate(speed) } }
    override fun setMuted(muted: Boolean) { runCatching { mp()?.audio()?.setMute(muted) } }

    override val isPlaying: Boolean
        get() = runCatching { mp()?.status()?.isPlaying == true }.getOrDefault(false)

    fun timeMs(): Long = runCatching { mp()?.status()?.time() ?: -1L }.getOrDefault(-1L)
    fun lengthMs(): Long = runCatching { mp()?.status()?.length() ?: -1L }.getOrDefault(-1L)

    fun togglePause() {
        val p = mp() ?: return
        runCatching { p.controls().setPause(p.status().isPlaying) }
    }

    fun audioTracks(): List<Pair<Int, String>> = runCatching {
        mp()?.audio()?.trackDescriptions()?.map { it.id() to (it.description() ?: "Pista ${it.id()}") }.orEmpty()
    }.getOrDefault(emptyList())

    fun setAudioTrack(id: Int) { runCatching { mp()?.audio()?.setTrack(id) } }

    fun release() {
        runCatching { component?.release() }
        component = null
    }
}

/** Reproductor d'Ã udio auxiliar (rÃ dios externes i directes de YouTube), sense sortida de vÃ­deo. */
class AuxEngine(
    private val onPlaybackError: (String) -> Unit
) : PlaybackHandle {
    private var factory: MediaPlayerFactory? = null
    private var player: MediaPlayer? = null

    private fun ensurePlayer(): MediaPlayer? {
        player?.let { return it }
        if (!VlcRuntime.ensureAvailable()) return null
        return try {
            val f = MediaPlayerFactory(*VlcRuntime.factoryArgs(listOf("--no-video")))
            val p = f.mediaPlayers().newMediaPlayer()
            p.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
                override fun error(mediaPlayer: MediaPlayer) { onPlaybackError("Error de reproducciÃ³ de l'Ã udio") }
            })
            factory = f
            player = p
            p
        } catch (e: Throwable) {
            Log.e("VLC", "No s'ha pogut crear el reproductor d'Ã udio: ${e.message}", e)
            null
        }
    }

    override fun playUrl(url: String) {
        val p = ensurePlayer() ?: return
        runCatching { p.media().play(url) }
            .onFailure { onPlaybackError("No s'ha pogut obrir l'Ã udio: ${it.message}") }
    }

    override fun stop() { runCatching { player?.controls()?.stop() } }
    override fun setPaused(paused: Boolean) { runCatching { player?.controls()?.setPause(paused) } }
    override fun setSpeed(speed: Float) { runCatching { player?.controls()?.setRate(speed) } }
    override fun setMuted(muted: Boolean) { runCatching { player?.audio()?.setMute(muted) } }

    override val isPlaying: Boolean
        get() = runCatching { player?.status()?.isPlaying == true }.getOrDefault(false)

    fun release() {
        runCatching { player?.release() }
        runCatching { factory?.release() }
        player = null
        factory = null
    }
}
