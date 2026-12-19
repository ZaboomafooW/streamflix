package com.streamflixreborn.streamflix.kids

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.providers.CineHaxProvider
import com.streamflixreborn.streamflix.providers.FilmyOnlineCcProvider
import com.streamflixreborn.streamflix.providers.IptvProvider
import com.streamflixreborn.streamflix.providers.NumberblocksArchive
import com.streamflixreborn.streamflix.providers.Provider
import com.streamflixreborn.streamflix.providers.RidomoviesProvider
import com.streamflixreborn.streamflix.providers.SerienStreamProvider
import com.streamflixreborn.streamflix.providers.SonicXArchive
import com.streamflixreborn.streamflix.providers.SpiderManArchive
import com.streamflixreborn.streamflix.providers.TmdbProvider
import com.streamflixreborn.streamflix.utils.AudioEvidence
import com.streamflixreborn.streamflix.utils.MatchedSources
import com.streamflixreborn.streamflix.utils.PlaybackHttp
import com.streamflixreborn.streamflix.utils.ServerAvailability
import com.streamflixreborn.streamflix.utils.TMDb3
import com.streamflixreborn.streamflix.utils.TMDb3.w500
import okhttp3.internal.userAgent
import com.streamflixreborn.streamflix.utils.audioEvidence
import com.streamflixreborn.streamflix.utils.isEnglishDialogueSubtitle
import com.streamflixreborn.streamflix.utils.languageCode
import com.streamflixreborn.streamflix.utils.subtitleConfiguration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.net.SocketTimeoutException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

internal class KidPlaybackDiagnostics(private val context: Context) {
    enum class Mode(val file: String, val label: String) {
        QUICK("quick", "Check sources"),
        CATALOG("catalog", "Scan entire catalog"),
    }

    private data class Source(
        val name: String,
        val owner: Provider,
        val lookup: suspend () -> List<Video.Server>,
    )

    private data class Check(val status: String, val englishAudio: String = "-", val englishText: String = "-")
    private data class Row(val key: String, val status: String, val audio: String, val text: String)
    private class CoolingDown(val until: Long) : Exception()

    private val tmdb = TmdbProvider("en")
    private val storage = File(context.filesDir, "kidflix-playback")
    private val prefs = context.getSharedPreferences("kidflix_playback_diagnostics", Context.MODE_PRIVATE)
    private fun directory(mode: Mode) = File(storage, "${mode.file}-v1")
    private fun journal(mode: Mode, title: KidTitle) = File(directory(mode), title.key.replace('/', '-') + ".jsonl")
    private fun completeMarker(mode: Mode, title: KidTitle) = File(directory(mode), title.key.replace('/', '-') + ".done")
    private fun journals(mode: Mode) = directory(mode).listFiles { file -> file.extension == "jsonl" }.orEmpty()

