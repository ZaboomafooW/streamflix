package com.streamflixreborn.streamflix.utils

import com.streamflixreborn.streamflix.models.Video
import org.junit.Assert.*
import org.junit.Test

class SubtitlePresentationTest {
    @Test fun equalPresentationMergesComplementaryTextButNotTokens() {
        val a = Video.Subtitle("English", "https://example.invalid/a.vtt")
        val b = Video.Subtitle("English forced", "https://example.invalid/b.vtt", forced = true)
        val first = Video("https://example.invalid/video", subtitles = listOf(a))
        val same = first.copy(subtitles = listOf(b))
        val other = same.copy(segmentToken = Video.SegmentToken("a"))
        val all = first.copy(alternateSources = listOf(same, other)).representations()
        assertEquals(2, all.size)
        assertEquals(listOf(a, b), all[0].subtitles)
        assertEquals(listOf(b), all[1].subtitles)
        assertEquals(listOf(a), mergeSubtitles(listOf(a), emptyList()))
    }
}
