package com.streamflixreborn.streamflix.fragments.player

import androidx.media3.common.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.BuildConfig
import com.streamflixreborn.streamflix.utils.normalizedLanguageTag
import android.util.Log
import com.streamflixreborn.streamflix.fragments.player.settings.PlayerSettingsView
import com.streamflixreborn.streamflix.utils.toSubtitleMimeType
import java.util.concurrent.atomic.AtomicLong

/** Main-thread ownership. Each installation captures a distinct generation, even for subtitle reloads. */
internal class PlaybackBinding(private val stopProgress: () -> Unit) {
    private companion object {
        val attemptIds = AtomicLong()
        val safeTag = Regex("[a-z]{2,3}(-[A-Z][a-z]{3})?(-([A-Z]{2}|[0-9]{3}))?")
        val knownMimeTypes = setOf("audio/mp4a-latm", "audio/ac3", "audio/eac3", "audio/eac3-joc",
            "audio/opus", "audio/vorbis", "audio/flac", "audio/mpeg", "audio/raw",
            "audio/ac4", "audio/vnd.dts", "audio/vnd.dts.hd", "text/vtt",
            "application/x-subrip", "application/ttml+xml", "text/x-ssa")
    }

    private var detach: (() -> Unit)? = null
    private var reinstall: (() -> Unit)? = null
    private var valid: () -> Boolean = { false }
    val current get() = valid()
    fun capture(): () -> Boolean = valid

    fun clear() {
        valid = { false }
        reinstall = null
        val cleanup = detach
        detach = null
        cleanup?.invoke()
    }

    fun replaceSubtitles(
        player: Player, settings: PlayerSettingsView, uri: android.net.Uri, fileName: String,
        label: String, language: String? = null, hearingImpaired: Boolean = false, forced: Boolean = false
    ) {
        if (!current || settings.player !== player) return
        val install = reinstall ?: return
        val item = player.currentMediaItem ?: return
        val old = item.localConfiguration?.subtitleConfigurations ?: return
        val position = player.currentPosition
        val playWhenReady = player.playWhenReady
        val tag = normalizedLanguageTag(language.orEmpty()).ifEmpty { null }
        val flags = C.SELECTION_FLAG_DEFAULT or (if (forced) C.SELECTION_FLAG_FORCED else 0)
        val role = if (hearingImpaired) C.ROLE_FLAG_CAPTION else C.ROLE_FLAG_SUBTITLE
        val id = java.util.UUID.randomUUID().toString()
        val selected = MediaItem.SubtitleConfiguration.Builder(uri)
            .setId(id).setMimeType(fileName.toSubtitleMimeType()).setLabel(label)
            .setLanguage(tag).setRoleFlags(role).setSelectionFlags(flags).build()
        val retained = old.filterNot { it.uri == uri }.map {
            it.buildUpon().setSelectionFlags(it.selectionFlags and C.SELECTION_FLAG_DEFAULT.inv()).build()
        }
        val replacement = item.buildUpon().setSubtitleConfigurations(retained + selected).build()
        clear()
        settings.expectExternalSubtitle(id, label)
        player.setMediaItem(replacement, position)
        player.playWhenReady = playWhenReady
        install()
        if (current && player.playbackState == Player.STATE_IDLE) player.prepare()
    }

