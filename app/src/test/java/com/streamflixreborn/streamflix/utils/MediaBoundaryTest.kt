package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.extractors.VidrockExtractor
import com.streamflixreborn.streamflix.extractors.uniqueMediaId
import com.streamflixreborn.streamflix.models.Video
import okhttp3.Request
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test

class MediaBoundaryTest {
    @Test fun htmlPreservesIndependentSourcesAndScopedText() {
        val doc = Jsoup.parse("""<video>
            <source src="http://bad.test/first.mp4"><source src="bad.mp4" type="application/dash+xml">
            <source src="film.mpd"><source src="/signed?a=1%26b" type="video/mp4">
            <source src="film.mpd"><source src="master.m3u8">
            <track src="../captions.vtt?sig=abc" srclang="eng" label="English" kind="captions" default>
            <track src="no" kind="metadata"><track src="file:///x">
            </video>""")
        val base = "https://fixture.test/items/page"
        val media = requireNotNull(htmlMedia(doc, base)).representations()
        assertEquals(listOf("application/dash+xml","video/mp4","application/x-mpegURL"), media.map { it.type })
        assertEquals("https://fixture.test/signed?a=1%26b", media[1].source)
        for (item in media) {
            val sub = item.subtitles.single()
            assertEquals("https://fixture.test/captions.vtt?sig=abc", sub.file)
            assertEquals("en", sub.language)
            assertTrue(sub.default && !sub.forced)
        }
        assertThrows(UnsupportedProviderResponse::class.java) {
            htmlMedia(Jsoup.parse("<video src='a.mp4'></video><video src='b.mp4'></video>"), base)
        }
    }

    @Test fun unsupportedEpisodeHtmlNeverSelectsFirst() {
        for (page in listOf("<html><body><iframe></iframe></body></html>",
            "<ul class='episodes'><li><a data-id='1'></a><a data-id='2'></a></li></ul>"))
            assertThrows(UnsupportedProviderResponse::class.java) { uniqueMediaId(Jsoup.parse(page)) }
    }

    @Test fun preserveValidQualitySiblings() {
        val rows = listOf("http://bad/hi.mp4", "https://fixture.test/b.mpd", "https://fixture.test/a.mp4",
            "https://fixture.test/a.mp4").mapIndexed { i, url -> VidrockExtractor.QualitySource((1000-i).toString(), url) }
        assertEquals(2, VidrockExtractor().presentations(rows)!!.representations().size)
    }

    @Test fun credentialsAndTokensStayOnTheirOwnOrigin() {
        val media = Video("https://a.test/list?old", headers = mapOf("X-Private" to "secret"),
            segmentToken = Video.SegmentToken("new"))
        fun request(url: String) = PlaybackHttp.scoped(Request.Builder().url(url)
            .header("Authorization", "secret").header("Cookie", "secret").header("X-Private", "secret")
            .header("Referer", "https://a.test/p?secret").build(), media)
        assertEquals("new", request("https://a.test/chunk").url.encodedQuery)
        assertEquals("own", request("https://a.test/chunk?own").url.encodedQuery)
        for (target in listOf("https://b.test/", "https://a.test:444/", "http://a.test/")) {
            val result = request(target)
            assertNull(result.url.query)
            assertEquals("https://a.test/p", result.header("Referer"))
            for (name in listOf("Authorization","Cookie","X-Private")) assertNull(result.header(name))
        }
    }
}
