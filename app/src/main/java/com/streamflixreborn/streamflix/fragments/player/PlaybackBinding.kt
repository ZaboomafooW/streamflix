package com.streamflixreborn.streamflix.fragments.player

import androidx.media3.common.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.streamflixreborn.streamflix.models.Video

/** Main-thread ownership. Each installation captures a distinct generation, even for subtitle reloads. */
internal class PlaybackBinding(private val stopProgress: () -> Unit) {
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
        clear()
        player.setMediaItem(item)
        install()
    }

    fun attach(player: Player, owner: LifecycleOwner, model: PlayerViewModel, server: Video.Server, events: Player.Listener) {
        clear()
        val attempt = model.beginAttempt(server) ?: return
        fun owns() = model.owns(attempt)
        valid = ::owns
        reinstall = { attach(player, owner, model, server, events) }
        val watchdog = PlaybackWatchdog(model.deadlines)
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (!owns()) return
                if (playbackState == Player.STATE_ENDED) model.completed(attempt)
                if (owns()) events.onPlaybackStateChanged(playbackState)
            }
            override fun onTracksChanged(tracks: Tracks) {
                if (owns()) events.onTracksChanged(tracks)
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (owns()) events.onVideoSizeChanged(videoSize)
            }
            override fun onRenderedFirstFrame() {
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
                model.observe(attempt, eligible && player.isPlaying, position)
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
