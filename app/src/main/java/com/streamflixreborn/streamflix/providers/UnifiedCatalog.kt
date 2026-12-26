package com.streamflixreborn.streamflix.providers

import com.streamflixreborn.streamflix.adapters.AppAdapter
import com.streamflixreborn.streamflix.models.Category
import com.streamflixreborn.streamflix.models.Movie
import com.streamflixreborn.streamflix.models.TvShow

/** TMDb IDs are scoped by media type. Never collapse a show into a same-ID film. */
internal data class CanonicalTitle(val type: Type, val tmdbId: String) {
    enum class Type { MOVIE, SERIES }
}

internal fun AppAdapter.Item.canonicalTitle(): CanonicalTitle? = when (this) {
    is Movie -> CanonicalTitle(CanonicalTitle.Type.MOVIE, id)
    is TvShow -> CanonicalTitle(CanonicalTitle.Type.SERIES, id)
    else -> null
}

internal fun discoveryRows(feeds: List<Category>): List<Category> {
    val hero = feeds.asSequence().flatMap { it.list.asSequence() }
        .filter { it.canonicalTitle() != null }
        .distinctBy { it.canonicalTitle() }.take(5).toList()
    if (hero.isEmpty()) return emptyList()
    val result = mutableListOf(Category(Category.FEATURED, hero))
    val featured = hero.map { it.canonicalTitle() }.toSet()
    var previous = featured
    for (feed in feeds) {
        val cards = feed.list.distinctBy { it.canonicalTitle() }
            .filterNot { it.canonicalTitle() in previous || it.canonicalTitle() in featured }.take(20)
        if (cards.isEmpty()) continue
        result += Category(feed.name, cards)
        previous = cards.map { it.canonicalTitle() }.toSet()
    }
    return result
}
