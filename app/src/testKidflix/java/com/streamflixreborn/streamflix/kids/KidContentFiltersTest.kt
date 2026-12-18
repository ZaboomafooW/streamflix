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
        assertTrue(defaults.permits(emptyList(), emptySet(), false, false))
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
}
