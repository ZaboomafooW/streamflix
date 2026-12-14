package com.streamflixreborn.streamflix.extractors

import com.streamflixreborn.streamflix.models.Video
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class PDrainExtractor : Extractor() {
    override val name = "PDrain"
    override val mainUrl = "https://pixeldrain.com"

    override suspend fun extract(link: String): Video {
        val url = requireNotNull(link.toHttpUrlOrNull())
        require(url.host.removePrefix("www.") == "pixeldrain.com")
        val parts = url.pathSegments
        require(parts.size == 2 && parts.first() == "u")
        val id = parts.last()
        require(id.matches(Regex("[a-zA-Z0-9_-]+")))
        // The file endpoint is format-neutral. Let the player sniff the container.
        return Video(
            source = "$mainUrl/api/file/$id",
            headers = mapOf("Referer" to "$mainUrl/u/$id", "Origin" to mainUrl)
        )
    }
}
