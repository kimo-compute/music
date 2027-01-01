package com.minimalmusic.app.playback

import android.content.Context
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.minimalmusic.app.AppContainer
import com.minimalmusic.app.model.Track
import com.minimalmusic.app.model.TrackSource
import com.minimalmusic.app.data.youtube.YouTubeQueue
import com.metrolist.innertubex.extraction.StreamResolveException
import com.metrolist.innertubex.pages.PageContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

class PlaybackEngine(
    private val context: Context,
    private val container: AppContainer,
) {
    val player: ExoPlayer =
        ExoPlayer
            .Builder(context)
            .setAudioAttributes(
                AudioAttributes
                    .Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true,
            ).setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val state = container.playbackState
    private var mode = PlaybackMode.NONE
    private var released = false
    @Volatile
    private var playbackPositionMs = 0L
    private var youtubeQueue: List<Track> = emptyList()
    private var youtubeQueueIndex = 0
    private var youtubeContinuation: PageContinuation? = null
    private val youtubeAddedKeys = HashSet<String>()
    private val youtubeFailedKeys = HashSet<String>()
    private val trackByMediaKey = HashMap<String, Track>()
    private var youtubeResolutionJob: Job? = null
    private var youtubePrefetchJob: Job? = null
    private var prefetchForKey: String? = null
    private var recoveryJob: Job? = null
    private var youtubePendingAutoAdvance = false
    private var youtubeRadioAttemptedForKey: String? = null
    private var recoveryAttempts = 0
    private var lastTransitionKey: String? = null

    private val listener =
        object : Player.Listener {
            override fun onMediaItemTransition(
                mediaItem: MediaItem?,
                reason: Int,
            ) {
                val track = mediaItem?.mediaId?.let { trackByMediaKey[it] } ?: return
                if (track.mediaKey != lastTransitionKey) {
                    lastTransitionKey = track.mediaKey
                    recoveryAttempts = 0
                }
                if (mode == PlaybackMode.YOUTUBE) {
                    val index = youtubeQueue.indexOfFirst { it.mediaKey == track.mediaKey }
                    if (index >= 0) youtubeQueueIndex = index
                }
                playbackPositionMs = 0L
                state.update {
                    it.copy(
                        currentTrack = track,
                        positionMs = 0L,
                        durationMs = track.durationMs.takeIf { duration -> duration > 0L } ?: it.durationMs,
                        errorMessage = null,
                        hasNext = player.hasNextMediaItem(),
                        hasPrevious = player.hasPreviousMediaItem(),
                    )
                }
                if (mode == PlaybackMode.YOUTUBE) {
                    prefetchNextYouTube()
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_ENDED -> {
                        if (mode == PlaybackMode.YOUTUBE && youtubePrefetchJob?.isActive == true) {
                            youtubePendingAutoAdvance = true
                        } else {
                            state.update { it.copy(isPlaying = false, isBuffering = false) }
                        }
                    }

                    Player.STATE_BUFFERING -> {
                        state.update { it.copy(isBuffering = true) }
                    }

                    else -> {
                        state.update { it.copy(isBuffering = false) }
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                state.update { it.copy(isPlaying = isPlaying) }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                playbackPositionMs = player.currentPosition.coerceAtLeast(0L)
            }

            override fun onPlayerError(error: PlaybackException) {
                handlePlayerError(error)
            }
        }

    private val tickerJob =
        scope.launch {
            while (currentCoroutineContext().isActive) {
                delay(250L)
                if (released) break
                val track = state.value.currentTrack ?: continue
                val position = player.currentPosition.coerceAtLeast(0L)
                playbackPositionMs = position
                val playerDuration = player.duration
                val duration =
                    when {
                        playerDuration > 0L -> playerDuration
                        track.durationMs > 0L -> track.durationMs
                        else -> 0L
                    }
                state.update {
                    it.copy(
                        positionMs = position,
                        durationMs = duration,
                        isPlaying = player.isPlaying,
                        isBuffering = player.playbackState == Player.STATE_BUFFERING && player.playWhenReady,
                        hasNext = player.hasNextMediaItem(),
                        hasPrevious = player.hasPreviousMediaItem(),
                    )
                }
            }
        }

    init {
        player.addListener(listener)
    }

    fun handleIntent(intent: Intent) {
        if (released) return
        when (intent.action) {
            PlaybackCommands.ACTION_PLAY_YOUTUBE -> {
                PlaybackCommands.trackFromIntent(intent)?.let(::playYouTube)
            }

            PlaybackCommands.ACTION_PLAY_LOCAL -> {
                PlaybackCommands.trackFromIntent(intent)?.let(::playLocal)
            }

            PlaybackCommands.ACTION_TOGGLE -> togglePlayPause()
            PlaybackCommands.ACTION_PLAY -> resume()
            PlaybackCommands.ACTION_PAUSE -> player.pause()
            PlaybackCommands.ACTION_SEEK -> {
                val position = intent.getLongExtra(PlaybackCommands.EXTRA_POSITION_MS, 0L).coerceAtLeast(0L)
                if (player.mediaItemCount > 0) player.seekTo(position)
            }

            PlaybackCommands.ACTION_NEXT -> skipNext()
            PlaybackCommands.ACTION_PREVIOUS -> skipPrevious()
        }
    }

    private fun playYouTube(track: Track) {
        cancelYouTubeJobs()
        recoveryJob?.cancel()
        recoveryJob = null
        recoveryAttempts = 0
        lastTransitionKey = null
        mode = PlaybackMode.YOUTUBE
        player.stop()
        player.clearMediaItems()
        trackByMediaKey.clear()
        youtubeQueue = listOf(track)
        youtubeQueueIndex = 0
        youtubeContinuation = null
        youtubeAddedKeys.clear()
        youtubeAddedKeys.add(track.mediaKey)
        youtubeFailedKeys.clear()
        youtubePendingAutoAdvance = false
        youtubeRadioAttemptedForKey = null
        trackByMediaKey[track.mediaKey] = track
        playbackPositionMs = 0L
        state.value = PlaybackUiState(currentTrack = track, isLoading = true, durationMs = track.durationMs)
        youtubeResolutionJob =
            scope.launch {
                try {
                    val (stream, queue) =
                        coroutineScope {
                            val queueDeferred =
                                async(Dispatchers.IO) {
                                    container.youTubeRepository.fetchQueue(track.id)
                                }
                            val resolved =
                                withContext(Dispatchers.IO) {
                                    container.youTubeRepository.resolveStream(track.id)
                                }
                            resolved to queueDeferred.await()
                        }
                    if (mode != PlaybackMode.YOUTUBE || state.value.currentTrack?.mediaKey != track.mediaKey) {
                        return@launch
                    }
                    if (queue != null) applyYouTubeQueue(queue, track)
                    val source =
                        MediaSources.youtubeSource(stream, track, container.httpClient) { playbackPositionMs }
                    player.setMediaSource(source)
                    player.prepare()
                    player.play()
                    state.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = null,
                            durationMs = stream.sabrBootstrap?.durationMs?.takeIf { value -> value > 0L }
                                ?: track.durationMs,
                        )
                    }
                    prefetchNextYouTube()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    if (mode == PlaybackMode.YOUTUBE && state.value.currentTrack?.mediaKey == track.mediaKey) {
                        state.update {
                            it.copy(
                                isLoading = false,
                                isPlaying = false,
                                isBuffering = false,
                                errorMessage = userMessage(error),
                            )
                        }
                    }
                }
            }
    }

    private fun applyYouTubeQueue(
        queue: YouTubeQueue,
        selected: Track,
    ) {
        val items = queue.items
        val selectedIndex = items.indexOfFirst { it.id == selected.id }
        val ordered =
            if (selectedIndex >= 0) {
                items.drop(selectedIndex)
            } else {
                listOf(selected) + items
            }
        val deduped = ArrayList<Track>(ordered.size)
        val seen = HashSet<String>()
        for (item in ordered) {
            if (seen.add(item.id)) deduped.add(item)
        }
        if (deduped.isEmpty() || deduped.first().id != selected.id) {
            deduped.add(0, selected)
        }
        youtubeQueue = deduped
        youtubeQueueIndex = 0
        youtubeContinuation = queue.continuation
        deduped.forEach { trackByMediaKey[it.mediaKey] = it }
    }

    private fun playLocal(track: Track) {
        cancelYouTubeJobs()
        recoveryJob?.cancel()
        recoveryJob = null
        recoveryAttempts = 0
        lastTransitionKey = null
        mode = PlaybackMode.LOCAL
        player.stop()
        player.clearMediaItems()
        trackByMediaKey.clear()
        youtubeQueue = emptyList()
        youtubeQueueIndex = 0
        youtubeContinuation = null
        youtubeAddedKeys.clear()
        youtubeFailedKeys.clear()
        youtubePendingAutoAdvance = false
        playbackPositionMs = 0L
        state.value = PlaybackUiState(currentTrack = track, isLoading = true, durationMs = track.durationMs)
        scope.launch {
            val indexed =
                try {
                    withContext(Dispatchers.IO) { container.localMusicRepository.getAll() }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyList()
                }
            if (mode != PlaybackMode.LOCAL) return@launch
            val selectedIndex = indexed.indexOfFirst { it.id == track.id || it.contentUri == track.contentUri }
            val playable = if (selectedIndex >= 0) indexed else listOf(track)
            val startIndex = if (selectedIndex >= 0) selectedIndex else 0
            trackByMediaKey.clear()
            playable.forEach { trackByMediaKey[it.mediaKey] = it }
            val items = playable.map { MediaSources.localMediaItem(it) }
            player.setMediaItems(items, startIndex, 0L)
            player.prepare()
            player.play()
            state.update {
                it.copy(
                    isLoading = false,
                    errorMessage = null,
                    currentTrack = playable[startIndex],
                    durationMs = playable[startIndex].durationMs,
                )
            }
        }
    }

    private fun togglePlayPause() {
        if (player.isPlaying) {
            player.pause()
            return
        }
        if (player.mediaItemCount == 0) {
            val track = state.value.currentTrack ?: return
            if (state.value.isLoading) return
            when (track.source) {
                TrackSource.YOUTUBE -> playYouTube(track)
                TrackSource.LOCAL -> playLocal(track)
            }
            return
        }
        if (player.playbackState == Player.STATE_ENDED) {
            player.seekTo(0L)
        }
        player.play()
    }

    private fun resume() {
        if (player.mediaItemCount == 0) {
            togglePlayPause()
            return
        }
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
        player.play()
    }

    private fun skipNext() {
        if (player.hasNextMediaItem()) {
            player.seekToNextMediaItem()
            return
        }
        if (mode == PlaybackMode.YOUTUBE) {
            youtubePendingAutoAdvance = true
            prefetchNextYouTube()
            if (youtubePrefetchJob?.isActive != true) {
                youtubePendingAutoAdvance = false
            }
        }
    }

    private fun skipPrevious() {
        if (player.currentPosition > PREVIOUS_RESTART_THRESHOLD_MS) {
            player.seekTo(0L)
            return
        }
        if (player.hasPreviousMediaItem()) {
            player.seekToPreviousMediaItem()
        } else {
            player.seekTo(0L)
        }
    }

    private fun prefetchNextYouTube() {
        if (released || mode != PlaybackMode.YOUTUBE) return
        val currentKey = state.value.currentTrack?.mediaKey ?: return
        if (youtubePrefetchJob?.isActive == true) {
            if (prefetchForKey == currentKey) return
            youtubePrefetchJob?.cancel()
        }
        prefetchForKey = currentKey
        youtubePrefetchJob =
            scope.launch {
                var failures = 0
                while (isActive) {
                    if (mode != PlaybackMode.YOUTUBE || state.value.currentTrack?.mediaKey != currentKey) {
                        return@launch
                    }
                    var nextIndex = youtubeQueueIndex + 1
                    while (nextIndex < youtubeQueue.size &&
                        (youtubeQueue[nextIndex].mediaKey in youtubeAddedKeys ||
                            youtubeQueue[nextIndex].mediaKey in youtubeFailedKeys)
                    ) {
                        nextIndex++
                    }
                    if (nextIndex >= youtubeQueue.size) {
                        if (fetchMoreYouTubeQueue()) continue
                        val current = state.value.currentTrack
                        if (current != null && youtubeRadioAttemptedForKey != currentKey) {
                            youtubeRadioAttemptedForKey = currentKey
                            val refreshed =
                                try {
                                    withContext(Dispatchers.IO) { container.youTubeRepository.fetchQueue(current.id) }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    null
                                }
                            if (refreshed != null) {
                                applyYouTubeQueue(refreshed, current)
                                continue
                            }
                        }
                        return@launch
                    }
                    val nextTrack = youtubeQueue[nextIndex]
                    val stream =
                        try {
                            withContext(Dispatchers.IO) {
                                container.youTubeRepository.resolveStream(nextTrack.id)
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            youtubeFailedKeys.add(nextTrack.mediaKey)
                            failures++
                            if (failures >= MAX_NEXT_FAILURES) return@launch
                            continue
                        }
                    if (mode != PlaybackMode.YOUTUBE || state.value.currentTrack?.mediaKey != currentKey) {
                        return@launch
                    }
                    val source =
                        MediaSources.youtubeSource(stream, nextTrack, container.httpClient) { playbackPositionMs }
                    if (mode != PlaybackMode.YOUTUBE || state.value.currentTrack?.mediaKey != currentKey) {
                        return@launch
                    }
                    youtubeAddedKeys.add(nextTrack.mediaKey)
                    player.addMediaSource(source)
                    state.update { it.copy(hasNext = true) }
                    if (youtubePendingAutoAdvance) {
                        youtubePendingAutoAdvance = false
                        player.seekTo(player.mediaItemCount - 1, 0L)
                        player.play()
                    }
                    return@launch
                }
            }
    }

    private suspend fun fetchMoreYouTubeQueue(): Boolean {
        val continuation = youtubeContinuation ?: return false
        val page =
            try {
                withContext(Dispatchers.IO) { container.youTubeRepository.moreQueue(continuation) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                youtubeContinuation = null
                return false
            }
        val seen = youtubeQueue.mapTo(HashSet()) { it.id }
        val newTracks = page.items.filter { seen.add(it.id) }
        youtubeQueue = youtubeQueue + newTracks
        youtubeContinuation = page.continuation?.takeUnless { it.token == continuation.token }
        newTracks.forEach { trackByMediaKey[it.mediaKey] = it }
        return newTracks.isNotEmpty()
    }

    private fun handlePlayerError(error: PlaybackException) {
        val track = state.value.currentTrack ?: return
        if (mode == PlaybackMode.YOUTUBE && track.source == TrackSource.YOUTUBE) {
            if (recoveryAttempts >= MAX_RECOVERY_ATTEMPTS) {
                state.update {
                    it.copy(
                        isLoading = false,
                        isPlaying = false,
                        isBuffering = false,
                        errorMessage = userMessage(error),
                    )
                }
                return
            }
            recoveryAttempts++
            val resumePosition = player.currentPosition.coerceAtLeast(0L)
            youtubePrefetchJob?.cancel()
            youtubePrefetchJob = null
            prefetchForKey = null
            recoveryJob?.cancel()
            state.update { it.copy(isLoading = true, isBuffering = false, errorMessage = null) }
            recoveryJob =
                scope.launch {
                    try {
                        val stream =
                            withContext(Dispatchers.IO) {
                                container.youTubeRepository.resolveStream(track.id)
                            }
                        if (mode != PlaybackMode.YOUTUBE || state.value.currentTrack?.mediaKey != track.mediaKey) {
                            return@launch
                        }
                        val source =
                            MediaSources.youtubeSource(stream, track, container.httpClient) { playbackPositionMs }
                        youtubeAddedKeys.clear()
                        youtubeAddedKeys.add(track.mediaKey)
                        youtubeFailedKeys.clear()
                        youtubePendingAutoAdvance = false
                        player.setMediaSource(source, resumePosition)
                        player.prepare()
                        player.play()
                        state.update { it.copy(isLoading = false, errorMessage = null) }
                        prefetchNextYouTube()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (recoveryError: Throwable) {
                        if (mode == PlaybackMode.YOUTUBE && state.value.currentTrack?.mediaKey == track.mediaKey) {
                            state.update {
                                it.copy(
                                    isLoading = false,
                                    isPlaying = false,
                                    isBuffering = false,
                                    errorMessage = userMessage(recoveryError),
                                )
                            }
                        }
                    }
                }
        } else {
            state.update {
                it.copy(
                    isLoading = false,
                    isPlaying = false,
                    isBuffering = false,
                    errorMessage = userMessage(error),
                )
            }
        }
    }

    private fun cancelYouTubeJobs() {
        youtubeResolutionJob?.cancel()
        youtubeResolutionJob = null
        youtubePrefetchJob?.cancel()
        youtubePrefetchJob = null
        prefetchForKey = null
        youtubePendingAutoAdvance = false
    }

    private fun userMessage(error: Throwable): String =
        when (error) {
            is StreamResolveException ->
                when (error.reason) {
                    StreamResolveException.Reason.NO_PLAYABLE_STREAM -> "No playable stream is available for this track."
                    StreamResolveException.Reason.AGE_RESTRICTED -> "This track is age-restricted."
                    StreamResolveException.Reason.UNAVAILABLE -> "This track is unavailable."
                    StreamResolveException.Reason.NO_MUSIC_VIDEO -> "This track has no playable audio."
                    StreamResolveException.Reason.NETWORK -> "Network error while loading this track."
                    StreamResolveException.Reason.EXPLICIT_UNSUPPORTED -> "This explicit track is not available anonymously."
                    StreamResolveException.Reason.UNKNOWN -> "Unable to play this track."
                }

            is PlaybackException ->
                when (error.errorCode) {
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Network error. Check your connection and try again."

                    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "This stream is no longer available. Try again."
                    PlaybackException.ERROR_CODE_DECODING_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> "This audio format is not supported on this device."

                    else -> "Playback failed. Try again."
                }

            is IOException -> "Network error. Check your connection and try again."
            else -> "Unable to play this track."
        }

    fun release() {
        if (released) return
        released = true
        cancelYouTubeJobs()
        recoveryJob?.cancel()
        tickerJob.cancel()
        player.removeListener(listener)
        player.release()
        scope.cancel()
        state.value = PlaybackUiState()
    }

    companion object {
        private const val PREVIOUS_RESTART_THRESHOLD_MS = 3_000L
        private const val MAX_NEXT_FAILURES = 3
        private const val MAX_RECOVERY_ATTEMPTS = 2
    }
}
