package com.streamflixreborn.streamflix.extractors

import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.MetadataHttpFailure
import com.streamflixreborn.streamflix.utils.MetadataText
import com.streamflixreborn.streamflix.utils.UnsupportedProviderResponse
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test

class NativePlayersTest {
    private val page = "https://fixture.test/embed/movie".toHttpUrl()

    @Test fun apiSourceKeepsSignedQueryAndSkipsUnknownFields() = runBlocking {
        val frame = Jsoup.parse("""<iframe id="player_iframe" data-api="/api?id=1" src="about:blank"></iframe>""")
        val result = vidFrame(page, frame) {
            assertEquals("/api", it.encodedPath)
            """{"meta":{"src":"other"},"src":"\/\/media.test\/watch?sig=a%2Bb&lang=en"}"""
        }
        assertEquals("https://media.test/watch?sig=a%2Bb&lang=en", result.toString())
    }

    @Test fun directFrameUsesDocumentBase() = runBlocking {
        val doc = Jsoup.parse("<iframe id=player_iframe src='play/1'></iframe>")
        assertEquals("https://fixture.test/embed/play/1", vidFrame(page, doc) { error("unexpected API") }.toString())
    }

    @Test fun rejectAmbiguousAndUnsafeFramesBeforeRequest() {
        for (attrs in listOf("data-api='//other.test/api'", "src='http://other.test/'",
                "src='/one'></iframe><iframe id=player_iframe src='/two'")) {
            assertThrows(UnsupportedProviderResponse::class.java) {
                runBlocking { vidFrame(page, Jsoup.parse("<iframe id=player_iframe $attrs></iframe>")) { error("request") } }
            }
        }
        assertThrows(UnsupportedProviderResponse::class.java) {
            PlayerMetadata.source("""{"src":"one","src":"two"}""")
        }
    }

    @Test fun playerJsKeepsAlternateFormatsAndCaptions() {
        val media = VidsrcNetExtractor().playerJs("""
            new Playerjs({
                file: "https://cdn.test/1.m3u8?x=1 or https://cdn.test/2.mp4"
            });
            default_subtitles = "[English]/en.vtt";
        """, page.toString())
        assertEquals("application/x-mpegURL", media.type)
        assertEquals("video/mp4", media.alternateSources.single().type)
        assertEquals("https://fixture.test/en.vtt", media.subtitles.single().file)
        assertEquals(media.subtitles, media.alternateSources.single().subtitles)
    }

    @Test fun vixReadsSplitAssignmentsAndPreservesParameters() {
        val playlist = vixPlaylist(page, listOf(
            "window.video={id: '12', name: 'test'};",
            """window.masterPlaylist = { url: "/playlist/12?b=1", params: {'expires': 42,'token':'a+b&c'} };
                window.canPlayFHD = true;"""
        ), "en")
        assertEquals("/playlist/12", playlist.encodedPath)
        assertEquals("a+b&c", playlist.queryParameter("token"))
        assertEquals("42", playlist.queryParameter("expires"))
        assertEquals("en", playlist.queryParameter("lang"))
        assertEquals("1", playlist.queryParameter("h"))
        assertEquals("1", playlist.queryParameter("b"))
    }

    @Test fun vixRejectsMismatchedOrForeignPlaylist() {
        for (url in listOf("/playlist/22", "https://other.test/playlist/12")) {
            assertThrows(UnsupportedProviderResponse::class.java) {
                vixPlaylist(page, listOf("window.video={id:12};window.masterPlaylist={url:'$url',token:'abc',expires:3}"), "en")
            }
        }
    }

    @Test fun masterKeepsBothLanguagesAndResolvesRelativeUrls() {
        val master = MetadataText(page, """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="IT",LANGUAGE="it",DEFAULT=YES,URI="it.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="EN",LANGUAGE="en",DEFAULT=NO,URI="../en.m3u8?x=%2B"
            #EXT-X-STREAM-INF:BANDWIDTH=800000,AUDIO="a"
            v.m3u8
        """.trimIndent())
        val rewritten = vixMaster(master, "en")!!
        assertTrue(rewritten.contains("""LANGUAGE="en",DEFAULT=YES"""))
        assertTrue(rewritten.contains("""LANGUAGE="it",DEFAULT=NO"""))
        assertTrue(rewritten.contains("https://fixture.test/en.m3u8?x=%2B"))
        assertTrue(rewritten.endsWith("https://fixture.test/embed/v.m3u8"))
        assertNull(vixMaster(master, "de"))
    }

    @Test fun livePlaylistStaysRemoteAndHtmlIsRejected() {
        assertNull(vixMaster(MetadataText(page, "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,\n1.ts"), "en"))
        assertThrows(UnsupportedProviderResponse::class.java) { vixMaster(MetadataText(page, "<html>"), "en") }
    }

    @Test fun refreshOnceOnlyForGone() {
        for (status in listOf(403, 410)) {
            var calls = 0
            assertThrows(MetadataHttpFailure::class.java) {
                runBlocking { refreshExpiredVix { calls++; throw MetadataHttpFailure(status) } }
            }
            assertEquals(if (status == 410) 2 else 1, calls)
        }
        var expired = true
        val result = runBlocking {
            refreshExpiredVix {
                if (expired) {
                    expired = false
                    throw MetadataHttpFailure(410)
                }
                Video("fresh")
            }
        }
        assertEquals("fresh", result.source)
    }
}