    fun attach(player: Player, owner: LifecycleOwner, model: PlayerViewModel, server: Video.Server, events: Player.Listener) {
        clear()
        val attempt = model.beginAttempt(server) ?: return
        fun owns() = model.owns(attempt)
        valid = ::owns
        reinstall = { attach(player, owner, model, server, events) }
        val watchdog = PlaybackWatchdog(model.deadlines)
        val diagnosticId = attemptIds.incrementAndGet()
        val correlation = server.candidate.let { "request=${it?.requestId} candidate=${it?.order} variant=${it?.representation} attempt=$diagnosticId" }
        val startedAt = android.os.SystemClock.elapsedRealtime()
        fun logTracks(event: String, tracks: Tracks) {
            if (!BuildConfig.DEBUG || !owns()) return
            val elapsed = android.os.SystemClock.elapsedRealtime() - startedAt
            var count = 0
            tracks.groups.forEachIndexed { groupIndex, group ->
                if (group.type != C.TRACK_TYPE_AUDIO && group.type != C.TRACK_TYPE_TEXT) return@forEachIndexed
                for (index in 0 until group.length) {
                    count++
                    val format = group.getTrackFormat(index)
                    val language = normalizedLanguageTag(format.language.orEmpty())
                        .takeIf { safeTag.matches(it) } ?: "unknown"
                    val mime = format.sampleMimeType?.takeIf { it in knownMimeTypes } ?: "unknown"
                    val overridden = player.trackSelectionParameters.overrides.containsKey(group.mediaTrackGroup)
                    Log.d("PlaybackTracks", "$correlation event=$event elapsedMs=$elapsed " +
                        "type=${group.type} group=$groupIndex track=$index language=$language " +
                        "labelPresent=${!format.label.isNullOrBlank()} roles=${format.roleFlags} " +
                        "flags=${format.selectionFlags} mime=$mime channels=${format.channelCount} " +
                        "support=${group.getTrackSupport(index)} selected=${group.isTrackSelected(index)} override=$overridden")
                }
            }
            if (count == 0) Log.d("PlaybackTracks", "$correlation event=$event elapsedMs=$elapsed audioText=unobserved")
        }
        fun checkAudio(tracks: Tracks): Boolean {
            if (tracks.isEmpty) return true
            val inventory = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.flatMap { group ->
                (0 until group.length).filter { group.isTrackSupported(it) }.map {
                    com.streamflixreborn.streamflix.utils.SeriesTrackPreferences.describe(group.getTrackFormat(it))
                }
            }
            if (inventory.isEmpty() && player.playbackState != Player.STATE_READY) return true
            if (model.checkAudio(attempt, inventory)) return true
            player.pause()
            return false
        }
        var correctedAudio = false
        fun correctAudio(tracks: Tracks): Boolean {
            if (correctedAudio || attempt.tracker.rendered || !owns()) return false
            val parameters = player.trackSelectionParameters
            if (C.TRACK_TYPE_AUDIO in parameters.disabledTrackTypes ||
                parameters.overrides.values.any { it.type == C.TRACK_TYPE_AUDIO }) return false
            val inventory = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.flatMap { group ->
                (0 until group.length).filter { group.isTrackSupported(it) }.map { group to it }
            }
            val selected = inventory.indices.filter { inventory[it].let { (g, i) -> g.isTrackSelected(i) } }.toSet()
            val correction = com.streamflixreborn.streamflix.utils.ordinaryAudioCorrection(
                inventory.map { (g, i) -> com.streamflixreborn.streamflix.utils.SeriesTrackPreferences.describe(g.getTrackFormat(i)) },
                selected, model.audioLanguages()) ?: return false
            val (group, index) = inventory[correction]
            correctedAudio = true
            player.trackSelectionParameters = parameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, listOf(index))).build()
            logTracks("dialogue_correction", tracks)
            return true
        }
        var appliedEnglishSubtitle = false
        fun preferEnglishSubtitle(tracks: Tracks) {
            if (appliedEnglishSubtitle || !owns()) return
            val original = model.automaticEnglishSubtitleAudio() ?: return
            val parameters = player.trackSelectionParameters
            if (C.TRACK_TYPE_TEXT in parameters.disabledTrackTypes ||
                parameters.overrides.values.any { it.type == C.TRACK_TYPE_TEXT } ||
                parameters.ignoredTextSelectionFlags != 0) return
            val originalSelected = tracks.groups.any { group ->
                group.type == C.TRACK_TYPE_AUDIO && (0 until group.length).any { index ->
                    group.isTrackSelected(index) &&
                        com.streamflixreborn.streamflix.utils.languageCode(group.getTrackFormat(index).language.orEmpty()) == original
                }
            }
            if (!originalSelected) return
            val available = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.flatMap { group ->
                (0 until group.length).filter { index ->
                    group.isTrackSupported(index) &&
                        com.streamflixreborn.streamflix.utils.isEnglishDialogueSubtitle(group.getTrackFormat(index))
                }.map { group to it }
            }
            if (available.isEmpty()) return
            appliedEnglishSubtitle = true
            if (available.any { (group, index) -> group.isTrackSelected(index) }) return
            val (group, index) = available.first()
            player.trackSelectionParameters = parameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, listOf(index))).build()
        }
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (!owns()) return
                if (playbackState == Player.STATE_READY && !checkAudio(player.currentTracks)) return
                if (playbackState == Player.STATE_ENDED) model.completed(attempt)
                if (owns()) events.onPlaybackStateChanged(playbackState)
            }
            override fun onTracksChanged(tracks: Tracks) {
                if (!owns()) return
                logTracks("tracks_changed", tracks)
                if (checkAudio(tracks)) events.onTracksChanged(tracks)
                // Settings applies the owned explicit choice in onEvents first.
            }
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.contains(Player.EVENT_TRACKS_CHANGED)) {
                    if (!correctAudio(player.currentTracks)) preferEnglishSubtitle(player.currentTracks)
                }
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (owns()) events.onVideoSizeChanged(videoSize)
            }
            override fun onRenderedFirstFrame() {
                if (!owns()) return
                if (!attempt.tracker.rendered) logTracks("first_frame", player.currentTracks)
                val first = !attempt.tracker.rendered
                model.firstFrame(attempt)
                if (first && owns()) events.onRenderedFirstFrame()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!owns()) return
                if (!isPlaying) attempt.tracker.positionDiscontinuity()
                events.onIsPlayingChanged(isPlaying)
            }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (!owns()) return
                attempt.tracker.positionDiscontinuity()
                if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
                    model.recordSeek(attempt, newPosition.positionMs)
                    watchdog.interrupt()
                }
            }
            override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) {
                if (owns()) logTracks("parameters", player.currentTracks)
            }
            override fun onPlayerError(error: PlaybackException) {
                if (!owns()) return
                if (BuildConfig.DEBUG) Log.d("PlaybackTracks", "$correlation event=failure code=${error.errorCode}")
                model.reportPlaybackFailure(attempt, error)
            }
        }
        val lifecycle = object : DefaultLifecycleObserver {
            override fun onPause(owner: LifecycleOwner) {
                watchdog.interrupt()
                attempt.tracker.positionDiscontinuity()
            }
        }
        owner.lifecycle.addObserver(lifecycle)
        val monitor = owner.lifecycleScope.launch {
            // Bound diagnostics for attempts that render but never confirm.
            var nextSampleAt = 0L
            var samplesLeft = 6
            while (owns()) {
                delay(250)
                if (!owns()) break
                val foreground = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                val eligible = foreground && player.playWhenReady && !player.isPlayingAd &&
                    player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
                    player.playbackState != Player.STATE_ENDED
                val position = player.currentPosition
                val wasConfirmed = attempt.tracker.confirmed
                model.observe(attempt, eligible && player.isPlaying, position) {
                    player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.flatMap { group ->
                        (0 until group.length).filter { group.isTrackSelected(it) }.map {
                            com.streamflixreborn.streamflix.utils.SeriesTrackPreferences.describe(group.getTrackFormat(it))
                        }
                    }
                }
                if (!wasConfirmed && attempt.tracker.confirmed) logTracks("confirmed", player.currentTracks)
                if (BuildConfig.DEBUG && attempt.tracker.rendered && !attempt.tracker.confirmed && samplesLeft > 0) {
                    val elapsed = android.os.SystemClock.elapsedRealtime() - startedAt
                    if (elapsed >= nextSampleAt) {
                        samplesLeft--
                        nextSampleAt = elapsed + 3_000L
                        Log.d("PlaybackTracks", "$correlation event=awaiting_confirmation elapsedMs=$elapsed " +
                            "positionMs=$position state=${player.playbackState} playing=${player.isPlaying} " +
                            "playWhenReady=${player.playWhenReady} suppression=${player.playbackSuppressionReason} " +
                            "lifecycle=${owner.lifecycle.currentState} eligible=$eligible")
                    }
                }
                if (model.host == null && model.discoveryProvider !is com.streamflixreborn.streamflix.providers.TmdbProvider) continue
                watchdog.poll(android.os.SystemClock.elapsedRealtime(), eligible, attempt.tracker.rendered,
                    player.isPlaying, position)?.let { model.reportPlaybackFailure(attempt, it) }
            }
        }
        detach = {
            if (BuildConfig.DEBUG) Log.d("PlaybackTracks", "$correlation event=detach elapsedMs=${android.os.SystemClock.elapsedRealtime() - startedAt}")
            owner.lifecycle.removeObserver(lifecycle)
            monitor.cancel()
            model.endAttempt(attempt)
            player.removeListener(listener)
            model.host?.event("detach", server)
            stopProgress()
        }
        player.addListener(listener)
        model.host?.event("prepare", server)
    }
}
