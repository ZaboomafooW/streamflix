package com.streamflixreborn.streamflix.kids

import java.util.Locale

internal data class KidContentClassification(
    val format: KidContentFormat,
    val tags: Set<KidContentTag>
) {
    companion object {
        // Exact TMDb identities so common library titles filter correctly before metadata backfill.
        private val animatedMusicals = setOf(335797, 438695, 277834, 109445, 568124, 8587, 10674, 1241982,
            10144, 10198, 10020, 812, 11224, 330457, 38757, 11970, 420818)
        private val liveActionMusicals = setOf(433, 593910, 15121, 321612, 400650, 420817)

        fun identify(movie: Boolean, id: Int, genres: Set<Int> = emptySet(),
                     browseGenres: List<String> = emptyList(), keywords: List<String> = emptyList()): KidContentClassification {
            val words = keywords.map { it.trim().lowercase(Locale.ROOT) }.toSet()
            val format = when {
                movie && id in animatedMusicals -> KidContentFormat.ANIMATED_FEATURE
                movie && id in liveActionMusicals -> KidContentFormat.LIVE_ACTION_FEATURE
                !movie && id == 82728 -> KidContentFormat.ANIMATED_SERIES // Bluey
                !movie && id == 258124 -> KidContentFormat.LIVE_ACTION_SERIES // Danny Go!
                words.any { it == "tv special" || it == "christmas special" || it == "television special" } -> KidContentFormat.SPECIAL
                movie && words.any { it == "short film" || it == "animated short" } -> KidContentFormat.SHORT
                16 in genres && movie -> KidContentFormat.ANIMATED_FEATURE
                16 in genres -> KidContentFormat.ANIMATED_SERIES
                "live action" in words || "live-action" in words -> if (movie) KidContentFormat.LIVE_ACTION_FEATURE else KidContentFormat.LIVE_ACTION_SERIES
                movie -> KidContentFormat.MOVIE
                else -> KidContentFormat.SERIES
            }
            val tags = buildSet {
                if (movie && (id in animatedMusicals || id in liveActionMusicals) || words.any { it in setOf("musical", "animated musical", "jukebox musical") }) add(KidContentTag.MUSICAL)
                if (99 in genres || "documentary" in words) add(KidContentTag.DOCUMENTARY)
                if (words.any { it in setOf("educational", "educational television", "science education", "mathematics") } ||
                    "Science & Learning" in browseGenres || !movie && KidPolicy.approvedEducator(id)) add(KidContentTag.EDUCATIONAL)
            }
            return KidContentClassification(format, tags)
        }
    }
}
