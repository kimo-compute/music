package com.minimalmusic.app.playback

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.minimalmusic.app.model.Track
import com.metrolist.innertubex.extraction.ExtractedStream
import io.ktor.client.HttpClient

object MediaSources {
    fun youtubeSource(
        stream: ExtractedStream,
        track: Track,
        httpClient: HttpClient,
        playbackPositionMs: () -> Long,
    ): MediaSource {
        val bootstrap = stream.sabrBootstrap
        val metadata = metadataFor(track, bootstrap?.durationMs ?: track.durationMs)
        return when {
            bootstrap != null -> {
                val item =
                    MediaItem
                        .Builder()
                        .setUri("minimalmusic://youtube/${track.id}/sabr")
                        .setMediaId(track.mediaKey)
                        .setMimeType(bootstrap.mimeType)
                        .setMediaMetadata(metadata)
                        .build()
                val dataSourceFactory =
                    SabrDataSourceFactory(
                        httpClient = httpClient,
                        bootstrap = bootstrap,
                        mediaSize = stream.contentLengthBytes ?: bootstrap.contentLengthBytes,
                        playbackPositionMs = playbackPositionMs,
                    )
                ProgressiveMediaSource
                    .Factory(dataSourceFactory)
                    .setContinueLoadingCheckIntervalBytes(64 * 1024)
                    .createMediaSource(item)
            }

            stream.mimeType.equals("application/x-mpegURL", ignoreCase = true) -> {
                val item =
                    MediaItem
                        .Builder()
                        .setUri(stream.audioUrl)
                        .setMediaId(track.mediaKey)
                        .setMimeType(MimeTypes.APPLICATION_M3U8)
                        .setMediaMetadata(metadata)
                        .build()
                val httpFactory =
                    DefaultHttpDataSource.Factory()
                        .setDefaultRequestProperties(stream.headers)
                        .setConnectTimeoutMs(15_000)
                        .setReadTimeoutMs(30_000)
                        .setAllowCrossProtocolRedirects(true)
                HlsMediaSource
                    .Factory(httpFactory)
                    .createMediaSource(item)
            }

            else -> {
                require(stream.audioUrl.isNotBlank()) { "No playable media URL." }
                val item =
                    MediaItem
                        .Builder()
                        .setUri("minimalmusic://youtube/${track.id}/direct")
                        .setMediaId(track.mediaKey)
                        .setMimeType(stream.mimeType)
                        .setMediaMetadata(metadata)
                        .build()
                val chunkSize = stream.rangeChunkSizeBytes.takeIf { it > 0L } ?: (1024L * 1024L)
                val dataSourceFactory =
                    ChunkedHttpDataSourceFactory(
                        mediaUrl = stream.audioUrl,
                        requestHeaders = stream.headers,
                        contentLength = stream.contentLengthBytes,
                        chunkSize = chunkSize,
                    )
                ProgressiveMediaSource
                    .Factory(dataSourceFactory)
                    .setContinueLoadingCheckIntervalBytes(64 * 1024)
                    .createMediaSource(item)
            }
        }
    }

    fun localMediaItem(track: Track): MediaItem {
        val uri = track.contentUri ?: error("Local track is missing its content URI.")
        return MediaItem
            .Builder()
            .setUri(Uri.parse(uri))
            .setMediaId(track.mediaKey)
            .setMediaMetadata(metadataFor(track, track.durationMs))
            .build()
    }

    fun metadataFor(
        track: Track,
        durationMs: Long,
    ): MediaMetadata {
        val builder =
            MediaMetadata
                .Builder()
                .setTitle(track.title)
                .setArtist(track.artistLabel)
                .setDisplayTitle(track.title)
                .setDurationMs(durationMs.takeIf { it > 0L })
        track.album?.takeIf { it.isNotBlank() }?.let { builder.setAlbumTitle(it) }
        track.artworkUrl?.takeIf { it.isNotBlank() }?.let { builder.setArtworkUri(Uri.parse(it)) }
        return builder.build()
    }
}
