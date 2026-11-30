package com.xesc.asltv

import com.xesc.asltv.acestream.ManualContent
import com.xesc.asltv.acestream.ManualContentParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualContentParserTest {

    private val id = "ffbf8c687c788d9a1a7c651e24802ee773ff3f04"

    @Test
    fun acceptsPastedAceStreamLinkWithSpaces() {
        val content = ManualContentParser.parse("  acestream://$id  ")
        assertTrue(content is ManualContent.AceStream)
        assertEquals(id, (content as ManualContent.AceStream).id)
    }

    @Test
    fun acceptsAceStreamPrefixWithSpacesInside() {
        val content = ManualContentParser.parse("acestream://  ${id.uppercase()}")
        assertTrue(content is ManualContent.AceStream)
        assertEquals(id, (content as ManualContent.AceStream).id)
    }

    @Test
    fun acceptsBareIdWithSpaces() {
        val content = ManualContentParser.parse("\n $id \t")
        assertTrue(content is ManualContent.AceStream)
        assertEquals(id, (content as ManualContent.AceStream).id)
    }
}
