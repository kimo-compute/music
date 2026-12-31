package com.minimalmusic.app.model

enum class TrackSource {
    YOUTUBE,
    LOCAL,
}

data class Track(
    val source: TrackSource,
    val id: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationMs: Long = 0L,
    val artworkUrl: String? = null,
    val contentUri: String? = null,
    val downloadable: Boolean = false,
) {
    val mediaKey: String
        get() =
            when (source) {
                TrackSource.YOUTUBE -> "yt:$id"
                TrackSource.LOCAL -> "local:$id"
            }

    val artistLabel: String
        get() = artist.ifBlank { "Unknown Artist" }
}
