package com.streamflixreborn.streamflix.fragments.player

import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.utils.identity
import com.streamflixreborn.streamflix.utils.selectionId
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

// Native IDs and URLs can change every episode. Store only an opaque provider/host key.
internal fun Video.Server.seriesSource() = identity("series-source", resolver?.name.orEmpty(), name)

internal fun seriesMemoryKey(catalog: String, type: Video.Type, language: String): String? {
    val series = (type as? Video.Type.Episode)?.tvShow?.id?.takeIf { it.isNotBlank() } ?: return null
    return identity(catalog, series, language)
}

internal class RecoveryPosition {
    var millis: Long? = null
        private set

    fun record(position: Long, rendered: Boolean, progressing: Boolean) {
        if (rendered && progressing && position >= 0) millis = position
    }
}

/** Give the preferred server a head start. Race only one backup and stop the loser. */
internal suspend fun resolveDirect(
    primary: Video.Server,
    backup: Video.Server?,
    failed: MutableSet<String>,
    load: suspend (Video.Server) -> Video
): Pair<Video.Server, Video> = coroutineScope {
    val results = Channel<Pair<Video.Server, Video?>>(2)
    val startBackup = CompletableDeferred<Unit>()
    val jobs = listOfNotNull(primary, backup).mapIndexed { index, server ->
        launch {
            if (index > 0) withTimeoutOrNull(1_500L) { startBackup.await() }
            val media = try {
                server.video ?: withTimeoutOrNull(8_000L) { load(server) }
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                null
            }?.takeIf { it.source.isNotBlank() }
            if (media == null) {
                failed.add(server.selectionId)
                startBackup.complete(Unit)
            }
            results.send(server to media)
        }
    }
    try {
        repeat(jobs.size) {
            val (server, video) = results.receive()
            if (video != null) return@coroutineScope server to video
        }
        throw java.io.IOException("No playable source within resolution deadline")
    } finally {
        jobs.forEach { it.cancel() }
        startBackup.cancel()
    }
}
