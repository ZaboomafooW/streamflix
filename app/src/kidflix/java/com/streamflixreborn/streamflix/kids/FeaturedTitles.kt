package com.streamflixreborn.streamflix.kids

internal object FeaturedTitles {
    fun rank(items: List<KidTitle>, start: String, today: String, popularity: (KidTitle) -> Double): List<KidTitle> {
        val order = compareByDescending<KidTitle>(popularity).then(KidCatalog.newestFirst)
        val released = items.filter { it.releaseDate.length == 10 && it.releaseDate <= today && popularity(it) > 0 }
        val recent = released.filter { it.releaseDate >= start }.sortedWith(order).take(50)
        return if (recent.size >= 5) recent else recent + released.filter { it.releaseDate < start }
            .sortedWith(order).take(5 - recent.size)
    }

    fun neighbors(items: List<KidTitle>, index: Int): List<KidTitle> =
        if (items.isEmpty()) emptyList() else (-1..1).map { items[(index + it + items.size) % items.size] }

    fun carousel(movies: List<KidTitle>, shows: List<KidTitle>) =
        movies.take(5).zip(shows.take(5)).flatMap { (movie, show) -> listOf(movie, show) }
}
