package com.xesc.asltv.warp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WarpConfigTest {

    private fun sample() = WarpConfig(
        deviceId = "device",
        token = "token",
        privateKey = "private",
        publicKey = "public",
        peerPublicKey = "peer",
        endpointHost = "162.159.192.1",
        endpointPort = 2408,
        clientIpv4 = "172.16.0.2",
        clientIpv6 = "2606:4700:110::1",
        mtu = 1280
    )

    @Test
    fun roundTripKeepsAllFields() {
        assertEquals(sample(), WarpConfig.fromJson(sample().toJson()))
    }

    @Test
    fun incompleteOrObfuscatedConfigIsRejected() {
        assertNull(WarpConfig.fromJson("""{"a":"b","c":"d"}"""))
        assertNull(WarpConfig.fromJson("""{"deviceId":"x"}"""))
    }
}
