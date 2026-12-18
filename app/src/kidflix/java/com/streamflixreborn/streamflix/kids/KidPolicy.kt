package com.streamflixreborn.streamflix.kids

import com.streamflixreborn.streamflix.utils.TMDb3
import java.util.Locale

internal object KidPolicy {
    private val movieRatings = setOf("G", "PG", "PG-13")
    private val tvRatings = setOf("TV-Y", "TV-Y7", "TV-Y7-FV", "TV-G", "TV-PG", "TV-14")
    private val missingRatings = setOf("", "NR", "NOT RATED", "UNRATED")
    private val excludedProducers = setOf(142470, 150378)
    private val brands = Regex(
        """the asylum|vídeo brinquedo|video brinquedo|dingo pictures|spark plug entertainment|mockbuster|moonbug|cocomelon|blippi|meekah|little baby bum|morphle|gecko.s garage|go buster|oddbods|little angel|ryan.s (world|toys|mystery)|pocket.?watch|kids diana|like nastya|vlad (and|&) niki|a for adley|vlad and nikita|diana and roma|ninja kidz|hobbykids""",
        RegexOption.IGNORE_CASE
    )
    private val blockedTitles = Regex(
        """\b(go jetters|(?:the )?stinky (?:and|&) dirty show|rabbids invasion|doc mcstuffins|cats (?:and|&) dogs\W+the revenge|horrible histories|tumble leaf|doozie.s doghouse|gabby.s dollhouse|creeped out|random\W+cartoons|wolf\s*blood|sofia the first\W+royal magic|sheriff callie.s wild west|cuqu[ií]n|bea.s block|abby hatcher|doug unplugs?|my little pony|equestria girls|holly hobbie|butterbean.s caf[eé]|littlest pet shop)(?![\p{L}\p{N}_])""",
        RegexOption.IGNORE_CASE
    )
    private val formats = Regex(
        """\bunbox(?:ings?|es)?\b|\btoy[ -]?(?:play|reviews?|channels?|unboxing|hauls?)\b|\b(?:pretend[ -]play|toy[ -]playhouse|playhouse[ -]videos?|playhouse[ -]vlogs?)\b|\b(?:child|family) influencers?\b|\b(?:family|kids?) vlog(?:s|gers?|ging)?\b|\bkid[ -]?fluencers?\b|\bkid(?:s)? influencers?\b|\blet.s play videos?\b|\bgameplay (?:videos?|channel)\b""",
        RegexOption.IGNORE_CASE
    )

    private val toyAdaptation = Regex(
        """\b(?:based on|inspired by) (?:the |a |an )?(?:popular |collectible |collectible toy |fashion )?(?:toy line|doll line|line of dolls|line of toys|toy franchise)\b""",
        RegexOption.IGNORE_CASE
    )
    private val transformers = Regex(
        """^(?:the )?transformers(?:\b|:)|^(?:beast wars|beast machines):? transformers\b""",
        RegexOption.IGNORE_CASE
    )
    private val mockbuster = Regex("""\bmockbuster\b""", RegexOption.IGNORE_CASE)

    fun approvedEducator(tvId: Int) = tvId == 258124 || tvId == 282238 || tvId == 255552

    fun excluded(title: String, overview: String?, companies: List<TMDb3.Company>): Boolean {
        return blockedTitles.containsMatchIn(title) || brands.containsMatchIn(title) || formats.containsMatchIn(title) ||
            blockedTitles.containsMatchIn(overview.orEmpty()) || brands.containsMatchIn(overview.orEmpty()) || formats.containsMatchIn(overview.orEmpty()) || mockbuster.containsMatchIn(overview.orEmpty()) ||
            (!transformers.containsMatchIn(title) && toyAdaptation.containsMatchIn(overview.orEmpty())) ||
            companies.any { it.id in excludedProducers || brands.containsMatchIn(it.name.orEmpty()) }
    }

    fun allowedRatings(ratings: List<String>, movie: Boolean, pbs: Boolean = false, favorite: Boolean = false): Boolean {
        val known = ratings.map { it.trim().uppercase(Locale.US) }.filterNot { it in missingRatings }
        if (known.isEmpty()) return pbs || favorite
        return known.all { rating ->
            if (movie) rating in movieRatings || (pbs && rating in tvRatings) else rating in tvRatings
        }
    }
}
