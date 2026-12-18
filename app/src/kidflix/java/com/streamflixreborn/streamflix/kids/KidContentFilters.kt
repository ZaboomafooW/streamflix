package com.streamflixreborn.streamflix.kids

internal enum class KidContentTag(val caption: String) {
    PRETEND_PLAY("Pretend-play and toy-play videos"),
    KIDFLUENCER("Kidfluencers and family vlogs"),
    UNBOXING("Unboxings and toy reviews"),
    GAMEPLAY("Gameplay videos"),
    CREATOR_STUDIO("Moonbug-style creator brands"),
    MOCKBUSTER("Known mockbusters and their studios"),
    TOY_ADAPTATION("Toy-line adaptations")
}

internal data class KidContentFilters(
    val allowedRatings: Set<String> = ratingChoices.toSet(),
    val hiddenTags: Set<KidContentTag> = KidContentTag.entries.toSet(),
    val allowApprovedUnrated: Boolean = true
) {
    fun permits(ratings: List<String>, tags: Set<KidContentTag>, approvedUnrated: Boolean,
                metadataChecked: Boolean): Boolean {
        if (tags.any { it in hiddenTags }) return false
        val known = KidPolicy.knownRatings(ratings)
        if (known.isNotEmpty()) return known.all { it in allowedRatings }
        // Existing unreviewed catalog cards may remain visible at the default ceiling.
        // Details always recheck ratings before allowing playback.
        return (approvedUnrated && allowApprovedUnrated) || (!metadataChecked && allowedRatings.containsAll(ratingChoices))
    }

    companion object {
        val ratingChoices = listOf("G", "PG", "PG-13", "TV-Y", "TV-Y7", "TV-Y7-FV", "TV-G", "TV-PG", "TV-14")
    }
}
