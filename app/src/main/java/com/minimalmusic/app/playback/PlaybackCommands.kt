package com.minimalmusic.app.playback

import android.content.Context
import android.content.Intent
import com.minimalmusic.app.model.Track
import com.minimalmusic.app.model.TrackSource

object PlaybackCommands {
    const val ACTION_PLAY_YOUTUBE = "com.minimalmusic.app.action.PLAY_YOUTUBE"
    const val ACTION_PLAY_LOCAL = "com.minimalmusic.app.action.PLAY_LOCAL"
    const val ACTION_TOGGLE = "com.minimalmusic.app.action.TOGGLE"
    const val ACTION_PLAY = "com.minimalmusic.app.action.PLAY"
    const val ACTION_PAUSE = "com.minimalmusic.app.action.PAUSE"
    const val ACTION_SEEK = "com.minimalmusic.app.action.SEEK"
    const val ACTION_NEXT = "com.minimalmusic.app.action.NEXT"
    const val ACTION_PREVIOUS = "com.minimalmusic.app.action.PREVIOUS"

    const val EXTRA_TRACK_ID = "track_id"
    const val EXTRA_TITLE = "title"
    const val EXTRA_ARTIST = "artist"
    const val EXTRA_ALBUM = "album"
    const val EXTRA_DURATION_MS = "duration_ms"
    const val EXTRA_ARTWORK_URL = "artwork_url"
    const val EXTRA_CONTENT_URI = "content_uri"
    const val EXTRA_POSITION_MS = "position_ms"

    fun playYouTube(
        context: Context,
        track: Track,
    ) {
        require(track.source == TrackSource.YOUTUBE)
        val intent =
            Intent(context, PlaybackService::class.java)
                .setAction(ACTION_PLAY_YOUTUBE)
                .putTrack(track)
        start(context, intent)
    }

    fun playLocal(
        context: Context,
        track: Track,
    ) {
        require(track.source == TrackSource.LOCAL)
        val intent =
            Intent(context, PlaybackService::class.java)
                .setAction(ACTION_PLAY_LOCAL)
                .putTrack(track)
        start(context, intent)
    }

    fun toggle(context: Context) = send(context, ACTION_TOGGLE)

    fun play(context: Context) = send(context, ACTION_PLAY)

    fun pause(context: Context) = send(context, ACTION_PAUSE)

    fun next(context: Context) = send(context, ACTION_NEXT)

    fun previous(context: Context) = send(context, ACTION_PREVIOUS)

    fun seek(
        context: Context,
        positionMs: Long,
    ) {
        val intent =
            Intent(context, PlaybackService::class.java)
                .setAction(ACTION_SEEK)
                .putExtra(EXTRA_POSITION_MS, positionMs.coerceAtLeast(0L))
        start(context, intent)
    }

    private fun send(
        context: Context,
        action: String,
    ) {
        start(context, Intent(context, PlaybackService::class.java).setAction(action))
    }

    private fun start(
        context: Context,
        intent: Intent,
    ) {
        runCatching { context.startService(intent) }
    }

    private fun Intent.putTrack(track: Track): Intent =
        putExtra(EXTRA_TRACK_ID, track.id)
            .putExtra(EXTRA_TITLE, track.title)
            .putExtra(EXTRA_ARTIST, track.artist)
            .putExtra(EXTRA_ALBUM, track.album)
            .putExtra(EXTRA_DURATION_MS, track.durationMs)
            .putExtra(EXTRA_ARTWORK_URL, track.artworkUrl)
            .putExtra(EXTRA_CONTENT_URI, track.contentUri)

    fun trackFromIntent(intent: Intent): Track? {
        val source =
            when (intent.action) {
                ACTION_PLAY_YOUTUBE -> TrackSource.YOUTUBE
                ACTION_PLAY_LOCAL -> TrackSource.LOCAL
                else -> return null
            }
        val id = intent.getStringExtra(EXTRA_TRACK_ID)?.takeIf { it.isNotBlank() } ?: return null
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val artist = intent.getStringExtra(EXTRA_ARTIST).orEmpty()
        return Track(
            source = source,
            id = id,
            title = title,
            artist = artist,
            album = intent.getStringExtra(EXTRA_ALBUM),
            durationMs = intent.getLongExtra(EXTRA_DURATION_MS, 0L),
            artworkUrl = intent.getStringExtra(EXTRA_ARTWORK_URL),
            contentUri = intent.getStringExtra(EXTRA_CONTENT_URI),
            downloadable = source == TrackSource.YOUTUBE,
        )
    }
}
