package com.streamflixreborn.streamflix.kids

/** Shared preview ranking for editorial Home rows, not the full collections. */
internal class HomeGenrePreview<T, K>(private val key: (T) -> K) {
    private val seen = mutableSetOf<K>()
    private val memberships = mutableListOf<Set<K>>()
    private var previous = emptySet<K>()
    private var leads = mutableSetOf<K>()

    // The TV shelf shows three full cards and a peek at a fourth.
    private companion object {
        const val LEADING_CARDS = 4
    }

    /** Reserve the fixed row's lead before ranking earlier shelves, without changing it. */
    fun reserve(ranked: List<T>) {
        ranked.take(LEADING_CARDS).mapTo(seen, key)
        ranked.firstOrNull()?.let { leads.add(key(it)) }
    }

    fun fixed(ranked: List<T>): List<T> = ranked.also {
        remember(ranked, ranked.mapTo(mutableSetOf(), key))
    }

    fun preview(ranked: List<T>, optional: Boolean = false): List<T>? {
        if (ranked.isEmpty()) return null
        val membership = ranked.mapTo(mutableSetOf(), key)
        val fresh = ranked.count { key(it) !in seen }
        if (optional && memberships.any { earlier ->
            val overlap = membership.count { it in earlier }
            // Hide rows that would repeat another collection without delivering a distinct preview.
            val nearlyIdentical = overlap.toLong() * 5 >= (membership.size.toLong() + earlier.size - overlap) * 4
            nearlyIdentical && (membership.size - overlap < 2 || fresh < 2)
        }) return null

        val head = mutableListOf<T>()
        val picked = mutableSetOf<K>()
        fun pick(eligible: (K) -> Boolean, limit: Int = LEADING_CARDS) {
            for (title in ranked) {
                if (head.size >= limit) break
                val id = key(title)
                if (eligible(id) && picked.add(id)) head.add(title)
            }
        }
        pick({ it !in leads && it !in seen }, 1)
        pick({ it !in leads && it !in previous }, 1)
        pick({ it !in leads }, 1)
        pick({ it !in seen })
        pick({ it !in previous })
        pick({ true })
        return (head + ranked.filterNot { key(it) in picked }).also { remember(it, membership) }
    }

    private fun remember(ordered: List<T>, membership: Set<K>) {
        if (membership.isEmpty()) return
        previous = ordered.take(LEADING_CARDS).mapTo(mutableSetOf(), key)
        seen.addAll(previous)
        ordered.firstOrNull()?.let { leads.add(key(it)) }
        memberships.add(membership)
    }
}
