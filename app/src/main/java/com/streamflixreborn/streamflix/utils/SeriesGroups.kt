package com.streamflixreborn.streamflix.utils

import com.google.gson.Gson
import com.streamflixreborn.streamflix.BuildConfig
import com.streamflixreborn.streamflix.StreamFlixApp
import com.streamflixreborn.streamflix.adapters.AppAdapter
import com.streamflixreborn.streamflix.models.*
import com.streamflixreborn.streamflix.providers.Provider
import com.streamflixreborn.streamflix.providers.TmdbProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.Calendar

internal data class SeriesPart(val id: String, val title: String, val base: String, val year: Int?,
                               val number: Int, val bare: Boolean)

internal object SeriesNames {
    private val finalSeason = Regex("""^(.+?)(?:\s*[:–—-]\s*|\s+)(?:the\s+)?final season$""", RegexOption.IGNORE_CASE)
    private val suffix = Regex("""^(.+?)(?:\s*[:–—-]\s*|\s+)(?:season\s*(\d{1,2})|(\d{1,2})(?:st|nd|rd|th)\s+season|s(\d{1,2})|(\d{1,2}))$""", RegexOption.IGNORE_CASE)
    private val extras = Regex("""\b(movie|ova|oad|specials?|recap|film|part|volume|vol|cour)\b""", RegexOption.IGNORE_CASE)
    fun key(value: String) = value.trim().lowercase().replace(Regex("\\s+"), " ")
    fun parse(id: String, title: String, year: Int?): SeriesPart? {
        val name = title.trim()
        if (id.isBlank() || name.isBlank() || extras.containsMatchIn(name)) return null
        finalSeason.matchEntire(name)?.let {
            return SeriesPart(id, title, it.groupValues[1].trim(), year, Int.MAX_VALUE, false)
        }
        val match = suffix.matchEntire(name) ?: return SeriesPart(id, title, name, year, 1, false)
        val base = match.groupValues[1].trim()
        val n = match.groupValues.drop(2).first { it.isNotEmpty() }.toInt()
        if (n == 0 || base.none { it.isLetter() }) return null
        return SeriesPart(id, title, base, year, n, match.groupValues[5].isNotEmpty())
    }
    fun candidates(entries: List<SeriesPart>) = entries.distinctBy { it.id }.groupBy { key(it.base) }.values
        .map { it.sortedBy(SeriesPart::number) }.filter { parts ->
            parts.size > 1 && parts.first().number == 1 && parts.distinctBy { it.number }.size == parts.size
        }

    fun resolve(parts: List<SeriesPart>, dates: Map<Int, Int?>?): List<SeriesPart> {
        val numbered = parts.filterNot { it.number == Int.MAX_VALUE }
        val last = parts.last()
        val result = if (last.number == Int.MAX_VALUE && last.year != null && dates != null) {
            val matched = dates.keys.singleOrNull { it > 0 && dates[it] == last.year }
            if (matched != null && matched == dates.keys.maxOrNull() && matched > numbered.last().number)
                numbered + last.copy(number = matched)
            else numbered
        } else numbered
        return result.takeIf { it.size > 1 && matches(it, dates) }.orEmpty()
    }

    fun matches(parts: List<SeriesPart>, dates: Map<Int, Int?>?): Boolean {
        if (dates == null) return parts.none { it.bare }
        return parts.all { part ->
            val year = dates[part.number]
            part.number in dates && (part.year == null || year == null || part.year == year) &&
                (!part.bare || parts.first().bare || (part.year != null && year == part.year))
        }
    }
}

internal object SeriesGroups {
    internal data class Member(val part: SeriesPart, val seasonId: String, val nativeNumber: Int, val poster: String?)
    internal data class Group(val members: List<Member>) {
        val root get() = members.first().part.id
        val title get() = members.first().part.base

        fun displaySeasons() = members.map {
            Season(id = it.seasonId, number = it.part.number, title = "Season " + it.part.number, poster = it.poster)
        }

        fun native(type: Video.Type.Episode): Video.Type.Episode {
            if (type.tvShow.id != root) return type
            val member = members.singleOrNull { it.part.number == type.season.number } ?: return type
            return type.copy(tvShow = type.tvShow.copy(id = member.part.id, title = member.part.title),
                season = type.season.copy(number = member.nativeNumber, title = "Season " + member.nativeNumber))
        }
    }
    private val prefs by lazy { StreamFlixApp.instance.getSharedPreferences("series_groups_v1", 0) }
    private val gson by lazy { Gson() }
    private val slots = Semaphore(3)
    private fun enabled(p: Provider) = BuildConfig.FLAVOR == "streamflix" && p !is TmdbProvider && p !is FixtureValidation && !UserPreferences.isParentalControlActive
    private fun key(p: Provider, id: String) = p.name + "|" + p.language + "|" + p.baseUrl + "|" + id
    private fun group(p: Provider, id: String): Group? {
        if (!enabled(p)) return null
        val root = prefs.getString("root/" + key(p, id), null) ?: return null
        val json = prefs.getString(key(p, root), null) ?: return null
        return runCatching { gson.fromJson(json, Group::class.java) }.getOrNull()
            ?.takeIf { g -> g.members.any { it.part.id == id } }
    }

