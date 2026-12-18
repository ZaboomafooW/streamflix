package com.streamflixreborn.streamflix.kids

internal object HomeGenrePreview {
    // The TV shelf shows three full cards and a peek at a fourth.
    private const val LEADING_CARDS = 4

    fun <T, K> diversify(rankedRows: Map<String, List<T>>, key: (T) -> K): Map<String, List<T>> {
        val seen = mutableSetOf<K>()
        return rankedRows.mapValues { (_, ranked) ->
            val fresh = ranked.asSequence().filter { key(it) !in seen }.take(LEADING_CARDS).toList()
            val promoted = fresh.mapTo(mutableSetOf(), key)
            val ordered = fresh + ranked.filterNot { key(it) in promoted }
            ordered.take(LEADING_CARDS).mapTo(seen, key)
            ordered
        }
    }
}
