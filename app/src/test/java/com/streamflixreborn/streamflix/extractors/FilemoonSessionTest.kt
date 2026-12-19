package com.streamflixreborn.streamflix.extractors

import com.streamflixreborn.streamflix.providers.ridomovieKidflixExtractor
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class FilemoonSessionTest {
    private val url = "https://video.example.org/api/play".toHttpUrl()

    @Test fun cookiesSurviveSeparateResponsesAndExpireIndividually() {
        val jar = FilemoonSession()
        fun save(header: String) = jar.saveFromResponse(url, listOf(Cookie.parse(url, header)!!))
        save("a=1; Path=/; Secure")
        save("b=2; Path=/api")
        assertEquals(listOf("2", "1"), jar.loadForRequest(url).map { it.value })
        save("a=3; Path=/; Secure")
        save("b=; Path=/api; Max-Age=0")
        assertEquals("3", jar.loadForRequest(url).single().value)
        assertTrue(jar.loadForRequest("http://video.example.org/".toHttpUrl()).isEmpty())
        assertTrue(jar.loadForRequest("https://other.example.org/".toHttpUrl()).isEmpty())
    }

    @Test fun skipsInvalidEntriesAndPreservesFirstValidUrl() {
        val first = "https://cdn.example.org/video.m3u8?x=a%2Fb"
        assertEquals(first, filemoonSource("""{"sources":[null,{},{"url":" "},{"url":"bad"},
            {"url":"$first"},{"url":"https://cdn.example.org/other"}]}"""))
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsEmptyList() {
        filemoonSource("""{"sources":[]}""")
    }

    @Test fun routesKnownRidomovieHostsOnly() {
        assertTrue(ridomovieKidflixExtractor("https://filemoon.sx/e/abc") is FilemoonExtractor)
        assertTrue(ridomovieKidflixExtractor("https://filemoon.site/d/abc") is FilemoonExtractor)
        assertTrue(ridomovieKidflixExtractor("https://ridoo.net/e/abc") is RidooExtractor)
        assertTrue(ridomovieKidflixExtractor("https://closeload.top/e/abc") is CloseloadExtractor)
        assertNull(ridomovieKidflixExtractor("https://filemoon.sx.example.org/e/abc"))
        assertNull(ridomovieKidflixExtractor("http://filemoon.sx/e/abc"))
    }

    @Test fun keepsCompleteEmbedId() {
        assertEquals("ab-c_12", filemoonEmbed("//filemoon.sx/e/ab-c_12?x=1").pathSegments[1])
    }

    @Test(expected = IllegalArgumentException::class)
    fun ignoresEmbedPathsInsideQueries() {
        filemoonEmbed("https://filemoon.sx/?next=/e/abc")
    }
}
