package com.streamflixreborn.streamflix.providers

internal fun ridoTitleKey(title: String) = title.lowercase().filter(Char::isLetterOrDigit)

// Conflicting metadata disqualifies a match even if another field agrees.
internal fun matchesRidoPlayback(
    title: String, year: String?, imdb: String?, tmdb: Int?,
    candidateTitle: String, candidateYear: String?, candidateImdb: String?, candidateTmdb: Int?,
): Boolean {
    if (ridoTitleKey(title).isEmpty() || ridoTitleKey(title) != ridoTitleKey(candidateTitle)) return false
    if (year != null && candidateYear != null && year != candidateYear) return false
    val imdbPair = !imdb.isNullOrBlank() && !candidateImdb.isNullOrBlank()
    if (imdbPair && !imdb.equals(candidateImdb, ignoreCase = true)) return false
    val tmdbPair = tmdb != null && candidateTmdb != null
    if (tmdbPair && tmdb != candidateTmdb) return false
    return imdbPair || tmdbPair || (year != null && year == candidateYear)
}
