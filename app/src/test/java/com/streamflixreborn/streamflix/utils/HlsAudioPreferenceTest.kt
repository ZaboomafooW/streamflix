package com.streamflixreborn.streamflix.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsAudioPreferenceTest {
    private fun track(group: String, language: String, name: String, default: String = "NO") =
        "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"$group\",LANGUAGE=\"$language\",NAME=\"$name\",DEFAULT=$default,AUTOSELECT=YES,URI=\"$name.m3u8\""

    @Test
    fun englishPreferredWithoutRemovingTracks() {
        val lines = listOf(track("a", "it", "Italian", "YES"), track("a", "en-US", "English"),
            track("a", "eng", "English 2"), "#EXT-X-STREAM-INF:BANDWIDTH=1000,AUDIO=\"a\"", "video.m3u8")
        val result = HlsAudioPreference.prefer(lines, "en")
        assertEquals(lines.size, result.size)
        assertTrue(result[0].contains("DEFAULT=NO"))
        assertTrue(result[1].contains("DEFAULT=YES"))
        assertEquals(lines[2], result[2])
        assertEquals(lines.drop(3), result.drop(3))
    }

    @Test
    fun originalDefaultPreservedWithoutEnglish() {
        val lines = listOf(track("a", "it", "Italian", "YES"), track("a", "ko", "Korean"))
        assertEquals(lines, HlsAudioPreference.prefer(lines, "en"))
    }

    @Test
    fun groupsHandledIndependently() {
        val lines = listOf(track("a", "it", "Italian", "YES"), track("a", "eng", "English"),
            track("b", "ko", "Korean", "YES"), track("c", "en", "English", "YES"))
        val result = HlsAudioPreference.prefer(lines, "en")
        assertTrue(result[1].contains("DEFAULT=YES"))
        assertEquals(lines[2], result[2])
        assertEquals(lines[3], result[3])
    }

    @Test fun doNotRewriteUnreferencedGroupsOrQuotedCommas() {
        val lines = listOf(track("a", "it", "Italian", "YES"), track("a", "en", "Main, English"),
            track("b", "en", "Bonus"), "#EXT-X-STREAM-INF:AUDIO=\"a\",BANDWIDTH=12", "child.m3u8")
        val result = HlsAudioPreference.prefer(lines, "en")
        assertEquals(lines[2], result[2])
        assertTrue(result[1].contains("Main, English") && result[1].contains("DEFAULT=YES"))
    }

    @Test fun exactTagsAndAccessibility() {
        val lines = listOf(track("a", "eng_US", "English AD", "YES") +
            ",CHARACTERISTICS=\"public.accessibility.describes-video\"",
            track("a", "en-GB", "Main"), track("a", "fr", "English"), track("a", "und", "Unknown"))
        val changed = HlsAudioPreference.prefer(lines, "EN_us")
        assertTrue(changed[1].contains("DEFAULT=YES"))
        assertEquals(lines.drop(2), changed.drop(2))
        assertEquals(lines, HlsAudioPreference.prefer(lines, "und"))
    }

    @Test fun noMatchAndExplicitNonForcedPreserveAuthorFlags() {
        val noMatch = listOf(
            "#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"cc\",LANGUAGE=\"it\",NAME=\"Italian\",FORCED=YES,DEFAULT=YES,AUTOSELECT=YES",
            "#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"cc\",LANGUAGE=\"en\",NAME=\"English forced\",FORCED=NO,DEFAULT=NO,AUTOSELECT=YES"
        )
        assertEquals(noMatch, HlsAudioPreference.forcedSubtitles(noMatch, "en"))
        val unknown = listOf(track("a", "it", "Italian", "YES"), track("a", "und", "English"))
        assertEquals(unknown, HlsAudioPreference.prefer(unknown, "en"))
    }

    @Test fun forcedFlagsRespectLanguagesAndQuotedText() {
        val prefix = "#EXT-X-MEDIA:GROUP-ID=\"cc\",TYPE=SUBTITLES,"
        val lines = listOf(prefix + "LANGUAGE=\"fr\",NAME=\"French, forced\",FORCED=YES",
            prefix + "LANGUAGE=\"eng\",NAME=\"English SDH\",FORCED=NO",
            prefix + "LANGUAGE=\"en-US\",NAME=\"English, forced\",FORCED=YES,URI=\"DEFAULT=NO.vtt\"")
        val result = HlsAudioPreference.forcedSubtitles(lines, "en")
        assertEquals(1, result.count { it.contains("DEFAULT=YES") })
        assertTrue(result.last().contains("DEFAULT=YES,AUTOSELECT=YES"))
        assertTrue(result.last().contains("DEFAULT=NO.vtt"))
        assertTrue(result[1].contains("English SDH"))
    }
}
