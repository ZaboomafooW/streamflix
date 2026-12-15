package com.streamflixreborn.streamflix.extractors

import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test

class PlayerFrameTest {
    private fun parse(html: String) = playerFrame("https://fixture.test/embed", Jsoup.parse(html))

    @Test fun explicitFrameWinsOverUnrelatedQuery() {
        assertEquals("https://media.test" to "xyz", parse("""
            <iframe src="/ad?id=other"></iframe>
            <iframe id="player_iframe" data-src="//media.test/e/xyz" src="about:blank"></iframe>
        """))
    }

    @Test fun rejectInsecureOrCredentialBearingFrames() {
        for (url in listOf("http://media.test/e/xyz", "https://user:pass@media.test/e/xyz")) {
            assertThrows(com.streamflixreborn.streamflix.utils.UnsupportedProviderResponse::class.java) {
                parse("""<iframe id="player_iframe" src="$url"></iframe>""")
            }
        }
    }

    @Test fun conflictingFramesOrIdsDoNotSelectArbitrarily() {
        assertThrows(IllegalArgumentException::class.java) {
            parse("""<iframe src="/e/first"></iframe><iframe src="/e/second"></iframe>""")
        }
        assertTrue(runCatching { parse("""<iframe src="/e/first?id=second"></iframe>""") }.isFailure)
        assertTrue(runCatching { parse("""<iframe src="about:blank"></iframe>""") }.isFailure)
    }
}
