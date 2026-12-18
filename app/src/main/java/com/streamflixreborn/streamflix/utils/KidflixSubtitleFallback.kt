package com.streamflixreborn.streamflix.utils

import androidx.media3.common.C
import androidx.media3.common.Format

private val englishTextLabel = Regex("""^(?:english|en|eng)(?:$|[ (\[._-])""", RegexOption.IGNORE_CASE)
private val nonDialogueLabel = Regex("""\b(forced|commentary|signs only|songs only)\b""", RegexOption.IGNORE_CASE)

internal fun isEnglishDialogueSubtitle(language: String?, label: String?, restricted: Boolean): Boolean {
    if (restricted || nonDialogueLabel.containsMatchIn(label.orEmpty())) return false
    val code = languageCode(language.orEmpty())
    return if (code.isEmpty()) englishTextLabel.containsMatchIn(label.orEmpty().trim()) else code == "en"
}

internal fun isEnglishDialogueSubtitle(format: Format): Boolean =
    isEnglishDialogueSubtitle(format.language, format.label,
        format.selectionFlags and C.SELECTION_FLAG_FORCED != 0 ||
            format.roleFlags and C.ROLE_FLAG_COMMENTARY != 0)

internal fun kidflixAudioAndSubtitleRank(
    languages: Set<String>, audio: AudioEvidence, preferences: List<String>, hasEnglishSubtitles: Boolean
): Int {
    val rank = automaticAudioRank(languages, audio, preferences, kids = true)
    if (rank == 0) return 0
    val original = preferences.map(::languageCode).firstOrNull { it.isNotEmpty() && it != "en" }
    if (hasEnglishSubtitles && original != null && languages.any { languageCode(it) == original }) return 1
    return rank + 1
}
