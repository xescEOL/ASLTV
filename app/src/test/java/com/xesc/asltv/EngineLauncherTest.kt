package com.xesc.asltv

import com.xesc.asltv.acestream.EngineLauncher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class EngineLauncherTest {

    @Test
    fun stabilityProfileKeepsStartupAndAddsClientSlack() {
        val environment = EngineLauncher.environment(
            port = 6878,
            dataDir = File("data"),
            cacheDir = File("cache")
        )

        // Coixí d'arrencada de 12 s: més a prop d'AceServe i amb més marge.
        assertEquals("12000", environment["OUTPACE_PREBUFFER_MS"])
        assertEquals("127.0.0.1:6878", environment["OUTPACE_BIND"])

        // Marge per al reproductor i més recuperació de peers, sense
        // la tempesta de connexions que saturava la TV.
        assertEquals("1024", environment["OUTPACE_SESSION_BUFFER"])
        assertEquals("8", environment["OUTPACE_MAX_ACTIVE_UPSTREAMS"])
        assertEquals("16", environment["OUTPACE_MAX_PARALLEL_CONNECT"])
        assertEquals("1", environment["OUTPACE_ENABLE_PORT_MAPPING"])
        assertEquals("256", environment["OUTPACE_DESCRIPTOR_FALLBACK_ENTRIES"])
    }

    @Test
    fun catalogProxyIsInjectedOnlyWhenWarpIsAvailable() {
        val proxy = "socks5://user:pass@127.0.0.1:12345"
        val withProxy = EngineLauncher.environment(
            port = 6878,
            dataDir = File("data"),
            cacheDir = File("cache"),
            catalogProxy = proxy
        )
        assertEquals(proxy, withProxy["OUTPACE_CATALOG_PROXY"])

        val direct = EngineLauncher.environment(
            port = 6878,
            dataDir = File("data"),
            cacheDir = File("cache"),
            catalogProxy = null
        )
        assertNull(direct["OUTPACE_CATALOG_PROXY"])
    }
}
