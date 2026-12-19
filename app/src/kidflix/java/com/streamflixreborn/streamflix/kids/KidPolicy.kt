package com.streamflixreborn.streamflix.kids

import com.streamflixreborn.streamflix.utils.TMDb3
import java.util.Locale

internal object KidPolicy {
    private val movieRatings = setOf("G", "PG", "PG-13")
    private val tvRatings = setOf("TV-Y", "TV-Y7", "TV-Y7-FV", "TV-G", "TV-PG", "TV-14")
    private val missingRatings = setOf("", "NR", "NOT RATED", "UNRATED")
    private val excludedProducers = setOf(142470, 150378)
    private val studioBrands = Regex(
        """the asylum|vídeo brinquedo|video brinquedo|dingo pictures|spark plug entertainment""", RegexOption.IGNORE_CASE
    )
    private val creatorBrands = Regex(
        """ryan.s (world|toys|mystery)|pocket.?watch|kids diana|like nastya|vlad (and|&) niki|a for adley|vlad and nikita|diana and roma|ninja kidz|hobbykids|\bblippi\b|\bmeekah\b""",
        RegexOption.IGNORE_CASE
    )
    private val creatorStudios = Regex(
        """moonbug|cocomelon|little baby bum|morphle|gecko.s garage|go buster|oddbods|little angel""",
        RegexOption.IGNORE_CASE
    )
    private val blockedTitles = Regex(
        """\b(go jetters|(?:the )?stinky (?:and|&) dirty show|rabbids invasion|doc mcstuffins|cats (?:and|&) dogs\W+the revenge|horrible histories|tumble leaf|doozie.s doghouse|gabby.s dollhouse|creeped out|random\W+cartoons|wolf\s*blood|sofia the first\W+royal magic|sheriff callie.s wild west|cuqu[ií]n|bea.s block|abby hatcher|doug unplugs?|my little pony|equestria girls|holly hobbie|butterbean.s caf[eé]|littlest pet shop)(?![\p{L}\p{N}_])""",
        RegexOption.IGNORE_CASE
    )
    private val unboxing = Regex("""\bunbox(?:ing|ings|es)\b|\btoy[ -]?(?:reviews?|unboxing|hauls?)\b""", RegexOption.IGNORE_CASE)
    private val pretend = Regex("""\btoy[ -]?(?:play|channels?)\b|\b(?:pretend[ -]play videos?|toy[ -]playhouse videos?)\b""", RegexOption.IGNORE_CASE)
    private val creator = Regex("""\b(?:child|family|kids?) influencers?\b|\b(?:family|kids?) vlog(?:s|gers?|ging)?\b|\bkid[ -]?fluencers?\b""", RegexOption.IGNORE_CASE)
    private val gameplay = Regex("""\blet.s play videos?\b|\b(?:gameplay|gaming) (?:videos?|channels?|streams?)\b""", RegexOption.IGNORE_CASE)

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

    fun hardExcluded(title: String) = blockedTitles.containsMatchIn(title)

    fun tags(title: String, overview: String?, companies: List<TMDb3.Company>,
             keywords: List<String> = emptyList(), approvedCreator: Boolean = false,
             producedAnimation: Boolean = false): Set<KidContentTag> {
        val names = listOf(title) + companies.mapNotNull { it.name }
        val signals = listOf(title, overview.orEmpty()) + keywords
        return buildSet {
            if (keywords.any { it.trim().equals("anime", true) }) add(KidContentTag.ANIME)
            if (!approvedCreator && (names.any(creatorBrands::containsMatchIn) || signals.any(creator::containsMatchIn))) {
                add(KidContentTag.KIDFLUENCER)
            }
            if (signals.any(unboxing::containsMatchIn)) add(KidContentTag.UNBOXING)
            // A scripted cartoon can depict pretend play without being a toy-play video.
            val formatSignals = if (producedAnimation) listOf(title) else signals
            if (formatSignals.any(pretend::containsMatchIn)) add(KidContentTag.PRETEND_PLAY)
            if (signals.any(gameplay::containsMatchIn) || keywords.any { it.equals("gameplay", true) }) add(KidContentTag.GAMEPLAY)
            if (!approvedCreator && (names.any(creatorStudios::containsMatchIn) || companies.any { it.id in excludedProducers })) {
                add(KidContentTag.CREATOR_STUDIO)
            }
            val verifiedFillerLabel = keywords.any {
                it.trim().lowercase(Locale.ROOT) in setOf("b movie", "b-movie", "mockbuster")
            }
            if (verifiedFillerLabel || names.any(studioBrands::containsMatchIn) || signals.any(mockbuster::containsMatchIn)) {
                add(KidContentTag.MOCKBUSTER)
            }
            if (!transformers.containsMatchIn(title) && signals.any(toyAdaptation::containsMatchIn)) {
                add(KidContentTag.TOY_ADAPTATION)
            }
        }
    }

    fun excluded(title: String, overview: String?, companies: List<TMDb3.Company>): Boolean =
        hardExcluded(title) || tags(title, overview, companies).any { !it.allowedByDefault }

    fun knownRatings(ratings: List<String>) = ratings.map { it.trim().uppercase(Locale.US) }
        .filterNot { it in missingRatings }.distinct()

    fun allowedRatings(ratings: List<String>, movie: Boolean, pbs: Boolean = false, favorite: Boolean = false): Boolean {
        val known = knownRatings(ratings)
        if (known.isEmpty()) return pbs || favorite
        return known.all { rating ->
            if (movie) rating in movieRatings || (pbs && rating in tvRatings) else rating in tvRatings
        }
    }
}
