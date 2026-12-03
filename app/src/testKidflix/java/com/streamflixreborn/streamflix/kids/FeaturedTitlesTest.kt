package com.streamflixreborn.streamflix.kids

import org.junit.Assert.assertEquals
import org.junit.Test

class FeaturedTitlesTest {
    @Test fun pageRankingsKeepTheirSlotsWithOverlappingMovieAndShowIds() {
        fun page(movie: Boolean) = FeaturedTitles.rank((1..10).map {
            KidTitle(it, "Title $it", null, Shelf("Test", movie, "", emptySet()),
                if (movie || it < 3) "2025-01-01" else "2020-01-01")
        }, "2024-12-03", "2026-12-03") { it.id.toDouble() }
        val movies = page(true)
        val shows = page(false)
        val cards = FeaturedTitles.carousel(movies, shows)
        assertEquals(listOf("movie/10", "tv/2", "movie/9", "tv/1", "movie/8", "tv/10",
            "movie/7", "tv/9", "movie/6", "tv/8"), cards.map { it.key })
        assertEquals(movies.take(5), cards.filter { it.shelf.movie })
        assertEquals(shows.take(5), cards.filterNot { it.shelf.movie })
    }

    @Test fun bundledCardsHaveDistinctArtworkAndMatchTheFirstFiveOfBothPages() {
        val assets = java.io.File("src/kidflix/assets")
        fun json(name: String) = assets.resolve(name).bufferedReader().use(com.google.gson.JsonParser::parseReader)
        val catalog = json("kidflix_catalog.json").asJsonArray
        val metadata = json("kidflix_browse.json").asJsonObject
        val artwork = json("kidflix_title_art.json").asJsonObject
        val titles = catalog.map { record ->
            val row = record.asJsonObject
            KidTitle(row["id"].asInt, row["name"].asString, null,
                KidCatalog.shelves.single { it.label == row["shelf"].asString },
                row["releaseDate"]?.asString.orEmpty())
        }.distinctBy { it.key }.filter {
            artwork.has(it.key) && !KidPolicy.excluded(it.name, null, emptyList())
        }
        val start = System.nanoTime()
        repeat(100) {
            fun ranked(movie: Boolean) = FeaturedTitles.rank(titles.filter { it.shelf.movie == movie },
                "2024-12-03", "2026-12-03") { metadata[it.key]?.asJsonObject?.get("popularity")?.asDouble ?: 0.0 }
            val movies = ranked(true)
            val shows = ranked(false)
            val cards = FeaturedTitles.carousel(movies, shows)
            assertEquals(10, cards.map { artwork[it.key].asString }.distinct().size)
            for (i in 0 until 5) {
                assertEquals(movies[i].key, cards[2 * i].key)
                assertEquals(shows[i].key, cards[2 * i + 1].key)
            }
        }
        println("Ranked both Featured pages and verified ten hero cards 100 times in ${(System.nanoTime() - start) / 1_000_000} ms")
    }
}
