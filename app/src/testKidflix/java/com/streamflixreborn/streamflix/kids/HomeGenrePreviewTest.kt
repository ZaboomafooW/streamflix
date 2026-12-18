package com.streamflixreborn.streamflix.kids

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeGenrePreviewTest {
    @Test fun overlappingGenresLeadWithDifferentTitlesWhenPossible() {
        val defaultRanking = (1..12).toList()
        val rankedRows = linkedMapOf(
            "Adventure" to defaultRanking,
            "Comedy" to defaultRanking,
            "Fantasy" to defaultRanking
        )
        val previews = HomeGenrePreview.diversify(rankedRows) { it }

        assertEquals(listOf(1, 2, 3, 4), previews.getValue("Adventure").take(4))
        assertEquals(listOf(5, 6, 7, 8), previews.getValue("Comedy").take(4))
        assertEquals(listOf(9, 10, 11, 12), previews.getValue("Fantasy").take(4))
        for ((row, original) in rankedRows) {
            assertEquals(original, rankedRows.getValue(row))
            assertEquals(original, previews.getValue(row).sorted())
        }
        assertEquals(listOf(1, 2, 3, 4), previews.getValue("Fantasy").drop(4).take(4))
    }

    @Test fun sparseGenresKeepAllTitlesAndUseFreshOnesFirst() {
        val rankedRows = linkedMapOf(
            "Adventure" to listOf(1, 2, 3, 4),
            "Comedy" to listOf(1, 2, 5),
            "Fantasy" to listOf(1, 2),
            "Mysteries" to emptyList()
        )
        val previews = HomeGenrePreview.diversify(rankedRows) { it }

        assertEquals(listOf(5, 1, 2), previews.getValue("Comedy"))
        assertEquals(listOf(1, 2), previews.getValue("Fantasy"))
        assertEquals(emptyList<Int>(), previews.getValue("Mysteries"))
    }
}
