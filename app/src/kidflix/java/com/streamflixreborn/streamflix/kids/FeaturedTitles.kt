package com.streamflixreborn.streamflix.kids

internal object FeaturedTitles {
    fun rank(items: List<KidTitle>, start: String, today: String, popularity: (KidTitle) -> Double): List<KidTitle> {
        val order = compareByDescending<KidTitle>(popularity).then(KidCatalog.newestFirst)
        val released = items.filter { it.releaseDate.length == 10 && it.releaseDate <= today && popularity(it) > 0 }
        val recent = released.filter { it.releaseDate >= start }.sortedWith(order).take(50)
        return if (recent.size >= 5) recent else recent + released.filter { it.releaseDate < start }
            .sortedWith(order).take(5 - recent.size)
    }

    // Within a shelf, newer releases keep an advantage even when its whole catalog is older.
    fun rankShelf(items: List<KidTitle>, today: String, popularity: (KidTitle) -> Double): List<KidTitle> {
        fun month(date: String) = date.take(4).toInt() * 12 + date.substring(5, 7).toInt()
        val released = items.filter { it.releaseDate.matches(isoDate) && it.releaseDate <= today && popularity(it) > 0 }
        val newest = released.maxOfOrNull { month(it.releaseDate) } ?: return emptyList()
        return released.sortedWith(compareByDescending<KidTitle> {
            val age = (newest - month(it.releaseDate)) / 24.0
            popularity(it) / (1.0 + age * age)
        }.then(KidCatalog.newestFirst))
    }

    private val isoDate = Regex("""\d{4}-\d{2}-\d{2}""")

    fun neighbors(items: List<KidTitle>, index: Int): List<KidTitle> =
        if (items.isEmpty()) emptyList() else (-1..1).map { items[(index + it + items.size) % items.size] }

    fun carousel(movies: List<KidTitle>, shows: List<KidTitle>) =
        movies.take(5).zip(shows.take(5)).flatMap { (movie, show) -> listOf(movie, show) }
}
