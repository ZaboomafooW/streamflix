package com.streamflixreborn.streamflix.extractors

import com.google.gson.JsonParser
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal class FilemoonSession : CookieJar {
    private val stored = mutableListOf<Cookie>()

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        for (cookie in cookies) {
            stored.removeAll {
                it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path
            }
            if (cookie.expiresAt > System.currentTimeMillis()) stored.add(cookie)
        }
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        stored.removeAll { it.expiresAt <= now }
        return stored.filter { it.matches(url) }.sortedByDescending { it.path.length }
    }
}

internal fun filemoonSource(json: String): String {
    val sources = JsonParser.parseString(json).asJsonObject.get("sources")
    if (sources != null && sources.isJsonArray) {
        for (item in sources.asJsonArray) {
            if (!item.isJsonObject) continue
            val value = item.asJsonObject.get("url") ?: continue
            if (!value.isJsonPrimitive || !value.asJsonPrimitive.isString) continue
            val url = value.asString.trim()
            if (url.toHttpUrlOrNull() != null) return url
        }
    }
    throw IllegalStateException("No usable Filemoon source")
}

internal fun filemoonEmbed(link: String): HttpUrl {
    val url = (if (link.startsWith("//")) "https:$link" else link).toHttpUrlOrNull()
        ?: throw IllegalArgumentException("Invalid Filemoon URL")
    require(url.username.isEmpty() && url.password.isEmpty() &&
        url.pathSegments.first() in listOf("e", "d") &&
        url.pathSegments.getOrNull(1)?.matches(Regex("[A-Za-z0-9_-]+")) == true
    ) { "Invalid Filemoon embed path" }
    return url
}
