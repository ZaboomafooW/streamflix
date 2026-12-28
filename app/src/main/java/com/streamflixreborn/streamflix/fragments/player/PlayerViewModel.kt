package com.streamflixreborn.streamflix.fragments.player


import com.streamflixreborn.streamflix.utils.selectionId
import com.streamflixreborn.streamflix.utils.languageCode
import com.streamflixreborn.streamflix.utils.TrackIntent
import com.streamflixreborn.streamflix.utils.dialogueLanguages
import com.streamflixreborn.streamflix.utils.representations

import com.streamflixreborn.streamflix.providers.Provider
import com.streamflixreborn.streamflix.utils.ServerAvailability
import com.streamflixreborn.streamflix.utils.Outcome
import com.streamflixreborn.streamflix.utils.fresh
import com.streamflixreborn.streamflix.utils.bestAutomaticCandidate
import com.streamflixreborn.streamflix.utils.monotonicMs
import com.streamflixreborn.streamflix.utils.AudioPreferenceWindow
import com.streamflixreborn.streamflix.utils.awaitDecisionChange
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.StateFlow
import com.streamflixreborn.streamflix.utils.meetsPreferredAudio
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.CustomTabHelper
import com.streamflixreborn.streamflix.utils.EpisodeManager
import com.streamflixreborn.streamflix.utils.OpenSubtitles
import com.streamflixreborn.streamflix.utils.UserPreferences
import com.streamflixreborn.streamflix.utils.format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import com.streamflixreborn.streamflix.utils.SubDL

