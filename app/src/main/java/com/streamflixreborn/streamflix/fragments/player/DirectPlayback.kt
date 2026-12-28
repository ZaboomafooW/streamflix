package com.streamflixreborn.streamflix.fragments.player

import com.streamflixreborn.streamflix.models.Video
import com.streamflixreborn.streamflix.providers.Provider
import com.streamflixreborn.streamflix.utils.SeriesGroups
import com.streamflixreborn.streamflix.utils.identity
import com.streamflixreborn.streamflix.utils.presentationIdentity
import com.streamflixreborn.streamflix.utils.selectionId
import com.streamflixreborn.streamflix.utils.sourceAffinityId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.streamflixreborn.streamflix.utils.MatchedSources
import com.streamflixreborn.streamflix.providers.TmdbProvider
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withTimeoutOrNull

/** Retain the provider's native descriptor and resolver only in this playback session. */
internal data class ProviderReference(val owner: String, val nativeId: String, val source: String)

internal fun discoverDirect(provider: Provider, id: String, type: Video.Type) = channelFlow {
    // TMDb publishes local descriptors before the slower remote lookups complete.
    // Channel serialization lets the player keep its original selection as new rows arrive.
    suspend fun primary() {
        try {
            withTimeoutOrNull(12_000L) {
                if (provider is TmdbProvider) {
                    val final = provider.discoverServers(id, type) { batch ->
                        if (batch.isNotEmpty()) send(batch)
                    }
                    send(final)
                } else {
                    send(provider.getServers(id, SeriesGroups.native(provider, type)))
                }
            }
        } catch (cancel: CancellationException) {
            if (provider !is TmdbProvider) throw cancel
            currentCoroutineContext().ensureActive()
        } catch (_: Exception) {
            // A failed primary must not discard independent provider results.
        }
    }
    if (provider is TmdbProvider && provider.language == "en") {
        launch { primary() }
        withTimeoutOrNull(21_000L) {
            MatchedSources.discover(type, needed = { true }, failure = {}) { owner, matches ->
                send(ownedDescriptors(owner, matches))
            }
        }
    } else primary()
}.flowOn(Dispatchers.IO)

internal fun ownedDescriptors(owner: Provider, servers: List<Video.Server>) =
    servers.map { server ->
        server.copy().also {
            it.resolver = server.resolver ?: owner
            it.video = server.video
        }
    }

internal class DirectSources {
    private val seen = linkedMapOf<ProviderReference, Video.Server>()

    fun append(batch: List<Video.Server>): List<Video.Server> {
        for (server in batch) {
            val reference = ProviderReference(server.resolver?.name.orEmpty(), server.id,
                identity(server.src.ifBlank { server.name }, server.video?.presentationIdentity().orEmpty()))
            seen.getOrPut(reference) {
                val token = identity("direct", reference.owner, reference.nativeId, reference.source)
                server.copy(preparedSelectionId = token).also {
                    it.resolver = server.resolver
                    it.video = server.video
                }
            }
        }
        return seen.values.toList()
    }
}

internal fun directChoice(servers: List<Video.Server>, hint: String?) =
    servers.firstOrNull { it.selectionId == hint }
        ?: servers.firstOrNull { hint != null && (it.seriesSource() == hint || it.sourceAffinityId == hint) }
        ?: servers.firstOrNull { it.video != null }
        ?: servers.firstOrNull { it.resolver != null }
        ?: servers.firstOrNull()
