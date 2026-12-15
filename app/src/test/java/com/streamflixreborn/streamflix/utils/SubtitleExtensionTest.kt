package com.streamflixreborn.streamflix.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitleExtensionTest {
    @Test fun signedExtensionDoesNotInspectQuery() {
        assertEquals("vtt", subtitleExtension("https://example.invalid/a.VTT?sig=foo.srt#fragment"))
        assertEquals("ass", subtitleExtension("file:///tmp/title.ass"))
        assertEquals("", subtitleExtension("https://example.invalid/stream?file=sample.srt"))
    }
}
