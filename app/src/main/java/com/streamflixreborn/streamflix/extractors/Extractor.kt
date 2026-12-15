package com.streamflixreborn.streamflix.extractors

import android.util.Log
import com.streamflixreborn.streamflix.models.Video
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private fun routeUrl(value: String) = when {
    value.startsWith("//") -> "https:$value"
    "://" in value -> value
    else -> "https://$value"
}.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }

internal fun selectExtractor(
    link: String,
    server: Video.Server?,
    candidates: Iterable<Extractor>,
): Extractor? {
    val url = routeUrl(link) ?: return null
    val host = url.host.removePrefix("www.")
    fun matches(base: String): Boolean {
        val route = routeUrl(base) ?: return false
        val path = route.encodedPath.trimEnd('/')
        return route.host.removePrefix("www.") == host &&
            (url.encodedPath == path || url.encodedPath.startsWith("$path/"))
    }

    val primary = candidates.filter { matches(it.mainUrl) }
    if (primary.isNotEmpty()) return primary.singleOrNull()

    // Subclasses inherit the base adapter's aliases. Count that declaration once.
    val aliases = candidates.filter { it.aliasUrls.any(::matches) }
    if (aliases.isNotEmpty()) return aliases.singleOrNull { adapter ->
        aliases.none { other -> other !== adapter && other.javaClass != adapter.javaClass &&
            other.javaClass.isAssignableFrom(adapter.javaClass) }
    }
    val rotating = candidates.filter { it.rotatingDomain.any { pattern -> pattern.containsMatchIn(host) } }
    if (rotating.isNotEmpty()) return rotating.singleOrNull()

    val label = server?.name ?: return null
    return candidates.singleOrNull {
        it.name.isNotBlank() && Regex("(?<![a-z0-9])" + Regex.escape(it.name) + "(?![a-z0-9])",
            RegexOption.IGNORE_CASE).containsMatchIn(label)
    }
}

private class ExtractionTrace(val visited: Set<String>) : kotlin.coroutines.AbstractCoroutineContextElement(Key) {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<ExtractionTrace>
}

internal suspend fun dispatchExtraction(
    link: String,
    server: Video.Server?,
    candidates: Iterable<Extractor>,
): Video {
    val extractor = selectExtractor(link, server, candidates)
        ?: throw Exception("No extractors found for supplied link")
    val target = routeUrl(link) ?: throw com.streamflixreborn.streamflix.utils.UnsupportedProviderResponse()
    val key = com.streamflixreborn.streamflix.utils.identity(extractor.javaClass.name, target.toString())
    val visited = kotlinx.coroutines.currentCoroutineContext()[ExtractionTrace]?.visited.orEmpty()
    if (key in visited || visited.size >= 8) throw com.streamflixreborn.streamflix.utils.UnsupportedProviderResponse()
    return kotlinx.coroutines.withContext(ExtractionTrace(visited + key)) { extractor.extract(link, server) }
}

abstract class Extractor {

    abstract val name: String
    abstract val mainUrl: String
    open val aliasUrls: List<String> = emptyList()
    open val rotatingDomain: List<Regex> = emptyList()

    // THIS is the main method all subclasses must implement
    abstract suspend fun extract(link: String): Video

    // THIS is a convenience helper
    open suspend fun extract(link: String, server: Video.Server? = null): Video {
        return extract(link)
    }

