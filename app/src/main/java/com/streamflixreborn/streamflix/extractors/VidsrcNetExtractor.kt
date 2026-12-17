package com.streamflixreborn.streamflix.extractors

import android.util.Base64
import com.streamflixreborn.streamflix.extractors.PlayerMetadata.stage
import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser

internal fun vidSrcAlternatives(value: String): List<String> =
    value.splitToSequence(" or ").map { it.trim().replace(Regex("\\{[a-z]\\d+\\}"), "quibblezoomfable.com") }
        .filter(::validRemoteMediaUrl).distinct().take(8).toList()

internal suspend fun vidFrame(page: HttpUrl, document: Document, get: suspend (HttpUrl) -> String): HttpUrl {
    val frame = document.select("iframe#player_iframe").singleOrNull() ?: throw UnsupportedProviderResponse()
    val api = frame.attr("data-api").trim()
    val src = if (api.isEmpty()) frame.attr("src") else {
        val endpoint = sameHttpsOrigin(page, api)
        PlayerMetadata.source(get(endpoint))
    }
    return page.mediaReference(src)?.toHttpUrl() ?: throw UnsupportedProviderResponse()
}

class VidsrcNetExtractor : Extractor() {
    override val name = "Vidsrc.net"
    override val mainUrl = "https://vidsrc.sh"
    override val aliasUrls = listOf("https://vidsrc-embed.ru", "https://vsembed.ru")

    fun server(videoType: Video.Type): Video.Server {
        val link = when (videoType) {
            is Video.Type.Movie -> encodedQueryUrl("$mainUrl/embed/movie", "tmdb" to videoType.id)
            is Video.Type.Episode -> encodedQueryUrl("$mainUrl/embed/tv",
                "tmdb" to videoType.tvShow.id, "season" to videoType.season.number.toString(),
                "episode" to videoType.number.toString())
        }
        return Video.Server(id = name, name = name, src = link)
    }

    override suspend fun extract(link: String): Video {
        val entry = link.toHttpUrl()
        if (!validRemoteMediaUrl(link) || entry.port != 443 ||
            (aliasUrls + mainUrl).none { it.toHttpUrl().host == entry.host.removePrefix("www.") })
            throw UnsupportedProviderResponse()
        val page = stage("VidSrc embed") { PlayerMetadata.get(entry, emptyMap()) }
        val doc = Jsoup.parse(page.text, page.url.toString())
        val headers = mapOf("Referer" to page.url.toString())
        if (doc.selectFirst("iframe#player_iframe") == null)
            htmlMedia(doc, page.url.toString())?.let { return it }

        val frame = stage("VidSrc frame") {
            vidFrame(page.url, doc) { api ->
                stage("VidSrc API") { PlayerMetadata.get(api, headers).text }
            }
        }
        mediaPathMime(frame.toString())?.let { return Video(frame.toString(), headers = headers, type = it) }
        val player = stage("VidSrc player") { PlayerMetadata.get(frame, headers) }
        val playerDoc = Jsoup.parse(player.text, player.url.toString())
        htmlMedia(playerDoc, player.url.toString())?.let { return it }
        val nested = Regex("""\bsrc\s*:\s*['"](/prorcp/[^'"]+)['"]""")
            .findAll(player.text).map { it.groupValues[1] }.distinct().take(2).toList()
        val data = when (nested.size) {
            0 -> player
            1 -> stage("VidSrc nested player") {
                PlayerMetadata.get(sameHttpsOrigin(player.url, nested.single()),
                    mapOf("Referer" to player.url.toString()))
            }
            else -> throw UnsupportedProviderResponse()
        }
        if (data !== player) htmlMedia(Jsoup.parse(data.text), data.url.toString())?.let { return it }
        return stage("VidSrc PlayerJS") { playerJs(data.text, player.url.toString(), UserPreferences.providerLanguage) }
    }

    internal fun playerJs(body: String, referer: String, language: String? = null): Video {
        val file = Regex("""\bPlayerjs\s*\(\s*\{[^}]*?\bfile\s*:\s*(?:["']([^"']+)["']|([a-zA-Z0-9]+))""")
            .findAll(body).singleOrNull() ?: throw UnsupportedProviderResponse()
        val raw = file.groupValues[1].ifBlank {
            val id = file.groupValues[2]
            val payload = Jsoup.parse(body).select("div#$id").singleOrNull()?.text()
                ?: throw UnsupportedProviderResponse()
            decrypt(id, payload)
        }
        val tracks = Regex("""\bdefault_subtitles\s*=\s*["']([^"']+)["']""")
            .find(body)?.groupValues?.get(1).orEmpty()
        val captions = tracks.split(',').mapNotNull { item ->
            if ('[' !in item || ']' !in item) return@mapNotNull null
            val label = Parser.unescapeEntities(item.substringAfter('[').substringBefore(']'), false)
            remoteSubtitle(referer, label, item.substringAfter(']').trim())
        }
        val preferred = language?.takeUnless { it.isBlank() || it == "en" }
        val index = if (preferred == null) -1 else captions.indexOfFirst { it.label.contains(preferred, true) }
        val subtitles = captions.mapIndexed { i, caption ->
            if (i == index) caption.copy(default = true) else caption
        }
        val choices = vidSrcAlternatives(raw.replace("\\/", "/")).map {
            Video(it, subtitles, mapOf("Referer" to referer), mediaPathMime(it))
        }
        return choices.firstOrNull()?.copy(alternateSources = choices.drop(1))
            ?: throw UnsupportedProviderResponse()
    }

