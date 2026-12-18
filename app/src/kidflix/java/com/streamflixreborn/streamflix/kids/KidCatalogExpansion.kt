package com.streamflixreborn.streamflix.kids

internal data class CatalogSeed(val movie: Boolean, val brand: String, val year: Int, val aliases: List<String>)
internal data class CatalogHit(val id: Int, val title: String, val release: String)

private fun catalogKey(title: String) = title.lowercase().filter(Char::isLetterOrDigit)

internal fun CatalogSeed.match(hits: List<CatalogHit>): Int? {
    val keys = aliases.map(::catalogKey).toSet()
    return hits.filter {
        it.id > 0 && it.release.take(4) == year.toString() && catalogKey(it.title) in keys
    }.map { it.id }.distinct().singleOrNull()
}

/** Rated family/kids content is eligible without a pre-existing shelf. Animation
 * outside those genres needs a recognized kids network/studio, not just a rating. */
internal fun familyAudience(genres: Set<Int>, recognizedShelf: Boolean, trustedAnimation: Boolean,
                            votes: Int, curated: Boolean): Boolean {
    if (curated) return true
    if (10751 in genres || 10762 in genres) return recognizedShelf || votes >= 8
    return 16 in genres && trustedAnimation && genres.none { it in setOf(27, 10752, 10768) }
}

internal val animationBrands = setOf(
    "PBS KIDS", "Disney", "Disney XD", "Disney Junior / Playhouse Disney", "Pixar", "Nickelodeon",
    "Nick Jr.", "Nicktoons", "DreamWorks", "Cartoon Network", "Boomerang", "Cartoonito", "Fox Kids",
    "4Kids TV / FoxBox", "Kids' WB", "The CW4Kids / Toonzai", "Jetix", "ABC Kids / One Saturday Morning",
    "Discovery Kids / The Hub", "Teletoon", "Treehouse TV", "CBeebies", "CBBC",
)

