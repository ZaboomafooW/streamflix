package com.streamflixreborn.streamflix.extractors

import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test

class VidSrcPlayerFrameTest {
    private val tv = "https://vidsrc.to/embed/tv/158876/1/5"
    private val player = "https://vidsrc.sh/embed/tv/158876/1-5"
    private fun frame(src: String) = """<iframe src="$src" allowfullscreen></iframe>"""

    @Test fun publisherExamplesPreserveIdentity() {
        val movie = "https://vidsrc.sh/embed/movie/927085/"
        assertEquals(movie, vidSrcPlayerFrame("https://vidsrc.to/embed/movie/927085", Jsoup.parse(frame(movie))))
        assertEquals(player, vidSrcPlayerFrame(tv, Jsoup.parse(frame(player))))
    }

    @Test fun rejectsUnrelatedOrAmbiguousFrames() {
        for (src in listOf(player.replace("158876", "158875"), player.replace("1-5", "2-5"),
            player.replace("1-5", "1-6"), player.replace(".sh", ".sh.invalid"),
            player.replace("https:", "http:"), "$player?episode=7", "https://vidsrc.sh/embed/movie/158876/")) {
            assertNull(vidSrcPlayerFrame(tv, Jsoup.parse(frame(src))))
        }
        assertNull(vidSrcPlayerFrame(tv, Jsoup.parse(frame(player) + frame(player))))
    }

    @Test fun legacyRowsKeepTheirExistingIdentityChecks() {
        val doc = Jsoup.parse("<ul class='episodes'><li><a data-id='123'></a></li></ul>" + frame(player))
        assertNull(vidSrcPlayerFrame(tv, doc))
        assertEquals("123", uniqueMediaId(doc))
    }
}
