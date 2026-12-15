package com.streamflixreborn.streamflix.utils

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Format
import org.json.JSONArray

internal object SeriesTrackPreferences {
    fun key(provider: String?, seriesId: String?): String? =
        if (provider.isNullOrBlank() || seriesId.isNullOrBlank()) null
        else JSONArray().put(provider).put(seriesId).toString()

    fun read(context: Context, key: String?, type: Int): String? {
        if (key == null) return null
        return try {
            context.getSharedPreferences("series_track_choices", Context.MODE_PRIVATE).getString("$key:$type", null)
        } catch (_: ClassCastException) { null }
    }

    fun decode(value: String?): TrackIntent? {
        if (value.isNullOrBlank() || value == "off") return null
        return try {
            val row = JSONArray(value)
            if (row.length() != 5 || row.get(0) !is String || row.get(1) !is String ||
                (2..4).any { row.get(it) !is Int }) null
            else TrackIntent(row.getString(0), row.getString(1), row.getInt(2), row.getInt(3), row.getInt(4))
        } catch (_: org.json.JSONException) { null }
    }

    fun describe(format: Format) = TrackIntent(format.language.orEmpty(), format.label.orEmpty(),
        format.roleFlags, format.selectionFlags and C.SELECTION_FLAG_FORCED, format.channelCount)

    fun write(context: Context, key: String, type: Int, format: Format?) {
        val value = format?.let(::describe)?.let {
            val label = it.label.takeUnless { name -> name.length > 256 || "://" in name ||
                '?' in name || name.any(Char::isISOControl) }.orEmpty()
            val tag = normalizedLanguageTag(it.language)
            if (tag.isEmpty() && label.isEmpty()) return
            JSONArray().put(tag.ifEmpty { it.language.takeIf { value -> value.equals("und", true) }.orEmpty() }).put(label).put(it.role).put(it.forced).put(it.channels).toString()
        } ?: "off"
        context.getSharedPreferences("series_track_choices", Context.MODE_PRIVATE).edit().putString("$key:$type", value).apply()
    }
}
