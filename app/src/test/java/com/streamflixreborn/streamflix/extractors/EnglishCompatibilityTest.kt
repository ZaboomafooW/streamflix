package com.streamflixreborn.streamflix.extractors

import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.UnsupportedProviderResponse
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class EnglishCompatibilityTest {
    @Test fun vixUsesInitiatingLanguageForEveryStage() {
        val type = Video.Type.Episode("native", 3, null, null, null,
            Video.Type.Episode.TvShow("62211", "fixture", null, null, null, null),
            Video.Type.Episode.Season(2, null))
        val url = VixSrcExtractor().server(type, "en-US").src.toHttpUrl()
        assertEquals("/api/tv/62211/2/3", url.encodedPath)
        assertEquals("en", vixLanguage(url) { error("must not read a later provider") })
        assertEquals("it", vixLanguage(url.newBuilder().setQueryParameter("lang", "it").build()) { "en" })
        assertThrows(UnsupportedProviderResponse::class.java) {
            vixLanguage(url.newBuilder().addQueryParameter("lang", "it").build()) { "en" }
        }
    }

    @Test fun twoEmbedKeepsOnlySiblingQualitiesAndSignedQueries() {
        val script = "hls360:'/low.m3u8?a=1&b=2', hls720:'/high.m3u8'; file:'/unrelated.m3u8'"
        val match = StreamWishPlaylist.find(sequenceOf(script))!!
        assertEquals(listOf("https://fixture.test/high.m3u8", "https://fixture.test/low.m3u8?a=1&b=2"),
            StreamWishPlaylist.sources(match.first, match.second, "https://fixture.test/e/example"))
        val bad = "hls360:'/good.m3u8',hls720:'https://user:pass@fixture.test/bad.m3u8'"
        assertEquals(listOf("https://fixture.test/good.m3u8"),
            StreamWishPlaylist.sources(bad, StreamWishPlaylist.find(sequenceOf(bad))!!.second, "https://fixture.test"))
    }

    @Test fun vidSrcRejectsMalformedFirstEntryButRetainsDistinctSiblings() {
        val one = "https://fixture.test/a.m3u8?sig=a%2Bb"
        val two = "https://fixture.test/b.mp4"
        assertEquals(listOf(one, two), vidSrcAlternatives("bad or $one or $two or $one"))
    }

    @Test fun primeMetadataRowsAreNotPlayableKeys() {
        val missing = PrimeSrcExtractor.Server("example", null)
        val valid = PrimeSrcExtractor.Server("example", "a+b & x")
        val origin = "https://fixture.test"
        val rows = PrimeSrcExtractor.ServersResponse(listOf(null, missing, valid)).candidates(origin)
        assertEquals("a+b & x", rows.single().src.toHttpUrl().queryParameter("key"))
        assertThrows(UnsupportedProviderResponse::class.java) {
            PrimeSrcExtractor.ServersResponse(listOf(missing)).candidates(origin)
        }
        assertTrue(PrimeSrcExtractor.ServersResponse(emptyList()).candidates(origin).isEmpty())
    }
}
