package com.streamflixreborn.streamflix.kids

internal object FeaturedTitles {
    fun rank(items: List<KidTitle>, start: String, today: String, popularity: (KidTitle) -> Double): List<KidTitle> {
        // Rank within successive two-year groups so a classic cannot displace recent releases.
        fun group(date: String): Int {
            if (!isoDate.matches(date)) return Int.MAX_VALUE
            if (date >= start) return 0
            val years = start.take(4).toInt() - date.take(4).toInt()
            return 1 + (years - if (date.drop(4) >= start.drop(4)) 1 else 0) / 2
        }
        data class Ranked(val title: KidTitle, val bucket: Int, val score: Double)
        return items.mapNotNull { title ->
            val bucket = group(title.releaseDate)
            if (bucket != Int.MAX_VALUE && title.releaseDate > today) null
            else Ranked(title, bucket, popularity(title))
        }.sortedWith(compareBy<Ranked> { it.bucket }.thenByDescending { it.score }
            .thenComparator { a, b -> KidCatalog.newestFirst.compare(a.title, b.title) }).map { it.title }
    }

    fun rankShelf(items: List<KidTitle>, today: String, popularity: (KidTitle) -> Double): List<KidTitle> {
        val newest = items.map { it.releaseDate }.filter { isoDate.matches(it) && it <= today }.maxOrNull() ?: today
        return rank(items, (newest.take(4).toInt() - 2).toString() + newest.drop(4), today, popularity)
    }

    const val ROW_SIZE = 20
    fun showMore(size: Int) = size >= ROW_SIZE

    private val isoDate = Regex("""\d{4}-\d{2}-\d{2}""")

    fun neighbors(items: List<KidTitle>, index: Int): List<KidTitle> =
        if (items.isEmpty()) emptyList() else (-1..1).map { items[(index + it + items.size) % items.size] }

    fun carousel(movies: List<KidTitle>, shows: List<KidTitle>) =
        movies.take(10).zip(shows.take(10)).flatMap { (movie, show) -> listOf(movie, show) }
}
