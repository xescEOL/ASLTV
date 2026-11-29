package com.xesc.asltv

import com.xesc.asltv.utils.ChannelKey
import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelKeyTest {

    @Test
    fun mirrorsOfTheSameChannelShareTheKey() {
        assertEquals(
            ChannelKey.from("RAC1", "https://server/a.m3u8"),
            ChannelKey.from("RAC1", "https://server/b.m3u8")
        )
    }

    @Test
    fun regionalFlagsAreIgnored() {
        assertEquals(
            ChannelKey.from("DAZN LaLiga 🇪🇸", "https://server/a"),
            ChannelKey.from("DAZN LaLiga", "https://server/b")
        )
    }

    @Test
    fun tagSequenceFlagsAreIgnored() {
        assertEquals(
            ChannelKey.from("TNT Sports 1 🏴󠁧󠁢󠁥󠁮󠁧󠁿", "https://server/a"),
            ChannelKey.from("TNT Sports 1", "https://server/b")
        )
    }

    @Test
    fun blankNameUsesTheUrl() {
        assertEquals(
            "url:https://server/a.m3u8",
            ChannelKey.from(null, "https://server/a.m3u8")
        )
    }

    @Test
    fun keyIsCaseInsensitiveAndCollapsesSpaces() {
        assertEquals(
            ChannelKey.from("  RAC   1  ", "https://server/a"),
            ChannelKey.from("rac 1", "https://server/b")
        )
    }
}
