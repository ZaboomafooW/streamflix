package com.streamflixreborn.streamflix.kids

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KidContentFiltersTest {
    @Test fun ageAndTypeAreIndependent() {
        val unboxing = KidPolicy.tags("Toy Time", null, emptyList(), listOf("unboxing"))
        assertTrue(KidContentTag.UNBOXING in unboxing)
        val defaults = KidContentFilters()
        assertFalse(defaults.permits(listOf("TV-Y"), unboxing, false, true))
        assertTrue(defaults.copy(hiddenTags = defaults.hiddenTags - KidContentTag.UNBOXING)
            .permits(listOf("TV-Y"), unboxing, false, true))
        assertFalse(defaults.copy(allowedRatings = setOf("TV-Y"))
            .permits(listOf("TV-14"), emptySet(), false, true))
    }

    @Test fun legacyAgeMetadataDoesNotFailOpenWhenRestricted() {
        val defaults = KidContentFilters()
        assertFalse(defaults.permits(emptyList(), emptySet(), false, false))
        assertFalse(defaults.copy(allowedRatings = setOf("TV-Y")).permits(emptyList(), emptySet(), false, false))
        assertFalse(defaults.permits(emptyList(), emptySet(), false, true))
        assertTrue(defaults.permits(emptyList(), emptySet(), true, true))
        assertFalse(defaults.copy(allowApprovedUnrated = false).permits(emptyList(), emptySet(), true, true))
    }

    @Test fun approvedEducatorsAndTransformersDoNotGetMisclassified() {
        val keywords = listOf("kid influencer")
        assertTrue(KidContentTag.KIDFLUENCER in KidPolicy.tags("Unverified show", null, emptyList(), keywords))
        assertFalse(KidContentTag.KIDFLUENCER in KidPolicy.tags("Danny Go!", null, emptyList(), keywords, approvedCreator = true))
        assertFalse(KidContentTag.TOY_ADAPTATION in KidPolicy.tags("Beast Wars: Transformers", "Based on a toy line", emptyList()))
        assertTrue(KidPolicy.hardExcluded("Doc McStuffins"))
    }

    @Test fun supportedTitlesKeepFormatAndMultipleTags() {
        val sing = KidContentClassification.identify(true, 335797)
        val bluey = KidContentClassification.identify(false, 82728)
        assertTrue(sing.format == KidContentFormat.ANIMATED_FEATURE && KidContentTag.MUSICAL in sing.tags)
        assertTrue(bluey.format == KidContentFormat.ANIMATED_SERIES)
        assertFalse(KidContentTag.PRETEND_PLAY in KidPolicy.tags(
            "Bluey", "Bluey and Bingo love pretend play", emptyList(), producedAnimation = true))
        val docs = KidContentClassification.identify(true, 23, setOf(99), keywords = listOf("educational"))
        assertTrue(docs.tags.containsAll(setOf(KidContentTag.DOCUMENTARY, KidContentTag.EDUCATIONAL)))
        assertTrue(KidContentClassification.identify(true, 24, setOf(10402)).tags.isEmpty())
        assertTrue(KidContentClassification.identify(true, 25).format == KidContentFormat.MOVIE)
        assertTrue(KidContentTag.MUSICAL in KidContentClassification.identify(true, 109445).tags)
        assertTrue(KidContentTag.MUSICAL in KidContentClassification.identify(true, 593910).tags)
        assertFalse(KidContentTag.MUSICAL in KidContentClassification.identify(true, 150689).tags)
        assertTrue(KidContentTag.MOCKBUSTER in KidPolicy.tags("Unverified movie", null, emptyList(), listOf("b-movie")))
        assertFalse(KidContentTag.MOCKBUSTER in KidPolicy.tags("Unverified movie", "A low-budget independent film", emptyList()))
    }

    @Test fun newlySupportedTagsDefaultAllowedAndLegacyChoicesSurvive() {
        assertTrue(KidContentFilters().hiddenTags.contains(KidContentTag.KIDFLUENCER))
        assertFalse(KidContentFilters().hiddenTags.contains(KidContentTag.MUSICAL))
        val restored = KidContentFilters.restoreHiddenTags(setOf("GAMEPLAY", "DELETED_TAG"))
        assertTrue(restored == setOf(KidContentTag.GAMEPLAY))
    }

    @Test fun anyDisallowedTagOrFormatHidesTheTitle() {
        val sing = KidContentClassification.identify(true, 335797)
        assertTrue(KidContentFilters().permits(listOf("PG"), sing.tags, false, true, sing.format))
        assertFalse(KidContentFilters(hiddenTags = setOf(KidContentTag.MUSICAL))
            .permits(listOf("PG"), sing.tags, false, true, sing.format))
        assertFalse(KidContentFilters(hiddenFormats = setOf(KidContentFormat.ANIMATED_FEATURE))
            .permits(listOf("PG"), sing.tags, false, true, sing.format))
    }

    @Test fun contentTogglesNeverRaiseTheEligibilityCeiling() {
        assertFalse(KidPolicy.allowedRatings(listOf("PG", "R"), true))
        assertFalse(KidPolicy.allowedRatings(listOf("TV-MA"), false, pbs = true))
    }

    @Test fun tvCatalogDefaults() {
        val filters = KidContentFilters()
        for (rating in listOf("TV-14", "PG-13")) assertTrue(filters.permits(listOf(rating), emptySet(), false, true))
        for (rating in listOf("R", "TV-MA", "NR", "NC-17")) assertFalse(filters.permits(listOf(rating), emptySet(), false, true))
        for (keyword in listOf("anime", "unboxing", "toy play", "gaming videos", "kidfluencer")) {
            val tags = KidPolicy.tags("Example", null, emptyList(), listOf(keyword))
            assertFalse(keyword, filters.permits(listOf("TV-Y"), tags, false, true))
        }
        for (keyword in listOf("animation", "based on a toy line", "video game", "b movie")) {
            val tags = KidPolicy.tags("Example", null, emptyList(), listOf(keyword), producedAnimation = true)
            assertTrue(keyword, filters.permits(listOf("PG"), tags, false, true))
        }
        for (id in listOf(282238, 255552)) {
            val tags = KidPolicy.tags("Ms. Rachel", null, emptyList(), listOf("kids"), KidPolicy.approvedEducator(id))
            assertTrue(filters.permits(listOf("TV-Y"), tags, false, true))
        }
    }

    @Test fun coldStartUsesCheckedIdentitiesAndBothRachelSeries() {
        val snapshot = java.io.File("src/kidflix/assets/kidflix_tmdb.json").bufferedReader()
            .use(com.google.gson.JsonParser::parseReader).asJsonObject
        val defaults = KidContentFilters()
        for ((key, value) in snapshot.entrySet()) {
            val row = value.asJsonObject
            val movie = key.startsWith("movie/")
            assertTrue(key, row["id"].asInt == key.substringAfter('/').toInt())
            assertTrue(key, movie == row["shelf"].asString.endsWith("Movies"))
            val ratings = row["usRatings"].asJsonArray.map { it.asString }
            val approved = (!movie && KidPolicy.approvedEducator(row["id"].asInt)) ||
                row["channels"].asJsonArray.any { it.asString == "PBS KIDS" }
            assertTrue(key, KidPolicy.allowedRatings(ratings, movie, pbs = approved))
            val tags = row["contentTags"].asJsonArray.map { KidContentTag.valueOf(it.asString) }.toSet()
            if (KidContentTag.ANIME in tags) assertFalse(key, defaults.permits(ratings, tags, approved, true))
        }
        for (id in listOf(282238, 255552)) {
            val row = snapshot["tv/$id"].asJsonObject
            assertTrue(row["name"].asString.startsWith("Ms. Rachel"))
            assertTrue(row["usRatings"].asJsonArray.single().asString == "TV-Y")
            assertTrue(row["contentTags"].asJsonArray.none { !KidContentTag.valueOf(it.asString).allowedByDefault })
        }
    }
}