// Candidate titles only: look them up by exact title + year, then apply the same rating and blocklist policy.
internal val expansionSeeds: List<CatalogSeed> = """
tv|Fox Kids|1999|Beast Machines: Transformers;Beast Machines
tv|Nickelodeon|1996|Hey Arnold!
tv|Cartoon Network|1999|Ed, Edd n Eddy;Ed, Edd 'n' Eddy
tv|PBS KIDS|2006|Curious George
tv|PBS KIDS|1969|Sesame Street
tv|YTV|1996|Beast Wars: Transformers;Transformers: Beast Wars
tv|Family Favorites|1984|The Transformers;Transformers
tv|Discovery Kids / The Hub|2010|Transformers: Prime;Transformers Prime
tv|Cartoon Network|2007|Transformers: Animated;Transformers Animated
tv|Nickelodeon|2022|Transformers: EarthSpark
tv|Netflix|2020|Transformers: War for Cybertron: Siege
tv|Netflix|2022|Sonic Prime
tv|Cartoon Network|2014|Sonic Boom
tv|Fox Kids|1993|Sonic the Hedgehog
tv|Family Favorites|1993|Adventures of Sonic the Hedgehog
tv|Family Favorites|1999|Sonic Underground
tv|4Kids TV / FoxBox|2003|Sonic X
movie|Family Favorites|1986|The Transformers: The Movie
movie|Paramount|2024|Transformers One
movie|Paramount|2018|Bumblebee
movie|Paramount|2007|Transformers
tv|Disney|1992|Goof Troop
tv|Disney|1992|The Little Mermaid
tv|Disney|1994|Gargoyles
tv|Disney|1995|Timon and Pumbaa;Timon & Pumbaa
tv|Disney|1997|Recess
tv|Disney|1997|Pepper Ann
tv|Disney|2001|The Proud Family
tv|Disney|2002|Kim Possible
tv|Disney|2007|Phineas and Ferb
tv|Disney|2012|Gravity Falls
tv|Disney|2017|DuckTales
tv|Disney|2020|The Owl House
tv|Disney|2019|Amphibia
tv|Netflix|2016|Trollhunters: Tales of Arcadia
tv|Netflix|2018|Hilda
tv|Netflix|2018|She-Ra and the Princesses of Power
tv|Netflix|2019|Carmen Sandiego
tv|Netflix|2020|Kipo and the Age of Wonderbeasts
tv|Netflix|2023|My Dad the Bounty Hunter
tv|Netflix|2023|Pokémon Concierge;Pokemon Concierge
tv|Cartoon Network|1996|Dexter's Laboratory
tv|Cartoon Network|1998|The Powerpuff Girls
tv|Cartoon Network|1999|Courage the Cowardly Dog
tv|Cartoon Network|2002|Codename: Kids Next Door
tv|Cartoon Network|2004|Foster's Home for Imaginary Friends
tv|Cartoon Network|2005|Ben 10
tv|Cartoon Network|2010|Adventure Time
tv|Cartoon Network|2011|The Amazing World of Gumball
tv|HBO Max / Warner Bros.|2020|Looney Tunes Cartoons
tv|HBO Max / Warner Bros.|2021|Jellystone!;Jellystone
tv|HBO Max / Warner Bros.|2023|Tiny Toons Looniversity
tv|Fox Kids|1992|X-Men;X-Men: The Animated Series
tv|Fox Kids|1992|Batman: The Animated Series
tv|Fox Kids|1994|Spider-Man;Spider-Man: The Animated Series
tv|Fox Kids|1995|Goosebumps
tv|Fox Kids|1993|Animaniacs
tv|PBS KIDS|1996|Arthur
tv|PBS KIDS|1994|The Magic School Bus
tv|PBS KIDS|1999|Dragon Tales
tv|PBS KIDS|2011|Wild Kratts
tv|PBS KIDS|2010|The Cat in the Hat Knows a Lot About That!
tv|PBS KIDS|2018|Let's Go Luna!
tv|PBS KIDS|2019|Molly of Denali
tv|PBS KIDS|2021|Donkey Hodie
tv|PBS KIDS|2022|Rosie's Rules
tv|PBS KIDS|2024|Lyla in the Loop
tv|Nickelodeon|1991|Rugrats
tv|Nickelodeon|1998|The Wild Thornberrys
tv|Nickelodeon|2000|As Told by Ginger
tv|Nickelodeon|2003|My Life as a Teenage Robot
tv|Nickelodeon|2005|Avatar: The Last Airbender
movie|Disney|1988|Who Framed Roger Rabbit
movie|Disney|1992|The Mighty Ducks
movie|Disney|1995|A Goofy Movie
movie|Disney|1996|James and the Giant Peach
movie|Disney|2000|The Emperor's New Groove
movie|Disney|2001|Atlantis: The Lost Empire
movie|Disney|2002|Treasure Planet
movie|Disney|2007|Meet the Robinsons
movie|Netflix|2019|Klaus
movie|Netflix|2020|Over the Moon
movie|Netflix|2021|The Mitchells vs. the Machines
movie|Netflix|2022|The Sea Beast
movie|Netflix|2023|Nimona
movie|HBO Max / Warner Bros.|1996|Space Jam
movie|HBO Max / Warner Bros.|1999|The Iron Giant
movie|HBO Max / Warner Bros.|2006|Happy Feet
movie|HBO Max / Warner Bros.|2014|The Lego Movie
movie|HBO Max / Warner Bros.|2017|The Lego Batman Movie
movie|Nickelodeon|2002|Hey Arnold! The Movie;Hey Arnold!: The Movie
movie|Nickelodeon|2017|Hey Arnold! The Jungle Movie;Hey Arnold!: The Jungle Movie
movie|Family Favorites|2006|Curious George
movie|Family Favorites|1999|The Adventures of Elmo in Grouchland
""".trimIndent().lineSequence().filter(String::isNotBlank).map { line ->
    val (type, brand, year, names) = line.split('|')
    CatalogSeed(type == "movie", brand, year.toInt(), names.split(';'))
}.toList()
