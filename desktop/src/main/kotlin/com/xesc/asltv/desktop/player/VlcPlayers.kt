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

/** VLC retorna alguns textos en UTF-8 que JNA llegeix com a Latin-1; els desem correctament. */
private fun fixVlcText(value: String): String {
    if (!value.contains('\u00C3') && !value.contains('\u00C2')) return value
    return runCatching {
        val decoded = String(value.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)
        if (decoded.contains('\uFFFD')) value else decoded
    }.getOrDefault(value)
}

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
    @Volatile private var mutedState = false
    @Volatile private var savedTrackId: Int? = null
    @Volatile private var savedTrackDescription: String? = null
    @Volatile private var lastKnownPlayingTrackId: Int? = null
    private val knownTrackDescriptions = java.util.concurrent.ConcurrentHashMap<Int, String>()

    private fun trackDescription(p: MediaPlayer, id: Int): String? = runCatching {
        p.audio().trackDescriptions()?.firstOrNull { it.id() == id }?.description()
            ?: knownTrackDescriptions[id]
    }.getOrNull()

    /**
     * El mute i el volum de libvlc són globals per procés i afecten també el
     * reproductor auxiliar. Per silenciar només el vídeo es desactiva la seva
     * pista d'àudio (track -1 = "Deshabilitar") i es restaura en desmutar.
     */
    private fun applyMute() {
        val p = mp() ?: return
        runCatching {
            // Windows recorda el mute per aplicació al mesclador de volum: si una versió
            // anterior va deixar l'app silenciada, cal desmutar la sessió en arrencar.
            // Mai no fem servir el mute global de libvlc (silenciaria també l'auxiliar).
            runCatching { p.audio().setMute(false) }
            if (mutedState) {
                val current = p.audio().track()
                if (current >= 0) {
                    // Només desem la pista triada la primera vegada; si VLC la torna a
                    // activar sola mentre està silenciat, no volem sobreescriure-la.
                    if (savedTrackId == null) {
                        savedTrackId = current
                        savedTrackDescription = trackDescription(p, current)
                    }
                    p.audio().setTrack(-1)
                }
            } else {
                val available = p.audio().trackDescriptions()
                    ?.filter { it.id() >= 0 }
                    .orEmpty()
                var current = p.audio().track()
                if (current < 0) {
                    val target = savedTrackId?.takeIf { id -> available.any { it.id() == id } }
                        ?: savedTrackDescription?.let { desc -> available.firstOrNull { it.description() == desc }?.id() }
                        ?: available.firstOrNull()?.id()
                    if (target != null) {
                        runCatching { p.audio().setTrack(target) }
                        current = p.audio().track()
                    }
                }
                if (current >= 0) lastKnownPlayingTrackId = current
                savedTrackId = null
                savedTrackDescription = null
            }
        }
    }

    private fun scheduleMuteRecheck(delayMs: Int = 450) {
        javax.swing.Timer(delayMs) { ev ->
            (ev.source as? javax.swing.Timer)?.stop()
            applyMute()
        }.apply { isRepeats = false; start() }
    }

    fun getOrCreateComponent(): EmbeddedMediaPlayerComponent? {
        component?.let { return it }
        if (!VlcRuntime.ensureAvailable()) return null
        return try {
            val c = EmbeddedMediaPlayerComponent(*VlcRuntime.factoryArgs())
            c.mediaPlayer().events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
                override fun playing(mediaPlayer: MediaPlayer) {
                    // La sortida d'àudio pot aparèixer després de play(): aplica el silenci quan ja hi és.
                    applyMute()
                    if (mutedState) scheduleMuteRecheck()
                    if (!mutedState) {
                        val cur = runCatching { mediaPlayer.audio().track() }.getOrDefault(-1)
                        if (cur >= 0) lastKnownPlayingTrackId = cur
                    }
                }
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
        savedTrackId = null
        savedTrackDescription = null
        lastKnownPlayingTrackId = null
        runCatching { p.media().play(url) }
            .onFailure { onPlaybackError("No s'ha pogut obrir el vídeo: ${it.message}") }
        applyMute()
        // Torna a aplicar el silenci quan la sortida d'àudio ja és activa.
        scheduleMuteRecheck(350)
        scheduleMuteRecheck(1200)
    }

    override fun stop() {
        pendingUrl = null
        runCatching { mp()?.controls()?.stop() }
    }
    override fun setPaused(paused: Boolean) { runCatching { mp()?.controls()?.setPause(paused) } }
    override fun setSpeed(speed: Float) { runCatching { mp()?.controls()?.setRate(speed) } }
    override fun setMuted(muted: Boolean) {
        val changed = mutedState != muted
        mutedState = muted
        if (muted && changed) {
            savedTrackId = null
            savedTrackDescription = null
        }
        applyMute()
        if (muted && changed) {
            scheduleMuteRecheck(450)
            scheduleMuteRecheck(1300)
        }
    }

    override val isPlaying: Boolean
        get() = runCatching { mp()?.status()?.isPlaying == true }.getOrDefault(false)

    fun timeMs(): Long = runCatching { mp()?.status()?.time() ?: -1L }.getOrDefault(-1L)
    fun lengthMs(): Long = runCatching { mp()?.status()?.length() ?: -1L }.getOrDefault(-1L)
    fun videoDimension(): Pair<Int, Int>? = runCatching {
        val d = mp()?.video()?.videoDimension()
        if (d != null && d.width > 0 && d.height > 0) d.width to d.height else null
    }.getOrNull()

    fun togglePause() {
        val p = mp() ?: return
        runCatching { p.controls().setPause(p.status().isPlaying) }
    }

    fun audioTracks(): List<Pair<Int, String>> = runCatching {
        // L'id -1 de VLC és "Deshabilitar": no és una pista seleccionable.
        mp()?.audio()?.trackDescriptions()
            ?.filter { it.id() >= 0 }
            ?.map { desc ->
                val raw = desc.description() ?: "Pista ${desc.id()}"
                // Guardem la descripció original per resoldre canvis d'id de VLC,
                // però a la interfície mostrem el text ben descodificat.
                knownTrackDescriptions[desc.id()] = raw
                desc.id() to fixVlcText(raw)
            }
            .orEmpty()
    }.getOrDefault(emptyList())

    /** Pista d'àudio activa (o la que es restaurarà si el vídeo està silenciat). */
    fun currentAudioTrackId(): Int = runCatching {
        mp()?.audio()?.track()?.takeIf { it >= 0 } ?: savedTrackId ?: lastKnownPlayingTrackId ?: -1
    }.getOrDefault(-1)

    fun setAudioTrack(id: Int) {
        val p = mp() ?: return
        // VLC renumera les pistes quan es desactiva i es torna a activar la sortida;
        // resolem l'id pel nom de la pista si l'original ja no existeix.
        val available = runCatching { p.audio().trackDescriptions()?.filter { it.id() >= 0 }.orEmpty() }.getOrDefault(emptyList())
        val resolved = available.firstOrNull { it.id() == id }
            ?: knownTrackDescriptions[id]?.let { desc -> available.firstOrNull { it.description() == desc } }
        val targetId = resolved?.id() ?: id
        val targetDesc = resolved?.description() ?: knownTrackDescriptions[id] ?: trackDescription(p, id)
        savedTrackId = targetId
        savedTrackDescription = targetDesc
        if (!mutedState) {
            runCatching { p.audio().setTrack(targetId) }
            savedTrackId = null
            savedTrackDescription = null
        }
    }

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
    @Volatile private var mutedState = false
    @Volatile private var savedTrackId: Int? = null
    @Volatile private var savedTrackDescription: String? = null

    /** Silencia l'auxiliar desactivant la seva pista d'àudio (mute/volum de libvlc són globals). */
    private fun applyMute() {
        val p = player ?: return
        runCatching {
            // Desmunta també el mute persistent de Windows per a l'aplicació.
            runCatching { p.audio().setMute(false) }
            if (mutedState) {
                val current = p.audio().track()
                if (current >= 0) {
                    if (savedTrackId == null) {
                        savedTrackId = current
                        savedTrackDescription = p.audio().trackDescriptions()
                            ?.firstOrNull { it.id() == current }?.description()
                    }
                    p.audio().setTrack(-1)
                }
            } else {
                val available = p.audio().trackDescriptions()
                    ?.filter { it.id() >= 0 }
                    .orEmpty()
                if (p.audio().track() < 0) {
                    val target = savedTrackId?.takeIf { id -> available.any { it.id() == id } }
                        ?: savedTrackDescription?.let { desc -> available.firstOrNull { it.description() == desc }?.id() }
                        ?: available.firstOrNull()?.id()
                    if (target != null) runCatching { p.audio().setTrack(target) }
                }
                savedTrackId = null
                savedTrackDescription = null
            }
        }
    }

    private fun ensurePlayer(): MediaPlayer? {
        player?.let { return it }
        if (!VlcRuntime.ensureAvailable()) return null
        return try {
            val f = MediaPlayerFactory(*VlcRuntime.factoryArgs(listOf("--no-video")))
            val p = f.mediaPlayers().newMediaPlayer()
            p.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
                override fun playing(mediaPlayer: MediaPlayer) {
                    applyMute()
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
            applyMute()
            p
        } catch (e: Throwable) {
            Log.e("VLC", "No s'ha pogut crear el reproductor d'àudio: ${e.message}", e)
            null
        }
    }

    override fun playUrl(url: String) {
        currentUrl = url
        savedTrackId = null
        savedTrackDescription = null
        val p = ensurePlayer() ?: return
        if (!mutedState) applyMute()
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
    override fun setMuted(muted: Boolean) {
        val changed = mutedState != muted
        mutedState = muted
        if (muted && changed) {
            savedTrackId = null
            savedTrackDescription = null
        }
        applyMute()
    }

    override val isPlaying: Boolean
        get() = runCatching { player?.status()?.isPlaying == true }.getOrDefault(false)

    fun timeMs(): Long = runCatching { player?.status()?.time() ?: -1L }.getOrDefault(-1L)

    /** Allibera el reproductor per tornar-lo a crear net (p. ex. després d'un error de xarxa). */
    fun reset() {
        currentUrl = null
        mutedState = false
        savedTrackId = null
        savedTrackDescription = null
        runCatching { player?.controls()?.stop() }
        runCatching { player?.release() }
        runCatching { factory?.release() }
        player = null
        factory = null
    }

    fun release() = reset()
}
