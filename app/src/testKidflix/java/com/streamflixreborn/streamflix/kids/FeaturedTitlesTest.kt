package com.streamflixreborn.streamflix.kids

import org.junit.Assert.assertEquals
import org.junit.Test

class FeaturedTitlesTest {
    @Test fun brandRowsStayInChannelsExceptPbs() {
        assertEquals(listOf("PBS KIDS Shows", "PBS KIDS Movies"), KidCatalog.homeShelves.map { it.label })
        assertEquals(true, KidCatalog.shelves.any { it.brand == "Cartoon Network" })
    }

    @Test fun rankingReadsEachScoreOnceAndPreservesShelfOrder() {
        val titles = (1..100).map { KidTitle(it, "Test", null, KidCatalog.shelves.first(), "2026-01-01") }
        var calls = 0
        val ranked = FeaturedTitles.rank(titles, "2024-12-01", "2026-12-01") { calls++; it.id.toDouble() }
        assertEquals(100, calls)
        assertEquals(titles.reversed(), ranked)
    }

    @Test fun moreBeginsAtTwenty() {
        assertEquals(listOf(false, false, true, true), listOf(0,19,20,21).map(FeaturedTitles::showMore))
    }

    @Test fun oldHitsCannotCrowdOutRecentTitlesWithMissingScores() {
        val items = listOf("1991-01-01","2025-01-02","2026-11-11","2027-01-01","2023-01-01")
            .mapIndexed { id, date -> KidTitle(id, "Test", null, Shelf("Test", true, "", emptySet()), date) }
        assertEquals(listOf(1,2,4,0), FeaturedTitles.rank(items, "2024-12-14","2026-12-14") {
            listOf(9999.0,20.0,0.0,999.0,1.0)[it.id]
        }.map { it.id })
    }

    @Test fun educationalShelvesBalanceAgeAndInterestWhenEveryReleaseIsOlder() {
        fun title(id: Int, date: String) = KidTitle(id, "Title $id", null, Shelf("Test", false, "", emptySet()), date)
        val newest = title(1, "2022-11-01")
        val popular = title(2, "2021-11-01")
        val classic = title(3, "1999-01-01")
        val upcoming = title(4, "2030-01-01")
        val scores = mapOf(1 to 5.0, 2 to 12.0, 3 to 40.0, 4 to 100.0)
        assertEquals(listOf(popular, newest, classic), FeaturedTitles.rankShelf(
            listOf(classic, upcoming, newest, popular), "2026-12-04") { scores.getValue(it.id) })
    }

    @Test fun carouselWrapsBothPreviewsAndKeepsTheSelectedTitleInTheMiddle() {
        val items = (1..10).map { KidTitle(it, "Title $it", null, Shelf("Test", it % 2 == 1, "", emptySet()), "2025-01-01") }
        for (index in items.indices) {
            val visible = FeaturedTitles.neighbors(items, index)
            assertEquals(items[index], visible[1])
            assertEquals(items[(index + 9) % 10], visible.first())
            assertEquals(items[(index + 1) % 10], visible.last())
        }
        assertEquals(emptyList<KidTitle>(), FeaturedTitles.neighbors(emptyList(), 0))
        assertEquals(List(3) { items.first() }, FeaturedTitles.neighbors(items.take(1), 0))
    }

    @Test fun pageRankingsKeepTheirSlotsWithOverlappingMovieAndShowIds() {
        fun page(movie: Boolean) = FeaturedTitles.rank((1..10).map {
            KidTitle(it, "Title $it", null, Shelf("Test", movie, "", emptySet()),
                if (movie || it < 3) "2025-01-01" else "2020-01-01")
        }, "2024-12-03", "2026-12-03") { it.id.toDouble() }
        val movies = page(true)
        val shows = page(false)
        val cards = FeaturedTitles.carousel(movies, shows)
        assertEquals(listOf("movie/10", "tv/2", "movie/9", "tv/1", "movie/8", "tv/10",
            "movie/7", "tv/9", "movie/6", "tv/8", "movie/5", "tv/7", "movie/4", "tv/6",
            "movie/3", "tv/5", "movie/2", "tv/4", "movie/1", "tv/3"), cards.map { it.key })
        assertEquals(movies.take(10), cards.filter { it.shelf.movie })
        assertEquals(shows.take(10), cards.filterNot { it.shelf.movie })
    }

    @Test fun bundledCardsHaveDistinctArtworkAndMatchTheFirstTenOfBothPages() {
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
            assertEquals(20, cards.map { artwork[it.key].asString }.distinct().size)
            for (i in 0 until 10) {
                assertEquals(movies[i].key, cards[2 * i].key)
                assertEquals(shows[i].key, cards[2 * i + 1].key)
            }
        }
        println("Ranked both Featured pages and verified twenty hero cards 100 times in ${(System.nanoTime() - start) / 1_000_000} ms")
    }
    @Test fun bundledHomeShowsDifferentLeadCardsWithoutChangingNewestOrder() {
        val assets = java.io.File("src/kidflix/assets")
        fun json(name: String) = assets.resolve(name).bufferedReader().use(com.google.gson.JsonParser::parseReader)
        val metadata = json("kidflix_browse.json").asJsonObject
        val titles = json("kidflix_catalog.json").asJsonArray.map { record ->
            val row = record.asJsonObject
            KidTitle(row["id"].asInt, row["name"].asString, null,
                KidCatalog.shelves.single { it.label == row["shelf"].asString },
                row["releaseDate"]?.asString.orEmpty(),
                row["genres"]?.asJsonArray?.map { it.asString }.orEmpty())
        }.distinctBy(KidTitle::key).filterNot { KidPolicy.excluded(it.name, null, emptyList()) }
        val ranked = FeaturedTitles.rank(titles, "2024-12-18", "2026-12-18") {
            metadata[it.key]?.asJsonObject?.get("popularity")?.asDouble ?: 0.0
        }
        val recent = ranked.sortedWith(KidCatalog.newestFirst)
        val previews = HomeGenrePreview(KidTitle::key).apply { reserve(recent) }
        previews.preview(ranked.filter { "Science & Learning" in it.genres })
        KidCatalog.homeShelves.forEach { shelf -> previews.preview(ranked.filter { it.belongsTo(shelf) }) }
        assertEquals(recent, previews.fixed(recent))
        previews.preview(KidCatalog.curatedPicks(ranked))
        val targets = setOf("Adventure", "Comedy", "Fantasy")
        val leadKeys = KidCatalog.homeGenres.mapNotNull { genre ->
            if (genre == "Science & Learning") return@mapNotNull null
            val full = ranked.filter { genre in it.genres }
            val preview = previews.preview(full, optional = true)
            if (genre !in targets) return@mapNotNull null
            requireNotNull(preview)
            assertEquals(full.map(KidTitle::key).toSet(), preview.map(KidTitle::key).toSet())
            preview.first().key
        }
        assertEquals(targets.size, leadKeys.distinct().size)
        assertEquals(emptySet<String>(), leadKeys.toSet().intersect(recent.take(4).map(KidTitle::key).toSet()))
    }
}
