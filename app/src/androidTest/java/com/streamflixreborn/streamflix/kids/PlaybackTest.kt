package com.streamflixreborn.streamflix.kids

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.Lifecycle
import com.streamflixreborn.streamflix.BuildConfig
import com.streamflixreborn.streamflix.utils.CacheableFixture
import kotlinx.coroutines.flow.first
import androidx.media3.ui.PlayerView
import androidx.navigation.fragment.NavHostFragment
import com.streamflixreborn.streamflix.R
import com.streamflixreborn.streamflix.extractors.VidsrcRuExtractor
import com.streamflixreborn.streamflix.fragments.player.*
import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.providers.Provider
import com.streamflixreborn.streamflix.providers.TmdbProvider
import com.streamflixreborn.streamflix.utils.EpisodeManager
import com.streamflixreborn.streamflix.utils.ServerAvailability
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.*

class PlaybackTest : Instrumentation() {
    private var inspectFirstFrame = false
    private var selectedModes: List<String>? = null

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        inspectFirstFrame = arguments?.getString("inspectFirstFrame") == "true"
        selectedModes = arguments?.getString("modes")?.split(',')
        start()
    }

    override fun onStart() {
        val report = Bundle()
        val result = runCatching {
            val defaults = listOf("webview", "mp4", "episode", "dash", "missing", "audio", "startup", "error", "stall",
                    "pause", "repeat", "short", "back", "discover", "exhaust")
            for (mode in selectedModes ?: defaults) {
                require(mode in defaults || mode in listOf("audioFallback", "directMovie", "directEpisode", "dualMP4", "dualHLS", "dualDASH", "preferences"))
                val value = if (mode == "preferences") {
                    preferenceRoundTrip()
                    "passed"
                } else if (mode == "webview") {
                    cancelWebViewLookupFromWorker()
                    "passed"
                } else play(mode)
                report.putString(mode, value)
                sendStatus(1, Bundle().apply { putString(mode, value) })
            }
        }
        result.exceptionOrNull()?.let { report.putString("failure", it.stackTraceToString()) }
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
    }

    // Uses actual SharedPreferences and Android JSON without touching real series keys.
    private fun preferenceRoundTrip() {
        val store = com.streamflixreborn.streamflix.utils.SeriesTrackPreferences
        val series = java.util.UUID.randomUUID().toString()
        val key = requireNotNull(store.key("fixture-A", series))
        val other = requireNotNull(store.key("fixture-B", series))
        val text = androidx.media3.common.C.TRACK_TYPE_TEXT
        val audio = androidx.media3.common.C.TRACK_TYPE_AUDIO
        val prefs = targetContext.getSharedPreferences("series_track_choices", 0)
        try {
            check(store.key("fixture-A", null) == null)
            store.write(targetContext, key, text, null)
            check(store.read(targetContext, key, text) == "off")
            val format = androidx.media3.common.Format.Builder().setLanguage("en-US")
                .setLabel("English").setRoleFlags(androidx.media3.common.C.ROLE_FLAG_CAPTION)
                .setSelectionFlags(androidx.media3.common.C.SELECTION_FLAG_FORCED).build()
            store.write(targetContext, key, text, format)
            // Media3 normalizes tags to lowercase. Persistence uses BCP-47 case.
            val restored = store.decode(store.read(targetContext, key, text))
            val expected = store.describe(format).copy(language = "en-US")
            check(restored == expected) { "Expected $expected, restored $restored" }
            check(com.streamflixreborn.streamflix.utils.matchTrackIntent(expected,
                listOf(store.describe(format))) == 0)
            check(store.read(targetContext, other, text) == null)
            check(store.read(targetContext, key, audio) == null)
            prefs.edit().putInt("$key:$audio", 7).apply()
            check(store.read(targetContext, key, audio) == null)
            check(store.decode("invalid") == null)
        } finally {
            prefs.edit().remove("$key:$audio").remove("$key:$text").apply()
        }
    }

    private fun play(mode: String) = FixtureServer(context.assets).use { http ->
        FixtureServer(context.assets).use { secondary -> playWithServers(mode, http, secondary) }
    }

    private fun playWithServers(mode: String, http: FixtureServer, secondary: FixtureServer): String {
        val direct = mode == "audioFallback" || mode == "directMovie" || mode == "directEpisode"
        val id = "fixture-$mode"
        val title = if (mode == "audioFallback" || mode == "episode" || mode == "directEpisode") Video.Type.Episode(id, 1, "Episode", null, null,
            Video.Type.Episode.TvShow("series", "Series", null, null, null, null),
            Video.Type.Episode.Season(1, "One")) else Video.Type.Movie(id, "Fixture", "", "", null)
        val recovery = direct || mode in listOf("startup", "error", "stall", "audio")
        val route = when (mode) {
            "directMovie", "directEpisode" -> "error"
            "back" -> "startup"
            "exhaust" -> "error"
            else -> mode
        }
        val file = when (mode) {
            "audioFallback" -> "dual-italian.mp4"
            "directMovie", "directEpisode", "dualMP4" -> "dual.mp4"
            "dualHLS" -> "dual.m3u8"
            "dualDASH" -> "dual.mpd"
            "audio" -> "audio.mp4"
            "short" -> "playback.mp4"
            "episode", "stall" -> "film.m3u8"
            "dash" -> "film.mpd"
            else -> "long.mp4"
        }
        val events = CopyOnWriteArrayList<Pair<String, Long>>()
        val enumerated = CompletableDeferred<Unit>()
        val attached = CompletableDeferred<Unit>()
        val source = object : Provider by TmdbProvider("en"), CacheableFixture {
            override suspend fun getServers(id: String, videoType: Video.Type): List<Video.Server> {
                check(videoType == title && id == "fixture-$mode")
                enumerated.complete(Unit)
                if (mode == "discover") awaitCancellation()
                return buildList {
                    add(Video.Server("duplicate", "Fixture", "$route/$file"))
                    if (recovery || mode == "repeat") add(Video.Server("duplicate", "Fixture", if (direct) "backup/dual.mp4" else "backup/long.mp4"))
                }
            }
            override suspend fun getVideo(server: Video.Server): Video {
                if (server.src.startsWith("backup")) attached.await()
                val endpoint = if (direct && server.src.startsWith("backup")) secondary else http
                return Video("${endpoint.root}/${server.src}")
            }
        }
        var listeners = 0
        var players = 0
        var peakListeners = 0
        var peakPlayers = 0
        PlaybackFixtureActivity.fixture = object : PlaybackHost {
            override val directPlayback = direct
            override val provider = source
            override val originalLanguage = if (mode == "audioFallback") "en" else if (mode.startsWith("dual")) "it" else "ja"
            override val limits = Deadlines(6000, 3500)
            override fun event(name: String, server: Video.Server?) {
                when (name) {
                    "prepare" -> {
                        listeners++
                        http.armed = true
                        attached.complete(Unit)
                    }
                    "detach" -> listeners--
                    "player+" -> players++
                    "player-" -> players--
                }
                peakPlayers = maxOf(players, peakPlayers)
                peakListeners = maxOf(listeners, peakListeners)
                events.add(name to SystemClock.elapsedRealtime())
            }
        }
        val activity = startActivitySync(Intent(targetContext, PlaybackFixtureActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as PlaybackFixtureActivity
        fun player() = checkNotNull(activity.findViewById<PlayerView>(R.id.pv_player).player)
        fun model(): PlayerViewModel {
            val host = activity.supportFragmentManager.findFragmentById(R.id.player) as NavHostFragment
            return ViewModelProvider(checkNotNull(host.childFragmentManager.primaryNavigationFragment))[PlayerViewModel::class.java]
        }
        fun count(name: String) = events.count { it.first == name }
        fun waitEvent(name: String, n: Int = 1) = runBlocking {
            check(withTimeoutOrNull(45000) { while (count(name) < n) delay(50); true } == true) {
                "$mode missing $name #$n, events=$events"
            }
        }
        val start = SystemClock.elapsedRealtime()
        try {
            runOnMainSync {
                if (title is Video.Type.Episode) EpisodeManager.addEpisodes(listOf(title))
                activity.navigation.navigate(R.id.player, Bundle().apply {
                    putString("id", id)
                    putString("title", "Fixture")
                    putString("subtitle", "")
                    putBoolean("restartFromBeginning", true)
                    putParcelable("videoType", title)
                })
            }
            runBlocking { withTimeout(10000) { enumerated.await() } }
            if (mode != "missing") runOnMainSync {
                check(model().discoveryProvider === source)
                val original = if (direct) "en" else if (mode.startsWith("dual")) "it" else "ja"
                check(model().audioLanguages().first() == if (BuildConfig.FLAVOR == "kidflix") "en" else original)
            }
            when (mode) {
                "discover", "back" -> {
                    if (mode == "back") waitEvent("prepare")
                    runOnMainSync { activity.navigation.popBackStack() }
                    waitForIdleSync()
                    check(count("error") == 0 && count("FIRST_FRAME") == 0)
                }
                "missing" -> { waitEvent("unavailable"); check(count("prepare") == 0) }
                "exhaust" -> { waitEvent("exhausted"); check(count("error") == 1) }
                "short" -> { waitEvent("completed"); check(count("frame") == 1 && count("confirmed") == 0) }
                "repeat" -> {
                    waitEvent("frame")
                    repeat(19) { n ->
                        runBlocking { withTimeout(5000) {
                            while (true) {
                                var ready = false
                                runOnMainSync { ready = model().availableServers.value.size == 2 }
                                if (ready) break
                                delay(50)
                            }
                        } }
                        // Last switch deliberately re-prepares the current candidate.
                        runOnMainSync { model().apply {
                            getVideo(availableServers.value[if (n == 18) 0 else (n + 1) % 2])
                        } }
                        waitEvent("prepare", n + 2)
                    }
                    runOnMainSync { check(listeners == 1 && count("prepare") == 20) }
                    waitEvent("confirmed")
                }
                "pause" -> {
                    waitEvent("frame")
                    runOnMainSync { player().pause() }
                    Thread.sleep(7000)
                    runOnMainSync {
                        val manager = activity.supportFragmentManager
                        manager.beginTransaction().setMaxLifecycle(checkNotNull(manager.primaryNavigationFragment),
                            Lifecycle.State.STARTED).commitNow()
                    }
                    Thread.sleep(4000)
                    runOnMainSync {
                        val manager = activity.supportFragmentManager
                        manager.beginTransaction().setMaxLifecycle(checkNotNull(manager.primaryNavigationFragment),
                            Lifecycle.State.RESUMED).commitNow()
                        player().seekTo(1000)
                        player().play()
                    }
                    waitEvent("confirmed")
                    check(count("PROGRESS") == 0 && count("prepare") == 1)
                }
                "audioFallback", "directMovie", "directEpisode" -> {
                    waitEvent(if (mode == "audioFallback") "audio_mismatch" else "error")
                    waitEvent("frame")
                    waitEvent("confirmed")
                    check(http.calls.get() > 0 && secondary.calls.get() > 0)
                    check(count("dispatch") == 2 && count("prepare") == 2)
                    runOnMainSync {
                        val audio = player().currentTracks.groups.filter { it.type == androidx.media3.common.C.TRACK_TYPE_AUDIO }
                        check(audio.any { group ->
                            (0 until group.length).any { track ->
                                group.isTrackSelected(track) &&
                                    com.streamflixreborn.streamflix.utils.languageCode(group.getTrackFormat(track).language.orEmpty()) == "en"
                            }
                        })
                    }
                }
                "audio", "startup", "error", "stall" -> {
                    val failure = when (mode) {
                        "audio", "startup" -> "FIRST_FRAME"
                        "stall" -> "PROGRESS"
                        else -> "error"
                    }
                    waitEvent(failure)
                    waitEvent("frame", if (mode == "stall") 2 else 1)
                    check(count(failure) == 1 && count("prepare") == 2)
                    if (mode == "stall") check(count("confirmed") == 1)
                    if (mode == "audio") check(count("confirmed") == 0)
                    if (mode == "error") {
                        val reopened = runBlocking {
                            withTimeout(5000) { ServerAvailability.playback(source, id, title).first { it.finished } }
                        }
                        check(reopened.servers.single().src.startsWith("backup"))
                    }
                }
                else -> {
                    val frameOnly = inspectFirstFrame && mode.startsWith("dual")
                    waitEvent(if (frameOnly) "frame" else "confirmed")
                    runOnMainSync { check((frameOnly || player().currentPosition > 0) && player().videoSize.width > 0) }
                    if (mode.startsWith("dual")) runOnMainSync {
                        val groups = player().currentTracks.groups.filter { it.type == androidx.media3.common.C.TRACK_TYPE_AUDIO }
                        val tracks = groups.flatMap { group ->
                            (0 until group.length).filter { group.isTrackSupported(it) }.map {
                                com.streamflixreborn.streamflix.utils.languageCode(group.getTrackFormat(it).language.orEmpty()) to group.isTrackSelected(it)
                            }
                        }
                        check(tracks.map { it.first }.toSet().containsAll(listOf("en", "it"))) { "inventory=$tracks" }
                        val expected = if (BuildConfig.FLAVOR == "kidflix") "en" else "it"
                        check(tracks.single { it.second }.first == expected) { "selected=$tracks" }
                        events.add("selected-$expected" to SystemClock.elapsedRealtime())
                    }
                    check(count("frame") >= 1 && (frameOnly || count("confirmed") == 1))
                }
            }
        } finally {
            runOnMainSync { activity.finish() }
            waitForIdleSync()
            PlaybackFixtureActivity.fixture = null
            ServerAvailability.invalidate()
        }
        check(players == 0 && listeners == 0 && peakPlayers == 1 && peakListeners <= 1)
        return "requests=${http.calls.get()} players=$peakPlayers listeners=$peakListeners " +
            events.joinToString { (event, time) -> "$event=${time - start}ms" }
    }

    private fun cancelWebViewLookupFromWorker() = runBlocking {
        val lookup = withContext(Dispatchers.Main) {
            // Start the extractor on the WebView thread before cancelling on a worker.
            this@runBlocking.launch(Dispatchers.Main, start = CoroutineStart.UNDISPATCHED) {
                VidsrcRuExtractor().extract("about:blank")
            }
        }
        withContext(Dispatchers.IO) { lookup.cancelAndJoin() }
        check(lookup.isCancelled)
    }
}
