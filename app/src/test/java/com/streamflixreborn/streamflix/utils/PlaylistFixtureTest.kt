package com.streamflixreborn.streamflix.utils

import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistFixtureTest {
    @Test fun resolvesAndOrdersLocalVariants() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=100,RESOLUTION=320x180\nlow.m3u8\n" +
                    "#EXT-X-STREAM-INF:BANDWIDTH=900,RESOLUTION=1280x720\n../high.m3u8\n").toResponseBody()).build()
        }.build()
        val videos = PlaylistUtils(client).extractFromHls("https://fixture.invalid/test/master.m3u8")
        assertEquals(listOf("https://fixture.invalid/high.m3u8", "https://fixture.invalid/test/low.m3u8"), videos.map { it.source })
    }
}
