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

    @Test fun contentTogglesNeverRaiseTheEligibilityCeiling() {
        assertFalse(KidPolicy.allowedRatings(listOf("PG", "R"), true))
        assertFalse(KidPolicy.allowedRatings(listOf("TV-MA"), false, pbs = true))
    }
}