    // Preserve the existing legacy payload codecs for older PlayerJS responses.
    private fun decrypt(id: String, encrypted: String): String {
        return when (id) {
            "NdonQLf1Tzyx7bMG" -> NdonQLf1Tzyx7bMG(encrypted)
            "sXnL9MQIry" -> sXnL9MQIry(encrypted)
            "IhWrImMIGL" -> IhWrImMIGL(encrypted)
            "xTyBxQyGTA" -> xTyBxQyGTA(encrypted)
            "ux8qjPHC66" -> ux8qjPHC66(encrypted)
            "eSfH1IRMyL" -> eSfH1IRMyL(encrypted)
            "KJHidj7det" -> KJHidj7det(encrypted)
            "o2VSUnjnZl" -> o2VSUnjnZl(encrypted)
            "Oi3v1dAlaM" -> Oi3v1dAlaM(encrypted)
            "TsA2KGDGux" -> TsA2KGDGux(encrypted)
            "JoAHUMCLXV" -> JoAHUMCLXV(encrypted)
            else -> throw Exception("Encryption type not implemented yet: $id")
        }
    }

    private fun NdonQLf1Tzyx7bMG(a: String): String {
        val b = 3
        val c = mutableListOf<String>()
        for (d in a.indices step b) {
            c.add(a.substring(d, minOf(d + b, a.length)))
        }
        return c.reversed().joinToString("")
    }

    private fun sXnL9MQIry(a: String): String {
        val b = "pWB9V)[*4I`nJpp?ozyB~dbr9yt!_n4u"
        val d = a.chunked(2).map { it.toInt(16).toChar() }.joinToString("")
        var c = ""
        for (e in d.indices) {
            c += (d[e].code xor b[e % b.length].code).toChar()
        }
        var e = ""
        for (ch in c) {
            e += (ch.code - 3).toChar()
        }
        return String(Base64.decode(e, Base64.DEFAULT))
    }

    private fun IhWrImMIGL(a: String): String {
        val b = a.reversed()
        val c = b.map { ch ->
            when {
                (ch in 'a'..'m') || (ch in 'A'..'M') -> (ch.code + 13).toChar()
                (ch in 'n'..'z') || (ch in 'N'..'Z') -> (ch.code - 13).toChar()
                else -> ch
            }
        }.joinToString("")
        val d = c.reversed()
        return String(Base64.decode(d, Base64.DEFAULT))
    }

    private fun xTyBxQyGTA(a: String): String {
        val b = a.reversed()
        val c = b.filterIndexed { index, _ -> index % 2 == 0 }
        return Base64.decode(c, Base64.DEFAULT).toString(Charsets.UTF_8)
    }

    private fun ux8qjPHC66(a: String): String {
        val b = a.reversed()
        val c = "X9a(O;FMV2-7VO5x;Ao\u0005:dN1NoFs?j,"
        val d = b.chunked(2).map { it.toInt(16).toChar() }.joinToString("")
        var e = ""
        for (i in d.indices) {
            e += (d[i].code xor c[i % c.length].code).toChar()
        }
        return e
    }

    private fun eSfH1IRMyL(a: String): String {
        val b = a.reversed()
        val c = b.map { (it.code - 1).toChar() }.joinToString("")
        val d = c.chunked(2).map { it.toInt(16).toChar() }.joinToString("")
        return d
    }

    private fun KJHidj7det(a: String): String {
        val b = a.substring(10, a.length - 16)
        val c = "3SAY~#%Y(V%>5d/Yg\"\$G[Lh1rK4a;7ok"
        val d = String(Base64.decode(b, Base64.DEFAULT))
        val e = c.repeat((d.length + c.length - 1) / c.length).take(d.length)
        var f = ""
        for (i in d.indices) {
            f += (d[i].code xor e[i].code).toChar()
        }
        return f
    }

    private fun o2VSUnjnZl(a: String): String {
        val shift = 3

        return a.map { char ->
            when (char) {
                in 'a'..'z' -> {
                    val shifted = char - shift
                    if (shifted < 'a') shifted + 26 else shifted
                }
                in 'A'..'Z' -> {
                    val shifted = char - shift
                    if (shifted < 'A') shifted + 26 else shifted
                }
                else -> char
            }
        }.joinToString("")
    }

    private fun Oi3v1dAlaM(a: String): String {
        val b = a.reversed()
        val c = b.replace("-", "+").replace("_", "/")
        val d = String(Base64.decode(c, Base64.DEFAULT))
        var e = ""
        val f = 5
        for (ch in d) {
            e += (ch.code - f).toChar()
        }
        return e
    }

    private fun TsA2KGDGux(a: String): String {
        val b = a.reversed()
        val c = b.replace("-", "+").replace("_", "/")
        val d = String(Base64.decode(c, Base64.DEFAULT))
        var e = ""
        val f = 7
        for (ch in d) {
            e += (ch.code - f).toChar()
        }
        return e
    }

    private fun JoAHUMCLXV(a: String): String {
        val b = a.reversed()
        val c = b.replace("-", "+").replace("_", "/")
        val d = String(Base64.decode(c, Base64.DEFAULT))
        var e = ""
        val f = 3
        for (ch in d) {
            e += (ch.code - f).toChar()
        }
        return e
    }
}
