package com.streamflixreborn.streamflix.extractors

import com.streamflixreborn.streamflix.utils.mediaReference
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object StreamWishPlaylist {
    private val field = Regex(
        """(?<![A-Za-z0-9_$])(?:["']?hls(\d*)["']?|["']?file["']?)\s*[:=]\s*["']((?:https?://|/)[^"']+\.m3u8[^"']*)["']""",
        RegexOption.IGNORE_CASE
    )

    // Only adjacent numbered quality fields belong to the same player. Rendered
    // pages may concatenate several independent scripts, including unrelated media.
    fun sources(script: String, primary: String, page: String): List<String> {
        val base = page.toHttpUrlOrNull() ?: return emptyList()
        val matches = field.findAll(script).toList()
        val index = matches.indexOfFirst { it.groupValues[2] == primary }
        if (index < 0) return emptyList()
        fun numbered(i: Int) = matches[i].groupValues[1].isNotEmpty()
        fun adjacent(i: Int) = numbered(i) && numbered(i + 1) &&
            script.substring(matches[i].range.last + 1, matches[i + 1].range.first).trim() == ","
        var start = index
        var end = index
        while (start > 0 && adjacent(start - 1)) start--
        while (end < matches.lastIndex && adjacent(end)) end++
        return matches.subList(start, end + 1)
            .sortedByDescending { it.groupValues[1].toIntOrNull() ?: 0 }
            .mapNotNull { base.mediaReference(it.groupValues[2]) }
            .distinct().take(8)
    }

    fun find(scripts: Sequence<String>): Pair<String, String>? {
        for (raw in scripts) {
            if (!raw.contains(".m3u8", ignoreCase = true)) continue
            val script = raw.replace("\\/", "/").replace("\\u0026", "&")
            val best = field.findAll(script).maxByOrNull { it.groupValues[1].toIntOrNull() ?: 0 } ?: continue
            return script to best.groupValues[2]
        }
        return null
    }
}
