package com.streamflixreborn.streamflix.utils

internal fun safeSubtitleArchiveEntry(name: String): Boolean {
    if (name.isBlank() || name.startsWith('/') || '\\' in name || ':' in name || name.any { it.isISOControl() }) return false
    return name.split('/').none { it == ".." || it == "." }
}

/** Basic container/text checks, not a claim that all cue timings are valid. */
internal fun validSubtitlePayload(extension: String, bytes: ByteArray): Boolean {
    if (bytes.isEmpty()) return false
    val text = when {
        bytes.size >= 2 && bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte() -> bytes.toString(Charsets.UTF_16LE)
        bytes.size >= 2 && bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte() -> bytes.toString(Charsets.UTF_16BE)
        else -> bytes.toString(Charsets.UTF_8)
    }.trimStart('\uFEFF', ' ', '\r', '\n', '\t')
    if (text.isBlank() || '\u0000' in text || text.startsWith('{') && extension != "sub" ||
        text.startsWith("<html", true) || text.startsWith("<!doctype html", true)) return false
    return when (extension.lowercase()) {
        "srt" -> Regex("""(?m)^\s*\d{1,3}:\d{2}:\d{2}[,.]\d{3}\s+-->\s+\d{1,3}:\d{2}:\d{2}[,.]\d{3}""").containsMatchIn(text)
        "vtt" -> text == "WEBVTT" || text.startsWith("WEBVTT\n") || text.startsWith("WEBVTT\r") || text.startsWith("WEBVTT ") || text.startsWith("WEBVTT\t")
        "ass", "ssa" -> text.contains("[Events]", true) && text.contains("Dialogue:", true)
        "xml", "ttml" -> !text.contains("<!DOCTYPE", true) && !text.contains("<!ENTITY", true) &&
            Regex("""<(?:[A-Za-z_][\w.-]*:)?tt(?:\s|>)""").containsMatchIn(text)
        "sub" -> Regex("""(?m)^\{\d+}\{\d+}""").containsMatchIn(text)
        else -> false
    }
}
