package com.streamflixreborn.streamflix.kids

import org.junit.Assert.*
import org.junit.Test

class KidCatalogExpansionTest {
    @Test fun allowsFamilyBeyondExistingShelvesButNotByRatingAlone() {
        assertTrue(familyAudience(setOf(10751), false, false, 100, false))
        assertFalse(familyAudience(setOf(10751), false, false, 0, false))
        assertTrue(familyAudience(setOf(16), true, true, 200, false))
        assertFalse(familyAudience(setOf(16), true, false, 200, false))
        assertFalse(familyAudience(setOf(16, 27), true, true, 200, false))
    }

    @Test fun rejectsWrongYearsAndAmbiguousSeedMatches() {
        val seed = CatalogSeed(false, "Fox Kids", 1999, listOf("Beast Machines: Transformers", "Beast Machines"))
        assertEquals(1, seed.match(listOf(CatalogHit(1, "Beast Machines", "1999-09-18"))))
        assertNull(seed.match(listOf(CatalogHit(2, "Beast Machines", "2020-01-01"))))
        assertNull(seed.match(listOf(CatalogHit(1, "Beast Machines", "1999-09-18"),
            CatalogHit(2, "Beast Machines: Transformers", "1999-09-18"))))
    }

    @Test fun preservesRatingAndFormatExclusionsWithoutBlockingProducedToyFranchises() {
        assertFalse(KidPolicy.allowedRatings(listOf("TV-MA"), false))
        assertFalse(KidPolicy.allowedRatings(listOf("R"), true))
        assertFalse(KidPolicy.allowedRatings(listOf("Unrated"), false))
        assertTrue(KidPolicy.allowedRatings(listOf("TV-14"), false))
        assertTrue(KidPolicy.allowedRatings(listOf("PG-13"), true))
        assertFalse(KidPolicy.excluded("Transformers: Beast Machines", "An animated series based on a toy line.", emptyList()))
        assertTrue(KidPolicy.excluded("Toy Playhouse", "Pretend play and unboxing videos", emptyList()))
        assertTrue(KidPolicy.excluded("Doc McStuffins", null, emptyList()))
    }
}
