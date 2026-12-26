package com.streamflixreborn.streamflix.utils


import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import com.streamflixreborn.streamflix.providers.TmdbProvider
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collect
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.C
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.MappingTrackSelector.MappedTrackInfo
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.preload.DefaultPreloadManager
import androidx.media3.exoplayer.source.preload.PreloadException
import androidx.media3.exoplayer.source.preload.PreloadManagerListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.streamflixreborn.streamflix.StreamFlixApp
import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.providers.CineHaxProvider
import com.streamflixreborn.streamflix.providers.Provider
import com.streamflixreborn.streamflix.providers.RidomoviesProvider
import com.streamflixreborn.streamflix.providers.SerienStreamProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.internal.userAgent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal interface CacheableFixture

internal interface FixtureValidation : CacheableFixture {
    suspend fun validate(media: Video): Boolean
}

object ServerAvailability {
    enum class Availability { SEARCHING, PREPARED, NO_ELIGIBLE_MEDIA, TEMPORARY_FAILURE, CANCELLED, PLAYBACK_FAILED, CATALOG_ABSENT }

    data class Result(val servers: List<Video.Server> = emptyList(), val finished: Boolean = false,
                      val error: Exception? = null, val failures: List<Failure> = emptyList(), val playbackFailed: Boolean = false,
                      val catalogAbsent: Boolean = false, val fallbackSkipped: Boolean = false,
                      val coverageRefreshUsed: Boolean = false, internal val publication: Long = 0L,
                      val missedSources: List<String> = emptyList()) {
        fun searchMessage(): String = (missedSources.map { "$it didn’t find a playable stream" } +
            if (finished) emptyList() else listOf("Searching for playback…")).joinToString("\n")
        val availability get() = when {
            error is CancellationException -> Availability.CANCELLED
            servers.isNotEmpty() -> Availability.PREPARED
            !finished -> Availability.SEARCHING
            playbackFailed -> Availability.PLAYBACK_FAILED
            error != null || failures.isNotEmpty() -> Availability.TEMPORARY_FAILURE
            catalogAbsent -> Availability.CATALOG_ABSENT
            else -> Availability.NO_ELIGIBLE_MEDIA
        }
        val confirmedMissing get() = availability == Availability.CATALOG_ABSENT
    }

    private data class Key(val provider: Any, val language: String, val id: String, val series: String?, val season: Int?, val episode: Int?)
    private class Session(val key: Key, val result: MutableStateFlow<Result>, val job: Job,
                          val demand: PreferredAudioDemand) {
        var players = 0
        var promoted = false
        val idle get() = players == 0 && result.subscriptionCount.value == 0
    }

    internal data class Budget(val totalMs: Long = 90_000, val speculativeMs: Long = 12_000, val handoffMs: Long = 2_000,
                               val now: () -> Long = ::monotonicMs)
    @Volatile internal var budget = Budget()
    internal data class Timing(val request: Long, val candidate: Int, val stage: String, val queuedUs: Long, val executionUs: Long)
    @Volatile internal var timings: ((Timing) -> Unit)? = null

    private suspend inline fun <T> Semaphore.measure(request: Long, index: Int, stage: String, block: () -> T): T {
        val queued = System.nanoTime()
        var started = 0L
        try {
            return withPermit {
                started = System.nanoTime()
                block()
            }
        } finally {
            val end = System.nanoTime()
            val start = if (started == 0L) end else started
            val sample = Timing(request, index, stage, (start - queued) / 1000, (end - start) / 1000)
            timings?.invoke(sample)
        }
    }

