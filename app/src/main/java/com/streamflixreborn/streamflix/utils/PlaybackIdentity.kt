package com.streamflixreborn.streamflix.utils

/** Only a number explicitly present in a source label is identity evidence. */
internal fun explicitSourceNumber(label: String, kind: String): Int? {
    val pattern = when (kind) {
        "season" -> Regex("""(?i)^season\s+([0-9]+)\s*$""")
        "episode" -> Regex("""(?i)^episode\s+([0-9]+)(?:\s*:\s*.*)?\s*$""")
        else -> return null
    }
    return pattern.matchEntire(label.trim())?.groupValues?.get(1)?.toIntOrNull()
}

internal fun matchesWorkIdentity(title: String, year: Int?, imdb: String?, candidate: String,
                                 date: Int?, external: String?): Boolean {
    fun normalized(value: String) = value.lowercase().filter(Char::isLetterOrDigit)
    if (year != null && date != null && year != date) return false
    if (!imdb.isNullOrBlank() && !external.isNullOrBlank()) {
        val valid = Regex("tt[0-9]+")
        return valid.matches(imdb) && valid.matches(external) && imdb == external
    }
    return year != null && year == date && normalized(title).isNotEmpty() && normalized(title) == normalized(candidate)
}
