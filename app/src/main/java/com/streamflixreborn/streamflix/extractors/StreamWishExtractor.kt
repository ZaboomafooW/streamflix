package com.streamflixreborn.streamflix.extractors

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.tanasi.retrofit_jsoup.converter.JsoupConverterFactory
import com.streamflixreborn.streamflix.StreamFlixApp
import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.JsUnpacker
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jsoup.nodes.Document
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Url
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers

open class StreamWishExtractor : Extractor() {

    override val name = "Streamwish"
    override val mainUrl = "https://streamwish.to"
    override val aliasUrls = listOf(
        "https://streamwish.com",
        "https://streamwish.to",
        "https://ajmidyad.sbs",
        "https://khadhnayad.sbs",
        "https://yadmalik.sbs",
        "https://hayaatieadhab.sbs",
        "https://kharabnahs.sbs",
        "https://atabkhha.sbs",
        "https://atabknha.sbs",
        "https://atabknhk.sbs",
        "https://atabknhs.sbs",
        "https://abkrzkr.sbs",
        "https://abkrzkz.sbs",
        "https://wishembed.pro",
        "https://mwish.pro",
        "https://strmwis.xyz",
        "https://awish.pro",
        "https://dwish.pro",
        "https://vidmoviesb.xyz",
        "https://embedwish.com",
        "https://cilootv.store",
        "https://uqloads.xyz",
        "https://tuktukcinema.store",
        "https://doodporn.xyz",
        "https://ankrzkz.sbs",
        "https://volvovideo.top",
        "https://streamwish.site",
        "https://wishfast.top",
        "https://ankrznm.sbs",
        "https://sfastwish.com",
        "https://eghjrutf.sbs",
        "https://eghzrutw.sbs",
        "https://playembed.online",
        "https://egsyxurh.sbs",
        "https://egtpgrvh.sbs",
        "https://flaswish.com",
        "https://obeywish.com",
        "https://cdnwish.com",
        "https://javsw.me",
        "https://cinemathek.online",
        "https://trgsfjll.sbs",
        "https://fsdcmo.sbs",
        "https://anime4low.sbs",
        "https://mohahhda.site",
        "https://ma2d.store",
        "https://dancima.shop",
        "https://swhoi.com",
        "https://gsfqzmqu.sbs",
        "https://jodwish.com",
        "https://swdyu.com",
        "https://strwish.com",
        "https://asnwish.com",
        "https://wishonly.site",
        "https://playerwish.com",
        "https://katomen.store",
        "https://streamwish.fun",
        "https://swishsrv.com",
        "https://iplayerhls.com",
        "https://hlsflast.com",
        "https://4yftwvrdz7.sbs",
        "https://ghbrisk.com",
        "https://eb8gfmjn71.sbs",
        "https://cybervynx.com",
        "https://edbrdl7pab.sbs",
        "https://stbhg.click",
        "https://dhcplay.com",
        "https://gradehgplus.com",
        "https://ultpreplayer.com",
        "https://hglink.to",
        "https://haxloppd.com",
        "https://streamwish.club",
        "https://streamwish.cc",
        "https://streamwish.biz",
        "https://swish.site",
        "https://wishon.site",
        "https://vidwish.site",
        "https://awish.top",
        "https://dwish.top",
        "https://mwish.top",
        "https://streamwish.info",
        "https://streamwish.net",
        "https://streamwish.org",
        "https://streamwish.live",
        "https://streamwish.me",
        "https://hanerix.com"
    )

    protected open val readRenderedPlayer = false
    protected var referer = ""
    val context = StreamFlixApp.instance.applicationContext

