package com.xesc.asltv.warp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WarpRoutesTest {

    @Test
    fun parsesDomainsIpsAndCidrsFromFeedLines() {
        val routes = WarpRoutes.parseFeed(
            """
            # comentari
            // un altre comentari
            https://API.AceStream.me/path
            *.Example.COM^
            1.2.3.4
            192.0.2.0/24
            2001:db8::/32
            10.0.0.0/8
            192.168.1.1
            router.local
            no-es-un-domini
            """.trimIndent()
        )

        assertTrue(routes.domains.contains("api.acestream.me"))
        assertTrue(routes.domains.contains("example.com"))
        assertTrue(routes.ips.contains("1.2.3.4"))
        assertTrue(routes.cidrs.any { it.startsWith("2001:db8:") && it.endsWith("/32") })
        assertTrue(routes.cidrs.contains("192.0.2.0/24"))
        assertFalse(routes.ips.contains("192.168.1.1"))
        assertTrue(routes.domains.none { it == "router.local" })
        assertTrue(routes.domains.none { it == "no-es-un-domini" })
    }

    @Test
    fun urlAndHostFileFormsAreNormalized() {
        assertEquals(
            setOf("example.com"),
            WarpRoutes.parseLine("http://example.com/foo").domains
        )
        assertEquals(
            setOf("example.com"),
            WarpRoutes.parseLine("||example.com^").domains
        )
        assertEquals(
            setOf("192.0.2.7"),
            WarpRoutes.parseLine("https://192.0.2.7/descriptor").ips
        )
    }

    @Test
    fun privateAndSpecialRangesAreNeverKept() {
        val routes = WarpRoutes.parseFeed(
            "0.0.0.0/0\n10.0.0.0/8\n172.16.0.0/12\n192.168.0.0/16\n" +
                "127.0.0.0/8\n100.64.0.0/10\n::/0\nfc00::/7\nfe80::/10\n" +
                "255.255.255.255\n"
        )
        assertEquals(0, routes.size)
    }

    @Test
    fun cidrBoundariesAreCorrect() {
        val cidr = WarpRoutes.Cidr.parse("192.0.2.0/24")!!
        assertTrue(cidr.contains(byteArrayOf(192.toByte(), 0, 2, 255.toByte())))
        assertFalse(cidr.contains(byteArrayOf(192.toByte(), 0, 3, 1)))

        val v6 = WarpRoutes.Cidr.parse("2001:db8::/32")!!
        assertTrue(v6.contains(java.net.InetAddress.getByName("2001:db8:ffff::1").address))
        assertFalse(v6.contains(java.net.InetAddress.getByName("2001:db9::1").address))
    }

    @Test
    fun duplicateEntriesAreMerged() {
        val a = WarpRoutes.parseFeed("example.com\n192.0.2.1\n192.0.2.0/24")
        val b = WarpRoutes.parseFeed("example.com\n192.0.2.1\n192.0.2.0/24")
        assertEquals(a, a.mergedWith(b))
        assertEquals(3, a.size)
    }

    @Test
    fun largeFeedParsesWithoutQuadraticMerging() {
        val text = (0 until 10_000).joinToString("\n") { index ->
            "11.${index / 256}.${index % 256}.1"
        }
        val routes = WarpRoutes.parseFeed(text)
        assertEquals(10_000, routes.ips.size)
    }

    @Test
    fun controlRoutesFileContainsOnlyTheMergedEntries() {
        val file = File.createTempFile("control-routes", ".txt")
        try {
            WarpRoutes.writeControlRoutes(
                file,
                WarpRoutes.parseFeed("example.com\n192.0.2.1\n192.0.2.0/24")
            )
            val lines = file.readLines().filterNot { it.startsWith("#") }
            assertEquals(listOf("192.0.2.0/24", "192.0.2.1", "example.com"), lines)
        } finally {
            file.delete()
        }
    }
}