    private class UnsupportedAudioFormat : java.io.IOException("No supported mapped audio")
    private const val EXTRACTION_TIMEOUT_MS = 35_000L
    private const val PRELOAD_TIMEOUT_MS = 15_000L
    private const val TAG = "ServerAvailability"
    data class Failure(val request: Long, val candidate: Int, val stage: String, val kind: String, val status: Int?, val cause: String)
    private val requestIds = java.util.concurrent.atomic.AtomicLong()
    internal fun classify(request: Long, candidate: Int, stage: String, error: Throwable): Failure {
        val causes = generateSequence(error) { it.cause }.take(8).toList()
        val status = causes.filterIsInstance<retrofit2.HttpException>().firstOrNull()?.code()
            ?: causes.filterIsInstance<MetadataHttpFailure>().firstOrNull()?.status
            ?: causes.filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
        val kind = when {
            causes.any { it is kotlinx.coroutines.TimeoutCancellationException } -> "timeout"
            causes.any { it is CancellationException } -> "cancelled"
            causes.any { it is MissingApiConfiguration } -> "configuration"
            causes.any { it is UnsupportedProviderResponse } -> "unsupported-response"
            causes.any { it is SecurityException } -> "authorization"
            causes.any { it is java.io.FileNotFoundException } -> "file-missing"
            causes.any { it is ProviderRateLimit } -> "rate-limit"
            status == 401 || status == 403 -> "authorization"
            status == 429 -> "rate-limit"
            status == 404 || status == 410 -> "missing"
            status != null -> "http"
            causes.any { it is com.google.gson.JsonParseException || it is java.io.EOFException } -> "malformed"
            causes.any { it is java.net.SocketTimeoutException } -> "timeout"
            causes.any { it is androidx.media3.common.ParserException || it is UnsupportedAudioFormat } -> "format"
            causes.any { it is IllegalArgumentException } -> "metadata"
            causes.any { it is java.io.IOException } -> "transport"
            else -> stage
        }
        return Failure(request, candidate, stage, kind, status, causes.last().javaClass.simpleName)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val slots = Semaphore(3)
    private val bufferSlot = Semaphore(1)
    private val active = mutableMapOf<Key, Session>()
    private val cache = LinkedHashMap<Key, Session>(4, 0.75f, true)
    private val discoverySlots = Semaphore(3)

    @Synchronized internal fun outcome(server: Video.Server, value: Outcome) {
        val candidate = server.candidate ?: return
        candidate.record(value)
        if (value != Outcome.FAILED) return
        // Reference identity guards a newer resolution with identical descriptor fields.
        (active.values + cache.values).forEach { session ->
            session.result.update { state ->
                if (state.servers.none { it === server }) state
                else state.copy(playbackFailed = true, servers = state.servers.filterNot { it === server }, publication = state.publication + 1)
            }
            session.demand.changed()
        }
        // Retain incomplete coverage metadata even when the failed target was the last candidate.
        cache.entries.removeAll { it.value.result.value.let { result -> result.servers.isEmpty() && !result.fallbackSkipped } }
    }

    private fun Session.prune(): StateFlow<Result> {
        result.update { state ->
            val fresh = state.servers.filter { it.fresh() }
            if (fresh.size == state.servers.size) state else state.copy(servers = fresh, publication = state.publication + 1)
        }
        return result
    }

    @Synchronized fun invalidate() {
        cache.clear()
        val obsolete = active.values.toList()
        active.clear()
        obsolete.forEach { terminate(it, CancellationException("Provider invalidated")) }
    }

    private fun terminate(session: Session, error: Exception) {
        if (active[session.key] === session) active.remove(session.key)
        session.result.update {
            if (it.finished) it else it.copy(finished = true, error = error,
                servers = if (error is CancellationException) emptyList() else it.servers)
        }
        session.job.cancel()
    }

    /** Acquire before collecting. A KidFlix preflight may release just before the fragment joins. */
    internal fun playback(provider: Provider, id: String, videoType: Video.Type, refresh: Boolean = false,
                          preferredIntent: TrackIntent? = null,
                          eligible: (Video.Server) -> Boolean = { true },
                          onIntentChange: ((TrackIntent?) -> Unit) -> Unit = {},
                          onSnapshot: (StateFlow<Result>) -> Unit = {}) = flow {
        val demandId = requestIds.incrementAndGet()
        val (result, lease) = synchronized(this@ServerAvailability) {
            val result = prefetchInternal(provider, id, videoType, refresh, preferredIntent, eligible)
            val lease = active.values.firstOrNull { it.result === result }
            if (lease != null) {
                lease.players++
                lease.demand.add(demandId, preferredIntent, eligible)
                lease.promoted = true
                if (active.size > 2) {
                    active.values.filter { it !== lease && it.idle && !it.promoted }.forEach {
                        terminate(it, CancellationException("Playback priority"))
                    }
                }
            }
            result to lease
        }
        try {
            if (lease != null) onIntentChange { intent ->
                lease.demand.update(demandId, intent)
            }
            onSnapshot(result)
            emitAll(result)
        } finally {
            synchronized(this@ServerAvailability) {
                if (lease != null) {
                    lease.players--
                    lease.demand.remove(demandId)
                }
            }
        }
    }

    @Synchronized
    fun prefetch(provider: Provider, id: String, videoType: Video.Type, refresh: Boolean = false): StateFlow<Result> =
        prefetchInternal(provider, id, videoType, refresh, null)

    private fun prefetchInternal(provider: Provider, id: String, videoType: Video.Type, refresh: Boolean,
                                 preferredIntent: TrackIntent?, eligible: (Video.Server) -> Boolean = { true }): StateFlow<Result> {
        val episode = videoType as? Video.Type.Episode
        val key = Key(if (provider is TmdbProvider) provider.name else provider, provider.language, id, episode?.tvShow?.id, episode?.season?.number, episode?.number)
        // A terminal result can be observed before invokeOnCompletion acquires this lock.
        // Reconcile it here as well; never join a finished producer as if it were active.
        active[key]?.let { session ->
            if (!session.result.value.finished) return session.prune()
            active.remove(key)
            val terminal = session.prune().value
            if ((provider is TmdbProvider || provider is CacheableFixture) &&
                terminal.error !is CancellationException &&
                (terminal.servers.isNotEmpty() || terminal.fallbackSkipped)) {
                cache[key] = session
                if (cache.size > 4) cache.remove(cache.keys.first())
            } else if (!refresh && terminal.error !is CancellationException && terminal.servers.any(eligible)) {
                return session.result
            }
            // An empty terminal result belongs to the previous request. A retry
            // must start discovery even if the completion callback is still waiting.
        }
        var seed = emptyList<Video.Server>()
        var coverageRefreshUsed = false
        cache[key]?.let {
            val cached = it.prune().value
            val incomplete = provider is TmdbProvider && com.streamflixreborn.streamflix.BuildConfig.FLAVOR == "kidflix" &&
                cached.fallbackSkipped && !cached.coverageRefreshUsed &&
                cached.servers.none { server -> eligible(server) && server.meetsPreferredAudio(preferredIntent) }
            if (!refresh && !incomplete && cached.servers.any(eligible)) return it.result
            if (incomplete) {
                seed = cached.servers
                coverageRefreshUsed = true
            }
            cache.remove(key)
        }
        if (active.size >= 8) {
            val idle = active.values.firstOrNull { it.idle && !it.promoted }
                ?: return MutableStateFlow(Result(finished = true, error = java.io.IOException("Discovery busy")))
            terminate(idle, CancellationException("Capacity"))
        }
        val result = MutableStateFlow(Result(servers = seed, coverageRefreshUsed = coverageRefreshUsed))
        val demand = PreferredAudioDemand(preferredIntent)
        val request = requestIds.incrementAndGet()
        fun missed(label: String) {
            val name = label.replace(Regex("\\s+"), " ").trim().take(48)
            if (name.isEmpty()) return
            result.update { state ->
                if (state.finished || state.servers.isNotEmpty() || name in state.missedSources) state
                else state.copy(missedSources = (state.missedSources + name).takeLast(3))
            }
        }
        fun record(index: Int, stage: String, cause: Throwable) {
            val failure = classify(request, index, stage, cause)
            if (com.streamflixreborn.streamflix.BuildConfig.FLAVOR == "kidflix" && failure.status != null) {
                val url = (cause as? retrofit2.HttpException)?.response()?.raw()?.request?.url
                val step = when (url?.host) {
                    "primesrc.me" -> if (url.encodedPath == "/api/v1/l") "PrimeSrc link" else "PrimeSrc discovery"
                    "ridomovie.to" -> if (url.encodedPath == "/api/search") "Ridomovie search" else "Ridomovie details"
                    else -> null
                }
                if (step != null) Log.w(TAG, "$step request=$request candidate=$index HTTP ${failure.status}")
            }
            if (provider !is FixtureValidation && Log.isLoggable(TAG, Log.WARN)) Log.w(TAG, failure.toString())
            result.update { if (it.finished) it else it.copy(failures = (it.failures + failure).takeLast(8)) }
        }
        val limits = budget
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            discoverySlots.measure(request, 0, "session") {
                try {
                    val seen = mutableSetOf<String>()
                    val deferredProviders = mutableSetOf<Provider>()
                    fun defer(owner: Provider) {
                        synchronized(deferredProviders) { deferredProviders.add(owner) }
                        demand.changed()
                    }
                    val skippedAgain = java.util.concurrent.atomic.AtomicBoolean()
                    fun markSkipped() {
                        result.update { if (it.finished) it else it.copy(fallbackSkipped = true) }
                    }
                    fun CoroutineScope.processBatch(owner: Provider, candidates: List<Video.Server>) {
                        if (provider is SerienStreamProvider && candidates.any {
                                android.net.Uri.parse(it.id).host?.equals(android.net.Uri.parse(provider.baseUrl).host, true) == true
                            }) {
                            result.update { if (it.finished) it else Result(candidates, finished = true) }
                            return
                        }
                        candidates.forEach { server ->
                            val label = if (owner === provider) server.name else "${owner.name} · ${server.name}"
                            val affinity = identity(owner.javaClass.name, owner.language,
                                server.resolver?.name.orEmpty())
                            val descriptor = identity(key.language, key.id, key.series.orEmpty(),
                                key.season?.toString().orEmpty(), key.episode?.toString().orEmpty(), affinity,
                                server.id, server.src, server.video?.presentationIdentity().orEmpty(),
                                if (server.src.isBlank()) server.name else "")
                            val index = synchronized(seen) {
                                if (!seen.add(descriptor)) return@forEach
                                seen.size
                            }
                            if (server.name == "2Embed") Log.i(TAG, "2Embed request=$request candidate=$index")
                            launch {
                                // The shared validation queue can outlive a temporary URL.
                                // Refresh once within the existing discovery deadline. Never
                                // extend the lifetime of an already resolved representation.
                                var accepted = false
                                for (attempt in 0..1) {
                                    var expired = false
                                    val video = slots.measure(request, index, "resolution") {
                                        try {
                                            withTimeoutOrNull(EXTRACTION_TIMEOUT_MS) {
                                                if (provider is TmdbProvider && owner === RidomoviesProvider) {
                                                    RidomoviesProvider.getKidflixVideo(server)
                                                } else owner.getVideo(server)
                                            }.also {
                                                if (it == null) record(index, "extraction", java.net.SocketTimeoutException())
                                            }
                                        } catch (cancel: CancellationException) {
                                            throw cancel
                                        } catch (error: Exception) {
                                            record(index, "extraction", error)
                                            null
                                        }
                                    } ?: run { missed(label); return@launch }

                                    val resolvedAt = limits.now()
                                    for ((variant, media) in video.representations().withIndex()) {
                                        val token = identity(descriptor, media.presentationIdentity())
                                        // Keep the already-published fresh object; don't replace it with an
                                        // equal descriptor merely because another discovery resolved it again.
                                        if (result.value.servers.any { it.selectionId == token && it.fresh() }) continue
                                        val candidate = PlaybackCandidate(
                                            index, variant, token, affinity, request,
                                            primary = com.streamflixreborn.streamflix.BuildConfig.FLAVOR == "kidflix" && provider is TmdbProvider &&
                                                (owner === RidomoviesProvider || owner === CineHaxProvider),
                                        )
                                        candidate.resolved(resolvedAt)
                                        if (media.source.isBlank()) {
                                            record(index, "extraction", IllegalArgumentException())
                                            continue
                                        }
                                        val prepared = try {
                                            bufferSlot.measure(request, index, "validation") {
                                                if (owner is FixtureValidation) owner.validate(media).also {
                                                    if (!it) record(index, "validation", java.io.IOException("Fixture rejected"))
                                                }
                                                else playable(media, candidate) { record(index, "validation", it) }
                                            }
                                        } catch (cancel: CancellationException) {
                                            throw cancel
                                        } catch (error: Exception) {
                                            record(index, "validation", error)
                                            false
                                        }
                                        if (!prepared) {
                                            candidate.record(Outcome.FAILED)
                                            continue
                                        }
                                        candidate.record(Outcome.PREPARED)
                                        if (!candidate.reusable(limits.now())) {
                                            expired = true
                                            continue
                                        }
                                        accepted = true
                                        val checked = server.copy(name = label, preparedSelectionId = token).also {
                                            it.video = media
                                            it.resolver = server.resolver
                                            it.candidate = candidate
                                        }
                                        result.update { state ->
                                            if (state.finished || state.servers.any { it.selectionId == token && it.fresh() }) state
                                            else state.copy(
                                                servers = (state.servers.filterNot { it.selectionId == checked.selectionId } + checked)
                                                    .sortedWith(if (com.streamflixreborn.streamflix.BuildConfig.FLAVOR == "kidflix") selectionOrder else sourceOrder),
                                                publication = state.publication + 1)
                                        }
                                    }
                                    if (accepted || !expired) break
                                }
                                if (!accepted) missed(label)
                            }
                        }
                    }
                    val cineHaxEarly = com.streamflixreborn.streamflix.BuildConfig.FLAVOR == "kidflix" && provider is TmdbProvider &&
                        provider.language.substringBefore('-').equals("en", true)
                    val earlySources = if (cineHaxEarly) setOf<Provider>(CineHaxProvider) else emptySet()
                    coroutineScope {
                        // A slow primary request must not hold back never-started lookups
                        // after failure or a lease change. Claim each deferred owner once.
                        launch {
                            demand.watchCoverage {
                                if (result.value.finished || !demand.needs(result.value.servers)) return@watchCoverage
                                val pending = synchronized(deferredProviders) {
                                    deferredProviders.toSet().also { deferredProviders.clear() }
                                }
                                if (pending.isEmpty()) return@watchCoverage
                                MatchedSources.discover(videoType, { demand.needs(result.value.servers) },
                                    { record(0, "fallback", it) }, skipped = { skippedAgain.set(true); markSkipped() },
                                    retryOnly = pending, excluded = earlySources
                                ) { owner, matches -> processBatch(owner, matches) }
                            }
                        }
                        coroutineScope {
                            channelFlow<Pair<Provider, List<Video.Server>>> {
                                if (provider is TmdbProvider && com.streamflixreborn.streamflix.BuildConfig.FLAVOR == "kidflix") {
                                    if (cineHaxEarly) {
                                        launch {
                                            try {
                                                val matches = withTimeoutOrNull(12_000L) {
                                                    CineHaxProvider.findKidflixServers(videoType).ifEmpty {
                                                        MatchedSources.lookup(CineHaxProvider, videoType)
                                                    }
                                                } ?: throw java.net.SocketTimeoutException()
                                                if (matches.isNotEmpty()) send(CineHaxProvider to matches)
                                            } catch (cancel: CancellationException) {
                                                throw cancel
                                            } catch (error: Exception) {
                                                record(0, "discovery", error)
                                            }
                                        }
                                        launch {
                                            try {
                                                val matches = withTimeoutOrNull(15_000L) {
                                                    RidomoviesProvider.findKidflixServers(videoType)
                                                } ?: throw java.net.SocketTimeoutException()
                                                if (matches.isNotEmpty()) send(RidomoviesProvider to matches) else missed("Ridomovie")
                                            } catch (cancel: CancellationException) {
                                                throw cancel
                                            } catch (error: Exception) {
                                                missed("Ridomovie")
                                                record(0, "discovery", error)
                                            }
                                        }
                                    }
                                    launch {
                                        MatchedSources.discover(videoType, { demand.needs(result.value.servers) },
                                            { record(0, "fallback", it) },
                                            skipped = ::markSkipped, deferred = ::defer, excluded = earlySources
                                        ) { owner, matches ->
                                            send(owner to matches)
                                        }
                                    }
                                }
                                // A primary lookup failure must not cancel fallback discovery or validation
                                // of an already published batch.
                                try {
                                    val enumStart = System.nanoTime()
                                    val candidates = withTimeoutOrNull(60_000L) {
                                        if (provider is TmdbProvider) {
                                            provider.discoverServers(id, videoType, { record(0, "discovery", it) }, ::missed) { send(provider to it) }
                                        } else provider.getServers(id, SeriesGroups.native(provider, videoType))
                                    } ?: throw java.net.SocketTimeoutException("Source discovery timed out")
                                    timings?.invoke(Timing(request, 0, "enumeration", 0, (System.nanoTime() - enumStart) / 1000))
                                    send(provider to candidates)
                                } catch (cancel: CancellationException) {
                                    throw cancel
                                } catch (error: Exception) {
                                    if (provider !is TmdbProvider || com.streamflixreborn.streamflix.BuildConfig.FLAVOR != "kidflix") throw error
                                    record(0, "discovery", error)
                                    result.update { if (it.finished) it else it.copy(error = error) }
                                }
                            }.collect { (owner, candidates) ->
                                processBatch(owner, candidates)
                            }
                        }
                        demand.finishCoverage()
                    }
                    result.update { state ->
                        if (state.finished) state else state.copy(
                            finished = true,
                            fallbackSkipped = deferredProviders.isNotEmpty() || skippedAgain.get(),
                            error = when {
                                state.servers.isNotEmpty() -> null
                                seen.isNotEmpty() -> java.io.IOException("All playback candidates failed")
                                else -> state.error
                            }
                        )
                    }
                } catch (cancel: CancellationException) {
                    result.update { if (it.finished) it else it.copy(finished = true, error = it.error ?: cancel) }
                    throw cancel
                } catch (error: Exception) {
                    record(0, "discovery", error)
                    result.update { if (it.finished) it else it.copy(finished = true, error = error) }
                }
            }
        }
        val session = Session(key, result, job, demand)
        active[key] = session
        // A separate timer publishes the terminal result even when a provider blocks cancellation.
        val deadline = scope.launch {
            delay(limits.totalMs)
            synchronized(this@ServerAvailability) {
                if (active[key] === session) terminate(session, java.net.SocketTimeoutException("Discovery budget"))
            }
        }
        val ownership = scope.launch {
            result.subscriptionCount.collectLatest { count ->
                if (count != 0) return@collectLatest
                val promoted = synchronized(this@ServerAvailability) { session.promoted }
                delay(if (promoted) limits.handoffMs else limits.speculativeMs)
                synchronized(this@ServerAvailability) {
                    if (active[key] === session && session.idle)
                        terminate(session, CancellationException("Unobserved discovery"))
                }
            }
        }
        job.invokeOnCompletion { cause ->
            deadline.cancel()
            ownership.cancel()
            if (cause != null) result.update { if (it.finished) it else it.copy(finished = true,
                error = cause as? Exception ?: java.io.IOException("Discovery stopped")) }
            synchronized(this@ServerAvailability) {
                if (active[key] === session) {
                    active.remove(key)
                    if (cause == null && (provider is TmdbProvider || provider is CacheableFixture) &&
                        (result.value.servers.isNotEmpty() || result.value.fallbackSkipped) &&
                        result.value.error !is CancellationException) {
                        cache[key] = session
                        if (cache.size > 4) cache.remove(cache.keys.first())
                    }
                }
            }
        }
        job.start()
        return result
    }

