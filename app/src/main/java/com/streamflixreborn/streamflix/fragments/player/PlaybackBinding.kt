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

    fun replaceSubtitles(player: Player, item: MediaItem) {
        if (!current) return
        val install = reinstall ?: return
        val position = player.currentPosition
        val playWhenReady = player.playWhenReady
        clear()
        player.setMediaItem(item, position)
        player.playWhenReady = playWhenReady
        install()
    }

    fun attach(player: Player, owner: LifecycleOwner, model: PlayerViewModel, server: Video.Server, events: Player.Listener) {
        clear()
        val attempt = model.beginAttempt(server) ?: return
        fun owns() = model.owns(attempt)
        valid = ::owns
        reinstall = { attach(player, owner, model, server, events) }
        val watchdog = PlaybackWatchdog(model.deadlines)
        val diagnosticId = attemptIds.incrementAndGet()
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
                    Log.d("PlaybackTracks", "attempt=$diagnosticId event=$event elapsedMs=$elapsed " +
                        "type=${group.type} group=$groupIndex track=$index language=$language " +
                        "labelPresent=${!format.label.isNullOrBlank()} roles=${format.roleFlags} " +
                        "flags=${format.selectionFlags} mime=$mime channels=${format.channelCount} " +
                        "support=${group.getTrackSupport(index)} selected=${group.isTrackSelected(index)} override=$overridden")
                }
            }
            if (count == 0) Log.d("PlaybackTracks", "attempt=$diagnosticId event=$event elapsedMs=$elapsed audioText=unobserved")
        }
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (!owns()) return
                if (playbackState == Player.STATE_ENDED) model.completed(attempt)
                if (owns()) events.onPlaybackStateChanged(playbackState)
            }
            override fun onTracksChanged(tracks: Tracks) {
                if (!owns()) return
                logTracks("tracks_changed", tracks)
                events.onTracksChanged(tracks)
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (owns()) events.onVideoSizeChanged(videoSize)
            }
            override fun onRenderedFirstFrame() {
                if (!owns()) return
                if (!attempt.tracker.rendered) logTracks("first_frame", player.currentTracks)
                model.firstFrame(attempt)
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!owns()) return
                if (!isPlaying) attempt.tracker.positionDiscontinuity()
                events.onIsPlayingChanged(isPlaying)
            }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (!owns()) return
                attempt.tracker.positionDiscontinuity()
                if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT)
                    watchdog.interrupt()
            }
            override fun onPlayerError(error: PlaybackException) {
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
            while (owns()) {
                delay(250)
                if (!owns()) break
                val foreground = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                val eligible = foreground && player.playWhenReady && !player.isPlayingAd &&
                    player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
                    player.playbackState != Player.STATE_ENDED
                val position = player.currentPosition
                val wasConfirmed = attempt.tracker.confirmed
                model.observe(attempt, eligible && player.isPlaying, position)
                if (!wasConfirmed && attempt.tracker.confirmed) logTracks("confirmed", player.currentTracks)
                if (model.host == null && model.discoveryProvider !is com.streamflixreborn.streamflix.providers.TmdbProvider) continue
                watchdog.poll(android.os.SystemClock.elapsedRealtime(), eligible, attempt.tracker.rendered,
                    player.isPlaying, position)?.let { model.reportPlaybackFailure(attempt, it) }
            }
        }
        detach = {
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
