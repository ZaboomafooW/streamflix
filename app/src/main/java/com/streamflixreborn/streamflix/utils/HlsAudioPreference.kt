package com.streamflixreborn.streamflix.utils

internal fun languageCode(tag: String): String =
    when (val code = tag.trim().lowercase().replace('_', '-').substringBefore('-')) {
        "eng" -> "en"
        "ita" -> "it"
        "spa" -> "es"
        "kor" -> "ko"
        "jpn" -> "ja"
        "fra", "fre" -> "fr"
        "deu", "ger" -> "de"
        "und", "zxx", "mul" -> ""
        else -> code
    }

internal object HlsAudioPreference {
    private val attributes = Regex("""(?:^|,)([A-Z0-9-]+)=("[^"]*"|[^,]*)""")

    private fun attribute(line: String, name: String): String? =
        attributes.findAll(line.substringAfter(':')).firstOrNull {
            it.groupValues[1] == name
        }?.groupValues?.get(2)?.removeSurrounding("\"")

    private fun setFlag(line: String, name: String, value: String): String {
        val body = line.substringAfter(':')
        val existing = attributes.findAll(body).firstOrNull { it.groupValues[1] == name }
        val updated = if (existing == null) "$body,$name=$value"
            else body.replaceRange(existing.groups[2]!!.range, value)
        return line.substringBefore(':') + ":" + updated
    }

    private fun matches(line: String, preference: String): Boolean {
        val language = languageCode(attribute(line, "LANGUAGE").orEmpty())
        if (language.isNotEmpty()) return language == preference
        // Only an explicit rendition label may resolve an undeclared language.
        val name = attribute(line, "NAME").orEmpty().trim().lowercase()
        return when (name.substringBefore(' ').substringBefore('(')) {
            "english" -> preference == "en"
            "italian", "italiano" -> preference == "it"
            "spanish", "español", "castellano" -> preference == "es"
            else -> languageCode(name) == preference
        }
    }

    fun forcedSubtitles(lines: List<String>, language: String): List<String> {
        val preference = languageCode(language)
        if (preference.isEmpty()) return lines
        val defaults = mutableSetOf<String>()
        return lines.map { line ->
            if (!line.startsWith("#EXT-X-MEDIA:") || attribute(line, "TYPE") != "SUBTITLES") return@map line
            val group = attribute(line, "GROUP-ID") ?: return@map line
            val forced = attribute(line, "FORCED")?.let { it == "YES" }
                ?: Regex("""(?i)\bforced\b""").containsMatchIn(attribute(line, "NAME").orEmpty())
            val selected = forced && matches(line, preference) && defaults.add(group)
            val flag = if (selected) "YES" else "NO"
            setFlag(setFlag(line, "DEFAULT", flag), "AUTOSELECT", flag)
        }
    }

    fun prefer(lines: List<String>, language: String): List<String> {
        val preference = languageCode(language)
        if (preference.isEmpty()) return lines
        val groups = lines.indices.filter {
            lines[it].startsWith("#EXT-X-MEDIA:") && attribute(lines[it], "TYPE") == "AUDIO" &&
                !attribute(lines[it], "GROUP-ID").isNullOrBlank()
        }.groupBy { attribute(lines[it], "GROUP-ID") }

        val result = lines.toMutableList()
        for (group in groups.values) {
            val candidates = group.filter { matches(lines[it], preference) }
            val ordinary = candidates.filterNot { attribute(lines[it], "CHARACTERISTICS")?.contains("describes-video") == true }
            val preferred = ordinary.ifEmpty { candidates }
            val chosen = preferred.firstOrNull { attribute(lines[it], "DEFAULT") == "YES" }
                ?: preferred.firstOrNull() ?: continue

            for (index in group) {
                if (index == chosen) {
                    result[index] = setFlag(setFlag(lines[index], "DEFAULT", "YES"), "AUTOSELECT", "YES")
                } else if (attribute(lines[index], "DEFAULT") == "YES") {
                    result[index] = setFlag(lines[index], "DEFAULT", "NO")
                }
            }
        }
        return result
    }
}
