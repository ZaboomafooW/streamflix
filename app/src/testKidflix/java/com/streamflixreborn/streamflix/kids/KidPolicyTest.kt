package com.streamflixreborn.streamflix.kids

import com.streamflixreborn.streamflix.utils.TMDb3
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KidPolicyTest {
    @Test fun curatedExclusionsAndSeriesIdentity() {
        for (name in listOf("Go Jetters", "The Stinky & Dirty Show", "The Stinky and Dirty Show",
            "Rabbids Invasion", "Doc McStuffins", "Cats & Dogs: The Revenge of Kitty Galore",
            "Horrible Histories", "Tumble Leaf")) assertTrue(name, KidPolicy.excluded(name,null,emptyList()))
        assertFalse(KidPolicy.excluded("Cats & Dogs",null,emptyList()))
        assertFalse(KidPolicy.excluded("Sonic Boom",null,emptyList()))
        assertTrue(KidPolicy.approvedEducator(258124))
    }

    @Test fun rejectedShowsStayHiddenEvenWhenTheirRatingIsAllowed() {
        for (name in listOf("Doozie’s Doghouse", "Creeped Out", "Random! Cartoons", "Wolfblood",
            "Sofia the First: Royal Magic", "Sheriff Callie's Wild West", "Cuquín")) {
            assertTrue(name, KidPolicy.excluded(name, null, emptyList()))
        }
        assertTrue(KidPolicy.excluded("New series", "Woof-tastic unboxings and imaginative play", emptyList()))
        assertFalse(KidPolicy.excluded("KPop Demon Hunters PLAYlist", null, emptyList()))
        assertFalse(KidPolicy.excluded("Sofia the First", null, emptyList()))
    }

    @Test fun excludeFranchisesAndExplicitToyLineAdaptations() {
        for (name in listOf("Bea’s Block", "Abby Hatcher", "Doug Unplugs", "My Little Pony: Pony Life",
            "Equestria Girls", "Holly Hobbie", "Butterbean’s Café", "Littlest Pet Shop: A World of Our Own")) {
            assertTrue(name, KidPolicy.excluded(name, "", emptyList()))
        }
        assertFalse(KidPolicy.excluded("New series", "Based on a fashion doll line.", emptyList()))
        assertFalse(KidPolicy.excluded("Numberblocks", "A preschool series about numbers.", emptyList()))
    }

    @Test fun educatorApprovalUsesSeriesIdentity() {
        assertTrue(KidPolicy.approvedEducator(282238))
        assertTrue(KidPolicy.approvedEducator(255552))
        assertFalse(KidPolicy.approvedEducator(282239))
        assertFalse(KidPolicy.excluded("Unknown", "mockbuster", emptyList()))
    }

    @Test fun upperLimitsApplyToEveryKnownRating() {
        assertTrue(KidPolicy.allowedRatings(listOf("PG-13"), movie = true))
        assertTrue(KidPolicy.allowedRatings(listOf("TV-14"), movie = false))
        assertFalse(KidPolicy.allowedRatings(listOf("PG", "R"), movie = true))
        assertFalse(KidPolicy.allowedRatings(listOf("TV-MA"), movie = false, pbs = true))
        assertFalse(KidPolicy.allowedRatings(listOf("TV-14"), movie = true))
    }

    @Test fun unratedRequiresExplicitApproval() {
        assertFalse(KidPolicy.allowedRatings(listOf("NR"), movie = false))
        assertTrue(KidPolicy.allowedRatings(listOf("NR"), movie = false, pbs = true))
        assertTrue(KidPolicy.allowedRatings(emptyList(), movie = false, favorite = true))
    }

    @Test fun producerAndFormatExclusionsApplyRegardlessOfDistribution() {
        assertTrue(KidPolicy.excluded("CoComelon Lane", "", emptyList()))
        assertTrue(KidPolicy.excluded("New show", "", listOf(TMDb3.Company(142470))))
        assertTrue(KidPolicy.excluded("Mystery box", "Kids unboxing toys", emptyList()))
        assertFalse(KidPolicy.excluded("Sonic Prime", "An animated adventure based on a video game.", emptyList()))
        assertFalse(KidPolicy.excluded("Toy Story", "", emptyList()))
    }
}
