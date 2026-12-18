package com.streamflixreborn.streamflix.kids

internal enum class KidContentTag(val caption: String, val allowedByDefault: Boolean = true) {
    EDUCATIONAL("Educational"),
    MUSICAL("Musicals"),
    DOCUMENTARY("Documentaries"),
    PRETEND_PLAY("Pretend-play and toy-play videos", false),
    KIDFLUENCER("Kidfluencers and family vlogs", false),
    UNBOXING("Unboxings and toy reviews", false),
    GAMEPLAY("Gameplay videos", false),
    CREATOR_STUDIO("Moonbug-style creator brands", false),
    MOCKBUSTER("Mockbusters and known B-movie filler", false),
    TOY_ADAPTATION("Toy-line adaptations", false)
}

internal enum class KidContentFormat(val caption: String) {
    ANIMATED_FEATURE("Animated feature"),
    ANIMATED_SERIES("Animated series"),
    LIVE_ACTION_FEATURE("Live-action feature"),
    LIVE_ACTION_SERIES("Live-action series"),
    SHORT("Short"),
    SPECIAL("Special"),
    MOVIE("Movie"),
    SERIES("Series")
}

internal data class KidContentFilters(
    val allowedRatings: Set<String> = ratingChoices.toSet(),
    val hiddenTags: Set<KidContentTag> = defaultHiddenTags,
    val allowApprovedUnrated: Boolean = true,
    val hiddenFormats: Set<KidContentFormat> = emptySet()
) {
    fun permits(ratings: List<String>, tags: Set<KidContentTag>, approvedUnrated: Boolean,
                metadataChecked: Boolean, format: KidContentFormat? = null): Boolean {
        if (format in hiddenFormats || tags.any { it in hiddenTags }) return false
        val known = KidPolicy.knownRatings(ratings)
        if (known.isNotEmpty()) return known.all { it in allowedRatings }
        // Existing unreviewed catalog cards may remain visible at the default ceiling.
        // Details always recheck ratings before allowing playback.
        val relevantRatings = when (format) {
            KidContentFormat.ANIMATED_FEATURE, KidContentFormat.LIVE_ACTION_FEATURE, KidContentFormat.MOVIE -> movieRatings
            KidContentFormat.ANIMATED_SERIES, KidContentFormat.LIVE_ACTION_SERIES, KidContentFormat.SERIES -> tvRatings
            else -> ratingChoices
        }
        return (approvedUnrated && allowApprovedUnrated) || (!metadataChecked && allowedRatings.containsAll(relevantRatings))
    }

    companion object {
        val movieRatings = listOf("G", "PG", "PG-13")
        val tvRatings = listOf("TV-Y", "TV-Y7", "TV-Y7-FV", "TV-G", "TV-PG", "TV-14")
        val ratingChoices = movieRatings + tvRatings
        val defaultHiddenTags = KidContentTag.entries.filterNot { it.allowedByDefault }.toSet()

        // Older installs only stored disallowed names among the original seven tags.
        fun restoreHiddenTags(saved: Set<String>?) = if (saved == null) defaultHiddenTags
            else KidContentTag.entries.filter { it.name in saved }.toSet()
    }
}
