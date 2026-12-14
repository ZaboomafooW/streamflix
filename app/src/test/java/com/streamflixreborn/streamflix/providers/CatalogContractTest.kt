package com.streamflixreborn.streamflix.providers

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