    private suspend fun playable(video: Video, candidate: PlaybackCandidate, failure: (Throwable) -> Unit): Boolean = withContext(Dispatchers.Main.immediate) {
        val context = StreamFlixApp.instance
        val http = PlaybackHttp.factory { video }
            .setDefaultRequestProperties(mapOf("User-Agent" to userAgent) + video.headers.orEmpty())
        val data = DefaultDataSource.Factory(context, http)
        val unsupportedAudio = java.util.concurrent.atomic.AtomicBoolean()
        val builder = DefaultPreloadManager.Builder(context) {
            DefaultPreloadManager.PreloadStatus.TRACKS_SELECTED
        }
            .setMediaSourceFactory(DefaultMediaSourceFactory(data))
        run {
            // Inspect the tracks already mapped by Media3 without a second manifest request.
            builder.setTrackSelectorFactory { ctx ->
                object : DefaultTrackSelector(ctx) {
                    override fun selectAllTracks(
                        info: MappedTrackInfo, supports: Array<Array<IntArray>>,
                        mixed: IntArray, params: DefaultTrackSelector.Parameters
                    ) = super.selectAllTracks(info, supports, mixed, params).also {
                        val support = mutableListOf<Int>()
                        val unmapped = info.unmappedTrackGroups
                        val unmappedAudio = (0 until unmapped.length).any { unmapped[it].type == C.TRACK_TYPE_AUDIO }
                        fun observe(group: androidx.media3.common.TrackGroup, r: Int, g: Int, t: Int, code: Int?) {
                            if (!com.streamflixreborn.streamflix.BuildConfig.DEBUG) return
                            val format = group.getFormat(t)
                            val lang = normalizedLanguageTag(format.language.orEmpty()).ifBlank { "unknown" }
                            Log.d("PlaybackTracks", "request=${candidate.requestId} candidate=${candidate.order} " +
                                "variant=${candidate.representation} event=preload renderer=$r group=$g track=$t " +
                                "type=${group.type} language=$lang roles=${format.roleFlags} flags=${format.selectionFlags} " +
                                "channels=${format.channelCount} labelPresent=${!format.label.isNullOrBlank()} support=${code ?: "unmapped"}")
                        }
                        for (g in 0 until unmapped.length) {
                            val group = unmapped[g]
                            if (group.type == C.TRACK_TYPE_AUDIO || group.type == C.TRACK_TYPE_TEXT)
                                for (t in 0 until group.length) observe(group, -1, g, t, null)
                        }
                        val inventory = mutableListOf<TrackIntent>()
                        var englishText = false
                        val tracks = buildList<Pair<String?, String?>> {
                            for (r in 0 until info.rendererCount) {
                                val audioRenderer = info.getRendererType(r) == C.TRACK_TYPE_AUDIO
                                if (!audioRenderer && info.getRendererType(r) != C.TRACK_TYPE_TEXT) continue
                                val groups = info.getTrackGroups(r)
                                for (g in 0 until groups.length) {
                                    val group = groups[g]
                                    for (t in 0 until group.length) {
                                        val code = info.getTrackSupport(r, g, t)
                                        observe(group, r, g, t, code)
                                        if (!audioRenderer) {
                                            if (code == C.FORMAT_HANDLED &&
                                                isEnglishDialogueSubtitle(group.getFormat(t))) englishText = true
                                            continue
                                        }
                                        support.add(code)
                                        if (code != C.FORMAT_HANDLED) continue
                                        val format = group.getFormat(t)
                                        inventory.add(SeriesTrackPreferences.describe(format))
                                        val nonDialogue = C.ROLE_FLAG_COMMENTARY or C.ROLE_FLAG_DESCRIBES_VIDEO
                                        if (format.roleFlags and nonDialogue != 0) continue
                                        add(format.language to format.label)
                                    }
                                }
                            }
                        }
                        unsupportedAudio.set(definitivelyUnsupportedAudio(support, unmappedAudio))
                        candidate.supportedAudioTracks = inventory.toList()
                        candidate.supportedAudioLanguages = tracks.mapNotNull { languageCode(it.first.orEmpty()).takeIf(String::isNotEmpty) }.toSet()
                        candidate.hasEnglishSubtitles = englishText || video.subtitles.any { subtitle ->
                            isEnglishDialogueSubtitle(subtitle.language, subtitle.label,
                                subtitle.forced || subtitle.roleFlags and C.ROLE_FLAG_COMMENTARY != 0)
                        }
                        candidate.audio = audioEvidence(tracks)
                    }
                }
            }
        }
        val preloadManager = builder.build()
        try {
            val ready = CompletableDeferred<Boolean>()
            preloadManager.addListener(object : PreloadManagerListener {
                override fun onCompleted(mediaItem: MediaItem) {
                    ready.complete(true)
                }

                override fun onError(exception: PreloadException) {
                    failure(exception)
                    ready.complete(false)
                }
            })
            val mediaItem = MediaItem.Builder()
                .setUri(video.source)
                .setMimeType(video.type)
                .build()
            preloadManager.add(mediaItem, 0)
            preloadManager.invalidate()
            val result = withTimeoutOrNull(PRELOAD_TIMEOUT_MS) { ready.await() }
            if (result == null) failure(java.net.SocketTimeoutException())
            if (result == true && unsupportedAudio.get()) {
                failure(UnsupportedAudioFormat())
                return@withContext false
            }
            if (result == true && Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, "preload passed")
            result == true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            failure(error)
            false
        } finally {
            preloadManager.release()
        }
    }
}

internal object DiscoveryReuse {
    fun accept(refresh: Boolean, fresh: Boolean, finished: Boolean, active: Boolean) =
        if (finished) fresh && !refresh else active
}
