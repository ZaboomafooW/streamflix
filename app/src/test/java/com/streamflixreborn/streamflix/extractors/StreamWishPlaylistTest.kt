package com.streamflixreborn.streamflix.extractors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamWishPlaylistTest {
    @Test fun skipsUnrelatedScriptAndNormalizesEscapedUrls() {
        val result = StreamWishPlaylist.find(sequenceOf("var extension='.m3u8'",
            """{"file":"https:\/\/example.org\/movie.m3u8?a=1\u0026b=2"}"""))
        assertEquals("https://example.org/movie.m3u8?a=1&b=2", result?.second)
    }

    @Test fun keepsHighestVariantAndRejectsEmptyPages() {
        assertEquals("/high.M3U8", StreamWishPlaylist.find(sequenceOf(
            "hls360:'/low.m3u8', hls720:'/high.M3U8'"))?.second)
        assertNull(StreamWishPlaylist.find(sequenceOf("var player = null")))
        assertNull(StreamWishPlaylist.find(sequenceOf("profile:'/decoy.m3u8'")))
    }
}
