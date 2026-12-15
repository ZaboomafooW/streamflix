package com.streamflixreborn.streamflix.extractors

import com.streamflixreborn.streamflix.models.Video
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExtractorDispatchTest {
    private class FixtureExtractor(
        override val name: String,
        override val mainUrl: String,
        override val aliasUrls: List<String> = emptyList(),
        override val rotatingDomain: List<Regex> = emptyList(),
    ) : Extractor() {
        var receivedServer: Video.Server? = null
        var receivedLink: String? = null

        override suspend fun extract(link: String): Video {
            error("server-aware overload should be used")
        }

        override suspend fun extract(link: String, server: Video.Server?): Video {
            receivedLink = link
            receivedServer = server
            return Video(source = "https://fixture.example/video.m3u8")
        }
    }

    @Test fun `dispatcher selects extractor and preserves server context`() = runBlocking {
        val server = Video.Server(
            id = "fixture-id",
            name = "Fixture server",
            src = "https://fixture.example/embed",
        )
        val extractor = FixtureExtractor(
            name = "Fixture",
            mainUrl = "https://fixture.example",
        )

        val video = dispatchExtraction(
            link = "https://fixture.example/embed",
            server = server,
            candidates = listOf(extractor),
        )

        assertEquals("https://fixture.example/embed", extractor.receivedLink)
        assertEquals("fixture-id", extractor.receivedServer?.id)
        assertEquals("https://fixture.example/video.m3u8", video.source)
    }

    @Test fun `selection supports aliases without losing context`() = runBlocking {
        val server = Video.Server(id = "alias-id", name = "Alias server")
        val extractor = FixtureExtractor(
            name = "Fixture",
            mainUrl = "https://fixture.example",
            aliasUrls = listOf("https://alias.example"),
        )

        dispatchExtraction(
            link = "https://alias.example/embed/42",
            server = server,
            candidates = listOf(extractor),
        )

        assertEquals("alias-id", extractor.receivedServer?.id)
    }

    @Test fun `selection can fall back to server name`() = runBlocking {
        val server = Video.Server(id = "named-id", name = "Fixture mirror")
        val extractor = FixtureExtractor(
            name = "Fixture",
            mainUrl = "https://unrelated.example",
        )

        dispatchExtraction(
            link = "https://unknown.example/embed/42",
            server = server,
            candidates = listOf(extractor),
        )

        assertEquals("named-id", extractor.receivedServer?.id)
    }

    @Test fun `selection does not invent extractor without a match`() {
        val extractor = FixtureExtractor(
            name = "Fixture",
            mainUrl = "https://fixture.example",
        )

        assertNull(
            selectExtractor(
                link = "https://unknown.example/embed",
                server = null,
                candidates = listOf(extractor),
            ),
        )
    }

    @Test fun rejectAmbiguousOrMisleadingRoutes() {
        val a = FixtureExtractor("Alpha", "https://a.test", listOf("https://shared.test"))
        val b = FixtureExtractor("Beta", "https://b.test", listOf("https://shared.test"))
        val routes = listOf(a, b)
        for (url in listOf("https://a.test.invalid", "https://a.test@b.test", "https://alpha.test",
            "https://shared.test", "https://other.test/?url=https://a.test", "file:///a.test")) {
            assertNull(selectExtractor(url, null, routes))
        }
        assertNull(selectExtractor("https://other.test", Video.Server("id", "Alpha Beta"), routes))
        assertNull(selectExtractor("https://other.test", Video.Server("id", "Alphabet"), routes))
        assertEquals(a, selectExtractor("//WWW.A.TEST/embed", null, routes))
        assertEquals(b, selectExtractor("https://b.test/", null, listOf(a, b)))
    }

    @Test fun recursiveDispatchCannotRepeatTheSameTarget() = runBlocking {
        val adapter = object : Extractor() {
            override val name = "Cycle"
            override val mainUrl = "https://cycle.test"
            override suspend fun extract(link: String): Video =
                dispatchExtraction(link, null, listOf(this))
        }
        val failure = runCatching { dispatchExtraction("https://cycle.test/a", null, listOf(adapter)) }.exceptionOrNull()
        org.junit.Assert.assertTrue(failure is com.streamflixreborn.streamflix.utils.UnsupportedProviderResponse)
    }

    @Test fun rotationUsesHostOnly() {
        val adapter = FixtureExtractor("Fixture", "https://fixture.test", rotatingDomain = listOf(Regex("^rotate[0-9]+[.]test$")))
        assertEquals(adapter, selectExtractor("https://rotate12.test/path", null, listOf(adapter)))
        assertNull(selectExtractor("https://other.test/rotate12.test", null, listOf(adapter)))
    }
}