    suspend fun inspect(mode: Mode, progress: (String) -> Unit) {
        var completed = 0
        val blocked = mutableSetOf<String>()
        KidCatalog.loadCatalog().await()
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        val hidden = context.getSharedPreferences("kidflix_hidden", Context.MODE_PRIVATE).all.keys
        val catalog = KidCatalog.snapshot.orEmpty().filter {
            it.key !in hidden && (it.releaseDate.length != 10 || it.releaseDate <= today)
        }
        val selected = if (mode == Mode.CATALOG) catalog else {
            val examples = listOf("106009", "62211", "10926", "888", "502")
            val familiar = examples.mapNotNull { id -> catalog.firstOrNull { !it.shelf.movie && it.id.toString() == id } } +
                listOfNotNull(catalog.firstOrNull { it.key == "movie/335797" })
            (familiar + catalog.filter { it.shelf.movie }.take(2)).distinctBy(KidTitle::key)
        }
        try {
            val remaining = prefs.getLong("cooldown_until", 0L) - System.currentTimeMillis()
            if (remaining > 0) throw CoolingDown(System.currentTimeMillis() + remaining)
            for ((index, title) in selected.withIndex()) {
                val complete = "${title.key}/done"
                if (withContext(Dispatchers.IO) { completeMarker(mode, title).exists() }) {
                    completed++
                    continue
                }
                val seen = withContext(Dispatchers.IO) { rows(journal(mode, title)).associateByTo(HashMap()) { it.key } }
                progress("${index + 1}/${selected.size} · ${title.name}\nLoading exact title and episode metadata…")
                try {
                    val types = types(title, mode, today)
                    if (types.isEmpty()) append(mode, title, seen, "${title.key}/metadata", Check("no released episodes"))
                    var deferred = false
                    for (type in types) {
                        val identity = when (type) {
                            is Video.Type.Movie -> "movie/${type.id}"
                            is Video.Type.Episode -> "tv/${type.tvShow.id}/S${type.season.number}E${type.number}"
                        }
                        for (source in sources(type, mode)) {
                            val key = "$identity · ${source.name}"
                            if (key in seen) continue
                            progress("${index + 1}/${selected.size} · ${title.name}\n$identity · ${source.name}")
                            if (source.name in blocked) {
                                deferred = true
                                append(mode, title, seen, key, Check("deferred: source blocked this run"))
                                continue
                            }
                            delay(PACE_MS)
                            try {
                                val found = withContext(Dispatchers.IO) {
                                    withTimeoutOrNull(LOOKUP_MS) { source.lookup() } ?: throw SocketTimeoutException()
                                }.distinctBy { Triple(it.resolver?.name, it.id, it.src) }
                                if (found.isEmpty()) {
                                    append(mode, title, seen, key, Check("no candidate returned"))
                                } else {
                                    val checks = mutableListOf<Check>()
                                    for ((candidate, server) in found.withIndex()) {
                                        delay(PACE_MS)
                                        val result = probe(source.owner, server)
                                        checks.add(result)
                                        append(mode, title, seen, "$key / candidate ${candidate + 1}", result)
                                    }
                                    val played = checks.count { it.status.startsWith("first frame") }
                                    append(mode, title, seen, key, Check("$played/${checks.size} candidates rendered",
                                        if (checks.any { it.englishAudio == "yes" }) "yes" else "-",
                                        if (checks.any { it.englishText == "yes" }) "yes" else "-"))
                                }
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (failure: Exception) {
                                val result = classify("lookup or stream", failure)
                                if (result.status.contains("authorization")) blocked.add(source.name)
                                append(mode, title, seen, key, result)
                                applyCooldown(failure)
                            }
                        }
                    }
                    if (!deferred) {
                        append(mode, title, seen, complete, Check("title checks recorded"))
                        withContext(Dispatchers.IO) { completeMarker(mode, title).createNewFile() }
                        completed++
                    }
                } catch (stop: CoolingDown) {
                    throw stop
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Exception) {
                    append(mode, title, seen, "${title.key}/metadata", classify("metadata", failure))
                    applyCooldown(failure)
                }
            }
            progress("Pass finished · ${completed}/${selected.size} title checks recorded. See report for skipped or unverified items.")
        } catch (stop: CoolingDown) {
            progress("Paused for rate limiting. Try Resume after " +
                java.text.DateFormat.getDateTimeInstance().format(java.util.Date(stop.until)) + ".")
        }
    }

    private suspend fun types(title: KidTitle, mode: Mode, today: String): List<Video.Type> = withContext(Dispatchers.IO) {
        delay(PACE_MS)
        if (title.shelf.movie) {
            val movie = withTimeoutOrNull(LOOKUP_MS) {
                TMDb3.Movies.details(title.id, listOf(TMDb3.Params.AppendToResponse.Movie.EXTERNAL_IDS), language = "en")
            } ?: throw SocketTimeoutException()
            require(movie.id == title.id && !movie.adult)
            return@withContext listOf(Video.Type.Movie(movie.id.toString(), movie.title, movie.releaseDate.orEmpty(),
                movie.posterPath?.w500.orEmpty(), movie.imdbId, movie.originalTitle))
        }
        val show = withTimeoutOrNull(LOOKUP_MS) {
            TMDb3.TvSeries.details(title.id, listOf(TMDb3.Params.AppendToResponse.Tv.EXTERNAL_IDS), language = "en")
        } ?: throw SocketTimeoutException()
        require(show.id == title.id && !show.adult)
        val series = Video.Type.Episode.TvShow(show.id.toString(), show.name, show.posterPath?.w500, show.backdropPath?.w500,
            show.firstAirDate, show.externalIds?.imdbId, show.originalName)
        val seasons = show.seasons.filter { it.seasonNumber >= 0 }.sortedBy { it.seasonNumber }
        val all = mutableListOf<List<Video.Type.Episode>>()
        for (season in if (mode == Mode.QUICK) seasons.filter { it.seasonNumber > 0 }.take(1) else seasons) {
            delay(PACE_MS)
            val details = withTimeoutOrNull(LOOKUP_MS) { TMDb3.TvSeasons.details(title.id, season.seasonNumber, language = "en") }
                ?: throw SocketTimeoutException()
            val episodes = details.episodes.orEmpty().filter { episode ->
                episode.episodeNumber > 0 && episode.airDate?.let { it <= today } != false
            }.distinctBy { it.episodeNumber }.sortedBy { it.episodeNumber }
                .map { episode ->
                    Video.Type.Episode(episode.id.toString(), episode.episodeNumber, episode.name,
                        null, episode.overview, series, Video.Type.Episode.Season(season.seasonNumber, season.name))
                }
            if (episodes.isNotEmpty()) all.add(episodes)
        }
        all.map { it.first() } + if (mode == Mode.CATALOG) all.flatMap { it.drop(1) } else emptyList()
    }

    private fun sources(type: Video.Type, mode: Mode): List<Source> = buildList {
        addAll(tmdb.englishSources(type).map { route -> Source(route.name, tmdb, route.lookup) })
        val episode = type as? Video.Type.Episode
        if (episode != null) when (episode.tvShow.id) {
            "106009" -> add(Source("Numberblocks archive", tmdb) { listOfNotNull(NumberblocksArchive.server(episode.title)) })
            "888" -> add(Source("Spider-Man archive", tmdb) { listOfNotNull(SpiderManArchive.server(episode)) })
            "10926" -> add(Source("Sonic X archive", tmdb) { listOfNotNull(SonicXArchive.server(episode)) })
        }
        add(Source("Ridomovies", RidomoviesProvider) { RidomoviesProvider.findKidflixServers(type) })
        add(Source("CineHax", CineHaxProvider) {
            CineHaxProvider.findKidflixServers(type).ifEmpty { MatchedSources.lookup(CineHaxProvider, type) }
        })
        if (mode == Mode.CATALOG) {
            Provider.providers.forEach { (owner, support) ->
                if (owner !is TmdbProvider && owner !is IptvProvider && owner !== RidomoviesProvider &&
                    owner !== CineHaxProvider && owner !== FilmyOnlineCcProvider && owner !== SerienStreamProvider &&
                    (if (episode == null) support.movies else support.tvShows)
                ) {
                    add(Source("Match: ${owner.name} [${owner.language}]", owner) { MatchedSources.lookup(owner, type) })
                }
            }
        }
    }

    private suspend fun probe(owner: Provider, server: Video.Server): Check {
        val video = try {
            withContext(Dispatchers.IO) {
                withTimeoutOrNull(LOOKUP_MS) {
                    if (owner === RidomoviesProvider) RidomoviesProvider.getKidflixVideo(server) else owner.getVideo(server)
                } ?: throw SocketTimeoutException()
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            if (isBlocking(failure)) throw failure
            return classify("resolve", failure)
        }
        val mediaVariants = (listOf(video) + video.alternateSources).filter { it.source.isNotBlank() }
        if (mediaVariants.isEmpty()) return Check("resolve: empty media")
        val outcomes = mutableListOf<Check>()
        for (media in mediaVariants) {
            outcomes.add(firstFrame(media))
        }
        return outcomes.filter { it.status.startsWith("first frame") }.let { played ->
            if (played.isEmpty()) outcomes.firstOrNull() ?: Check("no media variant")
            else Check("first frame · ${played.size}/${outcomes.size} variants",
                if (played.any { it.englishAudio == "yes" }) "yes" else if (played.all { it.englishAudio == "no" }) "no" else "unknown",
                if (played.any { it.englishText == "yes" }) "yes" else "not observed")
        }
    }

    @OptIn(UnstableApi::class)
    private suspend fun firstFrame(video: Video): Check = withContext(Dispatchers.Main.immediate) {
        val result = CompletableDeferred<Check>()
        val texture = SurfaceTexture(false)
        val surface = Surface(texture)
        var player: ExoPlayer? = null
        try {
            val http = PlaybackHttp.factory { video }
                .setDefaultRequestProperties(mapOf("User-Agent" to userAgent) + video.headers.orEmpty())
            val playback = ExoPlayer.Builder(context)
                .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, http)))
                .build()
            player = playback
            playback.volume = 0f
            playback.setVideoSurface(surface)
            playback.addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    result.complete(trackCheck(playback.currentTracks))
                }
                override fun onPlayerError(error: PlaybackException) {
                    if (isBlocking(error)) result.completeExceptionally(error)
                    else result.complete(classify("start video", error))
                }
            })
            playback.setMediaItem(MediaItem.Builder().setUri(video.source).setMimeType(video.type)
                .setSubtitleConfigurations(video.subtitles.map(::subtitleConfiguration)).build())
            playback.prepare()
            playback.play()
            withTimeoutOrNull(FRAME_MS) { result.await() } ?: Check("start video: first-frame timeout")
        } finally {
            try { player?.release() } finally { surface.release(); texture.release() }
        }
    }

    private fun trackCheck(tracks: Tracks): Check {
        val supported = tracks.groups.flatMap { group ->
            (0 until group.length).filter { group.isTrackSupported(it) }
                .map { group.type to group.getTrackFormat(it) }
        }
        val audio = supported.filter { (type, format) ->
            type == C.TRACK_TYPE_AUDIO && format.roleFlags and (C.ROLE_FLAG_COMMENTARY or C.ROLE_FLAG_DESCRIBES_VIDEO) == 0
        }.map { (_, format) -> format.language to format.label }
        val english = when (audioEvidence(audio)) {
            AudioEvidence.ENGLISH -> "yes"
            AudioEvidence.OTHER -> "no"
            AudioEvidence.UNKNOWN -> "unknown"
        }
        val captions = supported.any { (type, format) -> type == C.TRACK_TYPE_TEXT && isEnglishDialogueSubtitle(format) }
        val languageCodes = audio.map { languageCode(it.first.orEmpty()) }.filter { it.matches(Regex("[a-z]{2,3}")) }.distinct()
        return Check("first frame" + languageCodes.joinToString(",").let { if (it.isNotEmpty()) " · audio=$it" else "" },
            english, if (captions) "yes" else "not observed")
    }

    @OptIn(UnstableApi::class)
    private fun isBlocking(error: Throwable): Boolean =
        ServerAvailability.classify(0, 0, "probe", error).kind in setOf("authorization", "rate-limit")

    @OptIn(UnstableApi::class)
    private fun classify(stage: String, error: Throwable): Check {
        val failure = ServerAvailability.classify(0, 0, stage, error)
        return Check("$stage: ${failure.kind}" + (failure.status?.let { " (HTTP $it)" } ?: ""))
    }

    @OptIn(UnstableApi::class)
    private fun applyCooldown(error: Throwable) {
        if (ServerAvailability.classify(0, 0, "request", error).kind != "rate-limit") return
        val retry = generateSequence(error) { it.cause }.take(8).firstNotNullOfOrNull {
            when (it) {
                is retrofit2.HttpException -> it.response()?.headers()?.get("Retry-After")
                is HttpDataSource.InvalidResponseCodeException -> it.headerFields.entries
                    .firstOrNull { entry -> entry.key.equals("Retry-After", true) }?.value?.firstOrNull()
                else -> null
            }
        }
        val now = System.currentTimeMillis()
        val delayMs = retry?.toLongOrNull()?.coerceIn(0, Long.MAX_VALUE / 1_000L - now / 1_000L)?.times(1_000)
            ?: retry?.let { runCatching { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - now }.getOrNull() }
            ?: 0L
        val until = now + maxOf(15 * 60_000, delayMs)
        prefs.edit().putLong("cooldown_until", until).apply()
        throw CoolingDown(until)
    }

    private suspend fun append(mode: Mode, title: KidTitle, seen: MutableMap<String, Row>, key: String, value: Check) {
        val row = Row(key, value.status, value.englishAudio, value.englishText)
        withContext(Dispatchers.IO) {
            directory(mode).mkdirs()
            val json = JSONObject().put("key", key).put("title", title.name.line()).put("status", value.status)
                .put("audio", value.englishAudio).put("text", value.englishText).put("at", System.currentTimeMillis())
            journal(mode, title).appendText(json.toString() + "\n")
        }
        // Retain only terminal, retryable checkpoints; a rate limit must not look completed.
        if (!row.status.contains("rate-limit") && !row.status.startsWith("deferred:")) seen[key] = row
    }

    private fun rows(file: File): List<Row> {
        if (!file.exists()) return emptyList()
        return file.useLines { lines -> lines.mapNotNull { line ->
            runCatching { JSONObject(line) }.getOrNull()?.let {
                Row(it.getString("key"), it.getString("status"), it.getString("audio"), it.getString("text"))
            }
        }.filterNot { it.status.contains("rate-limit") || it.status.startsWith("deferred:") }.toList() }
    }

    suspend fun recent(mode: Mode): String = withContext(Dispatchers.IO) {
        val latest = journals(mode).sortedByDescending(File::lastModified).take(4).reversed()
        if (latest.isEmpty()) return@withContext "No report yet."
        val tail = ArrayDeque<String>()
        latest.forEach { file -> file.useLines { lines -> lines.forEach {
            tail.addLast(it)
            if (tail.size > 45) tail.removeFirst()
        } } }
        buildString { header(this); render(tail.asSequence(), this) }
    }

    suspend fun report(mode: Mode): File = withContext(Dispatchers.IO) {
        val snapshot = File.createTempFile("kidflix-playback-", ".txt", context.cacheDir)
        try {
            snapshot.bufferedWriter().use { output ->
                header(output)
                journals(mode).sortedBy { it.name }.forEach { file ->
                    file.useLines { render(it, output) }
                }
            }
            snapshot
        } catch (failure: Exception) {
            snapshot.delete()
            throw failure
        }
    }

    suspend fun reset(mode: Mode) = withContext(Dispatchers.IO) { directory(mode).deleteRecursively() }

    private fun header(output: Appendable) {
        output.appendLine("KidFlix playback diagnostics")
        output.appendLine("First frame is a point-in-time check, not proof of full playback.")
        output.appendLine("No candidate means this route returned none, not that the title is unavailable everywhere.")
        output.appendLine("English text not observed can include captions not loaded in the probe window.")
        output.appendLine("Title / identity / source / outcome / English audio / English text")
    }

    private fun render(lines: Sequence<String>, output: Appendable) {
        lines.forEach { line ->
            val row = runCatching { JSONObject(line) }.getOrNull() ?: return@forEach
            output.appendLine(listOf(row.optString("title"), row.optString("key"), row.optString("status"),
                row.optString("audio"), row.optString("text")).joinToString(" | ") { it.line() })
        }
    }

    private fun String.line() = replace(Regex("[\\p{Cntrl}|]"), " ").take(240)

    private companion object {
        const val PACE_MS = 2_500L
        const val LOOKUP_MS = 25_000L
        const val FRAME_MS = 14_000L
    }
}
