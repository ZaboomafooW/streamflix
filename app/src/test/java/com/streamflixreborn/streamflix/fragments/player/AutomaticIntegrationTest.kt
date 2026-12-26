package com.streamflixreborn.streamflix.fragments.player

import com.streamflixreborn.streamflix.BuildConfig
import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.providers.Provider
import com.streamflixreborn.streamflix.utils.*
import androidx.lifecycle.viewModelScope
import java.lang.reflect.Proxy
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

/** Real producer and VM. Only the preparation result and Main clock are controlled. */
@OptIn(ExperimentalCoroutinesApi::class)
class AutomaticIntegrationTest {
    private val movie = Video.Type.Movie("fixture", "Fixture", "", "", null)
    @Test fun directRecoveryUsesSecondDescriptorWithoutPrevalidation() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val source = Source().apply { release.complete(Unit) }
        val host = object : PlaybackHost {
            override val directPlayback = true
            override val provider = source
            override val originalLanguage = "ja"
            override val limits = Deadlines()
            override fun event(name: String, server: Video.Server?) {}
        }
        val vm = PlayerViewModel(movie, movie.id, host)
        try {
            runBlocking {
                withTimeout(5000) {
                    vm.state.first { it is PlayerViewModel.State.SuccessLoadingServers }
                    assertEquals(listOf("en", "ja"), vm.audioLanguages())
                    vm.selectAutomatic(null)
                    val first = vm.state.first { it is PlayerViewModel.State.SuccessLoadingVideo }
                        as PlayerViewModel.State.SuccessLoadingVideo
                    assertEquals("first", first.server.src)
                    vm.reportPlaybackFailure(requireNotNull(vm.beginAttempt(first.server)), java.io.IOException())
                    assertTrue(vm.recover(vm.state.first() as PlayerViewModel.State.FailedLoadingVideo))
                    val second = vm.state.first { it is PlayerViewModel.State.SuccessLoadingVideo }
                        as PlayerViewModel.State.SuccessLoadingVideo
                    assertEquals("second", second.server.src)
                    assertEquals(1, source.calls)
                }
            }
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    private class Source : Provider by (Proxy.newProxyInstance(Provider::class.java.classLoader,
        arrayOf(Provider::class.java)) { _, method, _ -> error(method.name) } as Provider), FixtureValidation {
        override val language = "en"
        val release = CompletableDeferred<Unit>()
        var calls = 0
        override suspend fun getServers(id: String, videoType: Video.Type): List<Video.Server> {
            calls++
            return listOf("first", "second").map { Video.Server("same", "same", it) }
        }
        override suspend fun getVideo(server: Video.Server): Video {
            if (server.src == "second") release.await()
            return Video(server.src)
        }
        override suspend fun validate(media: Video) = true
    }

    @Test fun publicationDeadlineRecoveryAndOwnership() {
        val scheduler = TestCoroutineScheduler()
        Dispatchers.setMain(StandardTestDispatcher(scheduler))
        val kids = BuildConfig.FLAVOR == "kidflix"
        try {
            for (arrival in listOf(0L, 300L, 1500L, 3999L, 4000L, 4001L, 800L, -1L, -2L)) {
                val source = Source()
                val flow = ServerAvailability.prefetch(source, movie.id, movie)
                val first = runBlocking { withTimeout(5000) { flow.first { it.servers.isNotEmpty() }.servers.single() } }
                first.candidate!!.audio = when (arrival) {
                    0L -> AudioEvidence.ENGLISH
                    1500L, 3999L -> AudioEvidence.OTHER
                    else -> AudioEvidence.UNKNOWN
                }
                val dispatched = mutableListOf<Pair<Long, Video.Server>>()
                val origin = scheduler.currentTime
                val host = object : PlaybackHost {
                    override val provider = source
                    override val limits = Deadlines()
                    override fun nowMs() = 1_000_000_000_000L + scheduler.currentTime
                    override fun event(name: String, server: Video.Server?) {
                        if (name == "dispatch") dispatched.add(scheduler.currentTime - origin to requireNotNull(server))
                    }
                }
                val vm = PlayerViewModel(movie, movie.id, host)
                scheduler.runCurrent()
                vm.selectAutomatic(null)
                vm.selectAutomatic(null)
                scheduler.runCurrent()
                val waits = kids && arrival != 0L
                assertEquals(if (waits) 0 else 1, dispatched.size)
                if (arrival == -1L) vm.selectServer(first.selectionId)
                if (arrival == -2L) vm.viewModelScope.cancel()
                scheduler.advanceTimeBy(arrival.coerceAtLeast(0))
                source.release.complete(Unit)
                val second = runBlocking { withTimeout(5000) { flow.first { it.finished }.servers.single { it !== first } } }
                if (arrival != 800L) second.candidate!!.audio = AudioEvidence.ENGLISH
                scheduler.runCurrent()
                scheduler.advanceTimeBy(5000)
                scheduler.runCurrent()
                vm.selectServer("stale")
                if (waits && arrival == -2L) {
                    assertTrue(dispatched.isEmpty())
                } else {
                    val expected = if (waits && arrival in 1..4000 && arrival != 800L) second else first
                    assertSame(expected, dispatched.single().second)
                    assertEquals(if (waits) arrival.coerceIn(0, 4000) else 0L, dispatched.single().first)
                    if (arrival == 300L) {
                        val loaded = runBlocking { withTimeout(5000) {
                            vm.state.first { it is PlayerViewModel.State.SuccessLoadingVideo }
                        } } as PlayerViewModel.State.SuccessLoadingVideo
                        vm.selectServer(loaded.server.selectionId)
                        assertSame(loaded, runBlocking { vm.state.first() })
                        assertEquals(1, dispatched.size)
                        val attempt = requireNotNull(vm.beginAttempt(loaded.server))
                        repeat(2) { vm.reportPlaybackFailure(attempt, java.io.IOException()) }
                        val failure = runBlocking { vm.state.first() } as PlayerViewModel.State.FailedLoadingVideo
                        runBlocking { repeat(2) { vm.recover(failure) } }
                        assertEquals(2, dispatched.size)
                        assertNotSame(expected, dispatched.last().second)
                        assertEquals(5300L, dispatched.last().first)
                    }
                }
                assertEquals(1, source.calls)
                vm.viewModelScope.cancel()
                scheduler.runCurrent()
                ServerAvailability.invalidate()
            }
        } finally {
            ServerAvailability.invalidate()
            Dispatchers.resetMain()
        }
    }
}
