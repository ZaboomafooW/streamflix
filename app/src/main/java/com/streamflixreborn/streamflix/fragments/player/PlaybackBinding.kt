package com.streamflixreborn.streamflix.fragments.player

import androidx.media3.common.*
import com.streamflixreborn.streamflix.models.Video

/** Main-thread ownership. Each installation captures a distinct generation, even for subtitle reloads. */
internal class PlaybackBinding(private val stopProgress: () -> Unit) {
    private var detach: (() -> Unit)? = null
    private var reinstall: (() -> Unit)? = null
    private var valid: () -> Boolean = { false }
    val current get() = valid()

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

    fun attach(player: Player, model: PlayerViewModel, server: Video.Server, events: Player.Listener) {
        clear()
        val attempt = model.beginAttempt(server) ?: return
        fun owns() = model.owns(attempt)
        valid = ::owns
        reinstall = { attach(player, model, server, events) }
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (owns()) events.onPlaybackStateChanged(playbackState)
            }
            override fun onTracksChanged(tracks: Tracks) {
                if (owns()) events.onTracksChanged(tracks)
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (owns()) events.onVideoSizeChanged(videoSize)
            }
            override fun onRenderedFirstFrame() {
                if (owns()) events.onRenderedFirstFrame()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (owns()) events.onIsPlayingChanged(isPlaying)
            }
            override fun onPlayerError(error: PlaybackException) {
                if (owns()) events.onPlayerError(error)
            }
        }
        detach = {
            model.endAttempt(attempt)
            player.removeListener(listener)
            stopProgress()
        }
        player.addListener(listener)
    }
}
