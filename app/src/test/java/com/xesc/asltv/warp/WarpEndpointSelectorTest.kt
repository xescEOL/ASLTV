package com.xesc.asltv.warp

import org.junit.Assert.assertEquals
import org.junit.Test

class WarpEndpointSelectorTest {

    @Test
    fun lastGoodAndConfiguredEndpointsComeFirst() {
        val lastGood = WarpEndpoint("192.0.2.10", 2408)
        val configured = WarpEndpoint("192.0.2.20", 2408)

        val candidates = WarpEndpointSelector.candidates(lastGood, configured)

        assertEquals(lastGood, candidates[0])
        assertEquals(configured, candidates[1])
        assertEquals(
            WarpEndpoint("engage.cloudflareclient.com", 2408),
            candidates[2]
        )
    }

    @Test
    fun duplicatesAreRemovedKeepingPriority() {
        val configured = WarpEndpoint("162.159.192.1", 2408)

        val candidates = WarpEndpointSelector.candidates(
            lastGood = configured,
            configured = configured
        )

        assertEquals(configured, candidates[0])
        assertEquals(1, candidates.count { it == configured })
    }

    @Test
    fun knownWarpFallbacksArePresent() {
        val candidates = WarpEndpointSelector.candidates(
            lastGood = null,
            configured = WarpEndpoint("192.0.2.30", 2408)
        )

        assertEquals(
            listOf(
                WarpEndpoint("192.0.2.30", 2408),
                WarpEndpoint("engage.cloudflareclient.com", 2408),
                WarpEndpoint("162.159.192.1", 2408),
                WarpEndpoint("162.159.193.10", 2408),
                WarpEndpoint("162.159.195.1", 2408)
            ),
            candidates
        )
    }
}