    companion object {
        private val extractors by lazy { registeredExtractors() }

        private fun registeredExtractors() = listOf(
            JKPlayerExtractor(),
            RabbitstreamExtractor(),
            RabbitstreamExtractor.MegacloudExtractor(),
            RabbitstreamExtractor.DokicloudExtractor(),
            RabbitstreamExtractor.PremiumEmbedingExtractor(),
            UpzoneExtractor(),
            StreamhubExtractor(),
            VtubeExtractor(),
            NuuploadExtractor(),
            VoeExtractor(),
            StreamtapeExtractor(),
            VidozaExtractor(),
            VidsrcToExtractor(),
            VidplayExtractor(),
            NekostreamExtractor(),
            FilemoonExtractor(),
            VidplayExtractor.MyCloud(),
            VidplayExtractor.VidplayOnline(),
            MyFileStorageExtractor(),
            MoflixExtractor(),
            MStreamDayExtractor(),
            VidsrcNetExtractor(),
            StreamWishExtractor(),
            StreamWishExtractor.UqloadsXyz(),
            StreamWishExtractor.SwishExtractor(),
            StreamWishExtractor.HlswishExtractor(),
            StreamWishExtractor.PlayerwishExtractor(),
            StreamWishExtractor.SwiftPlayersExtractor(),
            TwoEmbedExtractor(),
            ChillxExtractor(),
            ChillxExtractor.JeanExtractor(),
            MoviesapiExtractor(),
            CloseloadExtractor(),
            LuluVdoExtractor(),
            DoodLaExtractor(),
            DoodLaExtractor.DoodLiExtractor(),
            VidPlyExtractor(),
            MagaSavorExtractor(),
            VidMoLyExtractor(),
            VidMoLyExtractor.ToDomain(),
            VideoSibNetExtractor(),
            SaveFilesExtractor(),
            BigWarpExtractor(),
            DoodLaExtractor.DoodExtractor(),
            LoadXExtractor(),
            VidHideExtractor(),
            VeevExtractor(),
            RidooExtractor(),
            USTRExtractor(),
            VidGuardExtractor(),
            OkruExtractor(),
            StreamSBExtractor(),
            Mp4UploadExtractor(),
            StreamlareExtractor(),
            NinjaStreamExtractor(),
            UchExtractor(),
            VixSrcExtractor(),
            GoodstreamExtractor(),
            LamovieExtractor(),
            UqloadExtractor(),
            MailRuExtractor(),
            MixDropExtractor(),
            SupervideoExtractor(),
            DroploadExtractor(),
            RpmvidExtractor(),
            YourUploadExtractor(),
            PlusPomlaExtractor(),
            OneuploadExtractor(),
            FsvidExtractor(),
            GoogleDriveExtractor(),
            PcloudExtractor(),
            AmazonDriveExtractor(),
            VidzyExtractor(),
            GuploadExtractor(),
            StreamUpExtractor(),
            EinschaltenExtractor(),
            VidLinkExtractor(),
            VidsrcRuExtractor(),
            VidflixExtractor(),
            VidrockExtractor(),
            VideasyExtractor(),
            VidzeeExtractor(),
            VidnestExtractor(),
            PrimeSrcExtractor(),
            PrimeloadExtractor(),
            VidoraExtractor(),
            GxPlayerExtractor(),
            UpZurExtractor(),
            DailymotionExtractor(),
            ApiVoirFilmExtractor(),
            StreamixExtractor(),
            ShareCloudyExtractor(),
            StreamrubyExtractor(),
            VidaraExtractor(),
            VidsonicExtractor(),
            HxfileExtractor(),
            ZillaExtractor(),
            PDrainExtractor(),
            MaxstreamExtractor(),
            VidxGoExtractor()
        )

        suspend fun extract(link: String, server: Video.Server? = null): Video {
            var finalLink = link
            
            // 1. RISOLUZIONE BRIDGE UNIVERSALE (StreamHG/Sync/Cuevana)
            // Facciamo questo PRIMA di cercare l'estrattore perché il link bridge (es. mysync.mov)
            // non appartiene a nessun estrattore specifico, ma il link risolto sì (es. filemoon).
            if (routeUrl(link)?.let { it.host.removePrefix("www.") == "mysync.mov" && it.encodedPath.startsWith("/stream/") } == true) {
                try {
                    val client = okhttp3.OkHttpClient.Builder()
                        .followRedirects(true)
                        .followSslRedirects(true)
                        .build()
                    
                    val responseBody = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        val request = okhttp3.Request.Builder()
                            .url(link)
                            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36")
                            .build()
                        client.newCall(request).execute().use { it.body?.string() }
                    } ?: ""
                    
                    val redirectUrl = responseBody.substringAfter("window.location.replace(\"", "").substringBefore("\"")
                        .ifEmpty { responseBody.substringAfter("window.location.href = \"", "").substringBefore("\"") }
                        .ifEmpty { responseBody.substringAfter("src=\"", "").substringBefore("\"") }
                    
                    if (redirectUrl.isNotEmpty() && redirectUrl.startsWith("http")) {
                        Log.d("Extractor", "Redirect resolved")
                        finalLink = redirectUrl
                    }
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    Log.e("Extractor", "Redirect failed: ${e.javaClass.simpleName}")
                }
            }

            return dispatchExtraction(
                link = finalLink,
                server = server,
                candidates = extractors,
            )
        }
    }
}