    fun root(p: Provider?, id: String) = p?.let { group(it, id)?.root } ?: id
    fun ids(p: Provider?, id: String): List<String> = p?.let { group(it, id) }
        ?.takeIf { it.root == id }?.members?.map { it.part.id } ?: listOf(id)

    private suspend fun evidence(parts: List<SeriesPart>): List<SeriesPart> {
        if (!UserPreferences.enableTmdb) return SeriesNames.resolve(parts, null)
        val first = parts.first()
        val name = SeriesNames.key(first.base)
        val matches = TMDb3.Search.multi(first.base, includeAdult = false, language = "en-US").results
            .filterIsInstance<TMDb3.Tv>().filter { !it.adult &&
                (SeriesNames.key(it.name) == name || SeriesNames.key(it.originalName) == name) }
        if (matches.isEmpty()) return SeriesNames.resolve(parts, null)
        val show = matches.singleOrNull() ?: matches.singleOrNull {
            first.year != null && it.firstAirDate?.take(4)?.toIntOrNull() == first.year
        } ?: return emptyList()
        val seasons = TMDb3.TvSeries.details(show.id, language = "en-US").seasons
        return SeriesNames.resolve(parts, seasons.associate { it.seasonNumber to it.airDate?.take(4)?.toIntOrNull() })
    }

    private suspend fun discover(p: Provider, parts: List<SeriesPart>, shows: Map<String, TvShow>) {
        val old = group(p, parts.first().id)
        if (old != null && parts.all { part -> old.members.any { it.part.id == part.id && it.part.number == part.number } }) return
        val verified = try {
            withTimeoutOrNull(2500L) { slots.withPermit { evidence(parts) } } ?: SeriesNames.resolve(parts, null)
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { SeriesNames.resolve(parts, null) }
        if (verified.isEmpty()) return
        val added = coroutineScope {
            verified.map { part -> async {
                val show = shows.getValue(part.id)
                val seasons = show.seasons.ifEmpty { slots.withPermit { p.getTvShow(show.id).seasons } }
                val season = seasons.singleOrNull() ?: return@async null
                if (season.id.isBlank() || season.number !in setOf(1, part.number)) return@async null
                Member(part, season.id, season.number, season.poster ?: show.poster)
            } }.awaitAll().filterNotNull()
        }
        if (added.size != verified.size) return
        synchronized(this) {
            val previous = group(p, added.first().part.id)
            val members = (added + previous?.members.orEmpty()).distinctBy { it.part.id }.sortedBy { it.part.number }
            if (members.distinctBy { it.seasonId }.size != members.size ||
                members.distinctBy { it.part.number }.size != members.size) return
            val merged = Group(members)
            val edit = prefs.edit().putString(key(p, merged.root), gson.toJson(merged))
            members.forEach { edit.putString("root/" + key(p, it.part.id), merged.root) }
            edit.apply()
        }
    }

    suspend fun index(p: Provider, items: List<AppAdapter.Item>) {
        if (!enabled(p)) return
        val shows = items.filterIsInstance<TvShow>().filterNot { it.id.startsWith("movie:") || it.seasons.size > 1 }.associateBy { it.id }
        val entries = shows.values.mapNotNull { show ->
            val prior = group(p, show.id)?.members?.firstOrNull { it.part.id == show.id }
            prior?.part ?: SeriesNames.parse(show.id, show.title, show.released?.get(Calendar.YEAR))
        }
        withTimeoutOrNull(5000L) {
            SeriesNames.candidates(entries).map { parts -> launch {
                try { discover(p, parts, shows) }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { /* Keep original cards when details are unavailable. */ }
            } }.joinAll()
        }
    }

    fun compact(p: Provider?, items: List<AppAdapter.Item>): List<AppAdapter.Item> {
        if (p == null || !enabled(p)) return items
        val seen = mutableSetOf<String>()
        val shows = items.filterIsInstance<TvShow>().associateBy { it.id }
        return items.mapNotNull { item ->
            if (item is Episode) {
                val show = item.tvShow ?: return@mapNotNull item
                val g = group(p, show.id) ?: return@mapNotNull item
                val member = g.members.singleOrNull { it.seasonId == item.season?.id } ?: return@mapNotNull item
                return@mapNotNull item.copy(
                    tvShow = show.copy(id = g.root, title = g.title).merge(show),
                    season = item.season?.copy(number = member.part.number, title = "Season " + member.part.number)
                ).merge(item)
            }
            if (item !is TvShow) return@mapNotNull item
            val g = group(p, item.id) ?: return@mapNotNull item
            if (!seen.add(g.root)) return@mapNotNull null
            val first = shows[g.root] ?: item
            first.copy(id = g.root, title = g.title, seasons = emptyList()).merge(first)
        }
    }

    suspend fun cards(p: Provider, items: List<AppAdapter.Item>): List<AppAdapter.Item> {
        index(p, items)
        return compact(p, items)
    }

    suspend fun details(p: Provider, id: String): TvShow {
        val show = p.getTvShow(id)
        val g = group(p, id)?.takeIf { it.root == id } ?: return show
        if (show.seasons.singleOrNull()?.id != g.members.first().seasonId) return show
        return show.copy(title = g.title, seasons = g.displaySeasons())
    }

    fun native(p: Provider, type: Video.Type): Video.Type {
        if (type !is Video.Type.Episode) return type
        return group(p, type.tvShow.id)?.native(type) ?: type
    }
}
