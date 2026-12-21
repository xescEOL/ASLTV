package com.xesc.asltv.desktop

import com.xesc.asltv.desktop.player.PlaybackStats
import com.xesc.asltv.desktop.ui.formatPlaybackStats
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
}
