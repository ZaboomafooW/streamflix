package com.streamflixreborn.streamflix.utils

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

    private fun referencedGroups(lines: List<String>, type: String): Set<String>? {
        val variants = lines.filter { it.startsWith("#EXT-X-STREAM-INF:") }
        return if (variants.isEmpty()) null else variants.mapNotNull { attribute(it, type) }.toSet()
    }

    private fun matches(line: String, preference: String): Boolean =
        languageCode(attribute(line, "LANGUAGE").orEmpty()) == preference

    fun forcedSubtitles(lines: List<String>, language: String): List<String> {
        val preference = languageCode(language)
        if (preference.isEmpty()) return lines
        val referenced = referencedGroups(lines, "SUBTITLES")
        val groups = lines.indices.filter {
            lines[it].startsWith("#EXT-X-MEDIA:") && attribute(lines[it], "TYPE") == "SUBTITLES" &&
                (referenced == null || attribute(lines[it], "GROUP-ID") in referenced) &&
                !attribute(lines[it], "GROUP-ID").isNullOrBlank()
        }.groupBy { attribute(lines[it], "GROUP-ID") }
        val result = lines.toMutableList()
        for (group in groups.values) {
            val candidates = group.filter { attribute(lines[it], "FORCED") == "YES" && matches(lines[it], preference) }
            val chosen = candidates.firstOrNull { attribute(lines[it], "DEFAULT") == "YES" }
                ?: candidates.firstOrNull() ?: continue
            for (index in group) {
                if (index == chosen) result[index] = setFlag(setFlag(lines[index], "DEFAULT", "YES"), "AUTOSELECT", "YES")
                else if (attribute(lines[index], "DEFAULT") == "YES") result[index] = setFlag(lines[index], "DEFAULT", "NO")
            }
        }
        return result
    }

    fun prefer(lines: List<String>, language: String): List<String> {
        val preference = languageCode(language)
        if (preference.isEmpty()) return lines
        val referenced = referencedGroups(lines, "AUDIO")
        val groups = lines.indices.filter {
            lines[it].startsWith("#EXT-X-MEDIA:") && attribute(lines[it], "TYPE") == "AUDIO" &&
                (referenced == null || attribute(lines[it], "GROUP-ID") in referenced) &&
                !attribute(lines[it], "GROUP-ID").isNullOrBlank()
        }.groupBy { attribute(lines[it], "GROUP-ID") }

        val result = lines.toMutableList()
        for (group in groups.values) {
            val candidates = group.filter { matches(lines[it], preference) }
            val ordinary = candidates.filterNot { attribute(lines[it], "CHARACTERISTICS")?.contains("describes-video") == true }
            val preferred = ordinary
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
