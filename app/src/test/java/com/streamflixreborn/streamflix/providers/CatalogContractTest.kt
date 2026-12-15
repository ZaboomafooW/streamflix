package com.streamflixreborn.streamflix.providers

import com.streamflixreborn.streamflix.models.Video
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.streamflixreborn.streamflix.utils.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CatalogContractTest {
    @Test fun specialsAndCorruptSeasons() {
        val row = """{"season_number":0,"episode_number":1,"id":7}"""
        fun season(rows: String) = Gson().fromJson(
            """{"season_number":0,"episodes":[$rows]}""", TMDb3.Season.Detail::class.java)
        assertEquals(7, season(row).checkedSeason(0).episodes!!.single().id)
        for (bad in listOf(season("$row,$row"), season(row.replace(":0", ":2")), season("{}"))) {
            assertThrows(JsonParseException::class.java) { bad.checkedSeason(0) }
        }
        assertThrows(JsonParseException::class.java) { season(row).checkedSeason(2) }
    }

    @Test fun noMissingKeySent() {
        assertEquals("fixture", configuredKey(" null ", " fixture "))
        assertThrows(MissingApiConfiguration::class.java) { configuredKey(" ", "null") }
    }

    @Test fun archiveRequiresOnePublicReleaseWithExactEpisodeTitle() {
        val type = Video.Type.Episode("11", 1, "Pilot", null, null,
            Video.Type.Episode.TvShow("7", "Example", null, null, "2018", null),
            Video.Type.Episode.Season(1, null))
        val name = "Example S01E01 - Pilot.mp4"
        val record = com.google.gson.JsonParser.parseString("""
            {"metadata":{"identifier":"test","title":"Example","date":"2018","mediatype":"movies",
             "licenseurl":"https://creativecommons.org/publicdomain/zero/1.0/"},
             "files":[{"name":"Example S01E01 - Pilot.mp4"}]}
        """).asJsonObject
        fun match() = LinkedArchive.matchingFile(record, "test", type)
        assertEquals(name, match())
        val files = record.getAsJsonArray("files")
        val row = files[0].asJsonObject
        for (bad in listOf("Other S01E01 - Pilot", "Example S01E01 - Finale",
            "Example S01E01+02 - Pilot", "Example S01E02 - Pilot", "../Example S01E01 - Pilot")) {
            row.addProperty("name", "$bad.mp4")
            assertNull(match())
        }
        row.addProperty("name", name)
        row.addProperty("private", true)
        assertNull(match())
        row.remove("private")
        files.add(row.deepCopy())
        assertNull(match())
        files.remove(1)
        record.getAsJsonObject("metadata").addProperty("access-restricted-item", "true")
        assertNull(match())
    }

    @Test fun archiveRejectsConflictingCodes() {
        assertTrue(LinkedArchive.exactEpisode("Title S00E01", 0, 1))
        for (stem in listOf("S01E01", "S00E01E02", "S00E01-S00E02", "S00E01-02")) {
            assertFalse(LinkedArchive.exactEpisode(stem, 0, 1))
        }
    }

    @Test fun ridomoviesCooldownAndCancellation() = runBlocking {
        assertEquals(2L, retrySeconds("Thu, 01 Jan 1970 00:00:03 GMT", 1500))
        assertEquals(42L, retrySeconds("42"))
        assertNull(retrySeconds("unknown"))
        for (e in listOf(CancellationException(), ProviderRateLimit("fixture"))) {
            assertSame(e, runCatching { optionalMetadata<Unit> { throw e } }.exceptionOrNull())
        }
    }
}