class PlayerViewModel internal constructor(
    videoType: Video.Type,
    id: String,
    internal val host: PlaybackHost? = null,
) : ViewModel() {

    internal val deadlines = host?.limits ?: Deadlines(startupMs = 15_000, stallMs = 12_000)
    private val position = RecoveryPosition()
    internal val recoveryPositionMs get() = position.millis

    private val sourceMemory by lazy {
        com.streamflixreborn.streamflix.StreamFlixApp.instance
            .getSharedPreferences("confirmed_series_sources", android.content.Context.MODE_PRIVATE)
    }

    private fun memoryKey(): String? {
        if (host != null) return null
        val type = lastVideoType as? Video.Type.Episode ?: return null
        return seriesMemoryKey(discoveryProvider?.name ?: return null, type, audioLanguages().firstOrNull() ?: return null)
    }
    private val _state = MutableStateFlow<State>(State.LoadingServers)
    val state: Flow<State> = _state

    internal val sourceProgress = MutableStateFlow("")
    private val _subtitleState = MutableSharedFlow<SubtitleState>()
    val subtitleState: SharedFlow<SubtitleState> = _subtitleState

    private val _playPreviousOrNextEpisode = MutableSharedFlow<Video.Type.Episode>()
    val playPreviousOrNextEpisode: SharedFlow<Video.Type.Episode> = _playPreviousOrNextEpisode
    private val _availableServers = MutableStateFlow<List<Video.Server>>(emptyList())
    val availableServers = _availableServers.asStateFlow()
    private var publishAlternates: ((List<Video.Server>) -> Unit)? = null
    private var direct = false
    private var discovery: Job? = null
    private var automaticSelection: Job? = null
    private var preferenceWindow = AudioPreferenceWindow()
    private var videoRequest: Job? = null
    // Audio suitability is local to this title, not a transport failure.
    private val alternateAudio = linkedMapOf<String, Set<String>>()
    private var failedServers = newFailureSet()
    private val observedPrepared = mutableSetOf<String>()
    private var discoverySnapshot: StateFlow<ServerAvailability.Result>? = null
    private var updateDemand: ((com.streamflixreborn.streamflix.utils.TrackIntent?) -> Unit)? = null

    internal fun audioSelectionChanged() {
        if (!transitioning) updateDemand?.invoke(savedAudioIntent())
    }

    private var discoveryJoinedAt = 0L
    private var coverageRefreshRequested = false
    private var expiryRefreshRequested = false
    private var transitioning = false

    private fun newFailureSet(): MutableSet<String> =
        java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    private var lastVideoType: Video.Type? = null
    private var lastId: String? = null
    fun playEpisode(direction: Direction) {
        if (transitioning || _playPreviousOrNextEpisode.subscriptionCount.value == 0) return
        val current = lastVideoType as? Video.Type.Episode ?: return
        val ep = EpisodeManager.moveFrom(current, direction == Direction.NEXT) ?: return

        val nextEpisode = Video.Type.Episode(
            id = ep.id,
            number = ep.number,
            title = ep.title,
            poster = ep.poster,
            overview = ep.overview,
            tvShow = Video.Type.Episode.TvShow(
                id = ep.tvShow.id,
                title = ep.tvShow.title,
                poster = ep.tvShow.poster,
                banner = ep.tvShow.banner,
                releaseDate = ep.tvShow.releaseDate,
                imdbId = ep.tvShow.imdbId
            ),
            season = Video.Type.Episode.Season(
                number = ep.season.number,
                title = ep.season.title
            )
        )


        // A next/previous/autoplay transition supersedes the current decision before
        // navigation (and its asynchronous fragment teardown) can run.
        transitioning = true
        cancelOwnedPlayback()
        viewModelScope.launch {
            _playPreviousOrNextEpisode.emit(nextEpisode)
        }
    }

    enum class Direction { PREVIOUS, NEXT }
    fun playPreviousEpisode() =
        playEpisode(Direction.PREVIOUS)

    fun playNextEpisode() =
        playEpisode(Direction.NEXT)

    fun autoplayNextEpisode() {
        if (UserPreferences.autoplay) {
            playEpisode(Direction.NEXT)
        }
    }

    private fun nowMs() = host?.nowMs() ?: monotonicMs()
    private var discoveryStarted = 0L
    internal class Attempt(val state: State.SuccessLoadingVideo) {
        val tracker = PlaybackConfirmationTracker()
        val server get() = state.server
    }
    private val attempts = AttemptOwner<Attempt>()

    private fun cancelOwnedPlayback() {
        requests.beginDiscovery()
        cancelSubtitleDownload()
        attempts.clear()
        discovery?.cancel()
        automaticSelection?.cancel()
        videoRequest?.cancel()
    }

    override fun onCleared() {
        transitioning = true
        cancelOwnedPlayback()
        super.onCleared()
    }

    internal fun beginAttempt(server: Video.Server): Attempt? {
        val state = _state.value as? State.SuccessLoadingVideo ?: return null
        if (transitioning || state.server !== server) return null
        return Attempt(state).also(attempts::install)
    }

    internal fun owns(attempt: Attempt) = !transitioning && attempts.owns(attempt) && _state.value === attempt.state

    internal fun endAttempt(attempt: Attempt) {
        attempts.retire(attempt)
    }

    internal fun firstFrame(attempt: Attempt) {
        if (!owns(attempt) || attempt.tracker.rendered) return
        attempt.tracker.firstFrame()
        host?.event("frame", attempt.server)
        ServerAvailability.outcome(attempt.server, Outcome.RENDERING)
        if (host == null && Log.isLoggable("Playback", Log.DEBUG)) {
            Log.d("Playback", "event=first_frame elapsedMs=${nowMs() - discoveryStarted}")
        }
    }

    internal fun recordSeek(attempt: Attempt, position: Long) {
        if (owns(attempt)) this.position.record(position, attempt.tracker.rendered, true)
    }

    internal fun observe(attempt: Attempt, playing: Boolean, position: Long,
                         selectedTracks: () -> List<TrackIntent> = { emptyList() }) {
        if (!owns(attempt)) return
        this.position.record(position, attempt.tracker.rendered, playing)
        if (attempt.tracker.sample(playing, position)) {
            memoryKey()?.let { key ->
                val selected = dialogueLanguages(selectedTracks())
                if (audioLanguages().firstOrNull()?.let(selected::contains) == true)
                    sourceMemory.edit().putString(key, attempt.server.seriesSource()).apply()
            }
            ServerAvailability.outcome(attempt.server, Outcome.CONFIRMED)
            host?.event("confirmed", attempt.server)
        }
    }

    internal fun completed(attempt: Attempt) {
        if (!owns(attempt)) return
        if (attempt.tracker.rendered) {
            ServerAvailability.outcome(attempt.server, Outcome.COMPLETED)
            host?.event("completed", attempt.server)
        } else if (host != null || discoveryProvider is com.streamflixreborn.streamflix.providers.TmdbProvider) {
            reportPlaybackFailure(attempt, PlaybackTimeout(PlaybackTimeout.Stage.FIRST_FRAME))
        }
    }

    private var subtitleSearch: Job? = null
    private var subtitleDownload: Job? = null
    private var downloadOwner: Any? = null

    internal fun cancelSubtitleDownload() {
        downloadOwner = null
        subtitleDownload?.cancel()
    }

    internal fun ownsDownload(owner: Any) = !transitioning && downloadOwner === owner
    private fun savedAudioIntent(): com.streamflixreborn.streamflix.utils.TrackIntent? {
        if (host != null) return null
        val series = (lastVideoType as? Video.Type.Episode)?.tvShow?.id
        val preferences = com.streamflixreborn.streamflix.utils.SeriesTrackPreferences
        val key = preferences.key(discoveryProvider?.name, series)
        return preferences.decode(preferences.read(com.streamflixreborn.streamflix.StreamFlixApp.instance, key, androidx.media3.common.C.TRACK_TYPE_AUDIO))
    }

    private fun defaultAudioLanguages(): List<String> {
        val provider = discoveryProvider
        if (host != null) return audioOrder(host.originalLanguage, host.directPlayback || com.streamflixreborn.streamflix.BuildConfig.FLAVOR == "kidflix")
        val original = lastVideoType?.let { com.streamflixreborn.streamflix.utils.TMDb3.originalAudioLanguage(it) }
        return if (provider is com.streamflixreborn.streamflix.providers.TmdbProvider)
            listOf(languageCode(savedAudioIntent()?.language.orEmpty()).ifBlank { "en" },
                languageCode(original.orEmpty())).filter(String::isNotEmpty).distinct()
        else listOfNotNull(provider?.language)
    }

    // The real player's supported group inventory can differ from preloading.
    // PlayerSettingsView applies an exact compatible saved-track override when it
    // exists. Keep the language defaults separate so absent intent cannot displace them.
    fun audioLanguages(): List<String> = defaultAudioLanguages()

    internal fun automaticEnglishSubtitleAudio(): String? {
        if (host != null || !usesTmdbPolicy() || UserPreferences.serverAutoSubtitlesDisabled) return null
        val prefs = com.streamflixreborn.streamflix.utils.SeriesTrackPreferences
        val series = (lastVideoType as? Video.Type.Episode)?.tvShow?.id
        val key = prefs.key(discoveryProvider?.name, series)
        if (prefs.read(com.streamflixreborn.streamflix.StreamFlixApp.instance, key, androidx.media3.common.C.TRACK_TYPE_TEXT) != null ||
            (key == null && !UserPreferences.subtitleName.isNullOrBlank())) return null
        return audioLanguages().takeIf { it.firstOrNull() == "en" }?.getOrNull(1)
    }
    private val requests = PlaybackRequestSessionGate()
    val discoveryProvider: Provider? = host?.provider ?: UserPreferences.currentProvider

    private fun eligible(server: Video.Server): Boolean =
        server.selectionId !in failedServers && server.fresh()

    private fun updateAvailable(result: ServerAvailability.Result): List<Video.Server> {
        observedPrepared.addAll(result.servers.map { it.selectionId })
        val available = result.servers.filter(::eligible)
        if (kidsTmdb()) {
            val intent = savedAudioIntent()
            val now = nowMs()
            available.filterNot { it.meetsPreferredAudio(intent) }
                .minOfOrNull { maxOf(discoveryJoinedAt, it.candidate?.preparedAtMs ?: now) }
                ?.let(preferenceWindow::observeFallback)
        }
        _availableServers.value = available
        return available
    }

    private fun terminalState(result: ServerAvailability.Result): State =
        if (result.error != null || result.playbackFailed || result.failures.isNotEmpty() || observedPrepared.isNotEmpty())
            State.FailedLoadingServers(result.error ?: java.io.IOException("No reusable playback candidates"))
        else State.SuccessLoadingServers(emptyList())

    /** A single coverage retry and a single expiry retry per decision. Neither restarts grace. */
    private fun refreshIfNeeded(result: ServerAvailability.Result, options: List<Video.Server>): Boolean {
        if (!result.finished || transitioning) return false
        if (direct) {
            if (options.isNotEmpty()) return false
            getServers(lastVideoType ?: return false, lastId ?: return false, refresh = true, retainFailures = true)
            return true
        }
        val coverage = kidsTmdb() && result.fallbackSkipped && !result.coverageRefreshUsed &&
            !coverageRefreshRequested && options.none { it.meetsPreferredAudio(savedAudioIntent()) } &&
            (options.isEmpty() || preferenceWindow.remaining(nowMs()) > 0)
        val expired = options.isEmpty() && !expiryRefreshRequested &&
            observedPrepared.any { it !in failedServers }
        if (!coverage && !expired) return false
        val type = lastVideoType ?: return false
        val id = lastId ?: return false
        if (coverage) coverageRefreshRequested = true
        if (expired) expiryRefreshRequested = true
        getServers(type, id, refresh = expired, retainFailures = true)
        return true
    }

    private fun getServers(videoType: Video.Type, id: String, refresh: Boolean = false, retainFailures: Boolean = false) {
        discoveryStarted = nowMs()
        val session = requests.beginDiscovery()
        cancelSubtitleDownload()
        attempts.clear()
        discovery?.cancel()
        automaticSelection?.cancel()
        videoRequest?.cancel()
        if (!retainFailures) {
            alternateAudio.clear()
            failedServers = newFailureSet()
            observedPrepared.clear()
            preferenceWindow = AudioPreferenceWindow()
            coverageRefreshRequested = false
            expiryRefreshRequested = false
            transitioning = false
        }
        updateDemand = null
        publishAlternates = null
        discoverySnapshot = null
        lastVideoType = videoType
        lastId = id
        _availableServers.value = emptyList()
        sourceProgress.value = "Searching for playback…"
        _state.value = State.LoadingServers
        val provider = discoveryProvider ?: run {
            _state.value = State.FailedLoadingServers(IllegalStateException("No provider selected"))
            return
        }
        val exclusions = failedServers
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            // November's player asks for descriptors first and resolves only the
            // selected source. Keep progressive discovery available for recovery.
            direct = false
            if ((host?.directPlayback ?: true) && !refresh) {
                val sources = DirectSources()
                val snapshot = MutableStateFlow(ServerAvailability.Result())
                publishAlternates = { batch ->
                    val expanded = sources.append(batch)
                    snapshot.value = snapshot.value.copy(servers = expanded)
                    _availableServers.value = expanded.filter(::eligible)
                }
                discoverDirect(provider, id, videoType).collect { batch ->
                    val servers = sources.append(batch)
                    if (servers.isNotEmpty()) requests.runIfCurrent(session) {
                        if (transitioning) return@runIfCurrent
                        val initial = !direct
                        direct = true
                        discoverySnapshot = snapshot
                        snapshot.value = ServerAvailability.Result(servers)
                        _availableServers.value = servers.filter(::eligible)
                        if (initial) {
                            sourceProgress.value = ""
                            _state.value = State.SuccessLoadingServers(servers)
                        }
                    }
                }
                if (direct) {
                    snapshot.value = snapshot.value.copy(finished = true)
                    return@launch
                }
            }
            var started = false
            ServerAvailability.playback(provider, id, videoType, refresh, savedAudioIntent(),
                eligible = { it.selectionId !in exclusions },
                onIntentChange = { update -> requests.runIfCurrent(session) { updateDemand = update } },
                onSnapshot = { snapshot -> requests.runIfCurrent(session) {
                    discoveryJoinedAt = nowMs()
                    discoverySnapshot = snapshot
                } }
            ).collect { result ->
                requests.runIfCurrent(session) {
                    if (transitioning) return@runIfCurrent
                    val available = updateAvailable(result)
                    if (!started) sourceProgress.value = if (available.isEmpty() && !result.finished) result.searchMessage() else ""
                    if (!started && available.isNotEmpty()) {
                        started = true
                        _state.value = State.SuccessLoadingServers(available)
                    } else if (!started && result.finished) {
                        if (!refreshIfNeeded(result, available)) {
                            host?.event("unavailable")
                            _state.value = terminalState(result)
                        }
                    }
                }
            }
        }
        discovery = job
        job.start()
    }

    init {
        getServers(videoType, id)
        if (host == null) getSubtitles(videoType)
    }

    suspend fun recover(failure: State.FailedLoadingVideo): Boolean {
        if (transitioning || _state.value !== failure) return true
        memoryKey()?.let { key ->
            if (sourceMemory.getString(key, null) == failure.server.seriesSource())
                sourceMemory.edit().remove(key).apply()
        }
        if (failure.error !is AudioMismatch) {
            failedServers.add(failure.server.selectionId)
            ServerAvailability.outcome(failure.server, Outcome.FAILED)
        }
        return chooseAndDispatch(failure, null, recovery = true)
    }

    private class AudioMismatch : Exception("No matching audio track")

    internal fun checkAudio(attempt: Attempt, tracks: List<TrackIntent>): Boolean {
        if (!owns(attempt)) return false
        if (attempt.state.manual || attempt.tracker.confirmed || !usesTmdbPolicy() ||
            (host != null && !host.directPlayback)) return true
        val languages = dialogueLanguages(tracks)
        val allowed = audioLanguages()
        if (languages.any { it in allowed }) return true
        // Some extractors return separate playlists instead of one multilingual master.
        val media = attempt.state.video
        if (media.alternateSources.isNotEmpty()) {
            publishAlternates?.invoke(media.representations().drop(1).mapIndexed { index, variant ->
                attempt.server.copy(name = "${attempt.server.name} #${index + 2}").also {
                    it.resolver = attempt.server.resolver
                    it.video = variant
                }
            })
        }
        alternateAudio[attempt.server.selectionId] = languages
        host?.event("audio_mismatch", attempt.server)
        _state.value = State.FailedLoadingVideo(AudioMismatch(), attempt.server)
        return false
    }

    internal fun audioAlternatives() = availableServers.value.mapNotNull { server ->
        alternateAudio[server.selectionId]?.let { server to it }
    }

    internal fun reportPlaybackFailure(attempt: Attempt, error: Exception) {
        if (!owns(attempt)) return
        val server = attempt.server
        host?.event((error as? PlaybackTimeout)?.stage?.name ?: "error", server)
        ServerAvailability.outcome(server, Outcome.FAILED)
        _state.value = State.FailedLoadingVideo(error, server)
    }

    private fun usesTmdbPolicy() = discoveryProvider is com.streamflixreborn.streamflix.providers.TmdbProvider || host != null

    private fun kidsTmdb() = com.streamflixreborn.streamflix.BuildConfig.FLAVOR == "kidflix" &&
        usesTmdbPolicy()

    private fun automaticChoice(options: List<Video.Server>, hint: String?): Video.Server? {
        if (direct) return directChoice(options, hint)
        val tmdb = usesTmdbPolicy()
        return bestAutomaticCandidate(options, if (tmdb) defaultAudioLanguages() else emptyList(),
            kidsTmdb(), tmdb, savedAudioIntent(), hint, ::eligible)
    }

    /** Use the producer's current publication, not the last asynchronously collected
     * UI list. After a timeout, always re-read before choosing a fallback. */
    private suspend fun chooseAndDispatch(expected: State, hint: String?, recovery: Boolean): Boolean {
        val snapshot = discoverySnapshot ?: run {
            if (!recovery && _state.value === expected) _state.value = State.FailedLoadingServers(
                IllegalStateException("Missing owned discovery"))
            return !recovery
        }
        while (!transitioning && _state.value === expected) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val result = snapshot.value
            val options = updateAvailable(result).filterNot { it.selectionId in alternateAudio }
            val intent = savedAudioIntent()
            val target = options.any { it.meetsPreferredAudio(intent) }
            val now = nowMs()
            if (alternateAudio.isEmpty() && refreshIfNeeded(result, options)) return true
            if (preferenceWindow.mayDispatch(now, options.isNotEmpty(), target, result.finished, kidsTmdb())) {
                val chosen = automaticChoice(options, hint)
                // A newer publication or failure invalidates the ranking snapshot.
                if (snapshot.value !== result) continue
                if (chosen != null && dispatch(chosen)) return true
                continue
            }
            if (result.finished && options.isEmpty()) {
                if (recovery) {
                    host?.event("exhausted", (expected as? State.FailedLoadingVideo)?.server)
                    return false
                }
                _state.value = terminalState(result)
                return true
            }
            val remaining = if (options.isNotEmpty() && kidsTmdb()) preferenceWindow.remaining(now) else null
            awaitDecisionChange(snapshot, _state, expected, remaining) { latest ->
                latest.finished || if (options.isEmpty()) latest.servers.any { eligible(it) && it.selectionId !in alternateAudio }
                else latest.servers.any { eligible(it) && it.meetsPreferredAudio(intent) }
            }
        }
        // Manual selection, navigation or another recovery already owns the decision.
        return true
    }

    fun selectAutomatic(hint: String?) {
        val expected = _state.value as? State.SuccessLoadingServers ?: return
        if (transitioning || automaticSelection?.isActive == true) return
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val remembered = if (direct) memoryKey()?.let { sourceMemory.getString(it, null) } else null
            val snapshot = discoverySnapshot
            if (remembered != null && snapshot != null) {
                awaitDecisionChange(snapshot, _state, expected, 750L) { result ->
                    result.finished || result.servers.any { it.seriesSource() == remembered }
                }
            }
            chooseAndDispatch(expected, remembered ?: hint, recovery = false)
        }
        automaticSelection = job
        job.start()
    }

    /** Settings callbacks carry opaque IDs, never stale object references or labels. */
    fun selectServer(selectionId: String) {
        val server = discoverySnapshot?.value?.servers?.firstOrNull {
            it.selectionId == selectionId && eligible(it)
        } ?: return
        // A settings row may still be focused when automatic dispatch finishes.
        // Selecting that row is idempotent. Explicit reloads still use getVideo.
        if ((_state.value as? State.SuccessLoadingVideo)?.server === server) return
        getVideo(server)
    }

    fun getVideo(server: Video.Server) {
        if (dispatch(server, manual = true)) automaticSelection?.cancel()
    }

    private fun dispatch(server: Video.Server, manual: Boolean = false): Boolean {
        val provider = discoveryProvider ?: return false
        if (transitioning || !eligible(server)) return false
        if (discoverySnapshot?.value?.servers?.none { it === server } != false) return false
        if ((_state.value as? State.LoadingVideo)?.server === server) return true
        if (!manual && (_state.value as? State.SuccessLoadingVideo)?.server === server) return true
        // Close once, including manual selection; refresh/recovery cannot reopen it.
        preferenceWindow.close()
        val subtitleName = if (host == null) UserPreferences.subtitleName else null
        val disableAutoSubtitles = host == null && UserPreferences.serverAutoSubtitlesDisabled
        cancelSubtitleDownload()
        attempts.clear()
        videoRequest?.cancel()
        val resolution = requests.beginResolution()
        if (host == null && com.streamflixreborn.streamflix.BuildConfig.DEBUG) {
            val c = server.candidate
            Log.d("PlaybackTracks", "event=dispatch request=${c?.requestId} candidate=${c?.order} " +
                "variant=${c?.representation} manual=$manual elapsedMs=${nowMs() - discoveryStarted} " +
                "preparedAgeMs=${c?.preparedAtMs?.let { nowMs() - it }}")
        }
        host?.event("dispatch", server)
        val loading = State.LoadingVideo(server)
        _state.value = loading
        val automatic = direct && !manual
        val backup = if (automatic && server.video == null) directChoice(availableServers.value.filter {
            it !== server && eligible(it) && it.selectionId !in alternateAudio
        }, null) else null
        val failures = failedServers
        videoRequest = viewModelScope.launch(Dispatchers.IO) {
            try {
                val (selected, original) = if (automatic) {
                    resolveDirect(server, backup, failures) { provider.getVideo(it) }
                } else {
                    val media = server.video
                        ?: kotlinx.coroutines.withTimeoutOrNull(35_000L) { provider.getVideo(server) }
                        ?: throw java.net.SocketTimeoutException("Resolution deadline")
                    server to media
                }
                val video = original.withSubtitleChoice(subtitleName, provider.language, disableAutoSubtitles)
                if (video.source.isEmpty()) throw Exception("No source found")

                requests.runIfCurrent(resolution) { _state.compareAndSet(loading, State.SuccessLoadingVideo(video, selected, manual)) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                requests.runIfCurrent(resolution) { _state.compareAndSet(loading, State.FailedLoadingVideo(e, server)) }
            }
        }
        return true
    }

    private suspend fun publishSubtitle(event: SubtitleState) {
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        _subtitleState.emit(event)
    }

    fun getSubtitles(videoType: Video.Type) {
        cancelSubtitleDownload()
        subtitleSearch?.cancel()
        subtitleSearch = viewModelScope.launch(Dispatchers.IO) {

        publishSubtitle(SubtitleState.Loading)

        launch {
            try {

                val subtitles = when (videoType) {
                    is Video.Type.Episode -> {
                        OpenSubtitles.search(
                            query = videoType.tvShow.title,
                            imdbId = videoType.tvShow.imdbId,
                            season = videoType.season.number,
                            episode = videoType.number,
                        )
                    }
                    is Video.Type.Movie -> {
                        OpenSubtitles.search(query = videoType.title, imdbId = videoType.imdbId,
                            year = videoType.releaseDate.take(4).toIntOrNull())
                    }
                }.sortedWith(compareBy({ it.languageName }, { it.subDownloadsCnt }))
                

                publishSubtitle(SubtitleState.SuccessOpenSubtitles(subtitles))
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel } catch (e: Exception) {

                publishSubtitle(SubtitleState.FailedOpenSubtitles(e))
            }
        }

        launch {
            try {

                val subtitles = when (videoType) {
                    is Video.Type.Episode -> {
                        SubDL.search(
                            filmName = videoType.tvShow.title,
                            imdbId = videoType.tvShow.imdbId,
                            year = videoType.tvShow.releaseDate?.take(4)?.toIntOrNull(),
                            seasonNumber = videoType.season.number,
                            episodeNumber = videoType.number,
                            type = "tv"
                        )
                    }
                    is Video.Type.Movie -> {
                        SubDL.search(
                            filmName = videoType.title,
                            imdbId = videoType.imdbId,
                            year = videoType.releaseDate.take(4).toIntOrNull(),
                            type = "movie"
                        )
                    }
                }
                

                publishSubtitle(SubtitleState.SuccessSubDLSubtitles(subtitles))
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel } catch (e: Exception) {

                publishSubtitle(SubtitleState.FailedSubDLSubtitles(e))
            }
        }
        }
    }

    fun downloadSubtitle(subtitle: OpenSubtitles.Subtitle) {
        cancelSubtitleDownload()
        val owner = Any()
        downloadOwner = owner
        subtitleDownload = viewModelScope.launch(Dispatchers.IO) {

        publishSubtitle(SubtitleState.DownloadingOpenSubtitle)
        try {
            val uri = OpenSubtitles.download(subtitle)

            publishSubtitle(SubtitleState.SuccessDownloadingOpenSubtitle(subtitle, uri, owner))
        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel } catch (e: Exception) {

            publishSubtitle(SubtitleState.FailedDownloadingOpenSubtitle(e, subtitle))
        }
        }
    }

    fun downloadSubDLSubtitle(subtitle: SubDL.Subtitle) {
        cancelSubtitleDownload()
        val owner = Any()
        downloadOwner = owner
        subtitleDownload = viewModelScope.launch(Dispatchers.IO) {

        publishSubtitle(SubtitleState.DownloadingSubDLSubtitle)
        try {
            val uri = SubDL.download(subtitle)

            publishSubtitle(SubtitleState.SuccessDownloadingSubDLSubtitle(subtitle, uri, owner))
        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel } catch (e: Exception) {

            publishSubtitle(SubtitleState.FailedDownloadingSubDLSubtitle(e, subtitle))
        }
        }
    }

    sealed class State {
        data object LoadingServers : State()
        class SuccessLoadingServers(val servers: List<Video.Server>) : State()
        data class FailedLoadingServers(val error: Exception) : State()
        class LoadingVideo(val server: Video.Server) : State()
        class SuccessLoadingVideo(val video: Video, val server: Video.Server, val manual: Boolean = false) : State()
        data class FailedLoadingVideo(val error: Exception, val server: Video.Server) : State()
    }

    sealed class SubtitleState {
        data object Loading : SubtitleState()
        data class SuccessOpenSubtitles(val subtitles: List<OpenSubtitles.Subtitle>) : SubtitleState()
        data class FailedOpenSubtitles(val error: Exception) : SubtitleState()
        data object DownloadingOpenSubtitle : SubtitleState()
        data class SuccessDownloadingOpenSubtitle(val subtitle: OpenSubtitles.Subtitle, val uri: Uri, val owner: Any) : SubtitleState()
        data class FailedDownloadingOpenSubtitle(val error: Exception, val subtitle: OpenSubtitles.Subtitle) : SubtitleState()

        data class SuccessSubDLSubtitles(val subtitles: List<SubDL.Subtitle>) : SubtitleState()
        data class FailedSubDLSubtitles(val error: Exception) : SubtitleState()
        data object DownloadingSubDLSubtitle : SubtitleState()
        data class SuccessDownloadingSubDLSubtitle(val subtitle: SubDL.Subtitle, val uri: Uri, val owner: Any) : SubtitleState()
        data class FailedDownloadingSubDLSubtitle(val error: Exception, val subtitle: SubDL.Subtitle) : SubtitleState()
    }
    fun reloadServersAfterBypass() {
        val type = lastVideoType ?: return
        val id = lastId ?: return
        getServers(type, id, refresh = true, retainFailures = true)
    }
}

internal fun audioOrder(original: String?, kids: Boolean) =
    (if (kids) listOfNotNull("en", original) else listOfNotNull(original, "en"))
        .map { com.streamflixreborn.streamflix.utils.languageCode(it) }.filter { it.isNotBlank() }.distinct()

// Never mutate a shared discovery result or override an explicitly disabled server preference.
internal fun Video.withSubtitleChoice(saved: String?, locale: String, disabled: Boolean): Video {
    val tracks = subtitles.map { it.copy() }
    if (useServerSubtitleSetting && disabled) {
        tracks.forEach { it.default = false }
    } else if (tracks.none { it.default } && locale.substringBefore('-') != "es" && !saved.isNullOrBlank()) {
        val exact = tracks.singleOrNull { it.label == saved }
        (exact ?: tracks.singleOrNull { it.label.startsWith("$saved ") })?.default = true
    }
    return copy(subtitles = tracks)
}
