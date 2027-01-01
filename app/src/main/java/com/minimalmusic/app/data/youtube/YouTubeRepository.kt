package com.minimalmusic.app.data.youtube

import com.minimalmusic.app.model.Track
import com.minimalmusic.app.model.TrackSource
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.ExtractedStream
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.StreamResolveException
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.models.YouTubeClient
import com.metrolist.innertubex.models.response.GetSearchSuggestionsResponse
import com.metrolist.innertubex.pages.ItemsPage
import com.metrolist.innertubex.pages.PageContinuation
import com.metrolist.innertubex.pages.SearchFilter
import com.metrolist.innertubex.pages.SongItem
import com.metrolist.innertubex.pages.moreQueue
import com.metrolist.innertubex.pages.searchPage
import com.metrolist.innertubex.pages.watchQueue
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

data class YouTubeQueue(
    val items: List<Track>,
    val continuation: PageContinuation?,
    val currentIndex: Int?,
)

class YouTubeRepository(
    private val httpClient: HttpClient,
    private val innerTube: InnerTube,
    private val extractor: InnerTubeExtractor,
) {
    suspend fun search(query: String): List<Track> =
        withContext(Dispatchers.IO) {
            val page = innerTube.searchPage(query.trim(), SearchFilter.SONGS)
            val seen = HashSet<String>()
            page.items
                .asSequence()
                .filterIsInstance<SongItem>()
                .filter { seen.add(it.id) }
                .map { it.toTrack() }
                .toList()
        }

    suspend fun suggestions(query: String): List<String> =
        withContext(Dispatchers.IO) {
            val input = query.trim()
            if (input.length < 2) return@withContext emptyList()
            val response =
                innerTube
                    .getSearchSuggestions(YouTubeClient.WEB_REMIX, input, setLogin = false)
                    .body<GetSearchSuggestionsResponse>()
            parseSuggestions(response)
        }

    suspend fun fetchQueue(videoId: String): YouTubeQueue? {
        val radioPlaylistId = "RDAMVM$videoId"
        val radio = fetchQueue(videoId = videoId, playlistId = radioPlaylistId)
        if (radio != null && (radio.items.size > 1 || radio.continuation != null)) return radio
        val plain = fetchQueue(videoId = videoId, playlistId = null)
        return when {
            radio != null && plain != null -> if (radio.items.size >= plain.items.size) radio else plain
            else -> radio ?: plain
        }
    }

    private suspend fun fetchQueue(
        videoId: String,
        playlistId: String?,
    ): YouTubeQueue? =
        try {
            withContext(Dispatchers.IO) {
                val queue = innerTube.watchQueue(videoId = videoId, playlistId = playlistId)
                YouTubeQueue(
                    items = queue.items.items.map { it.toTrack() },
                    continuation = queue.items.continuation,
                    currentIndex = queue.currentIndex,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    suspend fun moreQueue(continuation: PageContinuation): ItemsPage<Track> =
        withContext(Dispatchers.IO) {
            val page = innerTube.moreQueue(continuation)
            ItemsPage(
                items = page.items.map { it.toTrack() },
                continuation = page.continuation,
            )
        }

    suspend fun resolveStream(videoId: String): ExtractedStream {
        val hints =
            ContentHints(wantVideo = false)
                .withStreamCapabilities(
                    allowHls = true,
                    allowSabr = true,
                    allowBoundedRange = true,
                    allowProgressive = false,
                )
        val stream =
            withContext(Dispatchers.IO) {
                extractor.extract(
                    videoId = videoId,
                    hints = hints,
                    audioQuality = AudioQuality.AUTO,
                )
            }
        return stream ?: throw StreamResolveException(
            StreamResolveException.Reason.NO_PLAYABLE_STREAM,
            "No playable audio stream was found.",
        )
    }

    /**
     * Resolve an audio-only, direct progressive stream suitable for saving to disk.
     *
     * SABR/HLS are disabled because downloads need a plain byte-range URL, and
     * MP4/AAC is requested first so the saved file is accepted by Android's
     * MediaStore. If no MP4 audio format is available, fall back to the best
     * audio-only format.
     */
    suspend fun resolveDownloadStream(videoId: String): ExtractedStream {
        val directHints =
            ContentHints(wantVideo = false)
                .withStreamCapabilities(
                    allowHls = false,
                    allowSabr = false,
                    allowBoundedRange = true,
                    allowProgressive = false,
                    allowWebmVideo = false,
                )
        suspend fun extract(quality: AudioQuality): ExtractedStream? =
            withContext(Dispatchers.IO) {
                extractor.extract(
                    videoId = videoId,
                    hints = directHints,
                    audioQuality = quality,
                )
            }
        val stream =
            try {
                extract(AudioQuality.MP4)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } ?: extract(AudioQuality.AUTO)
        val resolved =
            stream ?: throw StreamResolveException(
                StreamResolveException.Reason.NO_PLAYABLE_STREAM,
                "No downloadable audio stream was found.",
            )
        if (!resolved.audioUrl.startsWith("http", ignoreCase = true)) {
            throw StreamResolveException(
                StreamResolveException.Reason.NO_PLAYABLE_STREAM,
                "No downloadable audio stream was found.",
            )
        }
        return resolved
    }

    fun close() {
        innerTube.close()
        httpClient.close()
    }

    companion object {
        fun create(httpClient: HttpClient): YouTubeRepository {
            val innerTube = InnerTube(httpClient = httpClient)
            val configStore =
                RemotePlayerConfigStore(
                    httpClient = httpClient,
                    repository = PlayerConfigRepository.disabled(),
                )
            val cipher = YouTubeCipherService(httpClient = httpClient, remotePlayerConfigStore = configStore)
            val extractor =
                InnerTubeExtractor(
                    configParser = YtConfigParserImpl(httpClient, innerTube, configStore, cipherService = cipher),
                    cipherService = cipher,
                    innerTube = innerTube,
                )
            return YouTubeRepository(httpClient, innerTube, extractor)
        }
    }
}

private fun SongItem.toTrack(): Track =
    Track(
        source = TrackSource.YOUTUBE,
        id = id,
        title = title,
        artist = artists.joinToString(", ") { it.name },
        album = album?.name,
        durationMs = (durationSeconds ?: 0).toLong().coerceAtLeast(0L) * 1000L,
        artworkUrl = thumbnail?.let(::largerThumbnail),
        downloadable = true,
    )

private fun largerThumbnail(url: String): String =
    url.replace(Regex("=w\\d+-h\\d+"), "=w120-h120")

private fun parseSuggestions(response: GetSearchSuggestionsResponse?): List<String> {
    val suggestions = LinkedHashSet<String>()
    response?.contents?.forEach { section ->
        val renderer = section["searchSuggestionsSectionRenderer"]?.asObject() ?: return@forEach
        val contents = renderer["contents"]?.asArray() ?: return@forEach
        for (element in contents) {
            val item = element.asObject() ?: continue
            item["searchSuggestionRenderer"]?.asObject()?.let { suggestionRenderer ->
                val runs =
                    suggestionRenderer["suggestion"]
                        ?.asObject()
                        ?.get("runs")
                        ?.asArray()
                val text =
                    runs
                        ?.mapNotNull { run -> run.asObject()?.get("text")?.asString() }
                        ?.joinToString("")
                        ?.trim()
                        .orEmpty()
                val query =
                    suggestionRenderer["navigationEndpoint"]
                        ?.asObject()
                        ?.get("searchEndpoint")
                        ?.asObject()
                        ?.get("query")
                        ?.asString()
                        ?.trim()
                val value = text.ifEmpty { query.orEmpty() }
                if (value.isNotEmpty()) suggestions.add(value)
            }
            item["musicResponsiveListItemRenderer"]?.asObject()?.let { listRenderer ->
                val firstColumn =
                    listRenderer["flexColumns"]
                        ?.asArray()
                        ?.firstOrNull()
                        ?.asObject()
                        ?.get("musicResponsiveListItemFlexColumnRenderer")
                        ?.asObject()
                        ?.get("text")
                        ?.asObject()
                        ?.get("runs")
                        ?.asArray()
                val text =
                    firstColumn
                        ?.mapNotNull { run -> run.asObject()?.get("text")?.asString() }
                        ?.joinToString("")
                        ?.trim()
                        .orEmpty()
                if (text.isNotEmpty()) suggestions.add(text)
            }
        }
    }
    return suggestions.take(8)
}

private fun kotlinx.serialization.json.JsonElement.asObject(): JsonObject? = this as? JsonObject

private fun kotlinx.serialization.json.JsonElement.asArray(): JsonArray? = this as? JsonArray

private fun kotlinx.serialization.json.JsonElement.asString(): String? =
    (this as? JsonPrimitive)?.contentOrNull
