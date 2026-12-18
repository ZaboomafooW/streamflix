package com.streamflixreborn.streamflix.models

import android.os.Parcelable
import kotlinx.parcelize.Parcelize
import java.io.Serializable

data class Video(
    val source: String,
    val subtitles: List<Subtitle> = listOf(),
    val headers: Map<String, String>? = null,
    val type: String? = null,
    val extraBuffering: Boolean = false,
    val useServerSubtitleSetting: Boolean = false,
    val segmentToken: SegmentToken? = null,
    val alternateSources: List<Video> = emptyList()
) : Serializable {

    class SegmentToken(@Volatile var encodedQuery: String?) : Serializable

    sealed class Type : Parcelable, Serializable {
        @Parcelize
        data class Movie(
            val id: String,
            val title: String,
            val releaseDate: String,
            val poster: String,
            val imdbId: String?,
            val originalTitle: String? = null,
        ) : Type(), Serializable

        @Parcelize
        data class Episode(
            val id: String,
            val number: Int,
            val title: String?,
            val poster: String?,
            val overview: String?,
            val tvShow: TvShow,
            val season: Season,
        ) : Type(), Serializable {
            @Parcelize
            data class TvShow(
                val id: String,
                val title: String,
                val poster: String?,
                val banner: String?,
                val releaseDate: String?,
                val imdbId: String?,
                val originalTitle: String? = null,
            ) : Parcelable, Serializable

            @Parcelize
            data class Season(
                val number: Int,
                val title: String?,
            ) : Parcelable, Serializable
        }
    }

    data class Subtitle(
        val label: String,
        val file: String,
        var default: Boolean = false,
        val initialDefault: Boolean = false,
        val language: String? = null,
        val mimeType: String? = null,
        val roleFlags: Int = 0,
        val forced: Boolean = false
    ) : Serializable

    data class Server(
        val id: String,
        val name: String,
        val src: String = "",
        // Distinguish prepared variants even when the provider descriptor is identical.
        @Transient internal val preparedSelectionId: String? = null,
    ) : Serializable {
        // Set only on delegated candidates, before validation attaches the video.
        @Transient internal var resolver: com.streamflixreborn.streamflix.providers.Provider? = null
        @Transient internal var candidate: com.streamflixreborn.streamflix.utils.PlaybackCandidate? = null
        var video: Video? = null
    }
}