    override suspend fun extract(link: String): Video {
        if (referer.isEmpty()) {
            val uri = Uri.parse(link)
            if (uri.scheme != null && uri.host != null) {
                referer = "${uri.scheme}://${uri.host}/"
            }
        }
        val service = Service.build(mainUrl)
        val page = resolveRedirectWithWebView(context, link, mainUrl)
        val redirectedUrl = page.url
        val rendered = page.script?.let { StreamWishPlaylist.find(sequenceOf(it)) }
        val match = rendered ?: run {
            val document = service.get(redirectedUrl, referer = referer)
            val scripts = document.select("script").asSequence().map { it.data() }.flatMap { js ->
                sequence {
                    yield(js)
                    if (js.trimStart().startsWith("eval(")) JsUnpacker(js).unpack()?.let { yield(it) }
                }
            }
            StreamWishPlaylist.find(scripts) ?: throw Exception("Can't retrieve stream playlist")
        }
        val script = match.first
        val sources = StreamWishPlaylist.sources(script, match.second, redirectedUrl)
        val finalSource = sources.firstOrNull()
            ?: throw com.streamflixreborn.streamflix.utils.UnsupportedProviderResponse()
        if (readRenderedPlayer) android.util.Log.d("ServerAvailability",
            if (rendered != null) "2Embed: rendered playlist found" else "2Embed: static playlist found")

        val subtitles =
            Regex("file:\\s*\"(.*?)\"(?:,label:\\s*\"(.*?)\")?,kind:\\s*\"(.*?)\"").findAll(
                Regex("tracks:\\s*\\[(.*?)]").find(script)
                    ?.groupValues?.get(1)
                    ?: ""
            )
                .filter { it.groupValues[3] == "captions" }
                .mapNotNull {
                    com.streamflixreborn.streamflix.utils.remoteSubtitle(redirectedUrl, it.groupValues[2], it.groupValues[1])
                }
                .toList()

        val video = Video(
            source = finalSource,
            subtitles = subtitles,
            headers = mapOf(
                "Referer" to referer,
                "Origin" to "https://${Uri.parse(redirectedUrl).host}",
                "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                "Accept" to "*/*",
                "Accept-Language" to "en-US,en;q=0.5",
                "Connection" to "keep-alive",
            ),
        )

        return video.copy(alternateSources = sources.drop(1).map { video.copy(source = it) })
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun resolveRedirectWithWebView(context: Context, url: String, mainUrl: String): PlayerPage =
        withContext(Dispatchers.Main) {
            val webView = WebView(context)
            val result = try {
                // Leave time for the static page and a second attempt inside discovery's 35s limit.
                withTimeoutOrNull(if (readRenderedPlayer) 10_000L else 30_000L) {
                    suspendCancellableCoroutine<PlayerPage> { cont ->
                        webView.settings.javaScriptEnabled = true
                        webView.settings.domStorageEnabled = true

                        webView.webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val newUrl = request?.url.toString()
                                if (!readRenderedPlayer && (newUrl.contains(mainUrl) || newUrl.contains("/e/"))) {
                                    if (cont.isActive) cont.resume(PlayerPage(newUrl))
                                    return true
                                }
                                return false
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                if (!cont.isActive || url == null || url == "about:blank") return
                                if (!readRenderedPlayer || view == null) {
                                    cont.resume(PlayerPage(url))
                                    return
                                }
                                view.evaluateJavascript(
                                    """Array.from(document.scripts, s => s.textContent)
                                        .filter(s => /\.m3u8/i.test(s)).join('\n').slice(0, 524288)"""
                                ) { json ->
                                    if (cont.isActive) {
                                        val script = runCatching { org.json.JSONTokener(json).nextValue() as? String }.getOrNull()
                                        cont.resume(PlayerPage(url, script))
                                    }
                                }
                            }
                        }

                        webView.loadUrl(url)
                    }
                }
            } finally {
                webView.stopLoading()
                webView.destroy()
            }
            if (readRenderedPlayer && result == null)
                android.util.Log.w("ServerAvailability", "2Embed: render timed out, checking static page")
            result ?: PlayerPage(url)
        }


    private data class PlayerPage(val url: String, val script: String? = null)

    class UqloadsXyz : StreamWishExtractor() {
        override val name = "Uqloads"
        override val mainUrl = "https://uqloads.xyz"

        suspend fun extract(link: String, referer: String): Video {
            this.referer = referer
            return extract(link)
        }
    }

    class SwiftPlayersExtractor : StreamWishExtractor() {
        override val name = "SwiftPlayer"
        override val mainUrl = "https://swiftplayers.com/"
    }

    class SwishExtractor : StreamWishExtractor() {
        override val name = "Swish"
        override val mainUrl = "https://swishsrv.com/"
    }

    class HlswishExtractor : StreamWishExtractor() {
        override val name = "Hlswish"
        override val mainUrl = "https://hlswish.com/"
    }

    class PlayerwishExtractor : StreamWishExtractor() {
        override val name = "Playerwish"
        override val mainUrl = "https://playerwish.com/"
    }


    private interface Service {

        companion object {
            fun build(baseUrl: String): Service {
                val retrofit = Retrofit.Builder()
                    .baseUrl(baseUrl)
                    .addConverterFactory(JsoupConverterFactory.create())
                    .build()

                return retrofit.create(Service::class.java)
            }
        }

        @GET
        suspend fun get(
            @Url url: String,
            @Header("referer") referer: String = "",
        ): Document
    }
}