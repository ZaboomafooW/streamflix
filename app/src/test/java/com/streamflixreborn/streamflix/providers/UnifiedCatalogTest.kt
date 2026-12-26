package com.streamflixreborn.streamflix.providers

import com.streamflixreborn.streamflix.models.Category
import com.streamflixreborn.streamflix.models.Movie
import com.streamflixreborn.streamflix.models.TvShow
import org.junit.Assert.*
import org.junit.Test

class UnifiedCatalogTest {
    @Test fun mediaTypesHaveSeparateIdentities() {
        val movie = Movie(id = "1", title = "Original")
        val duplicate = Movie(id = "1", title = "Localized")
        val series = TvShow(id = "1", title = "Original")
        val remake = Movie(id = "2", title = "Original")
        val result = discoveryRows(listOf(Category("hits", listOf(movie, duplicate, series, remake))))
        assertEquals(Category.FEATURED, result.single().name)
        assertEquals(listOf(movie, series, remake), result.single().list)
    }

    @Test fun adjacentRowsDoNotRepeatCards() {
        val movies = (1..40).map { Movie(id = it.toString(), title = "Movie $it") }
        val rows = discoveryRows(listOf(Category("top", movies.take(20)), Category("recent", movies.drop(16))))
        assertEquals(listOf(5,15,20), rows.map { it.list.size })
        assertEquals(40, rows.flatMap { it.list }.distinctBy { it.canonicalTitle() }.size)
    }

    @Test fun noEmptyHero() {
        assertTrue(discoveryRows(listOf(Category("empty", emptyList()))).isEmpty())
    }
}
