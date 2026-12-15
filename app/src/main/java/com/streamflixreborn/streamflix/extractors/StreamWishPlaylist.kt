package com.streamflixreborn.streamflix.extractors

internal object StreamWishPlaylist {
    private val field = Regex(
        """(?<![A-Za-z0-9_$])(?:["']?hls(\d*)["']?|["']?file["']?)\s*[:=]\s*["']((?:https?://|/)[^"']+\.m3u8[^"']*)["']""",
        RegexOption.IGNORE_CASE
    )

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
