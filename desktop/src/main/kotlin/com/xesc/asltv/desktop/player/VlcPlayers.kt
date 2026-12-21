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
 * (runtime/vlc, %LOCALAPPDATA%/ASLTV/vlc o VLC_HOME) i si no, una instal·lació del sistema.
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

/** Reproductor de vídeo principal, incrustat a la finestra amb EmbeddedMediaPlayerComponent (SwingPanel). */
class VideoEngine(
    private val onPlaybackError: (String) -> Unit,
    private val onEnded: () -> Unit
) : PlaybackHandle {
    private var component: EmbeddedMediaPlayerComponent? = null

    /** Doble clic sobre el vídeo (per entrar/sortir de pantalla completa). */
    @Volatile var onDoubleClick: (() -> Unit)? = null

    fun getOrCreateComponent(): EmbeddedMediaPlayerComponent? {
        component?.let { return it }
        if (!VlcRuntime.ensureAvailable()) return null
        return try {
            val c = EmbeddedMediaPlayerComponent(*VlcRuntime.factoryArgs())
            c.mediaPlayer().events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
                override fun error(mediaPlayer: MediaPlayer) { onPlaybackError("Error de reproducció del vídeo") }
                override fun finished(mediaPlayer: MediaPlayer) { onEnded() }
            })
            val doubleClick = object : java.awt.event.MouseAdapter() {
                override fun mouseClicked(e: java.awt.event.MouseEvent) {
                    if (e.button == java.awt.event.MouseEvent.BUTTON1 && e.clickCount >= 2) {
                        onDoubleClick?.invoke()
                    }
                }
            }
            c.addMouseListener(doubleClick)
            runCatching { c.videoSurfaceComponent()?.addMouseListener(doubleClick) }
            component = c
            c
        } catch (e: Throwable) {
            Log.e("VLC", "No s'ha pogut crear el reproductor incrustat: ${e.message}", e)
            null
        }
    }

    private fun mp(): MediaPlayer? = component?.mediaPlayer()

    @Volatile private var pendingUrl: String? = null

    private fun isSurfaceDisplayable(c: EmbeddedMediaPlayerComponent): Boolean = runCatching {
        c.isDisplayable && c.isShowing && (c.videoSurfaceComponent()?.isDisplayable ?: true)
    }.getOrDefault(false)

    override fun playUrl(url: String) {
        val c = component ?: return
        if (!isSurfaceDisplayable(c)) {
            // El SwingPanel encara no és a la jerarquia visible (canvi de pantalla):
            // VLC exigeix que la superfície sigui displayable abans de reproduir.
            pendingUrl = url
            schedulePendingPlay(c, 0)
            return
        }
        pendingUrl = null
        doPlay(url)
    }

    private fun schedulePendingPlay(c: EmbeddedMediaPlayerComponent, attempt: Int) {
        javax.swing.Timer(80) { ev ->
            (ev.source as? javax.swing.Timer)?.stop()
            val url = pendingUrl ?: return@Timer
            if (isSurfaceDisplayable(c)) {
                pendingUrl = null
                doPlay(url)
            } else if (attempt < 50) {
                schedulePendingPlay(c, attempt + 1)
            }
        }.apply { isRepeats = false; start() }
    }

    private fun doPlay(url: String) {
        val p = mp() ?: return
        runCatching { p.media().play(url) }
            .onFailure { onPlaybackError("No s'ha pogut obrir el vídeo: ${it.message}") }
    }

    override fun stop() {
        pendingUrl = null
        runCatching { mp()?.controls()?.stop() }
    }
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
        // L'id -1 de VLC és "Deshabilitar": no és una pista seleccionable.
        mp()?.audio()?.trackDescriptions()
            ?.filter { it.id() >= 0 }
            ?.map { it.id() to (it.description() ?: "Pista ${it.id()}") }
            .orEmpty()
    }.getOrDefault(emptyList())

    fun setAudioTrack(id: Int) { runCatching { mp()?.audio()?.setTrack(id) } }

    fun release() {
        runCatching { component?.release() }
        component = null
    }
}

/** Reproductor d'àudio auxiliar (ràdios externes i directes de YouTube), sense sortida de vídeo. */
class AuxEngine(
    private val onPlaybackError: (String) -> Unit
) : PlaybackHandle {
    private var factory: MediaPlayerFactory? = null
    private var player: MediaPlayer? = null

    @Volatile private var currentUrl: String? = null

    private fun ensurePlayer(): MediaPlayer? {
        player?.let { return it }
        if (!VlcRuntime.ensureAvailable()) return null
        return try {
            val f = MediaPlayerFactory(*VlcRuntime.factoryArgs(listOf("--no-video")))
            val p = f.mediaPlayers().newMediaPlayer()
            p.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
                override fun playing(mediaPlayer: MediaPlayer) {
                    Log.i("AuxVLC", "Àudio reproduint-se: ${currentUrl?.take(120)}")
                }
                override fun error(mediaPlayer: MediaPlayer) {
                    Log.e("AuxVLC", "VLC error amb l'àudio: ${currentUrl?.take(160)}")
                    onPlaybackError("Error de reproducció de l'àudio")
                }
                override fun stopped(mediaPlayer: MediaPlayer) {
                    Log.d("AuxVLC", "Àudio aturat")
                }
            })
            factory = f
            player = p
            p
        } catch (e: Throwable) {
            Log.e("VLC", "No s'ha pogut crear el reproductor d'àudio: ${e.message}", e)
            null
        }
    }

    override fun playUrl(url: String) {
        currentUrl = url
        val p = ensurePlayer() ?: return
        Log.i("AuxVLC", "Obrint àudio: ${url.take(160)}")
        runCatching { p.media().play(url) }
            .onFailure {
                Log.e("AuxVLC", "No s'ha pogut obrir l'àudio: ${it.message}")
                onPlaybackError("No s'ha pogut obrir l'àudio: ${it.message}")
            }
    }

    override fun stop() {
        runCatching { player?.controls()?.stop() }
    }

    override fun setPaused(paused: Boolean) { runCatching { player?.controls()?.setPause(paused) } }
    override fun setSpeed(speed: Float) { runCatching { player?.controls()?.setRate(speed) } }
    override fun setMuted(muted: Boolean) { runCatching { player?.audio()?.setMute(muted) } }

    override val isPlaying: Boolean
        get() = runCatching { player?.status()?.isPlaying == true }.getOrDefault(false)

    fun timeMs(): Long = runCatching { player?.status()?.time() ?: -1L }.getOrDefault(-1L)

    /** Allibera el reproductor per tornar-lo a crear net (p. ex. després d'un error de xarxa). */
    fun reset() {
        currentUrl = null
        runCatching { player?.controls()?.stop() }
        runCatching { player?.release() }
        runCatching { factory?.release() }
        player = null
        factory = null
    }

    fun release() = reset()
}
