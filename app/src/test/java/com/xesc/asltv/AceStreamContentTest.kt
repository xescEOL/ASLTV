package com.xesc.asltv

import com.xesc.asltv.acestream.AceStreamContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AceStreamContentTest {

    private val id = "0123456789abcdef0123456789abcdef01234567"

    @Test
    fun acceptsBareContentId() {
        assertEquals(id, AceStreamContent.extractId(id))
        assertEquals(id, AceStreamContent.extractId(id.uppercase()))
    }

    @Test
    fun acceptsAceStreamScheme() {
        assertEquals(id, AceStreamContent.extractId("acestream://$id"))
        assertEquals(id, AceStreamContent.extractId("ACESTREAM://$id"))
    }

    @Test
    fun rejectsNormalUrls() {
        assertNull(AceStreamContent.extractId("https://example.com/live.m3u8"))
        assertNull(AceStreamContent.extractId("http://example.com/stream?id=$id"))
        assertNull(AceStreamContent.extractId("acestream://not-an-id"))
    }
}
