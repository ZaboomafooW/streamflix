package com.streamflixreborn.streamflix.utils

private val isoLanguageCodes: Map<String, String> by lazy {
    buildMap {
        for (code in java.util.Locale.getISOLanguages()) {
            val locale = java.util.Locale.forLanguageTag(code)
            val primary = locale.language
            put(code, primary)
            try {
                put(locale.isO3Language, primary)
            } catch (_: java.util.MissingResourceException) {
                // Some runtimes have incomplete ISO3 tables.
            }
        }
        put("fre", "fr")
        put("ger", "de")
        put("chi", "zh")
        put("dut", "nl")
        put("cze", "cs")
        put("gre", "el")
        put("rum", "ro")
    }
}

/** A validated tag, not a human-readable label or evidence of audible dialogue. */
internal fun normalizedLanguageTag(tag: String): String {
    val clean = tag.trim().replace('_', '-')
    if (clean.isEmpty()) return ""
    return try {
        val builder = java.util.Locale.Builder().setLanguageTag(clean)
        val primary = builder.build().language.lowercase(java.util.Locale.ROOT)
        val known = isoLanguageCodes[primary] ?: return ""
        builder.setLanguage(known).build().toLanguageTag()
    } catch (_: java.util.IllformedLocaleException) {
        ""
    }
}

internal fun languageCode(tag: String): String = normalizedLanguageTag(tag).substringBefore('-')

internal enum class AudioEvidence { ENGLISH, UNKNOWN, OTHER }

internal fun audioEvidence(tracks: List<Pair<String?, String?>>): AudioEvidence {
    var unknown = tracks.isEmpty()
    for ((tag, _) in tracks) {
        when (languageCode(tag.orEmpty())) {
            "en" -> return AudioEvidence.ENGLISH
            "" -> unknown = true
        }
    }
    return if (unknown) AudioEvidence.UNKNOWN else AudioEvidence.OTHER
}

/** A stream with no audio information is unknown. A renderer may still try
 * exceeds-capabilities audio, but it cannot satisfy preferred-language demand. */
internal fun definitivelyUnsupportedAudio(support: List<Int>, unmappedAudio: Boolean): Boolean =
    (unmappedAudio || support.isNotEmpty()) && support.all {
        it == androidx.media3.common.C.FORMAT_UNSUPPORTED_TYPE ||
            it == androidx.media3.common.C.FORMAT_UNSUPPORTED_SUBTYPE ||
            it == androidx.media3.common.C.FORMAT_UNSUPPORTED_DRM
    }
