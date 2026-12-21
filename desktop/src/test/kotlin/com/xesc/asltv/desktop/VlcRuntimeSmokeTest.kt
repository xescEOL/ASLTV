package com.xesc.asltv.desktop

import com.xesc.asltv.desktop.player.AuxEngine
import com.xesc.asltv.desktop.player.VideoEngine
import com.xesc.asltv.desktop.player.VlcRuntime
import java.io.File
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class VlcRuntimeSmokeTest {
    @Test
    fun portableVlcDiscoveryAndPlayerCreation() {
        val vlcDir = listOf(
            File(System.getProperty("user.dir"), "runtime/vlc"),
            File(System.getProperty("user.dir"), "desktop/runtime/vlc")
        ).firstOrNull { File(it, "libvlc.dll").isFile }
        if (vlcDir == null) {
            println("VLC portable no present; ometent la prova de VLC")
            return
        }
        assertTrue(VlcRuntime.ensureAvailable(), "VLC no detectat: ${VlcRuntime.errorDetail}")
        var videoOk = false
        var auxOk = false
        SwingUtilities.invokeAndWait {
            val video = VideoEngine({}, {})
            val component = video.getOrCreateComponent()
            videoOk = component != null
            video.release()
            val aux = AuxEngine { }
            // Força la creació del reproductor d'àudio.
            val field = AuxEngine::class.java.getDeclaredField("player")
            field.isAccessible = true
            val ensure = AuxEngine::class.java.getDeclaredMethod("ensurePlayer")
            ensure.isAccessible = true
            auxOk = ensure.invoke(aux) != null
            aux.release()
        }
        assertTrue(videoOk, "No s'ha pogut crear el component de vídeo VLC")
        assertTrue(auxOk, "No s'ha pogut crear el reproductor d'àudio VLC")
        assertNotNull(VlcRuntime.vlcDir)
    }
}
