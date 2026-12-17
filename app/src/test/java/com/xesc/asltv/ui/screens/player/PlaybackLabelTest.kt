package com.xesc.asltv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.xesc.asltv.ui.navigation.Screen

class PlaybackLabelTest {

    private val exampleStats = PlaybackStats(
        width = 1920,
        height = 1080,
        nominalBitrateBps = 10_000_000L,
        actualBitrateBps = 15_000_000L,
        peers = 2
    )

    @Test
    fun radioAndDelayAppearBetweenQualityAndDownload() {
        val label = formatPlaybackStats(
            stats = exampleStats,
            transportLabel = "WARP Activat",
            audioLabel = "Rac1 -8s"
        )

        assertEquals(
            "WARP Activat · 1920x1080 10 Mbps · Rac1 -8s · 2 peers 15 Mbps",
            label
        )
    }

    @Test
    fun withoutRadioTheNewGroupIsNotAdded() {
        val label = formatPlaybackStats(
            stats = exampleStats,
            transportLabel = "WARP Activat",
            audioLabel = null
        )

        assertEquals(
            "WARP Activat · 1920x1080 10 Mbps · 2 peers 15 Mbps",
            label
        )
    }

    @Test
    fun emptyStatsAndAudioStillReturnNothing() {
        assertNull(formatPlaybackStats(PlaybackStats(), null, null))
    }

    @Test
    fun playerRouteCarriesSignalNumberOnlyWhenPresent() {
        val withSignal = Screen.Player.createRoute(
            url = "http://example.com/stream",
            name = "Canal",
            signal = 3
        )
        val withoutSignal = Screen.Player.createRoute(
            url = "http://example.com/stream",
            name = "Canal"
        )

        assertTrue(withSignal.contains("signal=3"))
        assertFalse(withoutSignal.contains("signal="))
    }
}
